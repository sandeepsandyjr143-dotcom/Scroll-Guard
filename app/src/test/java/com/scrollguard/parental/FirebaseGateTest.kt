package com.scrollguard.parental

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.FirebaseApp
import com.scrollguard.nearby.FamilyLinkMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** DEC04 §8: Firebase is not started at process start; background remote traffic follows the mode. */
@RunWith(RobolectricTestRunner::class)
class FirebaseGateTest {
    @Test fun modePolicy() {
        assertTrue(FirebaseGate.policy(FamilyLinkMode.REMOTE, false))
        assertFalse(FirebaseGate.policy(FamilyLinkMode.HYBRID, false))
        assertTrue(FirebaseGate.policy(FamilyLinkMode.HYBRID, true))
        assertFalse(FirebaseGate.policy(FamilyLinkMode.NEARBY_ONLY, true))
    }

    @Test fun applicationStartDoesNotInitializeFirebase() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertTrue("FirebaseInitProvider must be removed", FirebaseApp.getApps(ctx).isEmpty())
    }
}
