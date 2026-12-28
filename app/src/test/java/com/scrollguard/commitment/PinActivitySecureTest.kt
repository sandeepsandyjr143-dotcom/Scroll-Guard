package com.scrollguard.commitment

import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.scrollguard.PinActivity
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Brief P7: the challenge window is FLAG_SECURE for every operation, also after recreation. */
@RunWith(RobolectricTestRunner::class)
class PinActivitySecureTest {
    private val ops = listOf(
        CommitmentOperation.EndFocusSession,
        CommitmentOperation.TurnOffVerification,
        CommitmentOperation.ApplySleepChangeTonight,
        CommitmentOperation.ApplySleepSettings("x", "y")
    )

    private fun secure(a: android.app.Activity) =
        a.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test fun challengeWindowIsSecureForEveryOperation() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        for (op in ops) {
            ActivityScenario.launch<PinActivity>(PinActivity.intentFor(ctx, op)).use { s ->
                s.onActivity { assertTrue("${op.encode()} secure", secure(it)) }
                s.recreate()
                s.onActivity { assertTrue("${op.encode()} secure after recreation", secure(it)) }
            }
        }
    }
}
