package com.scrollguard

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.button.MaterialButton
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.data.parental.ParentalAppRestriction
import com.scrollguard.databinding.ActivityNearbyFamilyBinding
import com.scrollguard.nearby.FamilyLinkMode
import com.scrollguard.nearby.FamilyLinkStore
import com.scrollguard.nearby.NearbyChild
import com.scrollguard.nearby.NearbyParentClient
import com.scrollguard.nearby.NearbyParentStore
import com.scrollguard.nearby.PairingPayload
import com.scrollguard.nearby.TransportKind
import com.scrollguard.parental.ParentalAppAdapter
import com.scrollguard.parental.ParentalCatalogItem
import com.scrollguard.parental.ParentalPickerAdapter
import com.scrollguard.reporting.ChildUsageReport
import com.scrollguard.ui.rules.AppTimerSettingsDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Offline / Nearby Family Mode UI (Contracts A, B, C):
 * - Mode choice: Nearby (no internet) / Remote (internet) / Both (explicit opt-in fallback)
 * - Child QR & manual pairing + Waiting for parent
 * - Parent QR/manual pairing + Dashboard (Sync now, Today/Yesterday/7-day usage, Apps + icons, Requests, Unpair)
 */
class NearbyFamilyActivity : AppCompatActivity() {

    private lateinit var binding: ActivityNearbyFamilyBinding
    private var activeStore: NearbyParentStore? = null
    private var appAdapter: ParentalAppAdapter? = null
    private var selectedMode: FamilyLinkMode = FamilyLinkMode.NEARBY_ONLY

