package com.scrollguard.session

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.scrollguard.TimerState
import com.scrollguard.commitment.CommitmentSettings
import com.scrollguard.session.FocusSessionController.Authorization
import com.scrollguard.session.FocusSessionController.EndRequest
import com.scrollguard.session.FocusSessionController.EndResult
import com.scrollguard.session.FocusSessionController.MembershipResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** DEC04 §10/§11 + owner's 1.0 brief §6: a fresh install makes no silent choice (the Focus start
 *  prompt asks); a user who chose the challenge must pass it to end early; a user who
 *  explicitly chose ordinary limits ends a session with a plain confirmation (no questions). Membership
 *  changes cannot silently weaken a running session; ending touches only the personal session. */
@RunWith(RobolectricTestRunner::class)
class FocusSessionControllerTest {
    private lateinit var ctx: Context
    private val chrome = "com.android.chrome"

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences("sg_state", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("mm_commitment", Context.MODE_PRIVATE).edit().clear().commit()
        TimerState.phase = TimerState.Phase.IDLE
        TimerState.monitoredApps.clear()
        TimerState.save(ctx)
        // Shared Room singleton: personal rules left by other test classes would (correctly) keep
        // verification from being switched off.
        kotlinx.coroutines.runBlocking {
            com.scrollguard.data.ScrollGuardDatabase.getDatabase(ctx).ruleDao()
                .deleteAllForSource(com.scrollguard.engine.RuleSource.PERSONAL.name)
        }
    }

    /** An explicit user choice of "Off (No Verification)", stored like the Settings row does. */
    private fun chooseOff() = assertTrue(CommitmentSettings.setEnabled(ctx, false))

    @Test fun chosenVerificationGuardsEndingEarly() {
        assertFalse("fresh install: no silent enrolment", CommitmentSettings.isEnabled(ctx))
        assertFalse(CommitmentSettings.hasExplicitChoice(ctx))
        assertEquals(CommitmentSettings.ChangeResult.Changed, CommitmentSettings.setMode(ctx, CommitmentSettings.Mode.ARITHMETIC))
        assertTrue(CommitmentSettings.hasExplicitChoice(ctx))
        startSession()
        assertTrue(FocusSessionController.requestEnd(ctx) is EndRequest.RequiresCommitment)
        assertEquals(EndResult.NotAuthorized, FocusSessionController.end(ctx, Authorization.CONFIRMED))
        assertTrue(TimerState.isRunning())
    }

    private fun startSession() {
        FocusSessionController.setMember(ctx, chrome, true)
        TimerState.start(ctx)
    }

    @Test fun endRequest_explicitOffIsConfirmOnly_noArithmetic() {
        chooseOff()
        startSession()
        assertTrue(FocusSessionController.requestEnd(ctx) is EndRequest.ConfirmOnly)
        assertEquals(EndResult.Ended, FocusSessionController.end(ctx, Authorization.CONFIRMED))
        assertFalse(TimerState.isRunning())
    }

    @Test fun endKeepsSessionAppListAndIsIdempotent() {
        chooseOff()
        startSession()
        FocusSessionController.end(ctx, Authorization.CONFIRMED)
        assertTrue(chrome in TimerState.monitoredApps)
        assertEquals(EndResult.NotRunning, FocusSessionController.end(ctx, Authorization.CONFIRMED))
    }

    @Test fun notRunning() {
        assertEquals(EndRequest.NotRunning, FocusSessionController.requestEnd(ctx))
    }

    @Test fun commitmentOptIn_requiresCompletedChallenge() {
        assertTrue(CommitmentSettings.setEnabled(ctx, true))
        startSession()
        assertTrue(FocusSessionController.requestEnd(ctx) is EndRequest.RequiresCommitment)
        assertEquals(EndResult.NotAuthorized, FocusSessionController.end(ctx, Authorization.CONFIRMED))
        assertTrue(TimerState.isRunning())
        assertEquals(EndResult.Ended, FocusSessionController.end(ctx, Authorization.COMMITMENT_COMPLETED))
    }

    @Test fun commitmentCannotBeSwitchedOffDuringASession() {
        CommitmentSettings.setEnabled(ctx, true)
        startSession()
        assertFalse(CommitmentSettings.setEnabled(ctx, false))
        assertTrue(CommitmentSettings.isEnabled(ctx))
        FocusSessionController.end(ctx, Authorization.COMMITMENT_COMPLETED)
        assertTrue(CommitmentSettings.setEnabled(ctx, false))
    }

    @Test fun removingAppFromRunningSessionNeedsConfirmation_addingNeverDoes() {
        chooseOff()
        startSession()
        assertEquals(MembershipResult.RequiresConfirmation, FocusSessionController.setMember(ctx, chrome, false))
        assertTrue(chrome in TimerState.monitoredApps)
        assertEquals(MembershipResult.Saved, FocusSessionController.setMember(ctx, "com.instagram.android", true))
        assertEquals(MembershipResult.Saved, FocusSessionController.setMember(ctx, chrome, false, force = true))
        assertFalse(chrome in TimerState.monitoredApps)
    }

    @Test fun removingWithCommitmentOptInNeedsChallenge() {
        CommitmentSettings.setEnabled(ctx, true)
        startSession()
        assertEquals(MembershipResult.RequiresCommitment, FocusSessionController.setMember(ctx, chrome, false))
    }

    @Test fun removingWhileIdleIsImmediateAndPersisted() {
        FocusSessionController.setMember(ctx, chrome, true)
        assertEquals(MembershipResult.Saved, FocusSessionController.setMember(ctx, chrome, false))
        TimerState.monitoredApps.clear()
        TimerState.load(ctx)
        assertFalse(chrome in TimerState.monitoredApps)
        assertFalse(chrome in FocusSessionController.members.value)
    }
}
