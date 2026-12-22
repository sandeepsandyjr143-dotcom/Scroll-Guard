package com.scrollguard

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.scrollguard.apps.InstalledAppRepository
import com.scrollguard.data.AppPickerItem
import com.scrollguard.databinding.ActivityAppPickerBinding
import com.scrollguard.engine.AppRule
import com.scrollguard.rules.AppRulesRepository
import com.scrollguard.ui.rules.MinuteDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Choose apps" (DEC22 §3): the single app-selection screen, from setup and from Home.
 *
 * Selection is a draft until Continue: tapping a row (anywhere) only toggles the draft, which
 * survives rotation and process death via saved state. Continue -> one limits dialog for the
 * newly selected apps -> [AppRulesRepository.applySelection] (one Room transaction) -> an exact
 * result message -> Home. "Selected" means "has a personal per-app rule"; apps already
 * configured keep their own limits, parent rules are never touched, and an app that is blocking
 * right now cannot be deselected silently.
 */
class AppPickerActivity : AppCompatActivity() {

    companion object {
        private const val STATE_DRAFT = "draft_selection"
        private const val STATE_INITIAL = "initial_selection"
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        savedInstanceState?.let { st ->
            initial = st.getStringArrayList(STATE_INITIAL)?.toSet()
            val keys = st.getStringArrayList(STATE_DRAFT).orEmpty()
            keys.forEach { draft[it] = it } // labels are refreshed when the list loads
        }

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }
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
        val added = draft.keys - (initial ?: emptySet())
        if (added.isEmpty()) save(AppRule.UsageCycle(DEFAULT_ALLOWED_MIN * 60_000L, DEFAULT_COOLDOWN_MIN * 60_000L))
        else promptLimits(added.size)
    }

    /** One dialog for every newly selected app: exact whole minutes, 1..180, typed directly. */
    private fun promptLimits(count: Int) {
        val pad = (20 * resources.displayMetrics.density).toInt()
        fun field(label: Int, value: Int): Pair<TextView, EditText> {
            val tv = TextView(this).apply { setText(label) }
            val et = EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(value.toString())
                hint = getString(R.string.core_minutes_range_hint, MinuteDuration.MIN, MinuteDuration.EDITOR_MAX)
            }
            return tv to et
        }
        val (tvA, etA) = field(R.string.picker_limits_allowed, DEFAULT_ALLOWED_MIN)
        val (tvC, etC) = field(R.string.picker_limits_cooldown, DEFAULT_COOLDOWN_MIN)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(tvA); addView(etA); addView(tvC); addView(etC)
        }
        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle(resources.getQuantityString(R.plurals.picker_limits_title, count, count))
            .setMessage(R.string.picker_limits_body)
            .setView(box)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val a = MinuteDuration.parse(etA.text?.toString(), MinuteDuration.EDITOR_MAX)
                val c = MinuteDuration.parse(etC.text?.toString(), MinuteDuration.EDITOR_MAX)
                val err = getString(R.string.core_minutes_range_error, MinuteDuration.MIN, MinuteDuration.EDITOR_MAX)
                if (a == null) etA.error = err
                if (c == null) etC.error = err
                if (a != null && c != null) {
                    dlg.dismiss()
                    save(AppRule.UsageCycle(a * 60_000L, c * 60_000L))
                }
            }
        }
        dlg.show()
    }

    private fun save(rule: AppRule.UsageCycle) {
        saving = true
        renderCount()
        lifecycleScope.launch {
            val result = AppRulesRepository.applySelection(applicationContext, LinkedHashMap(draft), rule)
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
            if (intent.getBooleanExtra(EXTRA_FROM_ONBOARDING, false)) {
                startActivity(Intent(this@AppPickerActivity, SetupGuideActivity::class.java))
            } else {
                startActivity(Intent(this@AppPickerActivity, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MainActivity.EXTRA_OPEN_APPS_TAB, true))
            }
            finish()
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
            renderCount()
        }
    }
}
