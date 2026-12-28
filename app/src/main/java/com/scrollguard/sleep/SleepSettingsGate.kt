package com.scrollguard.sleep

import android.content.Context
import com.scrollguard.commitment.CommitmentOperation
import com.scrollguard.commitment.CommitmentSettings
import com.scrollguard.ui.sleep.SleepPreferencesStore
import com.scrollguard.ui.sleep.SleepScheduleConfig
import java.util.BitSet

/**
 * The ONE Sleep weakening gate (hardening brief §7–§8), in the domain layer so every entry point
 * (Sleep screen switch, Save, future widgets) goes through the same decision.
 *
 * With commitment verification on, a save that weakens the saved Sleep settings is NOT persisted.
 * The exact proposed settings travel inside [CommitmentOperation.ApplySleepSettings] together with
 * a fingerprint of the settings they replace; only a completed ten-question challenge plus the
 * final confirmation writes them, atomically, and only if the saved settings still match that
 * fingerprint (a stale approval is refused). Cancel, abandonment or process death leave the saved
 * settings — and Sleep's ON state — untouched.
 *
 * Weakening = any of: turning Sleep off; any previously protected minute of the week no longer
 * protected (earlier wake-up, later bedtime, removed day, shortened schedule); more free time;
 * any newly always-allowed app; less morning protection. Bedtime-reminder changes never weaken.
 */
object SleepSettingsGate {

    // ── Pure decision ──────────────────────────────────────────────────────────────────────

    fun weakens(old: SleepScheduleConfig, new: SleepScheduleConfig): Boolean {
        if (!old.enabled) return false // nothing was protected
        if (!new.enabled) return true
        if (new.freeTimeAllowanceMin > old.freeTimeAllowanceMin) return true
        if (!old.extraAllowedPackages.containsAll(new.extraAllowedPackages)) return true
        if (new.morningProtectionMin < old.morningProtectionMin) return true
        val before = protectedMinutes(old)
        before.andNot(protectedMinutes(new))
        return !before.isEmpty
    }

    private const val WEEK = 7 * 1440

    /** Minutes of the week (Mon 00:00 = 0) inside the Sleep window. Overnight windows wrap. */
    fun protectedMinutes(c: SleepScheduleConfig): BitSet {
        val out = BitSet(WEEK)
        if (!c.enabled) return out
        val length = ((c.wakeMinutes - c.bedtimeMinutes) % 1440 + 1440) % 1440
        if (length == 0) return out
        for (day in c.activeDays) {
            if (day !in 1..7) continue
            val start = (day - 1) * 1440 + c.bedtimeMinutes
            for (m in 0 until length) out.set((start + m) % WEEK)
        }
        return out
    }

    /** Stable fingerprint of everything [weakens] compares (stale-approval check). */
    fun fingerprint(c: SleepScheduleConfig): String = listOf(
        c.enabled, c.bedtimeMinutes, c.wakeMinutes, c.activeDays.sorted().joinToString(","),
        c.freeTimeAllowanceMin, c.morningProtectionMin, c.extraAllowedPackages.sorted().joinToString(",")
    ).joinToString(";").hashCode().toUInt().toString(16)

    // ── Codec for the operation payload (plain text; JVM-testable) ────────────────────────

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
    private fun dec(s: String) = java.net.URLDecoder.decode(s, "UTF-8")

    fun encode(c: SleepScheduleConfig): String = listOf(
        c.enabled.toString(), c.bedtimeMinutes.toString(), c.wakeMinutes.toString(),
        c.activeDays.sorted().joinToString(","), c.freeTimeAllowanceMin.toString(),
        c.bedtimeReminderMinBefore.toString(), c.morningProtectionMin.toString(),
        c.extraAllowedPackages.sorted().joinToString(",") { enc(it) }
    ).joinToString("~")

