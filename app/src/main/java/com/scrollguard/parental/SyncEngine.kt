package com.scrollguard.parental

import android.content.Context
import android.util.Log
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.scrollguard.ParentalControlState
import com.scrollguard.TimerState
import com.scrollguard.apps.InstalledAppRepository
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.data.parental.ParentalAppRestriction
import com.scrollguard.data.parental.ParentalConfig
import com.scrollguard.data.rules.AppRuleEntity
import com.scrollguard.data.rules.RuleMapper
import com.scrollguard.engine.AppRule
import com.scrollguard.engine.AppRuleValidator
import com.scrollguard.engine.RuleSource
import com.scrollguard.engine.ScheduleWindow
import com.scrollguard.engine.SourcedRule
import java.time.DayOfWeek
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.time.LocalDate

/**
 * Thin sync orchestrator: Firestore → Room → in-memory cache.
 *
 * Leverages Firestore's built-in offline persistence and write queue
 * (spec Issue D) — does NOT hand-roll an outbox/retry system.
 *
 * Config flows DOWN (parent-owned). Status flows UP (child-owned).
 * Enforcement reads only local state (Invariant #1).
 */
class SyncEngine(private val context: Context) {

    companion object {
        private const val STATUS_HEARTBEAT_MS = 60 * 60_000L
        private const val TAG = "SyncEngine"

        /** How long attachLiveConfigListener waits for a second listener to fire before actually
         *  pulling — long enough to coalesce the config-doc + apps-subcollection pair a single
         *  parent write typically triggers, short enough to stay well under the sync-delay fix's
         *  whole point. */
        private const val LIVE_LISTENER_DEBOUNCE_MS = 400L
    }

