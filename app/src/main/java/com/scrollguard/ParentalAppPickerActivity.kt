package com.scrollguard

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.scrollguard.databinding.ActivityParentalAppPickerBinding
import com.scrollguard.parental.ParentalCatalogItem
import com.scrollguard.parental.ParentalPickerAdapter
import com.scrollguard.parental.SyncEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

class ParentalAppPickerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FAMILY_ID = "extra_family_id"
        private const val KEY_SELECTED = "selected_packages"
    }

    private lateinit var binding: ActivityParentalAppPickerBinding
    private lateinit var syncEngine: SyncEngine
    private var familyId: String? = null
    private var adapter: ParentalPickerAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityParentalAppPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        familyId = intent.getStringExtra(EXTRA_FAMILY_ID)
        syncEngine = SyncEngine(this)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { leaveOrConfirmDiscard() }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leaveOrConfirmDiscard()
        })
        binding.btnConfirmSelection.setOnClickListener { saveSelection() }
        savedInstanceState?.getStringArrayList(KEY_SELECTED)?.let { restoredSelection = it.toHashSet() }

        binding.rvApps.layoutManager = LinearLayoutManager(this)

        setupSearch()
        loadChildCatalog()
    }

    /** Rules present when the screen loaded (null until a successful load). */
    private var initialSelection: Set<String>? = null
    /** Selection carried across recreation (rotation / process restore). */
    private var restoredSelection: Set<String>? = null
    private var items: List<ParentalCatalogItem> = emptyList()
    private var saving = false

    private fun currentSelection(): Set<String> = items.filter { it.isSelected }.map { it.packageName }.toSet()
    private fun hasUnsavedChanges(): Boolean = initialSelection != null && currentSelection() != initialSelection

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (initialSelection != null) outState.putStringArrayList(KEY_SELECTED, ArrayList(currentSelection()))
    }

    private fun updateSelectionUi() {
        val selected = currentSelection().size
        supportActionBar?.subtitle = getString(R.string.core_picker_selected_count, selected)
        val dirty = hasUnsavedChanges()
        binding.btnConfirmSelection.isEnabled = dirty && !saving
        binding.btnConfirmSelection.text = if (dirty) getString(R.string.core_picker_save_changes, selected)
            else getString(R.string.core_picker_no_changes)
    }

    private fun leaveOrConfirmDiscard() {
        if (!hasUnsavedChanges() || saving) { finish(); return }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.core_picker_discard_title)
            .setMessage(R.string.core_picker_discard_body)
            .setPositiveButton(R.string.core_picker_discard) { _, _ -> finish() }
            .setNegativeButton(R.string.core_picker_keep_editing, null)
            .show()
    }

    /**
     * Writes only the difference against the rules that existed when the screen loaded:
     * newly selected apps get the default allowance, deselected ones are removed, untouched
     * rules are never rewritten (previously every checkbox tap wrote immediately, so rapid taps
     * raced, and an offline load showed everything unchecked). Returns to the dashboard only
     * after every write succeeded.
     */
    private fun saveSelection() {
        val fid = familyId ?: return
        val initial = initialSelection ?: return
        if (saving) return
        val selected = currentSelection()
        val added = selected - initial
        val removed = initial - selected
        if (added.isEmpty() && removed.isEmpty()) { finish(); return }
        saving = true
        updateSelectionUi()
        binding.progressBar.visibility = View.VISIBLE
        val labels = items.associate { it.packageName to it.label }
        lifecycleScope.launch(Dispatchers.IO) {
            var ok = true
            added.forEach { pkg ->
                ok = syncEngine.writeAppRestriction(fid, pkg, labels[pkg] ?: pkg, true, 3600).isSuccess && ok
            }
            removed.forEach { pkg -> ok = syncEngine.removeAppRestriction(fid, pkg).isSuccess && ok }
            withContext(Dispatchers.Main) {
                saving = false
                binding.progressBar.visibility = View.GONE
                if (ok) {
                    setResult(RESULT_OK)
                    finish()
                } else {
                    Toast.makeText(this@ParentalAppPickerActivity, R.string.core_picker_save_failed, Toast.LENGTH_LONG).show()
                    updateSelectionUi()
                }
            }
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

    private fun loadChildCatalog() {
        val fid = familyId ?: run {
            Toast.makeText(this, getString(R.string.error_family_id_missing), Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        binding.progressBar.visibility = View.VISIBLE
        binding.layoutEmptyState.visibility = View.GONE

        lifecycleScope.launch(Dispatchers.IO) {
            val catalogResult = syncEngine.readChildCatalog(fid)
            val appsList = catalogResult.getOrNull() ?: emptyList()

            // Also read existing restricted apps from Firestore to know which ones are already checked
            val existingRestrictions = try {
                val snapshot = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                    .collection("families").document(fid)
                    .collection("config").document("current")
                    .collection("apps").get().await()
                snapshot.documents.map { it.id }.toSet()
            } catch (e: Exception) {
                null // unknown — must not be shown as "nothing selected" and then saved
            }
            if (existingRestrictions == null) {
                withContext(Dispatchers.Main) {
                    binding.progressBar.visibility = View.GONE
                    Toast.makeText(this@ParentalAppPickerActivity, R.string.core_picker_load_failed, Toast.LENGTH_LONG).show()
                    finish()
                }
                return@launch
            }
            val selectionToShow = restoredSelection ?: existingRestrictions

            val items = appsList.mapNotNull { map ->
                val pkg = map["packageName"] as? String ?: return@mapNotNull null
                val label = map["label"] as? String ?: pkg
                ParentalCatalogItem(
                    packageName = pkg,
                    label = label,
                    isSelected = selectionToShow.contains(pkg)
                )
            }.sortedBy { it.label.lowercase() }

            withContext(Dispatchers.Main) {
                binding.progressBar.visibility = View.GONE

                if (items.isEmpty()) {
                    binding.layoutEmptyState.visibility = View.VISIBLE
                    return@withContext
                }

                this@ParentalAppPickerActivity.items = items
                initialSelection = existingRestrictions
                // Selection lives on the items (kept across search filtering and scrolling);
                // nothing is written until "Save".
                val newAdapter = ParentalPickerAdapter(items) { _, _ -> updateSelectionUi() }
                newAdapter.familyId = fid
                updateSelectionUi()

                newAdapter.onVisibleCountChanged = { count ->
                    binding.layoutEmptyState.visibility = if (count == 0) View.VISIBLE else View.GONE
                }

                adapter = newAdapter
                binding.rvApps.adapter = newAdapter

                val currentSearch = binding.etSearch.text
                if (!currentSearch.isNullOrEmpty()) {
                    newAdapter.filter.filter(currentSearch)
                }
            }
        }
    }
}