    fun decode(s: String): SleepScheduleConfig? = runCatching {
        val p = s.split('~')
        require(p.size == 8)
        SleepScheduleConfig(
            enabled = p[0].toBooleanStrict(),
            bedtimeMinutes = p[1].toInt().also { require(it in 0..1439) },
            wakeMinutes = p[2].toInt().also { require(it in 0..1439) },
            activeDays = p[3].split(',').filter { it.isNotEmpty() }.map { it.toInt() }.toSet(),
            freeTimeAllowanceMin = p[4].toInt(),
            bedtimeReminderMinBefore = p[5].toInt(),
            morningProtectionMin = p[6].toInt(),
            extraAllowedPackages = p[7].split(',').filter { it.isNotEmpty() }.map(::dec).toSet()
        )
    }.getOrNull()

    // ── Android entry points ──────────────────────────────────────────────────────────────

    sealed class SaveResult {
        object Saved : SaveResult()
        object Invalid : SaveResult()
        object Failed : SaveResult()
        /** Not saved: complete the challenge for [operation] to apply exactly these settings. */
        data class NeedsVerification(val operation: CommitmentOperation.ApplySleepSettings) : SaveResult()
    }

    /** The only way Sleep settings are saved from the UI. */
    fun save(context: Context, proposed: SleepScheduleConfig): SaveResult {
        if (!proposed.isValid()) return SaveResult.Invalid
        val current = SleepPreferencesStore.load(context)
        val merged = proposed.copy(onboardingSeen = current.onboardingSeen || proposed.onboardingSeen)
        if (CommitmentSettings.isEnabled(context) && weakens(current, merged)) {
            return SaveResult.NeedsVerification(
                CommitmentOperation.ApplySleepSettings(encode(merged), fingerprint(current)))
        }
        return if (persist(context, merged)) SaveResult.Saved else SaveResult.Failed
    }

    /** Whether [op] still needs verification (the saved settings may have changed meanwhile). */
    fun stillRequired(context: Context, op: CommitmentOperation.ApplySleepSettings): Boolean {
        val proposed = decode(op.encodedSettings) ?: return false
        val current = SleepPreferencesStore.load(context)
        return CommitmentSettings.isEnabled(context) && weakens(current, proposed)
    }

    sealed class ApplyResult {
        object Applied : ApplyResult()
        /** The saved settings changed after the challenge started: nothing applied. */
        object Stale : ApplyResult()
        object Invalid : ApplyResult()
        object Failed : ApplyResult()
    }

    enum class ApplyDecision { APPLY, ALREADY_APPLIED, STALE }

    /** Pure: the saved settings already equal the approved ones (a recovered re-run), still equal
     *  the ones the challenge started from, or changed to something else meanwhile. */
    fun applyDecision(current: SleepScheduleConfig, proposed: SleepScheduleConfig, baseFingerprint: String): ApplyDecision = when {
        encode(current) == encode(proposed) -> ApplyDecision.ALREADY_APPLIED
        fingerprint(current) == baseFingerprint -> ApplyDecision.APPLY
        else -> ApplyDecision.STALE
    }

    /** Verified apply (CommitmentRepository, after AUTHORIZED + claim): atomic and idempotent. */
    @Synchronized
    fun applyVerified(context: Context, op: CommitmentOperation.ApplySleepSettings): ApplyResult {
        val proposed = decode(op.encodedSettings)?.takeIf { it.isValid() } ?: return ApplyResult.Invalid
        val current = SleepPreferencesStore.load(context)
        when (applyDecision(current, proposed, op.baseFingerprint)) {
            ApplyDecision.ALREADY_APPLIED -> {
                // Re-run after a process death between persisting and journaling: finish idempotently.
                SleepModeController.applyVerifiedChange()
                return ApplyResult.Applied
            }
            ApplyDecision.STALE -> return ApplyResult.Stale
            ApplyDecision.APPLY -> Unit
        }
        if (!persist(context, proposed.copy(onboardingSeen = current.onboardingSeen))) return ApplyResult.Failed
        // Verified: tonight follows the new settings too (not only from the next night).
        SleepModeController.applyVerifiedChange()
        return ApplyResult.Applied
    }

    private fun persist(context: Context, c: SleepScheduleConfig): Boolean {
        val ok = SleepPreferencesStore.save(context, c)
        // SleepModeController's preference listener reloads the schedule and reschedules the
        // bedtime reminder; refresh() makes this pass see it immediately.
        if (ok) SleepModeController.refresh()
        return ok
    }
}