    private val qrLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents ?: return@registerForActivityResult
        claimNearbyPayload(contents)
    }

    private val cameraPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchQrScanner()
        else Toast.makeText(this, R.string.camera_permission_rationale_body, Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityNearbyFamilyBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }
        setupListeners()
        routeInitialScreen()
    }

    private fun routeInitialScreen() {
        val stores = NearbyParentStore.all(this)
        if (stores.isNotEmpty()) {
            activeStore = stores.first()
            showParentDashboard(stores.first())
            return
        }
        if (NearbyChild.isPaired(this)) {
            showChildPairing(regenerate = false)
            return
        }
        showModeChoice()
    }

    private fun hideAll() {
        binding.layoutModeChoice.visibility = View.GONE
        binding.layoutNearbyRole.visibility = View.GONE
        binding.layoutNearbyChildPair.visibility = View.GONE
        binding.layoutNearbyParentPair.visibility = View.GONE
        binding.layoutNearbyParentDash.visibility = View.GONE
    }

    private fun setupListeners() {
        // DEC22 §8F/§10: a nearby-paired family has no linked Firestore family, so the parent
        // has no internet route to that child. Offering the fallback would promise a sync that
        // never happens; it stays off until a reviewed Hybrid link exists.
        binding.cbRemoteFallback.isChecked = false
        binding.cbRemoteFallback.isEnabled = false
        binding.cbRemoteFallback.setText(R.string.nearby_remote_fallback_unavailable)
        // A. Mode Choice
        binding.cardModeNearby.setOnClickListener {
            selectedMode = FamilyLinkMode.NEARBY_ONLY
            FamilyLinkStore.setMode(this, FamilyLinkMode.NEARBY_ONLY, remoteFallbackAuthorized = false)
            showRoleChoice()
        }
        binding.cardModeRemote.setOnClickListener {
            FamilyLinkStore.setMode(this, FamilyLinkMode.REMOTE, remoteFallbackAuthorized = false)
            startActivity(Intent(this, ParentalControlActivity::class.java))
            finish()
        }
        binding.cardModeBoth.setOnClickListener {
            selectedMode = FamilyLinkMode.HYBRID
            FamilyLinkStore.setMode(this, FamilyLinkMode.HYBRID, remoteFallbackAuthorized = binding.cbRemoteFallback.isChecked)
            showRoleChoice()
        }

        // Role Choice
        binding.btnRoleParent.setOnClickListener {
            hideAll()
            binding.layoutNearbyParentPair.visibility = View.VISIBLE
        }
        binding.btnRoleChild.setOnClickListener {
            showChildPairing(regenerate = true)
        }

        // B1. Child QR
        binding.btnChildRegenerateQr.setOnClickListener {
            showChildPairing(regenerate = true)
        }

        // B2. Parent Scan / Manual Claim
        binding.btnNearbyScanQr.setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                launchQrScanner()
            } else {
                cameraPermLauncher.launch(Manifest.permission.CAMERA)
            }
        }
        binding.btnClaimNearbyCode.setOnClickListener {
            val code = binding.etNearbyCode.text?.toString()?.trim().orEmpty()
            claimNearbyPayload(code)
        }

        // C. Dashboard Actions
        binding.btnSyncNow.setOnClickListener {
            val store = activeStore ?: return@setOnClickListener
            syncStoreNow(store)
        }
        binding.btnNearbyPickApps.setOnClickListener {
            val store = activeStore ?: return@setOnClickListener
            openNearbyAppPicker(store)
        }
        binding.btnNearbyUnpair.setOnClickListener {
            val store = activeStore ?: return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle(R.string.unpair)
                .setMessage("Unpair this child phone? Limits stop on the child phone after the next sync.")
                .setPositiveButton(R.string.unpair) { _, _ ->
                    lifecycleScope.launch(Dispatchers.IO) {
                        store.requestUnpair()
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@NearbyFamilyActivity, "Will unpair on next sync", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun showModeChoice() {
        hideAll()
        binding.cbRemoteFallback.isChecked = false
        binding.layoutModeChoice.visibility = View.VISIBLE
    }

    private fun showRoleChoice() {
        hideAll()
        binding.layoutNearbyRole.visibility = View.VISIBLE
    }

    private fun showChildPairing(regenerate: Boolean) {
        hideAll()
        binding.layoutNearbyChildPair.visibility = View.VISIBLE

        if (regenerate || !NearbyChild.isPaired(this)) {
            lifecycleScope.launch(Dispatchers.IO) {
                val payload = NearbyChild.beginPairing(applicationContext)
                val encoded = payload.encode()
                val bmp = generateQrBitmap(encoded)
                withContext(Dispatchers.Main) {
                    binding.ivNearbyQr.setImageBitmap(bmp)
                    binding.tvNearbyManualCode.text = encoded
                    binding.tvChildPairStatus.text = getString(R.string.child_waiting_for_parent)
                }
            }
        }

        lifecycleScope.launch {
            ScrollGuardDatabase.getDatabase(applicationContext).parentalDao().observeConfig().collect { cfg ->
                if (cfg != null && cfg.isPaired && cfg.role == "child") {
                    binding.tvChildPairTitle.setText(R.string.nearby_child_connected_title)
                    val lastSync = NearbyChild.lastSyncAt(applicationContext)
                    // Claim "applied" only when parent rules are actually stored for the engine.
                    val parentRules = withContext(Dispatchers.IO) {
                        ScrollGuardDatabase.getDatabase(applicationContext).ruleDao()
                            .packagesFor(com.scrollguard.engine.RuleSource.PARENT.name).size
                    }
                    binding.tvChildPairStatus.text = when {
                        parentRules == 0 -> getString(R.string.nearby_child_no_rules_yet)
                        lastSync > 0L -> getString(R.string.nearby_child_last_synced, formatAgo(lastSync))
                        else -> getString(R.string.nearby_child_applied_never_synced)
                    }
                }
            }
        }
    }

    private fun launchQrScanner() {
        val options = ScanOptions().apply {
            setPrompt("Scan your child's MinuteMine QR code")
            setBeepEnabled(false)
            setOrientationLocked(true)
        }
        qrLauncher.launch(options)
    }

    private fun claimNearbyPayload(text: String) {
        val payload = PairingPayload.decode(text)
        if (payload == null) {
            Toast.makeText(this, getString(R.string.error_invalid_code), Toast.LENGTH_LONG).show()
            return
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val store = NearbyParentStore.accept(applicationContext, payload, selectedMode)
            withContext(Dispatchers.Main) {
                activeStore = store
                showParentDashboard(store)
                syncStoreNow(store)
            }
        }
    }

    private fun showParentDashboard(store: NearbyParentStore) {
        hideAll()
        binding.layoutNearbyParentDash.visibility = View.VISIBLE
        binding.rvNearbyApps.layoutManager = LinearLayoutManager(this)
        appAdapter = ParentalAppAdapter(
            items = emptyList(),
            onAllowanceChanged = { item, newAllowance ->
                lifecycleScope.launch(Dispatchers.IO) {
                    val existing = store.policy()?.apps?.get(item.packageName).orEmpty().toMutableMap()
                    existing["label"] = item.appName
                    existing["enabled"] = item.enabled
                    existing["allowanceSeconds"] = newAllowance
                    existing["dailyLimitEnabled"] = true
                    store.setAppPolicy(item.packageName, existing)
                    withContext(Dispatchers.Main) { refreshDashboard(store) }
                }
            },
            onEnabledChanged = { item, enabled ->
                lifecycleScope.launch(Dispatchers.IO) {
                    val existing = store.policy()?.apps?.get(item.packageName).orEmpty().toMutableMap()
                    existing["label"] = item.appName
                    existing["enabled"] = enabled
                    store.setAppPolicy(item.packageName, existing)
                    withContext(Dispatchers.Main) { refreshDashboard(store) }
                }
            },
            onDeleteClicked = { item ->
                lifecycleScope.launch(Dispatchers.IO) {
                    store.removeApp(item.packageName)
                    withContext(Dispatchers.Main) { refreshDashboard(store) }
                }
            },
            onConfigureClicked = { item ->
                openNearbyRuleEditor(store, item)
            }
        ).also { it.familyId = store.familyId }
        binding.rvNearbyApps.adapter = appAdapter
        refreshDashboard(store)
    }

    private fun refreshDashboard(store: NearbyParentStore) {
        lifecycleScope.launch(Dispatchers.IO) {
            val label = store.label().ifBlank { "Child Phone" }
            val (lastSeenMs, transport) = store.lastSeen()
            val usage = store.lastUsage()
            val policy = store.policy()
            val requests = store.requests()

            val policies = policy?.apps?.entries?.map { (pkg, fields) ->
                val appLabel = (fields["label"] as? String).orEmpty().ifBlank { pkg }
                ChildUsageReport.AppPolicy(
                    packageName = pkg,
                    label = appLabel,
                    enabled = (fields["enabled"] as? Boolean) ?: true,
                    dailyLimitEnabled = (fields["dailyLimitEnabled"] as? Boolean) ?: true,
                    allowanceSeconds = ((fields["allowanceSeconds"] as? Number)?.toLong() ?: 3600L),
                    bonusSeconds = ((fields["bonusSeconds"] as? Number)?.toLong() ?: 0L),
                    bonusEpochDay = ((fields["bonusEpochDay"] as? Number)?.toLong() ?: 0L),
                    blockNow = (fields["blockNow"] as? Boolean) ?: false
                )
            }.orEmpty()

            val report = ChildUsageReport.build(
                policies = policies,
                consumedToday = usage?.consumedSeconds.orEmpty(),
                childDay = usage?.day,
                history = usage?.history.orEmpty(),
                lastSyncMs = if (lastSeenMs > 0L) lastSeenMs else null,
                nowMs = System.currentTimeMillis()
            )

            val appItems = policies.map { p ->
                val used = usage?.consumedSeconds?.get(p.packageName) ?: 0L
                ParentalAppRestriction(
                    packageName = p.packageName,
                    appName = p.label,
                    enabled = p.enabled,
                    allowanceSeconds = p.allowanceSeconds.toInt(),
                    consumedSeconds = used
                )
            }

            withContext(Dispatchers.Main) {
                binding.tvNearbyChildName.text = label
                binding.tvNearbyLastSync.text = if (lastSeenMs > 0L) {
                    val via = when (transport) {
                        TransportKind.LAN -> "Wi-Fi"
                        TransportKind.BLUETOOTH -> "Bluetooth"
                        else -> "Nearby"
                    }
                    "Last synced ${formatAgo(lastSeenMs)} via $via"
                } else {
                    "Not synced yet — tap Sync now when phones are nearby"
                }

                val todayTotalMin = report.rows.sumOf { it.todaySeconds } / 60
                val yestMin = report.yesterday.secondsByPackage.values.sum() / 60
                val weekMin = report.last7Days.secondsByPackage.values.sum() / 60
                val yestLine = if (report.yesterday.hasData) "Yesterday: ${yestMin}m" else "Yesterday: No data"
                val weekLine = if (report.last7Days.hasData) {
                    val suffix = if (!report.last7Days.complete) " (based on ${report.last7Days.coveredDays} of 7 days)" else ""
                    "Last 7 days: ${weekMin}m$suffix"
                } else "Last 7 days: No data"
                binding.tvNearbyUsageSummary.text = "Today: ${todayTotalMin}m\n$yestLine\n$weekLine"

                appAdapter?.submitList(appItems)

                binding.layoutNearbyRequests.removeAllViews()
                binding.tvRequestsHeader.visibility = if (requests.isEmpty()) View.GONE else View.VISIBLE
                requests.forEach { req ->
                    val row = LinearLayout(this@NearbyFamilyActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, 8, 0, 8)
                    }
                    val tv = TextView(this@NearbyFamilyActivity).apply {
                        text = "+${req.minutes}m for ${req.packageName}"
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val btnApprove = MaterialButton(this@NearbyFamilyActivity).apply {
                        text = getString(R.string.approve)
                        setOnClickListener {
                            lifecycleScope.launch(Dispatchers.IO) {
                                store.decide(req.id, true, req.minutes)
                                withContext(Dispatchers.Main) { refreshDashboard(store) }
                            }
                        }
                    }
                    val btnDeny = MaterialButton(this@NearbyFamilyActivity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                        text = getString(R.string.deny)
                        setOnClickListener {
                            lifecycleScope.launch(Dispatchers.IO) {
                                store.decide(req.id, false, req.minutes)
                                withContext(Dispatchers.Main) { refreshDashboard(store) }
                            }
                        }
                    }
                    row.addView(tv); row.addView(btnApprove); row.addView(btnDeny)
                    binding.layoutNearbyRequests.addView(row)
                }
            }
        }
    }

    private fun syncStoreNow(store: NearbyParentStore) {
        binding.btnSyncNow.isEnabled = false
        binding.tvNearbySyncResult.visibility = View.VISIBLE
        binding.tvNearbySyncResult.text = "Syncing…"
        lifecycleScope.launch(Dispatchers.IO) {
            val res = NearbyParentClient.sync(applicationContext, store)
            withContext(Dispatchers.Main) {
                binding.btnSyncNow.isEnabled = true
                binding.tvNearbySyncResult.text = when (res) {
                    is NearbyParentClient.SyncResult.Synced -> when (res.kind) {
                        TransportKind.LAN -> "Synced via Wi-Fi"
                        TransportKind.BLUETOOTH -> "Synced via Bluetooth"
                        else -> "Synced"
                    }
                    is NearbyParentClient.SyncResult.Unreachable ->
                        getString(R.string.nearby_unreachable_no_remote)
                    NearbyParentClient.SyncResult.NotPaired ->
                        "Pairing missing — pair again"
                }
                refreshDashboard(store)
            }
        }
    }

    private fun openNearbyAppPicker(store: NearbyParentStore) {
        lifecycleScope.launch(Dispatchers.IO) {
            val catalog = store.catalog()
            val selectedPkgs = store.policy()?.apps?.keys.orEmpty()
            val items = catalog.map {
                ParentalCatalogItem(it.packageName, it.label, it.packageName in selectedPkgs)
            }
            withContext(Dispatchers.Main) {
                if (items.isEmpty()) {
                    Toast.makeText(this@NearbyFamilyActivity, "No child apps synced yet — tap Sync now first.", Toast.LENGTH_LONG).show()
                    return@withContext
                }
                val rv = androidx.recyclerview.widget.RecyclerView(this@NearbyFamilyActivity).apply {
                    layoutManager = LinearLayoutManager(this@NearbyFamilyActivity)
                    adapter = ParentalPickerAdapter(items) { _, _ -> }.also { it.familyId = store.familyId }
                }
                AlertDialog.Builder(this@NearbyFamilyActivity)
                    .setTitle(R.string.select_apps_to_restrict)
                    .setView(rv)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        lifecycleScope.launch(Dispatchers.IO) {
                            items.forEach { item ->
                                if (item.isSelected && item.packageName !in selectedPkgs) {
                                    store.setAppPolicy(item.packageName, mapOf(
                                        "label" to item.label, "enabled" to true,
                                        "allowanceSeconds" to 3600, "dailyLimitEnabled" to true
                                    ))
                                } else if (!item.isSelected && item.packageName in selectedPkgs) {
                                    store.removeApp(item.packageName)
                                }
                            }
                            withContext(Dispatchers.Main) { refreshDashboard(store) }
                        }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun openNearbyRuleEditor(store: NearbyParentStore, item: ParentalAppRestriction) {
        AppTimerSettingsDialog(
            context = this,
            scope = lifecycleScope,
            packageName = item.packageName,
            appName = item.appName,
            mode = AppTimerSettingsDialog.Mode.PARENT,
            initialEnabled = item.enabled,
            onParentSave = { policy ->
                lifecycleScope.launch(Dispatchers.IO) {
                    val fields = mutableMapOf<String, Any?>(
                        "label" to policy.label,
                        "enabled" to policy.enabled,
                        "dailyLimitEnabled" to (policy.dailyLimitSeconds != null),
                        "allowanceSeconds" to (policy.dailyLimitSeconds ?: 3600),
                        "blockNow" to policy.blockNow
                    )
                    val cycle = policy.cycle
                    if (cycle != null) {
                        fields["cycleUsageSeconds"] = (cycle.usageAllowanceMs / 1000L).toInt()
                        fields["cycleCooldownSeconds"] = (cycle.cooldownMs / 1000L).toInt()
                    }
                    store.setAppPolicy(item.packageName, fields)
                    withContext(Dispatchers.Main) { refreshDashboard(store) }
                }
            }
        ).show()
    }

    private fun generateQrBitmap(content: String, sizePx: Int = 512): Bitmap? = try {
        val bitMatrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
        Bitmap.createBitmap(bitMatrix.width, bitMatrix.height, Bitmap.Config.RGB_565).apply {
            for (x in 0 until bitMatrix.width) {
                for (y in 0 until bitMatrix.height) {
                    setPixel(x, y, if (bitMatrix.get(x, y)) Color.BLACK else Color.WHITE)
                }
            }
        }
    } catch (_: Exception) { null }

    private fun formatAgo(ms: Long): String {
        val min = ((System.currentTimeMillis() - ms) / 60_000L).coerceAtLeast(0L)
        return if (min < 1) "just now" else "${min}m ago"
    }
}
