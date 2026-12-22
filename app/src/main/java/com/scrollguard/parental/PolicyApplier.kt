package com.scrollguard.parental

import android.content.Context
import android.util.Log
import com.scrollguard.ParentalControlState
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.data.parental.ParentalAppRestriction
import com.scrollguard.data.rules.AppRuleEntity
import com.scrollguard.data.rules.RuleMapper
import com.scrollguard.engine.RuleSource
import com.scrollguard.engine.SourcedRule
import androidx.room.withTransaction
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Transport-neutral parent policy. Every transport — Firestore (Remote Family) and the nearby
 * links (LAN / hotspot / Bluetooth) — delivers exactly this shape, and [PolicyApplier] is the only
 * code that turns it into enforcement state. One authoritative model, one restriction engine.
 *
 * [apps] entries use the same field names as Firestore `config/current/apps/{pkg}` documents
 * (validated by firestore.rules `validAppPolicy`), keyed by package name.
 */
data class PolicySnapshot(
    val familyId: String,
    val globalEnabled: Boolean,
    /** Monotonic per family; the child never applies a lower version than it already holds. */
    val configVersion: Long,
    val parentBound: Boolean,
    val parentUid: String?,
    val apps: Map<String, Map<String, Any?>>
)

object PolicyApplier {
    private const val TAG = "PolicyApplier"

    /** Every transport (Firestore, LAN, Bluetooth) applies through here, one at a time. */
    private val applyMutex = Mutex()

    sealed class Outcome {
        object Applied : Outcome()
        /** Same version already applied: nothing changed (duplicate delivery). */
        object Duplicate : Outcome()
        /** Older than what this device holds: ignored (stale delivery / out-of-order transport). */
        object Stale : Outcome()
        object WrongFamily : Outcome()
        object NotPaired : Outcome()
    }

    /** Pure version gate, unit-tested. Equal versions re-apply idempotently only when [force]. */
    fun gate(snapshot: PolicySnapshot, localFamilyId: String?, localVersion: Long, force: Boolean): Outcome? = when {
        localFamilyId == null -> Outcome.NotPaired
        snapshot.familyId != localFamilyId -> Outcome.WrongFamily
        snapshot.configVersion < localVersion -> Outcome.Stale
        snapshot.configVersion == localVersion && !force -> Outcome.Duplicate
        else -> null
    }

    /**
     * Applies [snapshot] to Room + in-memory parental state. [force] re-applies an equal version
     * (Firestore pulls do this so bonus/day fields written without a version bump still land).
     */
    suspend fun apply(context: Context, snapshot: PolicySnapshot, force: Boolean = false): Outcome = applyMutex.withLock {
        applyLocked(context, snapshot, force)
    }

    /**
     * DEC22 §8A: the version gate, config/version write, restriction merge (usage counters are
     * preserved by applyPulledConfig) and parent-rule replacement commit in ONE Room transaction,
     * serialized by [applyMutex]. A failure rolls back everything, so the stored configVersion
     * can never claim a policy whose rules did not land, and two transports delivering at once
     * cannot both pass the gate. Applied is returned only after commit (durable acknowledgement);
     * retrying the same snapshot is then a Duplicate.
     */
    private suspend fun applyLocked(context: Context, snapshot: PolicySnapshot, force: Boolean): Outcome {
        val db = ScrollGuardDatabase.getDatabase(context)
        val dao = db.parentalDao()

        val today = ParentalControlState.todayProvider()
        val nowWall = System.currentTimeMillis()
        val committed = db.withTransaction {
            val config = dao.getConfig() ?: return@withTransaction Outcome.NotPaired
            gate(snapshot, config.familyId, config.configVersion, force)?.let { return@withTransaction it }
            val parentRules = mutableListOf<AppRuleEntity>()
            val restrictions = snapshot.apps.map { (packageName, d) ->
                val enabled = d["enabled"] as? Boolean ?: true
                val label = d["label"] as? String ?: packageName
                if (enabled) {
                    parseParentRuleList(d).forEach { rule ->
                        parentRules += RuleMapper.toEntity(packageName, label, SourcedRule(RuleSource.PARENT, rule), nowWall)
                    }
                }
                ParentalAppRestriction(
                    packageName = packageName,
                    appName = label,
                    enabled = enabled,
                    allowanceSeconds = (d["allowanceSeconds"] as? Number)?.toInt() ?: 3600,
                    consumedSeconds = 0L, // placeholders: applyPulledConfig merges atomically against Room
                    consumedEpochDay = today,
                    bonusSeconds = (d["bonusSeconds"] as? Number)?.toInt()?.coerceIn(0, 24 * 3600) ?: 0,
                    bonusEpochDay = (d["bonusEpochDay"] as? Number)?.toLong() ?: 0L,
                    dailyLimitEnabled = d["dailyLimitEnabled"] as? Boolean ?: true
                )
            }

            val updated = config.copy(
                isPaired = snapshot.parentBound,
                parentUid = snapshot.parentUid ?: config.parentUid,
                globalEnabled = snapshot.globalEnabled,
                configVersion = snapshot.configVersion,
                lastSyncedAt = nowWall
            )
            dao.upsertConfig(updated)
            dao.applyPulledConfig(restrictions, today)
            db.ruleDao().replaceParentRules(if (snapshot.parentBound) parentRules else emptyList())
            updated
        }
        if (committed is Outcome) return committed
        val updated = committed as com.scrollguard.data.parental.ParentalConfig
        ParentalControlState.lastSuccessfulSyncWallMs = nowWall
        ParentalControlState.refreshFromSync(updated, dao.getAllRestrictions())
        Log.i(TAG, "Policy applied: v${snapshot.configVersion}, apps=${snapshot.apps.size}, enabled=${snapshot.globalEnabled}")
        return Outcome.Applied
    }
}
