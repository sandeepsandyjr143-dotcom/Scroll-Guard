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

/** DEC04 §10/§11: End Session without arithmetic by default; membership changes cannot silently
 *  weaken a running session; ending never touches anything but the personal session. */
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
    }

    private fun startSession() {
        FocusSessionController.setMember(ctx, chrome, true)
        TimerState.start(ctx)
    }

    @Test fun endRequest_defaultIsConfirmOnly_noArithmetic() {
        startSession()
        assertTrue(FocusSessionController.requestEnd(ctx) is EndRequest.ConfirmOnly)
        assertEquals(EndResult.Ended, FocusSessionController.end(ctx, Authorization.CONFIRMED))
        assertFalse(TimerState.isRunning())
    }

    @Test fun endKeepsSessionAppListAndIsIdempotent() {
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
