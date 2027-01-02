package com.scrollguard

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.snackbar.Snackbar
import com.scrollguard.apps.InstalledAppRepository
import com.scrollguard.data.AppPickerItem
import com.scrollguard.databinding.ActivityAppPickerBinding
import com.scrollguard.engine.AppRule
import com.scrollguard.rules.AppRulesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Choose apps" (DEC22 §3): the single app-selection screen, from setup and from Home.
 *
 * Selection is a draft until Continue: tapping a row (anywhere) only toggles the draft, which
 * survives rotation and process death via saved state. Continue -> Review: every newly selected
 * app gets its own limit (Final UI/UX handoff: independent values, no silent apply-to-all; "Use
 * the same limits for all" is an explicit choice) -> Save N app limits ->
 * [AppRulesRepository.applySelection] (one Room transaction) -> an exact result message -> Home. "Selected" means "has a personal per-app rule"; apps already
 * configured keep their own limits, parent rules are never touched, and an app that is blocking
 * right now cannot be deselected silently.
 */
class AppPickerActivity : AppCompatActivity() {

    companion object {
        private const val STATE_DRAFT = "draft_selection"
        private const val STATE_INITIAL = "initial_selection"
        private const val STATE_REVIEWING = "reviewing"
        private const val STATE_REVIEW = "review_drafts"
        const val DEFAULT_ALLOWED_MIN = 10
        const val DEFAULT_COOLDOWN_MIN = 5
        const val EXTRA_FROM_ONBOARDING = "extra_from_onboarding"
    }

    private lateinit var binding: ActivityAppPickerBinding
    private var adapter: AppPickerAdapter? = null
    private var items: List<AppPickerItem> = emptyList()

    /** Packages with a personal rule when the screen opened (null until loaded). */
    private var initial: Set<String>? = null
    /** The user's draft: package -> label. */
    private val draft = LinkedHashMap<String, String>()
    private var saving = false
    /** Step 2: per-app limit drafts for the newly selected apps. */
    private var reviewing = false
    private var drafts: List<com.scrollguard.ui.rules.RuleDraft> = emptyList()
    private val draftAdapter = com.scrollguard.ui.rules.RuleDraftAdapter { pos -> editDraft(pos) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        savedInstanceState?.let { st ->
            initial = st.getStringArrayList(STATE_INITIAL)?.toSet()
            val keys = st.getStringArrayList(STATE_DRAFT).orEmpty()
            keys.forEach { draft[it] = it } // labels are refreshed when the list loads
            reviewing = st.getBoolean(STATE_REVIEWING, false)
            drafts = st.getStringArrayList(STATE_REVIEW).orEmpty().mapNotNull(::decodeDraft)
        }

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (reviewing) showSelection() else finish()
            }
        })
        binding.rvReview.layoutManager = LinearLayoutManager(this)
        binding.rvReview.adapter = draftAdapter
        binding.btnSameForAll.setOnClickListener { editAll() }
        binding.rvApps.layoutManager = LinearLayoutManager(this)
        // Change animations could carry a stale checkbox state across rebinds (see adapter).
        binding.rvApps.itemAnimator = null
        binding.btnPickerContinue.setOnClickListener { onContinue() }

        setupSearch()
        renderCount()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(STATE_DRAFT, ArrayList(draft.keys))
        outState.putBoolean(STATE_REVIEWING, reviewing)
        outState.putStringArrayList(STATE_REVIEW, ArrayList(drafts.map(::encodeDraft)))
        initial?.let { outState.putStringArrayList(STATE_INITIAL, ArrayList(it)) }
    }

    override fun onResume() {
        super.onResume()
        // Fresh on every resume (e.g. after granting Usage Access); the draft is kept.
        loadApps()
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu?): Boolean {
        menuInflater.inflate(R.menu.menu_app_picker, menu)
        return true
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        if (item.itemId == R.id.action_groups) {
            startActivity(Intent(this, AppGroupsActivity::class.java))
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun onToggled(item: AppPickerItem, selected: Boolean) {
        if (selected) draft[item.packageName] = item.appName else draft.remove(item.packageName)
        renderCount()
    }

    private fun changed(): Boolean = initial != null && draft.keys != initial

    private fun renderCount() {
        if (reviewing) { renderReview(); return }
        val n = draft.size
        supportActionBar?.subtitle = resources.getQuantityString(R.plurals.selected_apps_count, n, n)
        val init = initial
        binding.btnPickerContinue.isEnabled = !saving && init != null && (n > 0 || changed())
        binding.btnPickerContinue.text = when {
            n == 0 && changed() -> getString(R.string.picker_continue_save)
            n == 0 -> getString(R.string.picker_continue_none)
            else -> resources.getQuantityString(R.plurals.picker_continue_count, n, n)
        }
    }

    private fun onContinue() {
        if (saving) return
        if (reviewing) {
            if (drafts.all { it.reviewed }) {
                val rules = drafts.associate {
                    it.packageName to AppRule.UsageCycle(it.allowedMin * 60_000L, it.cooldownMin * 60_000L)
                }
                // First committed rule: the user picks ordinary limits or a commitment first.
                com.scrollguard.commitment.CommitmentChoicePrompt.ensure(this) { save(rules) }
            } else drafts.indexOfFirst { !it.reviewed }.takeIf { it >= 0 }?.let(::editDraft)
            return
        }
        val added = draft.keys - (initial ?: emptySet())
        if (added.isEmpty()) save(emptyMap()) else showReview(added.toList())
    }

    // ── Step 2: Review ───────────────────────────────────────────────────

    private fun showReview(added: List<String>) {
        val previous = drafts.associateBy { it.packageName }
        drafts = added.map { pkg ->
            previous[pkg] ?: com.scrollguard.ui.rules.RuleDraft(pkg, draft[pkg] ?: pkg,
                DEFAULT_ALLOWED_MIN, DEFAULT_COOLDOWN_MIN, reviewed = false)
        }
        reviewing = true
        renderStep()
    }

    private fun showSelection() {
        reviewing = false
        renderStep()
    }

    private fun renderStep() {
        binding.searchLayout.visibility = if (reviewing) View.GONE else View.VISIBLE
        binding.rvApps.visibility = if (reviewing) View.GONE else View.VISIBLE
        binding.layoutReview.visibility = if (reviewing) View.VISIBLE else View.GONE
        if (reviewing) binding.layoutEmptyState.visibility = View.GONE
        supportActionBar?.title = getString(if (reviewing) R.string.picker_review_title else R.string.choose_apps)
        binding.btnSameForAll.visibility = if (reviewing && drafts.size > 1) View.VISIBLE else View.GONE
        draftAdapter.items = drafts
        renderCount()
    }

    private fun renderReview() {
        val pending = drafts.count { !it.reviewed }
        supportActionBar?.subtitle = resources.getQuantityString(R.plurals.selected_apps_count, draft.size, draft.size)
        binding.btnPickerContinue.isEnabled = !saving && drafts.isNotEmpty()
        binding.btnPickerContinue.text = if (pending == 0)
            resources.getQuantityString(R.plurals.picker_review_save, drafts.size, drafts.size)
        else resources.getQuantityString(R.plurals.picker_review_remaining, pending, pending)
    }

    private fun editDraft(pos: Int) {
        val d = drafts.getOrNull(pos) ?: return
        com.scrollguard.ui.rules.CycleEditorDialog.show(this, d.label, d.allowedMin, d.cooldownMin) { a, c ->
            drafts = drafts.toMutableList().also { it[pos] = d.copy(allowedMin = a, cooldownMin = c, reviewed = true) }
            draftAdapter.items = drafts
            renderCount()
        }
    }

    /** Explicit "Use the same limits for all": the only way one value reaches several apps. */
    private fun editAll() {
        val first = drafts.firstOrNull() ?: return
        com.scrollguard.ui.rules.CycleEditorDialog.show(this, getString(R.string.picker_review_same_title),
            first.allowedMin, first.cooldownMin) { a, c ->
            drafts = drafts.map { it.copy(allowedMin = a, cooldownMin = c, reviewed = true) }
            draftAdapter.items = drafts
            renderCount()
        }
    }

    private fun encodeDraft(d: com.scrollguard.ui.rules.RuleDraft) =
        listOf(d.packageName, d.allowedMin, d.cooldownMin, d.reviewed, d.label).joinToString("\u001F")

    private fun decodeDraft(s: String): com.scrollguard.ui.rules.RuleDraft? = runCatching {
        val p = s.split('\u001F', limit = 5)
        com.scrollguard.ui.rules.RuleDraft(p[0], p[4], p[1].toInt(), p[2].toInt(), p[3].toBooleanStrict())
    }.getOrNull()

    /**
     * Deselected apps whose limits are committed: the challenge removes them (exactly once) only
     * after verification; Continue Focusing keeps every one of those limits as it was.
     */
    private var pendingRemovals = 0
    private val removalChallenge = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { r ->
        if (r.resultCode == RESULT_OK && r.data?.getBooleanExtra(PinActivity.EXTRA_APPLIED, false) == true) {
            Toast.makeText(this, getString(R.string.picker_saved_summary, 0, pendingRemovals), Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, R.string.picker_removal_kept, Toast.LENGTH_LONG).show()
        }
        leave()
    }

    private fun leave() {
        if (intent.getBooleanExtra(EXTRA_FROM_ONBOARDING, false)) {
            startActivity(Intent(this, SetupGuideActivity::class.java))
        } else {
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_APPS_TAB, true))
        }
        finish()
    }

    private fun save(rules: Map<String, AppRule.UsageCycle>) {
        saving = true
        renderCount()
        lifecycleScope.launch {
            val result = AppRulesRepository.applySelection(applicationContext, LinkedHashMap(draft), rules)
            saving = false
            if (!result.ok) {
                renderCount()
                Snackbar.make(binding.root, R.string.picker_save_failed, Snackbar.LENGTH_LONG).show()
                return@launch
            }
            Toast.makeText(this@AppPickerActivity,
                getString(R.string.picker_saved_summary, result.added.size, result.removed.size), Toast.LENGTH_SHORT).show()
            if (result.keptWhileBlocking.isNotEmpty()) {
                val n = result.keptWhileBlocking.size
                Toast.makeText(this@AppPickerActivity,
                    resources.getQuantityString(R.plurals.picker_kept_blocking, n, n), Toast.LENGTH_LONG).show()
            }
            if (result.keptPendingVerification.isNotEmpty()) {
                pendingRemovals = result.keptPendingVerification.size
                removalChallenge.launch(PinActivity.intentFor(this@AppPickerActivity,
                    com.scrollguard.commitment.CommitmentOperation.DeselectPersonalApps(result.keptPendingVerification)))
                return@launch
            }
            leave()
        }
    }

    private fun setupSearch() {
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                adapter?.filter?.filter(s)
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun hasUsageStatsPermission(): Boolean {
        val appOps = getSystemService(APP_OPS_SERVICE) as AppOpsManager
        val mode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun loadApps() {
        binding.progressBar.visibility = View.VISIBLE
        binding.layoutEmptyState.visibility = View.GONE

        lifecycleScope.launch {
            val existing = AppRulesRepository.personalPackages(applicationContext)
            val discovered = withContext(Dispatchers.IO) { InstalledAppRepository.getEligibleApps(applicationContext) }
            val usage = withContext(Dispatchers.IO) {
                if (!hasUsageStatsPermission()) null else try {
                    val usm = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
                    val end = System.currentTimeMillis()
                    usm.queryAndAggregateUsageStats(end - 24 * 60 * 60 * 1000L, end).mapValues { it.value.totalTimeInForeground }
                } catch (e: Exception) { emptyMap() }
            }
            if (usage == null) {
                Snackbar.make(binding.root, getString(R.string.grant_usage_access_snackbar), Snackbar.LENGTH_LONG)
                    .setAction(getString(R.string.action_grant)) {
                        startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    }.show()
            }
            if (initial == null) {
                initial = existing
                // First open: the draft starts as what is actually configured.
                existing.forEach { pkg -> draft[pkg] = pkg }
            }
            val labels = discovered.associate { it.packageName to it.label }
            draft.keys.toList().forEach { pkg -> labels[pkg]?.let { draft[pkg] = it } }

            items = discovered.map { app ->
                AppPickerItem(
                    packageName = app.packageName,
                    appName = app.label,
                    icon = null, // loaded per row via InstalledAppRepository.loadIcon
                    isMonitored = app.packageName in draft,
                    usageTimeMillis = usage?.get(app.packageName) ?: 0L
                )
            }.sortedWith(
                compareByDescending<AppPickerItem> { it.packageName in existing }
                    .thenByDescending { it.usageTimeMillis }
                    .thenBy { it.appName.lowercase() }
            )

            binding.progressBar.visibility = View.GONE
            val newAdapter = AppPickerAdapter(items) { item, isChecked -> onToggled(item, isChecked) }
            newAdapter.onVisibleCountChanged = { count ->
                binding.layoutEmptyState.visibility = if (count == 0) View.VISIBLE else View.GONE
            }
            adapter = newAdapter
            binding.rvApps.adapter = newAdapter
            binding.layoutEmptyState.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            binding.etSearch.text?.takeIf { it.isNotEmpty() }?.let { newAdapter.filter.filter(it) }
            renderStep()
        }
    }
}
