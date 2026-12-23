package com.scrollguard

import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.scrollguard.databinding.ActivityBlockBinding
import com.scrollguard.engine.BlockReason
import com.scrollguard.engine.PolicyDecision
import com.scrollguard.engine.android.EnforcementCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

class BlockActivity : AppCompatActivity() {

    companion object {
        /** Delay before showing the dismiss action in GENTLE mode (ms). */
        private const val GENTLE_DISMISS_DELAY_MS = 15_000L
        const val EXTRA_BLOCKED_PACKAGE = "extra_blocked_package"
        const val EXTRA_HANDOFF_TOKEN = "extra_handoff_token"
        const val EXTRA_BLOCK_MODE = "extra_block_mode"
        /** APP_RULE mode: BlockReason.name and wall-ms unblock time (-1 = unknown). */
        const val EXTRA_BLOCK_REASON = "extra_block_reason"
        const val EXTRA_UNBLOCK_AT_WALL_MS = "extra_unblock_at_wall_ms"
        /** Sleep Mode blocking surface extras (authoritative values from Sleep engine). */
        const val BLOCK_MODE_SLEEP = "SLEEP_MODE"
        const val EXTRA_SLEEP_FREE_REMAINING_MIN = "extra_sleep_free_remaining_min"
        const val EXTRA_SLEEP_FREE_ALLOWANCE_MIN = "extra_sleep_free_allowance_min"
        const val EXTRA_SLEEP_ENDS_AT_MIN = "extra_sleep_ends_at_min"
        /** One More Minute progressive penalty feedback (confirmed by backend). */
        const val EXTRA_PENALTY_ADDED_SECONDS = "extra_penalty_added_seconds"
        const val ACTION_USE_SLEEP_FREE_TIME = "com.scrollguard.action.USE_SLEEP_FREE_TIME"

        /** Package this block screen is currently resumed for (main thread), or null. The service
         *  uses it to avoid relaunch churn and to treat the screen as the episode's surface. */
        @Volatile var visibleFor: String? = null
            private set

        /** User-facing message for a block reason (shared with the split-screen pane overlay). */
        fun messageFor(reason: BlockReason): Int = MessageTable.of(reason)
    }

    /** GENTLE dismiss becomes available only after GENTLE_DISMISS_DELAY_MS — for the on-screen
     *  action AND the back gesture (back used to dismiss instantly, skipping the delay). */
    private var gentleDismissReady = false

    private lateinit var binding: ActivityBlockBinding
    private val handler = Handler(Looper.getMainLooper())

    /** The package that triggered this block screen. Grace, if dismissed, is granted only
     *  to this package — not to every monitored app — matching the per-package architecture
     *  of TimerState.isAppBlocked(). Updated on both onCreate and onNewIntent since this
     *  Activity is singleTask and can be re-delivered an Intent instead of recreated. */
    private var blockedPackage: String? = null

    /** The block mode: FOCUS_TIMER (existing) or PARENTAL_LIMIT (new). */
    private var blockMode: String = BlockerAccessibilityService.BLOCK_MODE_FOCUS_TIMER
    private var timeRequestListener: com.google.firebase.firestore.ListenerRegistration? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        disableBlockTransition()
        super.onCreate(savedInstanceState)
        binding = ActivityBlockBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyEdgeToEdge(binding.root)
        setupShowOverLockScreen()
        blockedPackage = intent.getStringExtra(EXTRA_BLOCKED_PACKAGE)
        reportFirstFrame()
        blockMode = intent.getStringExtra(EXTRA_BLOCK_MODE)
            ?: BlockerAccessibilityService.BLOCK_MODE_FOCUS_TIMER