    private val firestore: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }
    private val db by lazy { ScrollGuardDatabase.getDatabase(context) }
    private val parentalDao by lazy { db.parentalDao() }

    // ── Config: pull from Firestore (parent → child) ────────────────────

    /**
     * Reads config/current + apps subcollection from Firestore, writes to
     * Room, then refreshes the in-memory enforcement cache.
     *
     * Called by: SyncWorker (periodic), FCM receiver (push), app open.
     */
    suspend fun pullConfig(): Result<Unit> {
        val config = parentalDao.getConfig() ?: return Result.failure(
            Exception("Not paired — no config to pull")
        )
        val familyId = config.familyId ?: return Result.failure(
            Exception("No familyId in local config")
        )

        return try {
            val familyRef = firestore.collection("families").document(familyId)

            // Read family doc for pairing status.
            val familyDoc = familyRef.get().await()
            val parentUid = familyDoc.getString("parentUid")

            // Read config.
            val configDoc = familyRef.collection("config").document("current").get().await()
            val globalEnabled = configDoc.getBoolean("enabled") ?: false
            val configVersion = configDoc.getLong("configVersion") ?: 0L

            // Read per-app restrictions.
            val appsSnapshot = familyRef.collection("config").document("current")
                .collection("apps").get().await()

            val today = ParentalControlState.todayProvider()

            // Parent-owned fields only — consumedSeconds/consumedEpochDay below are just
            // placeholders. parentalDao.applyPulledConfig() decides the real values
            // atomically against whatever Room holds at write time, so a concurrent
            // tick-loop batch-persist (BlockerAccessibilityService's incrementConsumed)
            // can never be clobbered by a stale pre-fetched merge.
            val nowWall = System.currentTimeMillis()
            val parentRules = mutableListOf<AppRuleEntity>()
            val pulledRestrictions = appsSnapshot.documents.mapNotNull { doc ->
                val packageName = doc.id
                val enabled = doc.getBoolean("enabled") ?: true
                val allowanceSeconds = doc.getLong("allowanceSeconds")?.toInt() ?: 3600
                val label = doc.getString("label") ?: packageName

                // v5 parent rule fields (all optional; older parent builds simply omit them).
                if (enabled) {
                    parseParentRuleList(doc.data.orEmpty()).forEach { rule ->
                        parentRules += RuleMapper.toEntity(packageName, label, SourcedRule(RuleSource.PARENT, rule), nowWall)
                    }
                }

                ParentalAppRestriction(
                    packageName = packageName,
                    appName = label,
                    enabled = enabled,
                    allowanceSeconds = allowanceSeconds,
                    consumedSeconds = 0L,
                    consumedEpochDay = today,
                    bonusSeconds = doc.getLong("bonusSeconds")?.toInt()?.coerceIn(0, 24 * 3600) ?: 0,
                    bonusEpochDay = doc.getLong("bonusEpochDay") ?: 0L,
                    dailyLimitEnabled = doc.getBoolean("dailyLimitEnabled") ?: true
                )
            }

            // Update Room.
            val updatedConfig = config.copy(
                isPaired = parentUid != null,
                parentUid = parentUid,
                globalEnabled = globalEnabled,
                configVersion = configVersion,
                lastSyncedAt = nowWall
            )
            parentalDao.upsertConfig(updatedConfig)
            parentalDao.applyPulledConfig(pulledRestrictions, today)
            // Offline mirror of parent per-app rules; EnforcementCoordinator observes this table.
            db.ruleDao().replaceParentRules(if (parentUid != null) parentRules else emptyList())
            ParentalControlState.lastSuccessfulSyncWallMs = nowWall

            // Refresh in-memory cache from the now-authoritative Room state (the real
            // consumedSeconds after the atomic merge above, not the placeholders).
            val persistedRestrictions = parentalDao.getAllRestrictions()
            ParentalControlState.refreshFromSync(updatedConfig, persistedRestrictions)

            Log.i(TAG, "Config pulled: enabled=$globalEnabled, " +
                    "apps=${persistedRestrictions.size}, version=$configVersion")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to pull config", e)
            Result.failure(e)
        }
    }

    // ── Live config listener (parent → child, while process is alive) ───

    /**
     * Attaches live Firestore listeners for config/current and its apps subcollection, so a
     * child device picks up a parent's restriction change immediately instead of waiting for
     * the 15-min SyncWorker floor (Issue: parental sync delay).
     *
     * Deliberately not FCM. FCM's actual advantage over this is waking up a *killed* process —
     * but this device already runs a persistent AccessibilityService (and a foreground
     * TimerService whenever a session is active) for the entire time enforcement matters, so
     * there's normally no killed process to wake. A listener attached from that already-running
     * process closes the delay for the common case with zero new server infrastructure, reusing
     * the exact same [pullConfig] merge/transaction logic SyncWorker already relies on.
     * SyncWorker remains the correct fallback for the genuine edge case a listener can't cover —
     * the process actually being dead (OEM background kill, long offline stretch).
     *
     * Callers are responsible for calling [ListenerRegistration.remove] on every returned
     * registration when the owning component is destroyed.
     */
    /** Coalesces bursts from the two listeners below into a single [pullConfig] call — a parent
     *  changing one app's allowance writes to both the apps subcollection AND bumps configVersion
     *  on the config doc as two separate writes, so both listeners fired for what is really one
     *  logical change, each independently launching a full pullConfig() (itself several
     *  sequential Firestore reads) concurrently. Debouncing means a burst within [DEBOUNCE_MS]
     *  collapses into one pull instead of two-plus racing ones. */
    private var pendingConfigPull: Job? = null

    /**
     * @param onFamilyRemoved called once when the server confirms config/current no longer exists.
     *   That document is created at pairing setup and deleted only by PairingManager.unpair, so
     *   its confirmed (non-cache) absence means the parent unpaired / deleted their account —
     *   previously the child never noticed and kept enforcing the stale policy indefinitely.
     */
    fun attachLiveConfigListener(
        familyId: String,
        scope: CoroutineScope,
        onFamilyRemoved: () -> Unit = {}
    ): List<ListenerRegistration> {
        val configRef = firestore.collection("families").document(familyId)
            .collection("config").document("current")

        fun scheduleDebouncedPull() {
            pendingConfigPull?.cancel()
            pendingConfigPull = scope.launch {
                delay(LIVE_LISTENER_DEBOUNCE_MS)
                pullConfig()
            }
        }

        var removalReported = false
        val configListener = configRef.addSnapshotListener { snap, error ->
            when {
                error != null -> Log.w(TAG, "Live config listener error", error)
                snap != null && !snap.exists() && !snap.metadata.isFromCache -> {
                    if (!removalReported) {
                        removalReported = true
                        Log.i(TAG, "Family config removed by parent — releasing this device")
                        onFamilyRemoved()
                    }
                }
                else -> scheduleDebouncedPull()
            }
        }
        val appsListener = configRef.collection("apps").addSnapshotListener { _, error ->
            if (error != null) Log.w(TAG, "Live apps listener error", error) else scheduleDebouncedPull()
        }
        return listOf(configListener, appsListener)
    }

    // ── Status: push to Firestore (child → parent, throttled) ───────────

    /**
     * Reports current consumption and health status to Firestore.
     * Writes only child-owned fields (spec Part D field ownership).
     *
     * Called: on app switch, on delta ≥ 60s, on background, periodic cap.
     */
    suspend fun pushStatus(): Result<Unit> {
        val config = parentalDao.getConfig() ?: return Result.failure(
            Exception("Not paired — no status to push")
        )
        val familyId = config.familyId ?: return Result.failure(
            Exception("No familyId in local config")
        )

        return try {
            val restrictions = parentalDao.getAllRestrictions()
            val statusRef = firestore.collection("families").document(familyId)
                .collection("status").document("current")

            // Build consumed-by-package map.
            val consumedMap = restrictions.associate { r ->
                r.packageName to mapOf(
                    "consumedSeconds" to r.consumedSeconds
                )
            }

            val today = ParentalControlState.todayProvider()
            // Bounded daily history (≤ 30 finished days) for the parent's Yesterday / 7 / 30-day
            // views — aggregated totals only, pushed on the existing status cadence (no extra writes).
            val todaySeconds = restrictions.filter { it.consumedEpochDay == today }
                .associate { it.packageName to it.consumedSeconds }
            com.scrollguard.reporting.UsageHistoryStore.record(context, today, todaySeconds, today)
            val history = com.scrollguard.reporting.UsageHistoryStore.read(context)
                .filterKeys { it < today }
                .mapKeys { it.key.toString() }
            // Change-based push: identical payloads are re-sent only as an hourly heartbeat (so the
            // parent's "last sync" stays meaningful). Idle devices previously wrote every 15 min.
            val fingerprint = listOf(consumedMap, history, today, TimerState.accessibilityHealthy).hashCode()
            val syncPrefs = context.getSharedPreferences("sg_status_push", Context.MODE_PRIVATE)
            val sinceLast = System.currentTimeMillis() - syncPrefs.getLong("at_$familyId", 0L)
            if (syncPrefs.getInt("fp_$familyId", 0) == fingerprint && sinceLast in 0 until STATUS_HEARTBEAT_MS) {
                return Result.success(Unit)
            }
            statusRef.set(mapOf(
                "consumedByPackage" to consumedMap,
                "history" to history,
                "consumedEpochDay" to today,
                "lastSeen" to FieldValue.serverTimestamp(),
                // Previously hardcoded to true regardless of reality — TimerState.accessibilityHealthy
                // is the same flag TimerService's own health check already maintains, so the parent
                // can now actually be told if the child device's enforcement mechanism (the
                // AccessibilityService) has been disabled, instead of always reading "healthy".
                "accessibilityHealthy" to TimerState.accessibilityHealthy
            )).await()

            syncPrefs.edit().putInt("fp_$familyId", fingerprint).putLong("at_$familyId", System.currentTimeMillis()).apply()
            Log.i(TAG, "Status pushed: ${restrictions.size} apps, epochDay=$today")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push status", e)
            Result.failure(e)
        }
    }

    /**
     * Reports an immediate, specific tamper signal (e.g. "the child removed Device Admin") to
     * the parent, distinct from the generic staleness-based "child offline" detection in
     * [ParentalControlActivity]. Staleness alone tells the parent *something* stopped reporting
     * within ~10-15 minutes, with no reason; this gives an immediate, actionable reason the
     * moment it happens, for the specific tamper events this app can actually observe on its own
     * process before it's potentially killed. A targeted field `update()`, not the full `set()`
     * [pushStatus] uses, so this doesn't race with or clobber a concurrent regular status push.
     */
    suspend fun pushTamperAlert(reason: String): Result<Unit> {
        val config = parentalDao.getConfig() ?: return Result.failure(
            Exception("Not paired — no tamper alert to push")
        )
        val familyId = config.familyId ?: return Result.failure(
            Exception("No familyId in local config")
        )
        return try {
            val statusRef = firestore.collection("families").document(familyId)
                .collection("status").document("current")
            statusRef.update(
                mapOf(
                    "lastTamperEvent" to reason,
                    "lastTamperEventAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Log.w(TAG, "Tamper alert pushed: $reason")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push tamper alert", e)
            Result.failure(e)
        }
    }

    // ── Catalog: push child's app list to Firestore ─────────────────────

    /**
     * Uploads the child's launchable app catalog to Firestore so the
     * parent can see which apps are available to restrict.
     */
    suspend fun pushCatalog(apps: List<Map<String, String>>): Result<Unit> {
        val config = parentalDao.getConfig() ?: return Result.failure(
            Exception("Not paired — no catalog to push")
        )
        val familyId = config.familyId ?: return Result.failure(
            Exception("No familyId in local config")
        )

        return try {
            val catalogRef = firestore.collection("families").document(familyId)
                .collection("catalog").document("current")

            catalogRef.set(mapOf(
                "apps" to apps,
                "updatedAt" to FieldValue.serverTimestamp()
            )).await()

            Log.i(TAG, "Catalog pushed: ${apps.size} apps")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push catalog", e)
            Result.failure(e)
        }
    }

    /**
     * Pushes the eligible-app catalog only when it changed (or daily), so new installs reach the
     * parent's selector within seconds (package broadcast / service start) instead of waiting for
     * the >=15-min SyncWorker, without rewriting the document on every call.
     */
    suspend fun pushCatalogIfChanged(maxAgeMs: Long = 24 * 60 * 60_000L): Result<Unit> {
        val apps = InstalledAppRepository.catalogPayload(context)
        if (apps.isEmpty()) return Result.success(Unit)
        val prefs = context.getSharedPreferences("sg_catalog", Context.MODE_PRIVATE)
        val hash = apps.joinToString("|") { (it["packageName"] ?: "") + "=" + (it["label"] ?: "") }.hashCode()
        val fresh = System.currentTimeMillis() - prefs.getLong("pushedAt", 0L) < maxAgeMs
        if (prefs.getInt("hash", 0) == hash && fresh) return Result.success(Unit)
        val result = pushCatalog(apps)
        if (result.isSuccess) {
            prefs.edit().putInt("hash", hash).putLong("pushedAt", System.currentTimeMillis()).apply()
            pushIconsIfChanged()
        }
        return result
    }

    /**
     * Uploads bounded 48 px icons (IconCodec) for the catalog's apps to
     * families/{familyId}/icons/{pkg} — only icons whose fingerprint changed since the last
     * successful upload, and deletes icons of removed apps. One small doc per app keeps every
     * document far below Firestore's 1 MiB limit (an icon array inside catalog/current would not
     * scale). Runs on the same throttle as the catalog (change or daily), never per tick.
     */
    suspend fun pushIconsIfChanged(): Result<Unit> {
        val config = parentalDao.getConfig() ?: return Result.success(Unit)
        if (config.role != "child" || !config.isPaired) return Result.success(Unit)
        val familyId = config.familyId ?: return Result.success(Unit)
        val prefs = context.getSharedPreferences("sg_icons_$familyId", Context.MODE_PRIVATE)
        return try {
            val current = HashMap<String, String>()
            val changed = ArrayList<Triple<String, ByteArray, String>>()
            InstalledAppRepository.getEligibleApps(context).forEach { app ->
                val d = InstalledAppRepository.loadIcon(context, app.packageName) ?: return@forEach
                val bytes = com.scrollguard.icons.IconCodec.encode(d) ?: return@forEach
                val fp = com.scrollguard.icons.IconCodec.fingerprint(bytes)
                current[app.packageName] = fp
                if (prefs.getString(app.packageName, null) != fp) changed += Triple(app.packageName, bytes, fp)
            }
            val removed = prefs.all.keys.filter { it !in current }
            val icons = firestore.collection("families").document(familyId).collection("icons")
            val ops = changed.map { it.first } + removed
            ops.chunked(400).forEach { chunk ->
                val batch = firestore.batch()
                chunk.forEach { pkg ->
                    val c = changed.firstOrNull { it.first == pkg }
                    if (c != null) batch.set(icons.document(pkg), mapOf(
                        "png" to com.google.firebase.firestore.Blob.fromBytes(c.second),
                        "fp" to c.third,
                        "v" to 1
                    )) else batch.delete(icons.document(pkg))
                }
                batch.commit().await()
                prefs.edit().apply {
                    chunk.forEach { pkg -> current[pkg]?.let { putString(pkg, it) } ?: remove(pkg) }
                }.apply()
            }
            if (ops.isNotEmpty()) Log.i(TAG, "Icons synced: ${changed.size} changed, ${removed.size} removed")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to sync icons", e)
            Result.failure(e)
        }
    }

    // ── Parent-side: read status from Firestore ─────────────────────────

    /**
     * Parent reads the child's current status (consumption, health).
     */
    suspend fun readChildStatus(familyId: String): Result<Map<String, Any?>> {
        return try {
            val statusDoc = firestore.collection("families").document(familyId)
                .collection("status").document("current").get().await()

            if (!statusDoc.exists()) {
                Result.success(emptyMap())
            } else {
                Result.success(statusDoc.data ?: emptyMap())
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read child status", e)
            Result.failure(e)
        }
    }

    /**
     * Parent reads the child's app catalog.
     */
    suspend fun readChildCatalog(familyId: String): Result<List<Map<String, Any>>> {
        return try {
            val ref = firestore.collection("families").document(familyId)
                .collection("catalog").document("current")
            // Server first: a cached copy can be hours stale and hide newly installed apps.
            val catalogDoc = try { ref.get(Source.SERVER).await() } catch (e: Exception) { ref.get().await() }

            if (!catalogDoc.exists()) {
                Result.success(emptyList())
            } else {
                @Suppress("UNCHECKED_CAST")
                val apps = catalogDoc.get("apps") as? List<Map<String, Any>> ?: emptyList()
                Result.success(apps)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read child catalog", e)
            Result.failure(e)
        }
    }

    // ── Parent-side: write config to Firestore ──────────────────────────

    /**
     * Parent writes the global enabled state.
     */
    suspend fun writeGlobalEnabled(familyId: String, enabled: Boolean): Result<Unit> {
        return try {
            val configRef = firestore.collection("families").document(familyId)
                .collection("config").document("current")

            configRef.update(mapOf(
                "enabled" to enabled,
                "configVersion" to FieldValue.increment(1),
                "updatedAt" to FieldValue.serverTimestamp()
            )).await()

            Log.i(TAG, "Global enabled set to $enabled")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write global enabled", e)
            Result.failure(e)
        }
    }

    /**
     * Parent writes/updates a per-app restriction.
     */
    suspend fun writeAppRestriction(
        familyId: String,
        packageName: String,
        label: String,
        enabled: Boolean,
        allowanceSeconds: Int
    ): Result<Unit> {
        return try {
            val appRef = firestore.collection("families").document(familyId)
                .collection("config").document("current")
                .collection("apps").document(packageName)

            // merge: a plain set() replaced the whole doc, so every +/- tap on the parent's
            // allowance stepper silently wiped that app's cycle, schedule, blockNow and bonus.
            appRef.set(mapOf(
                "enabled" to enabled,
                "label" to label,
                "allowanceSeconds" to allowanceSeconds
            ), SetOptions.merge()).await()

            // Bump config version.
            val configRef = firestore.collection("families").document(familyId)
                .collection("config").document("current")
            configRef.update(mapOf(
                "configVersion" to FieldValue.increment(1),
                "updatedAt" to FieldValue.serverTimestamp()
            )).await()

            Log.i(TAG, "App restriction written: $packageName, enabled=$enabled, " +
                    "allowance=$allowanceSeconds")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write app restriction", e)
            Result.failure(e)
        }
    }

    /**
     * Parent removes a per-app restriction.
     */
    suspend fun removeAppRestriction(familyId: String, packageName: String): Result<Unit> {
        return try {
            firestore.collection("families").document(familyId)
                .collection("config").document("current")
                .collection("apps").document(packageName)
                .delete().await()

            // Bump config version.
            val configRef = firestore.collection("families").document(familyId)
                .collection("config").document("current")
            configRef.update(mapOf(
                "configVersion" to FieldValue.increment(1),
                "updatedAt" to FieldValue.serverTimestamp()
            )).await()

            Log.i(TAG, "App restriction removed: $packageName")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to remove app restriction", e)
            Result.failure(e)
        }
    }

    // ── Parent-side: full per-app policy (v5) ───────────────────────────

    /** Superset of [writeAppRestriction]: daily cap, usage cycle, schedule and immediate block. */
    suspend fun writeAppPolicy(familyId: String, policy: ParentAppPolicy): Result<Unit> {
        return try {
            val configRef = firestore.collection("families").document(familyId)
                .collection("config").document("current")
            val data = hashMapOf<String, Any?>(
                "enabled" to policy.enabled,
                "label" to policy.label,
                "allowanceSeconds" to (policy.dailyLimitSeconds ?: 3600),
                "dailyLimitEnabled" to (policy.dailyLimitSeconds != null),
                "blockNow" to policy.blockNow,
                "cycleUsageSeconds" to policy.cycle?.let { (it.usageAllowanceMs / 1000).toInt() },
                "cycleCooldownSeconds" to policy.cycle?.let { (it.cooldownMs / 1000).toInt() },
                "schedule" to policy.schedule?.windows?.map { w ->
                    mapOf("days" to w.days.map { it.value }.sorted(), "startMinute" to w.startMinute, "endMinute" to w.endMinute)
                }
            )
            // merge, so a same-day bonus already on this doc is preserved
            configRef.collection("apps").document(policy.packageName).set(data, SetOptions.merge()).await()
            configRef.update(mapOf("configVersion" to FieldValue.increment(1), "updatedAt" to FieldValue.serverTimestamp())).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write app policy", e)
            Result.failure(e)
        }
    }

    /**
     * Approves a child's TIME request as a same-day bonus. The bonus is written (and configVersion
     * bumped) BEFORE the request flips to APPROVED, so when the child's block screen sees APPROVED
     * the extra time is already on its way down the live listener. The permanent daily allowance
     * is never changed (it used to be increased forever on every approval).
     */
    /**
     * Grants a pending TIME request exactly once. The PENDING check, the bonus write, the config
     * version bump and the APPROVED status flip happen in ONE transaction — previously the check
     * ran outside it, so a double tap (or two parent devices) could both see PENDING and both add
     * the bonus, and a failed status update after a successful grant re-granted on retry.
     * The bonus is dated with the CHILD's reported day (status.consumedEpochDay) so a parent in
     * another time zone does not grant it for the wrong day.
     */
    suspend fun approveTimeRequest(familyId: String, requestId: String): Result<Unit> {
        return try {
            val familyRef = firestore.collection("families").document(familyId)
            val reqRef = familyRef.collection("requests").document(requestId)
            val configRef = familyRef.collection("config").document("current")
            val statusRef = familyRef.collection("status").document("current")
            firestore.runTransaction { tx ->
                val req = tx.get(reqRef)
                if (req.getString("status") != "PENDING") throw IllegalStateException("Request is no longer pending")
                val pkg = req.getString("packageName") ?: throw IllegalStateException("Request has no package")
                val minutes = (req.getLong("minutes") ?: 10L).coerceIn(1L, 240L)
                val childDay = tx.get(statusRef).getLong("consumedEpochDay")?.takeIf { it > 0 }
                val today = childDay ?: java.time.LocalDate.now().toEpochDay()
                val appRef = configRef.collection("apps").document(pkg)
                val app = tx.get(appRef)
                val sameDay = (app.getLong("bonusEpochDay") ?: 0L) == today
                val existing = if (sameDay) (app.getLong("bonusSeconds") ?: 0L) else 0L
                val bonus = (existing + minutes * 60).coerceAtMost(24 * 3600L)
                tx.set(appRef, mapOf("bonusSeconds" to bonus, "bonusEpochDay" to today), SetOptions.merge())
                tx.update(configRef, mapOf("configVersion" to FieldValue.increment(1), "updatedAt" to FieldValue.serverTimestamp()))
                tx.update(reqRef, "status", "APPROVED")
                null
            }.await()
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to approve time request", e)
            Result.failure(e)
        }
    }

    suspend fun denyTimeRequest(familyId: String, requestId: String): Result<Unit> = try {
        firestore.collection("families").document(familyId).collection("requests").document(requestId)
            .update("status", "DENIED").await()
        Result.success(Unit)
    } catch (e: Exception) {
        Log.e(TAG, "Failed to deny time request", e)
        Result.failure(e)
    }
}

/** Parent-side policy for one child app (contract §5.3). */
data class ParentAppPolicy(
    val packageName: String,
    val label: String,
    val enabled: Boolean = true,
    /** null = no daily cap. */
    val dailyLimitSeconds: Int?,
    val cycle: AppRule.UsageCycle?,
    val schedule: AppRule.Schedule?,
    val blockNow: Boolean = false
)

/** Pure parser for the v5 parent rule fields of one apps/{pkg} doc. Invalid values are dropped. */
internal fun parseParentRuleList(data: Map<String, Any?>): List<AppRule> {
    val rules = mutableListOf<AppRule>()
    if (data["blockNow"] == true) rules += AppRule.ImmediateBlock
    val use = (data["cycleUsageSeconds"] as? Number)?.toLong()
    val cool = (data["cycleCooldownSeconds"] as? Number)?.toLong()
    if (use != null && cool != null) {
        val cycle = AppRule.UsageCycle(use * 1000, cool * 1000)
        if (AppRuleValidator.validate(cycle, RuleSource.PARENT).isEmpty()) rules += cycle
    }
    val windows = (data["schedule"] as? List<*>)?.mapNotNull { raw ->
        val m = raw as? Map<*, *> ?: return@mapNotNull null
        val days = (m["days"] as? List<*>)
            ?.mapNotNull { d -> (d as? Number)?.toInt()?.takeIf { it in 1..7 }?.let(DayOfWeek::of) }?.toSet()
        val start = (m["startMinute"] as? Number)?.toInt()
        val end = (m["endMinute"] as? Number)?.toInt()
        if (days.isNullOrEmpty() || start == null || end == null) null else ScheduleWindow(days, start, end)
    }.orEmpty()
    if (windows.isNotEmpty()) {
        val schedule = AppRule.Schedule(windows)
        if (AppRuleValidator.validate(schedule, RuleSource.PARENT).isEmpty()) rules += schedule
    }
    return rules
}
