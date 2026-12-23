package com.scrollguard

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.view.View
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.recyclerview.widget.LinearLayoutManager
import com.scrollguard.apps.InstalledAppRepository
import com.scrollguard.databinding.ActivityMainBinding
import com.scrollguard.engine.AppRule
import com.scrollguard.engine.AppRuleStatus
import com.scrollguard.engine.RuleSource
import com.scrollguard.rules.AppRulesRepository
import com.scrollguard.rules.EnforcementHealth
import com.scrollguard.rules.EnforcementLevel
import com.scrollguard.ui.rules.AppStatusAdapter
import com.scrollguard.ui.rules.AppTimerSettingsDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "MainActivity"
        private const val NOTIF_PERMISSION_REQUEST_CODE = 101
        /** How long to give BlockerAccessibilityService to finish (re)connecting before trusting
         *  a "not active" reading right after resume — see the recheck in onResume(). */
        private const val ACCESSIBILITY_RECHECK_DELAY_MS = 600L
        /** Set by Choose apps after Save: open the Apps tab so the saved apps are visible. */
        const val EXTRA_OPEN_APPS_TAB = "extra_open_apps_tab"
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openAppsTabIfRequested(intent)
    }

    private fun openAppsTabIfRequested(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_APPS_TAB, false) == true) {
            intent.removeExtra(EXTRA_OPEN_APPS_TAB)
            binding.bottomNav.selectedItemId = R.id.nav_apps
        }
    }

    private fun updateHomeSleepCard() {
        val cfg = com.scrollguard.ui.sleep.SleepPreferencesStore.load(this)
        val activeNow = com.scrollguard.ui.sleep.SleepPreferencesStore.isWithinScheduleWindow(cfg)
        val wakeStr = com.scrollguard.ui.sleep.SleepTimeFormatter.formatMinutes(this, cfg.effectiveUnblockMinutes())
        val bedStr = com.scrollguard.ui.sleep.SleepTimeFormatter.formatMinutes(this, cfg.bedtimeMinutes)
        val durStr = com.scrollguard.ui.sleep.SleepTimeFormatter.formatDuration(cfg.durationMinutes())
        when {
            !cfg.enabled -> {
                binding.ivHomeSleepIcon.setImageResource(R.drawable.ic_moon_small)
                binding.tvHomeSleepSubtitle.text = getString(R.string.sleep_home_create_schedule)
            }
            activeNow -> {
                binding.ivHomeSleepIcon.setImageResource(R.drawable.ic_moon_small)
                binding.tvHomeSleepSubtitle.text = getString(R.string.sleep_home_active_format, wakeStr, cfg.freeTimeAllowanceMin)
            }
            else -> {
                binding.ivHomeSleepIcon.setImageResource(R.drawable.ic_moon_small)
                binding.tvHomeSleepSubtitle.text = getString(R.string.sleep_home_scheduled_format, bedStr, durStr)
            }
        }
    }

    private lateinit var binding: ActivityMainBinding

    // Extracted so it can be detached/reattached when we programmatically sync the switch to
    // the real Device Admin state (see syncStrictModeSwitch) without re-triggering itself.
    private val strictModeListener = CompoundButton.OnCheckedChangeListener { _, isChecked ->
        onStrictModeToggled(isChecked)
    }

    // ── Per-app rules (contract §5.1) ───────────────────────────────────
    private lateinit var appStatusAdapter: AppStatusAdapter
    private lateinit var homePreviewAdapter: AppStatusAdapter

    /**
     * Continuation run after the commitment challenge (RESULT_OK only). PinActivity already applied
     * the authorized change exactly once; this only reports it. After recreation the lambda is
     * gone, which loses a toast but never the change.
     */
    private var pendingChallenge: ((com.scrollguard.commitment.CommitmentRepository.ExecResult) -> Unit)? = null
    private val challengeLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val next = pendingChallenge
        pendingChallenge = null
        if (r.resultCode == RESULT_OK) {
            val applied = r.data?.getBooleanExtra(PinActivity.EXTRA_APPLIED, false) == true
            val result = if (applied) com.scrollguard.commitment.CommitmentRepository.ExecResult.Done
                else com.scrollguard.commitment.CommitmentRepository.ExecResult.Failed(
                    r.data?.getStringExtra(PinActivity.EXTRA_ERROR) ?: getString(R.string.error_generic_retry))
            next?.invoke(result)
            updateUI()
        }
    }

    private fun launchChallenge(
        op: com.scrollguard.commitment.CommitmentOperation,
        onResult: (com.scrollguard.commitment.CommitmentRepository.ExecResult) -> Unit
    ) {
        pendingChallenge = onResult
        challengeLauncher.launch(PinActivity.intentFor(this, op))
    }

    /**
     * End Session (DEC04 §10): a plain confirmation — no arithmetic — unless the user voluntarily
     * enabled commitment verification. Continue Focusing dismisses and changes nothing. Ending
     * never touches individual app rules or parent-managed restrictions.
     */
    private fun requestEndSession() {
        val ctl = com.scrollguard.session.FocusSessionController
        when (val r = ctl.requestEnd(this)) {
            com.scrollguard.session.FocusSessionController.EndRequest.NotRunning ->
                Toast.makeText(this, R.string.core_session_not_running, Toast.LENGTH_SHORT).show()
            is com.scrollguard.session.FocusSessionController.EndRequest.ConfirmOnly ->
                com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.core_end_session_title)
                    .setMessage(getString(R.string.core_end_session_body, TimerState.fmtTime(r.remainingSeconds)))
                    .setPositiveButton(R.string.core_end_session_confirm) { _, _ ->
                        reportEnd(ctl.end(this, com.scrollguard.session.FocusSessionController.Authorization.CONFIRMED))
                    }
                    .setNegativeButton(R.string.core_continue_focusing, null)
                    .show()
            is com.scrollguard.session.FocusSessionController.EndRequest.RequiresCommitment ->
                launchChallenge(com.scrollguard.commitment.CommitmentOperation.EndFocusSession) { res ->
                    if (res is com.scrollguard.commitment.CommitmentRepository.ExecResult.Done) {
                        Toast.makeText(this, R.string.core_end_session_done, Toast.LENGTH_SHORT).show()
                    } else if (res is com.scrollguard.commitment.CommitmentRepository.ExecResult.Failed) {
                        Toast.makeText(this, getString(R.string.core_end_session_failed, res.message), Toast.LENGTH_LONG).show()
                    }
                }
        }
    }

    private fun reportEnd(r: com.scrollguard.session.FocusSessionController.EndResult) {
        val msg = when (r) {
            com.scrollguard.session.FocusSessionController.EndResult.Ended -> getString(R.string.core_end_session_done)
            com.scrollguard.session.FocusSessionController.EndResult.NotRunning -> getString(R.string.core_session_not_running)
            com.scrollguard.session.FocusSessionController.EndResult.NotAuthorized -> getString(R.string.core_end_session_failed, "verification required")
            is com.scrollguard.session.FocusSessionController.EndResult.Failed -> getString(R.string.core_end_session_failed, r.message)
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        updateUI()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyEdgeToEdge(binding.root)

        loadSavedConfig()
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.scrollguard.motivation.MotivationRepository.prewarmCommitmentLibrary(applicationContext)
            com.scrollguard.rules.AppRulesRepository.migrateLegacyFocusApps(applicationContext)
        }
        setupListeners()
        setupPerAppRules()
        hideLegacyStrictnessChoice()
        openAppsTabIfRequested(intent)
        AccessibilityHealthWorker.schedule(applicationContext)

        // First-ever launch (or first launch after updating from a version without this guide):
        // explain what ScrollGuard does and why it needs each permission before asking for any
        // of them — previously the very first thing a new user saw was a bare system
        // notification-permission dialog with zero context. Once the guide has been shown, it's
        // never auto-launched again (it stays reachable from the permissions card below).
        if (!WelcomeActivity.hasSeenWelcome(this) && !SetupGuideActivity.hasSeenGuide(this)) {
            startActivity(Intent(this, WelcomeActivity::class.java))
        } else if (!SetupGuideActivity.hasSeenGuide(this)) {
            startActivity(Intent(this, SetupGuideActivity::class.java))
        } else {
            checkNotificationPermission()
        }

        // Replaces the old "com.scrollguard.TICK" broadcast receiver with a direct collection
        // of TimerState's in-process StateFlow. repeatOnLifecycle handles start/stop for us,
        // so there's no manual register/unregister to forget.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                TimerState.tickSignal.collect { updateUI() }
            }
        }
    }

    private fun loadSavedConfig() {
        TimerState.load(this)
        binding.tvFreeMin.text = (TimerState.freeDuration / 60).toString()
        binding.tvLockMin.text = (TimerState.lockDuration / 60).toString()
        binding.tvAllowMin.text = (TimerState.allowDuration / 60).toString()
        if (TimerState.strictness == TimerState.Strictness.GENTLE) {
            binding.toggleStrictness.check(R.id.btnGentle)
            binding.tvModeDescription.text = getString(R.string.mode_desc_gentle)
        } else {
            binding.toggleStrictness.check(R.id.btnNuclear)
            binding.tvModeDescription.text = getString(R.string.mode_desc_nuclear)
        }
    }

    /** Returns false if the tap had no effect (already at the min/max clamp), so callers can
     *  give a distinct "denied" haptic instead of silently doing nothing. */
    private fun adjustTimer(tv: TextView, delta: Int): Boolean {
        val current = tv.text.toString().toIntOrNull() ?: 0
        val next = (current + delta).coerceIn(
            TimerState.MIN_DURATION_MIN.toInt(), TimerState.MAX_DURATION_MIN.toInt()
        )
        tv.text = next.toString()
        return next != current
    }

    /** Haptic feedback for a stepper tap that had no effect (already at its min/max clamp).
     *  REJECT was only added in API 30; older devices just get no extra feedback for this case
     *  (they still got the normal CLOCK_TICK from the caller). */
    private fun performClampedFeedback(v: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.REJECT)
        }
    }

    /** Direct numeric entry, in addition to the +/- steppers — stepping from 60 to 480
     *  minutes in 5-minute increments takes 84 taps; this makes large adjustments practical. */
    private fun showDirectEntryDialog(tv: TextView) {
        val editText = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(tv.text)
            setSelection(text.length)
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(this).apply {
            setPadding(pad, pad, pad, 0)
            addView(editText)
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.enter_minutes_title))
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val value = editText.text.toString().toLongOrNull()
                if (value != null) {
                    tv.text = TimerState.clampDuration(value).toString()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun setupListeners() {
        binding.btnFreeMinus.setOnClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            if (!adjustTimer(binding.tvFreeMin, -5)) performClampedFeedback(v)
        }
        binding.btnFreePlus.setOnClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            if (!adjustTimer(binding.tvFreeMin, 5)) performClampedFeedback(v)
        }
        binding.tvFreeMin.setOnClickListener { showDirectEntryDialog(binding.tvFreeMin) }

        binding.btnLockMinus.setOnClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            if (!adjustTimer(binding.tvLockMin, -5)) performClampedFeedback(v)
        }
        binding.btnLockPlus.setOnClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            if (!adjustTimer(binding.tvLockMin, 5)) performClampedFeedback(v)
        }
        binding.tvLockMin.setOnClickListener { showDirectEntryDialog(binding.tvLockMin) }

        binding.btnAllowMinus.setOnClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            if (!adjustTimer(binding.tvAllowMin, -1)) performClampedFeedback(v)
        }
        binding.btnAllowPlus.setOnClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            if (!adjustTimer(binding.tvAllowMin, 1)) performClampedFeedback(v)
        }
        binding.tvAllowMin.setOnClickListener { showDirectEntryDialog(binding.tvAllowMin) }

        // All three permission-card buttons open the full Setup Guide rather than jumping
        // straight to a raw system Settings screen — the guide explains *why* each permission
        // is needed before sending the user there (see SetupGuideActivity), instead of leaving
        // the "why" to the system's own, more technical dialog/settings text.
        binding.btnTimeLimitInfo.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.time_limit_info_title)
                .setMessage(R.string.time_limit_info_body)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }

        binding.btnOverlay.setOnClickListener {
            startActivity(Intent(this, SetupGuideActivity::class.java))
        }

        binding.btnSetup.setOnClickListener {
            startActivity(Intent(this, SetupGuideActivity::class.java))
        }

        binding.btnBattery.setOnClickListener {
            startActivity(Intent(this, SetupGuideActivity::class.java))
        }

        // Settings top bar action
        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        // Bottom Navigation
        binding.bottomNav.setOnItemSelectedListener { item ->
            androidx.transition.TransitionManager.beginDelayedTransition(
                binding.scrollContent,
                androidx.transition.Fade().setDuration(160)
            )
            when (item.itemId) {
                R.id.nav_home -> {
                    binding.layoutHomeTab.visibility = View.VISIBLE
                    binding.layoutAppsTab.visibility = View.GONE
                    true
                }
                R.id.nav_apps -> {
                    binding.layoutHomeTab.visibility = View.GONE
                    binding.layoutAppsTab.visibility = View.VISIBLE
                    true
                }
                R.id.nav_sleep -> {
                    TransitionUtil.startWithFade(this, Intent(this, com.scrollguard.ui.sleep.SleepModeActivity::class.java))
                    false
                }
                R.id.nav_insights -> {
                    TransitionUtil.startWithFade(this, Intent(this, UsageStatsActivity::class.java))
                    false
                }
                R.id.nav_tasks -> {
                    TransitionUtil.startWithFade(this, Intent(this, com.scrollguard.tasks.TasksActivity::class.java))
                    false
                }
                else -> false
            }
        }

        binding.cardHomeSleep.setOnClickListener {
            TransitionUtil.startWithFade(this, Intent(this, com.scrollguard.ui.sleep.SleepModeActivity::class.java))
        }

        binding.cardHealthPill.setOnClickListener {
            startActivity(Intent(this, SetupGuideActivity::class.java))
        }

        binding.btnManageAppsPreview.setOnClickListener {
            binding.bottomNav.selectedItemId = R.id.nav_apps
        }
        binding.cardHomeFamily.setOnClickListener {
            TransitionUtil.startWithFade(this, FamilyNavigation.entryIntent(this))
        }
        binding.cardHomeTasks.setOnClickListener {
            TransitionUtil.startWithFade(this, Intent(this, com.scrollguard.tasks.TasksActivity::class.java))
        }
        binding.btnHomeUsageAccess.setOnClickListener {
            runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                .onFailure { startActivity(Intent(this, SetupGuideActivity::class.java)) }
        }
        binding.btnNoRulesChooseApps.setOnClickListener {
            TransitionUtil.startWithFade(this, Intent(this, AppPickerActivity::class.java))
        }

        binding.btnConfigureFocus.setOnClickListener {
            androidx.transition.TransitionManager.beginDelayedTransition(
                binding.layoutHomeTab,
                androidx.transition.AutoTransition().setDuration(180)
            )
            val isVisible = binding.layoutFocusConfig.visibility == View.VISIBLE
            binding.layoutFocusConfig.visibility = if (isVisible) View.GONE else View.VISIBLE
        }

        binding.btnApps.setOnClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            TransitionUtil.startWithFade(this, Intent(this, AppPickerActivity::class.java))
        }

        binding.toggleStrictness.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                if (checkedId == R.id.btnGentle) {
                    TimerState.strictness = TimerState.Strictness.GENTLE
                    binding.tvModeDescription.text = getString(R.string.mode_desc_gentle)
                } else {
                    TimerState.strictness = TimerState.Strictness.NUCLEAR
                    binding.tvModeDescription.text = getString(R.string.mode_desc_nuclear)
                }
                TimerState.save(this)
            }
        }

        binding.switchStrict.setOnCheckedChangeListener(strictModeListener)
        // Personal distribution: no Device Admin and no Family (compiled out, docs/release/03).
        if (!resources.getBoolean(R.bool.uninstall_protection_available)) {
            (binding.switchStrict.parent as? View)?.visibility = View.GONE
        }
        if (!resources.getBoolean(R.bool.family_available)) binding.cardHomeFamily.visibility = View.GONE

        binding.btnStart.setOnClickListener {
            if (TimerState.monitoredApps.isEmpty()) {
                Toast.makeText(this, getString(R.string.toast_select_apps), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            // FIX M2: Validate and clamp duration inputs to safe range
            val freeRaw = binding.tvFreeMin.text.toString().toLongOrNull() ?: 60
            val lockRaw = binding.tvLockMin.text.toString().toLongOrNull() ?: 10
            val allowRaw = binding.tvAllowMin.text.toString().toLongOrNull() ?: 2
            val free = TimerState.clampDuration(freeRaw)
            val lock = TimerState.clampDuration(lockRaw)
            val allow = TimerState.clampDuration(allowRaw)

            // Update UI to reflect clamped values if they were changed
            if (free != freeRaw) binding.tvFreeMin.text = free.toString()
            if (lock != lockRaw) binding.tvLockMin.text = lock.toString()
            if (allow != allowRaw) binding.tvAllowMin.text = allow.toString()

            TimerState.freeDuration = free * 60
            TimerState.lockDuration = lock * 60
            TimerState.allowDuration = allow * 60
            TimerState.save(this)
            checkAndStartTracking()
        }

        binding.btnReset.setOnClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            requestEndSession()
        }
    }

    /**
     * Strict Mode / Device Admin (FIX: previously the app could show the switch as ON while
     * the user had cancelled the system Device Admin dialog, and turning it OFF never actually
     * revoked admin — so the switch silently snapped back ON the next time the screen resumed.
     */
    private fun onStrictModeToggled(isChecked: Boolean) {
        if (isChecked) {
            if (isDeviceAdminActive()) {
                TimerState.strictMode = true
                TimerState.save(this)
            } else {
                // Explain what this actually does in-app, before bouncing to the system's own
                // Device Admin dialog — previously this jumped straight there with no in-app
                // context at all. Revert the switch if the user backs out here, since nothing
                // has been granted yet.
                AlertDialog.Builder(this)
                    .setTitle(getString(R.string.strict_mode_uninstall))
                    .setMessage(getString(R.string.admin_description))
                    .setPositiveButton(getString(R.string.setup_step_open_settings)) { _, _ ->
                        // Don't persist strictMode=true yet — wait for the user to actually
                        // grant admin in the system dialog. onResume() reconciles the outcome.
                        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(this@MainActivity, AdminReceiver::class.java))
                            putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.admin_description))
                        }
                        startActivity(intent)
                    }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> syncStrictModeSwitch(false) }
                    .setOnCancelListener { syncStrictModeSwitch(false) }
                    .show()
            }
        } else {
            // A family-managed device: the parent, not an in-app switch, ends this protection
            // (Android Settings remains available and is reported to the parent as tampering).
            if (isDeviceAdminActive() && com.scrollguard.protection.OwnerReleaseGate.isPairedChild(this)) {
                Toast.makeText(this, R.string.uninstall_refused_child, Toast.LENGTH_LONG).show()
                syncStrictModeSwitch(true)
                return
            }
            if (isDeviceAdminActive()) {
                try {
                    val dpm = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
                    dpm.removeActiveAdmin(ComponentName(this, AdminReceiver::class.java))
                } catch (e: SecurityException) {
                    Log.w(TAG, "Unable to remove device admin", e)
                }
            }
            val stillActive = isDeviceAdminActive()
            TimerState.strictMode = stillActive
            TimerState.save(this)
            if (stillActive) {
                // The device restricted self-removal — don't lie to the user; reflect reality.
                Toast.makeText(this, getString(R.string.toast_admin_removal_failed), Toast.LENGTH_LONG).show()
                syncStrictModeSwitch(true)
            }
        }
    }

    /** Sets the switch's checked state without re-triggering strictModeListener. */
    private fun syncStrictModeSwitch(checked: Boolean) {
        binding.switchStrict.setOnCheckedChangeListener(null)
        binding.switchStrict.isChecked = checked
        binding.switchStrict.setOnCheckedChangeListener(strictModeListener)
    }


    private fun checkAndStartTracking() {
        when {
            // "Display over other apps" is not required: blocking uses BlockActivity (started by
            // the bound accessibility service) and accessibility overlays.
            !AccessibilityUtils.isProtectionActive(this) ->
                Toast.makeText(this, getString(R.string.toast_accessibility_required), Toast.LENGTH_LONG).show()
            else -> {
                val i = Intent(this, TimerService::class.java).apply { action = "START" }
                startForegroundService(i)
                updateUI()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateHomeSleepCard()
        AppRulesRepository.refreshHealth(this)
        TimerState.load(applicationContext)
        // A challenge that completed just before a process death still ends the session / removes
        // the app exactly once (no-op otherwise).
        lifecycleScope.launch {
            if (com.scrollguard.commitment.CommitmentRepository.executePendingIfAny(applicationContext) != null) updateUI()
        }

        // FIX C5: Send explicit "RESUME" action so TimerService.onStartCommand
        // knows this is a reconnect, not a fresh start. Without an action, the
        // old code fell through to startForeground() which could time out.
        if (TimerState.isRunning()) {
            val i = Intent(this, TimerService::class.java).apply { action = "RESUME" }
            startForegroundService(i)
        }

        // FIX H3: Always sync switch state with actual device admin status.
        val adminActive = isDeviceAdminActive()
        syncStrictModeSwitch(adminActive)
        if (TimerState.strictMode != adminActive) {
            TimerState.strictMode = adminActive
            TimerState.save(this)
        }

        // Runtime truth, not a config-only assumption: returning to the app (e.g. from
        // Accessibility Settings) is exactly when a stale accessibilityHealthy=false should be
        // corrected, but only once the service has genuinely reconnected, not merely because the
        // system setting is toggled on.
        TimerState.accessibilityHealthy = AccessibilityUtils.isProtectionActive(this)

        updateUI()
        renderHomeSummary()

        // On a cold process start where Accessibility is already genuinely enabled, this
        // Activity's own onResume can briefly race ahead of BlockerAccessibilityService's
        // onServiceConnected() in the very same process — the service is enabled but hasn't
        // finished (re)binding yet, so isRuntimeConnected reads false for a moment. That produced
        // exactly the reported bug: a correctly-granted permission flashes an "Action Required"
        // warning that then clears itself a moment later once the service catches up. Rather than
        // trusting that instantaneous reading as final, give the service one short window to
        // finish connecting and re-check once — a genuine failure still shows the warning after
        // this, it just isn't shown for a connection that was already going to succeed.
        if (!AccessibilityUtils.isProtectionActive(this)) {
            lifecycleScope.launch {
                delay(ACCESSIBILITY_RECHECK_DELAY_MS)
                updateUI()
            }
        }
    }

    private fun updateUI() {
        TimerState.load(applicationContext)

        val accessOk = AccessibilityUtils.isProtectionActive(this)
        // Notifications aren't gated by their own button in this card (Android 13+ only, and
        // not required for blocking to function) — btnSetup doubles as the generic "something
        // still needs attention" entry point into the full guide when it's the only thing left.
        val notifOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED

        // Battery optimization is explicitly labeled "Recommended" (optional) in the Setup
        // Guide, unlike accessibility/overlay/notifications — but this card previously required
        // ALL FOUR to disappear, so a user who deliberately declined battery exemption (a
        // legitimate choice) was stuck with a permanent, alarming red "Action Required" card
        // forever, with no way to acknowledge or dismiss it. Now: the urgent red framing is
        // reserved for the genuinely-required items; if only battery is outstanding, the same
        // card still shows (so it stays the one reachable path back into the Setup Guide) but
        // with calm, non-alarming styling instead.
        val requiredOk = accessOk && notifOk
        // Battery stays optimized by default (Final UI/UX §4): it is optional guidance in Setup,
        // never a standing warning on Home.
        binding.cardPermissions.visibility = if (requiredOk) View.GONE else View.VISIBLE
        if (!requiredOk) {
            binding.tvPermissionsCardTitle.text = getString(R.string.action_required)
            binding.tvPermissionsCardTitle.setTextColor(ContextCompat.getColor(this, R.color.error))
            binding.cardPermissions.setCardBackgroundColor(ContextCompat.getColor(this, R.color.sg_error_subtle))
            binding.cardPermissions.strokeColor = ContextCompat.getColor(this, R.color.error)
        } else {
            binding.tvPermissionsCardTitle.text = getString(R.string.one_more_recommended_step)
            binding.tvPermissionsCardTitle.setTextColor(ContextCompat.getColor(this, R.color.primary))
            binding.cardPermissions.setCardBackgroundColor(ContextCompat.getColor(this, R.color.bg_surface_intense))
            binding.cardPermissions.strokeColor = ContextCompat.getColor(this, R.color.primary)
        }
        binding.btnSetup.visibility   = if (accessOk && notifOk) View.GONE else View.VISIBLE
        binding.btnOverlay.visibility = View.GONE // optional: accessibility overlays replaced it
        binding.btnBattery.visibility = View.GONE

        val remaining = TimerState.getRemainingSeconds()
        val phase = TimerState.phase
        // Per-app limits are the product; the legacy global session card only appears while a
        // session started on an older version is still running, so it can end normally.
        binding.cardFocusSession.visibility = if (phase == TimerState.Phase.IDLE) View.GONE else View.VISIBLE
        if (phase == TimerState.Phase.IDLE) binding.layoutFocusConfig.visibility = View.GONE

        binding.tvPhase.text = when (phase) {
            TimerState.Phase.IDLE    -> getString(R.string.focus_session_idle_title)
            TimerState.Phase.FREE    -> getString(R.string.mm_phase_free)
            TimerState.Phase.LOCKED  -> getString(R.string.mm_phase_locked)
            TimerState.Phase.ALLOWED -> getString(R.string.mm_phase_break)
        }
        binding.tvTimer.text = if (phase == TimerState.Phase.IDLE) {
            TimerState.fmtTime(TimerState.freeDuration)
        } else {
            TimerState.fmtTime(remaining)
        }
        val totalPhaseSec = when (phase) {
            TimerState.Phase.FREE -> TimerState.freeDuration
            TimerState.Phase.LOCKED -> TimerState.lockDuration
            TimerState.Phase.ALLOWED -> TimerState.allowDuration
            TimerState.Phase.IDLE -> TimerState.freeDuration
        }.coerceAtLeast(1L)
        binding.progressFocusCycle.progress = if (phase == TimerState.Phase.IDLE) {
            100
        } else {
            ((remaining.toFloat() / totalPhaseSec.toFloat()) * 100f).toInt().coerceIn(0, 100)
        }

        when (phase) {
            TimerState.Phase.IDLE -> {
                binding.tvSub.text = getString(
                    R.string.focus_session_idle_subtitle,
                    (TimerState.freeDuration / 60).toInt(),
                    (TimerState.lockDuration / 60).toInt()
                )
                binding.btnStart.visibility  = View.VISIBLE
                binding.btnConfigureFocus.visibility = View.VISIBLE
                binding.btnReset.visibility  = View.GONE
                binding.btnFreeMinus.isEnabled  = true
                binding.btnFreePlus.isEnabled   = true
                binding.btnLockMinus.isEnabled  = true
                binding.btnLockPlus.isEnabled   = true
                binding.btnAllowMinus.isEnabled = true
                binding.btnAllowPlus.isEnabled  = true
                binding.tvFreeMin.isEnabled  = true
                binding.tvLockMin.isEnabled  = true
                binding.tvAllowMin.isEnabled = true
                binding.btnGentle.isEnabled  = true
                binding.btnNuclear.isEnabled = true
            }
            else -> {
                binding.tvSub.text = when {
                    !accessOk -> getString(R.string.accessibility_disabled_warning)
                    phase == TimerState.Phase.FREE    -> getString(R.string.enjoy_freely)
                    phase == TimerState.Phase.LOCKED  -> getString(R.string.locked_put_phone_down)
                    phase == TimerState.Phase.ALLOWED -> getString(R.string.quick_window)
                    else -> ""
                }
                binding.btnStart.visibility  = View.GONE
                binding.btnConfigureFocus.visibility = View.GONE
                binding.layoutFocusConfig.visibility = View.GONE
                binding.btnReset.visibility  = View.VISIBLE
                binding.btnFreeMinus.isEnabled  = false
                binding.btnFreePlus.isEnabled   = false
                binding.btnLockMinus.isEnabled  = false
                binding.btnLockPlus.isEnabled   = false
                binding.btnAllowMinus.isEnabled = false
                binding.btnAllowPlus.isEnabled  = false
                binding.tvFreeMin.isEnabled  = false
                binding.tvLockMin.isEnabled  = false
                binding.tvAllowMin.isEnabled = false
                binding.btnGentle.isEnabled  = false
                binding.btnNuclear.isEnabled = false
            }
        }
    }

    private fun isDeviceAdminActive(): Boolean {
        val dpm = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        return dpm.isAdminActive(ComponentName(this, AdminReceiver::class.java))
    }

    private fun checkNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                    this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIF_PERMISSION_REQUEST_CODE
                )
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == NOTIF_PERMISSION_REQUEST_CODE) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                Toast.makeText(this, getString(R.string.toast_notifications_denied), Toast.LENGTH_LONG).show()
            }
        }
    }

    // ── Per-app rules wiring ────────────────────────────────────────────

    private fun setupPerAppRules() {
        AppRulesRepository.init(applicationContext)
        appStatusAdapter = AppStatusAdapter { status -> onStatusRowClicked(status) }
        binding.rvAppStatuses.layoutManager = LinearLayoutManager(this)
        binding.rvAppStatuses.adapter = appStatusAdapter
        binding.rvAppStatuses.isNestedScrollingEnabled = false

        homePreviewAdapter = AppStatusAdapter { status -> onStatusRowClicked(status) }
        binding.rvHomeManagedPreview.layoutManager = LinearLayoutManager(this)
        binding.rvHomeManagedPreview.adapter = homePreviewAdapter
        binding.rvHomeManagedPreview.isNestedScrollingEnabled = false


        val shownAt = System.currentTimeMillis()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    AppRulesRepository.appStatuses.collect { rows ->
                        // appStatuses starts empty until Room hydration (contract §5.1): keep the
                        // spinner briefly instead of flashing the empty state.
                        if (rows.isEmpty() && System.currentTimeMillis() - shownAt < 800) {
                            delay(800)
                        }
                        val current = AppRulesRepository.appStatuses.value
                        binding.pbAppStatusesLoading.visibility = View.GONE
                        binding.tvNoAppRules.visibility = if (current.isEmpty()) View.VISIBLE else View.GONE
                        binding.btnNoRulesChooseApps.visibility = if (current.isEmpty()) View.VISIBLE else View.GONE
                        // One Choose apps action at a time: the large empty-state button, or the header one.
                        binding.btnApps.visibility = if (current.isEmpty()) View.GONE else View.VISIBLE
                        renderRuleCount(current.size)
                        binding.rvAppStatuses.visibility = if (current.isEmpty()) View.GONE else View.VISIBLE
                        binding.tvManagedAppsSummary.visibility = if (current.isEmpty()) View.VISIBLE else View.GONE
                        binding.tvManagedAppsSummary.text = getString(R.string.no_managed_apps_hint)
                        binding.rvHomeManagedPreview.visibility = if (current.isEmpty()) View.GONE else View.VISIBLE
                        homePreviewAdapter.submitList(current.take(3))
                        appStatusAdapter.submitList(current)
                    }
                }
                launch { AppRulesRepository.health.collect { renderHealth(it) } }
                // Countdown text is derived from fixed deadlines; a cooling-down row's data does not
                // change between ticks, so DiffUtil would never rebind it. Re-render once a second.
                launch {
                    while (true) {
                        delay(1_000)
                        if (appStatusAdapter.itemCount > 0 && binding.layoutAppsTab.visibility == View.VISIBLE) {
                            appStatusAdapter.notifyItemRangeChanged(0, appStatusAdapter.itemCount)
                        }
                        if (homePreviewAdapter.itemCount > 0 && binding.layoutHomeTab.visibility == View.VISIBLE) {
                            homePreviewAdapter.notifyItemRangeChanged(0, homePreviewAdapter.itemCount)
                        }
                    }
                }
            }
        }
    }

    private fun renderHealth(h: EnforcementHealth) {
        when (h.level) {
            EnforcementLevel.ACTIVE -> {
                binding.ivHealthIcon.setImageResource(R.drawable.ic_check_circle)
                binding.ivHealthIcon.setColorFilter(ContextCompat.getColor(this, R.color.sg_success))
                val st = h.status
                val nothingConfigured = st?.headline == com.scrollguard.engine.ProtectionHeadline.READY_NOTHING_CONFIGURED
                binding.tvHealthHeadline.text = getString(
                    when (st?.headline) {
                        com.scrollguard.engine.ProtectionHeadline.READY_NOTHING_CONFIGURED -> R.string.core_protection_ready_nothing
                        com.scrollguard.engine.ProtectionHeadline.PROTECTING -> R.string.core_protection_protecting
                        else -> R.string.protection_active
                    }
                )
                binding.tvHealthAction.text = getString(R.string.settings_protection_health)
                if (nothingConfigured) {
                    binding.tvHealthStatusSubtitle.text = getString(R.string.core_protection_ready_nothing_hint)
                    binding.tvHealthStatusSubtitle.visibility = View.VISIBLE
                } else {
                    binding.tvHealthStatusSubtitle.visibility = View.GONE
                }
                return
            }
            EnforcementLevel.DEGRADED, EnforcementLevel.INITIALIZING -> {
                binding.ivHealthIcon.setImageResource(R.drawable.ic_warning)
                binding.ivHealthIcon.setColorFilter(ContextCompat.getColor(this, R.color.sg_amber))
                binding.tvHealthHeadline.text = getString(
                    if (h.level == EnforcementLevel.INITIALIZING) R.string.core_protection_initializing else R.string.protection_degraded
                )
                binding.tvHealthAction.text = getString(R.string.complete_setup)
            }
            else -> {
                binding.ivHealthIcon.setImageResource(R.drawable.ic_warning)
                binding.ivHealthIcon.setColorFilter(ContextCompat.getColor(this, R.color.sg_error))
                binding.tvHealthHeadline.text = getString(
                    when {
                        h.level == EnforcementLevel.RECOVERY_REQUIRED -> R.string.core_protection_recovery
                        h.status?.headline == com.scrollguard.engine.ProtectionHeadline.SERVICE_UNAVAILABLE ->
                            R.string.core_protection_service_unavailable
                        else -> R.string.protection_inactive
                    }
                )
                binding.tvHealthAction.text = getString(R.string.complete_setup)
            }
        }
        val problems = buildList {
            if (h.accessibilityState != "ACTIVE") add(getString(R.string.ui_health_missing_accessibility))
        }
        val headline = getString(
            when (h.level) {
                EnforcementLevel.DEGRADED -> R.string.protection_degraded
                EnforcementLevel.INITIALIZING -> R.string.core_protection_initializing
                EnforcementLevel.RECOVERY_REQUIRED -> R.string.core_protection_recovery
                else -> R.string.protection_inactive
            }
        )
        val hasRules = AppRulesRepository.appStatuses.value.isNotEmpty()
        val lead = when {
            h.status?.headline == com.scrollguard.engine.ProtectionHeadline.SERVICE_UNAVAILABLE ->
                getString(R.string.home_protection_interrupted)
            hasRules && h.accessibilityState != "ACTIVE" -> getString(R.string.home_limits_saved_inactive)
            else -> headline
        }
        binding.tvHealthStatusSubtitle.text = (listOf(lead) + problems).joinToString("\n")
        binding.tvHealthStatusSubtitle.visibility = View.VISIBLE
    }

    private fun renderRuleCount(count: Int) {
        if (count == 0) {
            binding.tvHomeRuleCount.text = "0"
            binding.tvHomeRuleCountLabel.text = getString(R.string.home_rules_none)
        } else {
            binding.tvHomeRuleCount.text = count.toString()
            binding.tvHomeRuleCountLabel.text = resources.getQuantityString(R.plurals.home_rules_count_label, count)
        }
    }

    /** Home cards from real local state only: screen time, tasks and Family pairing. */
    private fun renderHomeSummary() {
        binding.tvHomeFamilySubtitle.text = FamilyNavigation.statusLine(this)
        lifecycleScope.launch {
            val screenMs = withContext(Dispatchers.IO) { com.scrollguard.ui.home.HomeSummary.screenTimeTodayMs(applicationContext) }
            if (screenMs == null) {
                binding.tvHomeScreenTime.text = getString(R.string.home_screen_time_unavailable)
                binding.tvHomeScreenTimeLabel.text = getString(R.string.home_screen_time_no_access)
                binding.btnHomeUsageAccess.visibility = View.VISIBLE
            } else {
                binding.tvHomeScreenTime.text = formatDuration(screenMs)
                binding.tvHomeScreenTimeLabel.text = getString(R.string.home_screen_time_label)
                binding.btnHomeUsageAccess.visibility = View.GONE
            }
            val (next, open) = withContext(Dispatchers.IO) {
                runCatching { com.scrollguard.ui.home.HomeSummary.upcomingTasks(applicationContext) }.getOrElse { null to 0 }
            }
            binding.tvHomeTasksSubtitle.text = if (next == null) {
                getString(R.string.home_tasks_none)
            } else {
                val at = next.nextReminderAt ?: next.scheduledAt
                getString(R.string.home_tasks_next, next.title,
                    com.scrollguard.tasks.TaskTimeFormatter.formatDateTime(at)) +
                    "\n" + resources.getQuantityString(R.plurals.home_tasks_open_count, open, open)
            }
        }
    }

    private fun formatDuration(ms: Long): String {
        val totalMin = ms / 60_000L
        val h = totalMin / 60
        val m = totalMin % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    private fun onStatusRowClicked(status: AppRuleStatus) {
        val personal = personalRuleOf(status)
        if (personal == null && status.rules.all { it.source == RuleSource.PARENT }) {
            Toast.makeText(this, R.string.ui_rule_set_by_parent, Toast.LENGTH_SHORT).show()
            return
        }
        openPersonalRuleDialog(status.packageName, status.appName, personal)
    }

    /** The dialog edits one rule at a time; prefer the cycle, then the daily allowance. */
    private fun personalRuleOf(status: AppRuleStatus): AppRule? {
        val mine = status.rules.filter { it.source == RuleSource.PERSONAL }.map { it.rule }
        return mine.firstOrNull { it is AppRule.UsageCycle } ?: mine.firstOrNull { it is AppRule.DailyAllowance }
    }

    private fun openPersonalRuleDialog(packageName: String, appName: String, initialRule: AppRule?) {
        AppTimerSettingsDialog(
            context = this,
            scope = lifecycleScope,
            packageName = packageName,
            appName = appName,
            mode = AppTimerSettingsDialog.Mode.PERSONAL,
            initialRule = initialRule,
            initialEnabled = true,
            onSaved = { Toast.makeText(this, R.string.ui_rule_saved, Toast.LENGTH_SHORT).show() },
            onLaunchVerification = { op, onVerified ->
                if (com.scrollguard.commitment.CommitmentSettings.isEnabled(this)) {
                    // The requested change travels inside [op] and is applied by the challenge
                    // itself; Cancel / Back / Continue Focusing leave the rule and timer as they were.
                    launchChallenge(op) { res ->
                        when (res) {
                            com.scrollguard.commitment.CommitmentRepository.ExecResult.Done ->
                                Toast.makeText(this, R.string.ui_rule_saved, Toast.LENGTH_SHORT).show()
                            is com.scrollguard.commitment.CommitmentRepository.ExecResult.Failed ->
                                Toast.makeText(this, res.message, Toast.LENGTH_LONG).show()
                            else -> Unit
                        }
                    }
                } else {
                    com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.core_rule_loosen_title)
                        .setMessage(getString(R.string.core_rule_loosen_body, appName))
                        .setPositiveButton(R.string.core_rule_loosen_confirm) { _, _ -> onVerified() }
                        .setNegativeButton(R.string.core_continue_focusing, null)
                        .show()
                }
            }
        ).show()
    }

    /**
     * DEC22 §2: Gentle/Nuclear is no longer a user choice; per-app rules are the product. The
     * stored value is left as it is so a legacy session that is still running ends exactly as
     * it was configured.
     */
    private fun hideLegacyStrictnessChoice() {
        binding.toggleStrictness.visibility = View.GONE
        binding.tvModeDescription.visibility = View.GONE
    }
}