        // FIX H2: In GENTLE mode, back press dismisses (grants grace) same as the tap action.
        // In NUCLEAR mode and PARENTAL_LIMIT mode, back press does nothing.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (blockMode == BlockerAccessibilityService.BLOCK_MODE_FOCUS_TIMER &&
                    TimerState.strictness == TimerState.Strictness.GENTLE && gentleDismissReady) {
                    dismissWithGrace()
                }
                // APP_RULE: back does nothing — the block lifts on its own when the rule allows.
                // PARENTAL_LIMIT: back press does nothing — only parent can grant more time.
            }
        })

        renderMinuteMineBlockHeader()

        when (blockMode) {
            BLOCK_MODE_SLEEP -> setupSleepBlockMode()
            BlockerAccessibilityService.BLOCK_MODE_PARENTAL_LIMIT -> setupParentalLimitMode()
            BlockerAccessibilityService.BLOCK_MODE_APP_RULE -> setupAppRuleMode()
            else -> setupFocusTimerMode()
        }
    }

    /** Tells the service when this screen's first frame is on display, so the cover overlay it
     *  replaces is removed only then (no exposed frame between the two surfaces). */
    private fun reportFirstFrame() {
        val pkg = blockedPackage
        val token = intent.getLongExtra(EXTRA_HANDOFF_TOKEN, -1L)
        val decor = window.decorView
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            decor.viewTreeObserver.registerFrameCommitCallback { BlockerAccessibilityService.onBlockScreenRendered(pkg, token) }
        } else {
            decor.post { decor.post { BlockerAccessibilityService.onBlockScreenRendered(pkg, token) } }
        }
    }

    override fun onPause() {
        if (visibleFor == blockedPackage) visibleFor = null
        super.onPause()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val newPackage = intent.getStringExtra(EXTRA_BLOCKED_PACKAGE)
        val newMode = intent.getStringExtra(EXTRA_BLOCK_MODE)
            ?: BlockerAccessibilityService.BLOCK_MODE_FOCUS_TIMER
        // A different restriction (or app) now applies: rebuild the screen for it rather than
        // refreshing the wrong mode's UI in place.
        if (newMode != blockMode || (newPackage != null && newPackage != blockedPackage)) {
            recreate()
            return
        }
        newPackage?.let { blockedPackage = it }
        blockMode = newMode

        if (blockMode == BlockerAccessibilityService.BLOCK_MODE_APP_RULE) {
            updateAppRuleUI()
        } else if (blockMode == BlockerAccessibilityService.BLOCK_MODE_PARENTAL_LIMIT) {
            // Not setupParentalLimitMode() again — onNewIntent means the accessibility service
            // re-affirmed an already-showing block (it fires this on nearly every tick/event
            // while the exhausted app stays foreground), not a new block "session". Calling the
            // full setup here used to re-log a duplicate BlockEvent and re-register the time
            // request UI/listener every single time.
            refreshParentalLimitUI()
        } else {
            TimerState.load(applicationContext)
            updateFocusTimerUI()
        }
    }

    private fun disableBlockTransition() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private fun renderMinuteMineBlockHeader() {
        val pkg = blockedPackage
        binding.tvBlockedAppTitle.text = getString(R.string.time_for_a_break)
        binding.btnGoHome.setOnClickListener {
            val homeIntent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
                addCategory(android.content.Intent.CATEGORY_HOME)
                flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(homeIntent)
        }

        // Populate icon, app label, and psychological message off the critical first frame
        val promise = com.scrollguard.ui.promise.PersonalPromiseStore.get(this)
        if (!promise.isNullOrEmpty()) {
            binding.tvPersonalPromiseQuote.text = promise
            binding.cardPersonalPromise.visibility = View.VISIBLE
        } else {
            binding.cardPersonalPromise.visibility = View.GONE
        }
        renderPenaltyIfConfirmed(intent)

        val blockKey = "$pkg@${intent.getLongExtra(EXTRA_UNBLOCK_AT_WALL_MS, -1L) / 60_000L}"
        lifecycleScope.launch(Dispatchers.IO) {
            val resolved = if (!pkg.isNullOrBlank()) {
                runCatching {
                    val appInfo = packageManager.getApplicationInfo(pkg, 0)
                    val icon = packageManager.getApplicationIcon(appInfo)
                    val label = packageManager.getApplicationLabel(appInfo).toString()
                    icon to label
                }.getOrNull()
            } else null

            val quote = com.scrollguard.ui.motivation.MotivationalLibrary.pickForBlock(
                this@BlockActivity, pkg, blockKey
            ) ?: com.scrollguard.motivation.MotivationRepository.selectNextCommitmentMessage(
                this@BlockActivity, "block_interruption"
            ).let { "${it.headline}\n${it.supportingMessage}" }

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                if (resolved != null) {
                    binding.ivBlockedAppIcon.setImageDrawable(resolved.first)
                    if (resolved.second.isNotBlank()) {
                        binding.tvBlockedAppTitle.text = getString(R.string.app_paused_title_format, resolved.second)
                    }
                }
                binding.tvMotivationQuote.text = quote
                binding.tvMotivationQuote.visibility = View.VISIBLE
            }
        }
    }

    // ── Focus Timer Mode (existing behavior) ────────────────────────────

    private fun setupFocusTimerMode() {
        binding.btnEmergencyPass.visibility = View.VISIBLE
        binding.btnRequestTime.visibility = View.GONE
        binding.tvOverrideStatus.visibility = View.GONE

        TimerState.load(applicationContext)
        updateFocusTimerUI()
        setupGentleMode()
        setupPersonalEmergencyPass()

        // Log block event for analytics
        blockedPackage?.let { pkg ->
            lifecycleScope.launch(Dispatchers.IO) {
                val appName = packageManager.getApplicationLabel(
                    packageManager.getApplicationInfo(pkg, 0)
                ).toString()
                com.scrollguard.data.DataRepository.getInstance(applicationContext)
                    .logBlockEvent(pkg, appName, "FOCUS_TIMER")
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                TimerState.tickSignal.collect {
                    TimerState.load(applicationContext)
                    updateFocusTimerUI()
                    val pkg = blockedPackage
                    val stillBlocked = TimerState.phase == TimerState.Phase.LOCKED &&
                        (pkg == null || TimerState.isAppBlocked(pkg))
                    if (!stillBlocked) finish()
                }
            }
        }
    }

    private fun setupPersonalEmergencyPass() {
        // NUCLEAR promises no self-serve escape hatch; the daily pass is a GENTLE-only affordance.
        if (TimerState.strictness == TimerState.Strictness.NUCLEAR) {
            binding.btnEmergencyPass.visibility = View.GONE
            return
        }
        val prefs = getSharedPreferences("sg_emergency", MODE_PRIVATE)
        val today = java.time.LocalDate.now().toEpochDay()
        val lastUsedDay = prefs.getLong("last_emergency_day", 0L)

        if (lastUsedDay == today) {
            binding.btnEmergencyPass.isEnabled = false
            binding.btnEmergencyPass.alpha = 0.5f
            binding.btnEmergencyPass.text = getString(R.string.emergency_pass_used_today)
        } else {
            binding.btnEmergencyPass.isEnabled = true
            binding.btnEmergencyPass.alpha = 1.0f
            binding.btnEmergencyPass.text = getString(R.string.emergency_pass_btn)
            binding.btnEmergencyPass.setOnClickListener {
                prefs.edit().putLong("last_emergency_day", today).apply()
                Toast.makeText(this, getString(R.string.emergency_pass_granted), Toast.LENGTH_SHORT).show()
                blockedPackage?.let { pkg ->
                    // Grant 5 minutes of grace (300 seconds)
                    TimerState.grantGrace(pkg, 300_000L)
                }
                finish()
            }
        }
    }

    private fun updateFocusTimerUI() {
        val remaining = TimerState.getRemainingSeconds()
        binding.tvTimer.text = TimerState.fmtTime(remaining)

        binding.tvMessage.text = getString(R.string.focus_mode_active)
        binding.tvMessage.visibility = View.VISIBLE

        val totalDuration = when (TimerState.phase) {
            TimerState.Phase.LOCKED  -> TimerState.lockDuration.toFloat()
            TimerState.Phase.ALLOWED -> TimerState.allowDuration.toFloat()
            else                     -> TimerState.lockDuration.toFloat()
        }.coerceAtLeast(1f)

        val progress = ((remaining / totalDuration) * 100).toInt().coerceIn(0, 100)
        binding.progressTimer.progress = progress
    }

    /**
     * FIX H2 / grace redesign: GENTLE mode shows a dismiss affordance after a delay.
     * NUCLEAR: no dismiss option is ever shown.
     */
    private fun setupGentleMode() {
        if (TimerState.strictness == TimerState.Strictness.GENTLE) {
            binding.tvSubMessage.visibility = View.VISIBLE
            binding.tvSubMessage.text = getString(R.string.short_form_addictive)
            binding.tvSubMessage.isClickable = false

            handler.postDelayed({
                if (!isFinishing) {
                    gentleDismissReady = true
                    binding.tvSubMessage.text = getString(R.string.gentle_dismiss)
                    binding.tvSubMessage.isClickable = true
                    binding.tvSubMessage.setOnClickListener {
                        dismissWithGrace()
                    }
                }
            }, GENTLE_DISMISS_DELAY_MS)
        }
    }

    private fun dismissWithGrace() {
        // Shown here (not at each call site) so every way of dismissing a GENTLE-mode block —
        // tapping the on-screen message or pressing back/swiping — gives the same feedback.
        // Back press previously called this directly and skipped the toast entirely, making the
        // screen just silently vanish instead.
        Toast.makeText(this, getString(R.string.stay_strong), Toast.LENGTH_SHORT).show()
        blockedPackage?.let { pkg -> TimerState.grantGrace(pkg) }
        finish()
    }

    // ── Parental Limit Mode ─────────────────────────────────────────────

    private fun setupParentalLimitMode() {
        binding.btnEmergencyPass.visibility = View.GONE
        binding.btnRequestTime.visibility = View.VISIBLE
        binding.tvOverrideStatus.visibility = View.GONE

        binding.tvMessage.text = getString(R.string.parental_limit_reached)
        binding.tvMessage.visibility = View.VISIBLE

        // Log block event for analytics. Only here, in the one-time setup — NOT repeated for
        // every onNewIntent re-affirmation of this same still-showing screen (see onNewIntent's
        // refreshParentalLimitUI), which is what previously flooded BlockEvent with duplicates
        // for a single continuous block "session."
        blockedPackage?.let { pkg ->
            lifecycleScope.launch(Dispatchers.IO) {
                val appName = ParentalControlState.getRestriction(pkg)?.appName ?: pkg
                com.scrollguard.data.DataRepository.getInstance(applicationContext)
                    .logBlockEvent(pkg, appName, "PARENTAL_LIMIT")
            }
        }

        updateParentalLimitTimerUI()

        // Show parental guidance message
        binding.tvSubMessage.visibility = View.VISIBLE
        binding.tvSubMessage.text = getString(R.string.parental_ask_parent)
        binding.tvSubMessage.isClickable = false

        setupParentalTimeRequest()
        startParentalUnblockWatcher()
    }

    /** Re-affirmation path for onNewIntent — same screen, not a new session, so it only refreshes
     *  the displayed consumed/allowance numbers without repeating the one-time setup above. */
    private fun refreshParentalLimitUI() {
        updateParentalLimitTimerUI()
    }

    private fun updateParentalLimitTimerUI() {
        // Show time spent today instead of countdown timer.
        val snap = blockedPackage?.let { ParentalControlState.getRestriction(it) }
        if (snap != null) {
            val consumedMinutes = snap.consumedSeconds / 60
            val allowanceMinutes = snap.allowanceSeconds / 60
            binding.tvTimer.text = getString(
                R.string.parental_time_spent_format,
                consumedMinutes,
                allowanceMinutes
            )
            binding.progressTimer.max = 100
            binding.progressTimer.progress = 0 // No time remaining
        } else {
            binding.tvTimer.text = getString(R.string.parental_limit_reached)
            binding.progressTimer.progress = 0
        }
    }

    /**
     * Watches for the parent granting more time, independent of TimerState.tickSignal — that
     * signal is only published while a *personal* Focus Timer session's TimerService is alive,
     * so a child under Parental Control alone (no personal session running) previously had no
     * live path to auto-dismiss this screen at all; only backgrounding and reopening the app
     * would re-check (via onResume) and let them back in. This polls local ParentalControlState
     * directly — cheap, no network of its own, since the live Firestore listener (or SyncWorker)
     * is what keeps that state current.
     */
    private fun startParentalUnblockWatcher() {
        val poll = object : Runnable {
            override fun run() {
                val pkg = blockedPackage
                if (pkg != null && !ParentalControlState.isAppQuotaExhausted(pkg)) {
                    finish()
                    return
                }
                handler.postDelayed(this, 1_000L)
            }
        }
        handler.postDelayed(poll, 1_000L)
    }

    /**
     * Handles the "ask for more time" flow. Recovers an already-pending request for this exact
     * package instead of always assuming there is none — without this, rotating the device (which
     * destroys/recreates this Activity; no configChanges is declared) reset the button back to
     * enabled, letting a child spam unlimited duplicate requests, AND silently dropped the live
     * listener for whichever request was already pending, so if the parent approved that original
     * request the screen would never know and never unblock.
     */
    private fun setupParentalTimeRequest() {
        val pkg = blockedPackage ?: return
        if (com.scrollguard.nearby.FamilyLinkStore.mode(this) == com.scrollguard.nearby.FamilyLinkMode.NEARBY_ONLY) {
            binding.btnRequestTime.isEnabled = true
            binding.btnRequestTime.setOnClickListener {
                binding.btnRequestTime.isEnabled = false
                lifecycleScope.launch(Dispatchers.IO) {
                    com.scrollguard.nearby.NearbyChild.requestTime(applicationContext, pkg, 10)
                    withContext(Dispatchers.Main) {
                        val msg = getString(R.string.nearby_request_sent)
                        binding.btnRequestTime.text = msg
                        binding.tvOverrideStatus.text = msg
                        binding.tvOverrideStatus.visibility = View.VISIBLE
                    }
                }
            }
            return
        }

        val fid = ParentalControlState.familyId ?: return
        val appName = ParentalControlState.getRestriction(pkg)?.appName ?: pkg
        // Additional-time requests use Firestore; never in Nearby-only or unauthorized Hybrid mode.
        if (!com.scrollguard.parental.FirebaseGate.remoteAllowed(this)) {
            binding.btnRequestTime.visibility = View.GONE
            return
        }
        val requestsRef = com.scrollguard.parental.FirebaseGate.firestore()
            .collection("families").document(fid).collection("requests")

        binding.btnRequestTime.isEnabled = false
        lifecycleScope.launch(Dispatchers.IO) {
            val existing = try {
                requestsRef.whereEqualTo("type", "TIME")
                    .whereEqualTo("packageName", pkg)
                    .whereEqualTo("status", "PENDING")
                    .get().await().documents.firstOrNull()
            } catch (e: Exception) {
                null
            }
            withContext(Dispatchers.Main) {
                if (existing != null) {
                    binding.tvOverrideStatus.visibility = View.VISIBLE
                    binding.tvOverrideStatus.text = getString(R.string.request_sent_waiting)
                    attachTimeRequestListener(existing.reference)
                } else {
                    binding.btnRequestTime.isEnabled = true
                }
            }
        }

        binding.btnRequestTime.setOnClickListener {
            binding.btnRequestTime.isEnabled = false
            binding.tvOverrideStatus.visibility = View.VISIBLE
            binding.tvOverrideStatus.text = getString(R.string.request_sent_waiting)

            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    // DEC22 item 9 (duplicate extra-time approvals): the on-open check may have
                    // failed (offline/flaky). Re-check right before creating; if a request for this
                    // app is already pending, follow it instead of creating a second one the parent
                    // could approve again. If the check itself fails, create nothing.
                    val pending = requestsRef.whereEqualTo("type", "TIME")
                        .whereEqualTo("packageName", pkg)
                        .whereEqualTo("status", "PENDING")
                        .get().await().documents.firstOrNull()
                    if (pending != null) {
                        withContext(Dispatchers.Main) { attachTimeRequestListener(pending.reference) }
                        return@launch
                    }
                    val reqRef = requestsRef.document()
                    reqRef.set(mapOf(
                        "id" to reqRef.id,
                        "type" to "TIME",
                        "packageName" to pkg,
                        "appName" to appName,
                        "minutes" to 10,
                        "status" to "PENDING",
                        "createdAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
                    )).await()
                    withContext(Dispatchers.Main) { attachTimeRequestListener(reqRef) }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        binding.tvOverrideStatus.text = getString(R.string.error_request_send_failed)
                        binding.btnRequestTime.isEnabled = true
                    }
                }
            }
        }
    }

    private fun attachTimeRequestListener(reqRef: com.google.firebase.firestore.DocumentReference) {
        timeRequestListener?.remove()
        timeRequestListener = reqRef.addSnapshotListener { snapshot, _ ->
            if (snapshot == null || !snapshot.exists()) return@addSnapshotListener
            when (snapshot.getString("status")) {
                "APPROVED" -> {
                    Toast.makeText(this@BlockActivity, getString(R.string.request_approved), Toast.LENGTH_SHORT).show()
                    // Resolved — delete rather than leaving it to accumulate forever (the parent
                    // dashboard only ever queries status == PENDING, so this was pure orphaned
                    // storage, not a functional bug, but it grows without bound otherwise).
                    snapshot.reference.delete()
                    finish()
                }
                "DENIED" -> {
                    binding.tvOverrideStatus.text = getString(R.string.request_denied)
                    binding.btnRequestTime.isEnabled = true
                    snapshot.reference.delete()
                }
            }
        }
    }

    // ── Per-app rule mode (cycle cooldown / schedule / immediate / personal daily) ───

    private fun reasonFromIntent(): BlockReason? =
        intent.getStringExtra(EXTRA_BLOCK_REASON)?.let { runCatching { BlockReason.valueOf(it) }.getOrNull() }

    private fun setupAppRuleMode() {
        binding.btnEmergencyPass.visibility = View.GONE
        binding.btnRequestTime.visibility = View.GONE
        binding.tvOverrideStatus.visibility = View.GONE
        binding.tvSubMessage.visibility = View.VISIBLE
        binding.tvSubMessage.isClickable = false

        blockedPackage?.let { pkg ->
            val reason = reasonFromIntent()?.name ?: "APP_RULE"
            lifecycleScope.launch(Dispatchers.IO) {
                val appName = EnforcementCoordinator.appNameFor(pkg) ?: pkg
                com.scrollguard.data.DataRepository.getInstance(applicationContext)
                    .logBlockEvent(pkg, appName, reason)
            }
        }
        updateAppRuleUI()

        // Live countdown + auto-dismiss straight from the engine (no dependency on TimerService).
        val poll = object : Runnable {
            override fun run() {
                if (isFinishing) return
                updateAppRuleUI()
                handler.postDelayed(this, 1_000L)
            }
        }
        handler.postDelayed(poll, 1_000L)
    }

    private fun updateAppRuleUI() {
        val pkg = blockedPackage ?: run { finish(); return }
        val decision = EnforcementCoordinator.decide(pkg)
        if (decision !is PolicyDecision.Blocked) { returnToApp(pkg); return }
        if (BlockerAccessibilityService.blockModeFor(decision.reason) != BlockerAccessibilityService.BLOCK_MODE_APP_RULE) {
            finish(); return // a different restriction now governs; the service relaunches with it
        }
        binding.tvMessage.visibility = View.VISIBLE
        binding.tvMessage.text = getString(messageFor(decision.reason))
        val until = decision.unblockAtWallMs
        val nowWall = EnforcementCoordinator.trusted.nowWallMs()
        if (until != null && until > nowWall) {
            val secs = (until - nowWall + 999) / 1000
            binding.tvTimer.text = TimerState.fmtTime(secs)
            binding.tvSubMessage.text = getString(R.string.core_unblock_in_format, TimerState.fmtTime(secs))
            val total = cooldownTotalMs(pkg, decision.reason)
            binding.progressTimer.progress = if (total != null && total > 0)
                ((secs * 1000 * 100) / total).toInt().coerceIn(0, 100) else 100
        } else {
            binding.tvTimer.text = "--:--"
            binding.tvSubMessage.text = getString(R.string.core_unblock_unknown)
            binding.progressTimer.progress = 100
        }
    }

    /**
     * The block has lifted: go back to the app the user was in. BlockActivity's task is started
     * from the accessibility service, so simply finishing it returns to the launcher (device
     * finding, HyperOS 3); the launch intent instead brings the app's existing task to front.
     */
    private fun returnToApp(pkg: String) {
        val launch = packageManager.getLaunchIntentForPackage(pkg)
        if (launch != null && hasWindowFocus()) {
            launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(launch) }
        }
        finish()
    }

    private fun cooldownTotalMs(pkg: String, reason: BlockReason): Long? {
        val source = when (reason) {
            BlockReason.PARENT_CYCLE_COOLDOWN -> com.scrollguard.engine.RuleSource.PARENT
            BlockReason.PERSONAL_CYCLE_COOLDOWN -> com.scrollguard.engine.RuleSource.PERSONAL
            else -> return null
        }
        return EnforcementCoordinator.engine.rulesFor(pkg)
            .firstOrNull { it.source == source && it.rule is com.scrollguard.engine.AppRule.UsageCycle }
            ?.let { (it.rule as com.scrollguard.engine.AppRule.UsageCycle).cooldownMs }
    }

    private fun messageFor(reason: BlockReason): Int = Companion.messageFor(reason)

    private object MessageTable {
        fun of(reason: BlockReason): Int = when (reason) {
        BlockReason.PARENT_IMMEDIATE -> R.string.core_block_parent_immediate
        BlockReason.PARENT_SCHEDULE -> R.string.core_block_parent_schedule
        BlockReason.PARENT_CYCLE_COOLDOWN -> R.string.core_block_parent_cycle
        BlockReason.PERSONAL_SCHEDULE -> R.string.core_block_personal_schedule
        BlockReason.PERSONAL_DAILY_LIMIT -> R.string.core_block_personal_daily
        BlockReason.PERSONAL_CYCLE_COOLDOWN -> R.string.core_block_personal_cycle
        BlockReason.PARENT_DAILY_LIMIT -> R.string.parental_limit_reached
        BlockReason.FOCUS_TIMER -> R.string.focus_mode_active
        }
    }

    // ── Common setup ────────────────────────────────────────────────────

    /** Ensures the block screen actually appears over the lock screen and wakes the display. */
    private fun setupShowOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
    }

    override fun onResume() {
        super.onResume()
        visibleFor = blockedPackage
        if (blockMode == BlockerAccessibilityService.BLOCK_MODE_APP_RULE) {
            updateAppRuleUI()
        } else if (blockMode == BlockerAccessibilityService.BLOCK_MODE_PARENTAL_LIMIT) {
            val pkg = blockedPackage
            if (pkg != null && !ParentalControlState.isAppQuotaExhausted(pkg)) {
                finish()
            }
        } else {
            TimerState.load(applicationContext)
            updateFocusTimerUI()
            val pkg = blockedPackage
            val stillBlocked = TimerState.phase == TimerState.Phase.LOCKED &&
                (pkg == null || TimerState.isAppBlocked(pkg))
            if (!stillBlocked) finish()
        }
    }

    override fun onDestroy() {
        if (visibleFor == blockedPackage) visibleFor = null
        handler.removeCallbacksAndMessages(null)
        timeRequestListener?.remove()
        timeRequestListener = null
        super.onDestroy()
    }

    private fun setupSleepBlockMode() {
        binding.layoutStandardBlocker.visibility = View.GONE
        binding.layoutSleepBlocker.visibility = View.VISIBLE

        val cfg = com.scrollguard.ui.sleep.SleepPreferencesStore.load(this)
        val allowanceMin = intent.getIntExtra(EXTRA_SLEEP_FREE_ALLOWANCE_MIN, cfg.freeTimeAllowanceMin).coerceAtLeast(0)
        val remainingMin = intent.getIntExtra(EXTRA_SLEEP_FREE_REMAINING_MIN, allowanceMin).coerceIn(0, allowanceMin)
        val endsAtMin = intent.getIntExtra(EXTRA_SLEEP_ENDS_AT_MIN, cfg.effectiveUnblockMinutes())
        val endLabel = com.scrollguard.ui.sleep.SleepTimeFormatter.formatMinutes(this, endsAtMin)
        val exhausted = remainingMin <= 0

        binding.ivSleepBlockerArt.setImageResource(
            if (exhausted) R.drawable.sleep_art_night_exhausted else R.drawable.sleep_art_night_hero
        )
        binding.tvSleepHeadline.setText(
            if (exhausted) R.string.sleep_exhausted_headline else R.string.sleep_blocker_headline
        )
        binding.tvSleepSubtitle.text = if (exhausted) {
            getString(R.string.sleep_exhausted_subtitle)
        } else {
            getString(R.string.sleep_ends_at_format, endLabel)
        }

        if (exhausted) {
            binding.cardSleepFreeTime.visibility = View.GONE
            binding.btnUseFreeTime.visibility = View.GONE
            binding.cardSleepExhausted.visibility = View.VISIBLE
            binding.tvSleepExhaustedWakeAt.text = getString(R.string.sleep_exhausted_wake_format, endLabel)
            val unblockMs = intent.getLongExtra(EXTRA_UNBLOCK_AT_WALL_MS, -1L)
            if (unblockMs > System.currentTimeMillis()) {
                val remSec = ((unblockMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
                val h = remSec / 3600L
                val m = (remSec % 3600L) / 60L
                val s = remSec % 60L
                binding.tvSleepExhaustedCountdown.text = String.format(java.util.Locale.US, "%02d:%02d:%02d", h, m, s)
            } else {
                binding.tvSleepExhaustedCountdown.text = endLabel
            }
        } else {
            binding.cardSleepFreeTime.visibility = View.VISIBLE
            binding.btnUseFreeTime.visibility = View.VISIBLE
            binding.cardSleepExhausted.visibility = View.GONE
            binding.tvSleepFreeLeftValue.text = getString(R.string.sleep_min_format, remainingMin)
            val segTotal = allowanceMin.coerceIn(1, 10)
            val segFilled = if (allowanceMin <= 10) remainingMin else ((remainingMin * 10f) / allowanceMin).toInt().coerceIn(0, 10)
            binding.segSleepRemaining.setState(segFilled, segTotal)
        }

        binding.btnBackToSleep.setOnClickListener {
            val homeIntent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
                addCategory(android.content.Intent.CATEGORY_HOME)
                flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(homeIntent)
        }

        binding.btnUseFreeTime.setOnClickListener {
            // Authoritative backend action hook: broadcasts request; does NOT deduct locally.
            sendBroadcast(android.content.Intent(ACTION_USE_SLEEP_FREE_TIME).apply {
                setPackage(packageName)
                putExtra(EXTRA_BLOCKED_PACKAGE, blockedPackage)
            })
            finish()
        }

        val pkg = blockedPackage
        if (!pkg.isNullOrBlank()) {
            lifecycleScope.launch(Dispatchers.IO) {
                val info = runCatching {
                    val appInfo = packageManager.getApplicationInfo(pkg, 0)
                    packageManager.getApplicationIcon(appInfo) to packageManager.getApplicationLabel(appInfo).toString()
                }.getOrNull()
                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed || info == null) return@withContext
                    binding.ivSleepAppIcon.setImageDrawable(info.first)
                    binding.tvSleepAppPaused.text = getString(R.string.app_paused_title_format, info.second)
                }
            }
        } else {
            binding.tvSleepAppPaused.text = getString(R.string.sleep_mode_title)
        }
    }

    private fun renderPenaltyIfConfirmed(sourceIntent: android.content.Intent?) {
        val addedSec = sourceIntent?.getIntExtra(EXTRA_PENALTY_ADDED_SECONDS, 0) ?: 0
        if (addedSec <= 0) {
            binding.tvPenaltyBadge.visibility = View.GONE
            return
        }
        val m = addedSec / 60
        val s = addedSec % 60
        binding.tvPenaltyBadge.text = getString(R.string.one_more_minute_badge_format, m, s)
        binding.tvPenaltyBadge.visibility = View.VISIBLE
        binding.tvPenaltyBadge.scaleX = 0.85f
        binding.tvPenaltyBadge.scaleY = 0.85f
        binding.tvPenaltyBadge.alpha = 0f
        binding.tvPenaltyBadge.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(300L).start()
        binding.tvPenaltyBadge.performHapticFeedback(android.view.HapticFeedbackConstants.REJECT)
    }
}

