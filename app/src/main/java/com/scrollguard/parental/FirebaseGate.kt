package com.scrollguard.parental

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.scrollguard.nearby.FamilyLinkMode
import com.scrollguard.nearby.FamilyLinkStore

/**
 * Single entry point to Firebase (DEC04 §8).
 *
 * FirebaseInitProvider is removed from the merged manifest, so Firebase is NOT initialized at
 * process start. It is initialized lazily, the first time a Remote-Family code path asks for Auth
 * or Firestore through this object. Personal Mode never reaches those paths.
 *
 * [remoteAllowed] is the mode policy for automatic/background remote traffic:
 *  - REMOTE: allowed.
 *  - HYBRID: only when the parent explicitly authorized remote fallback.
 *  - NEARBY_ONLY: never.
 * Explicit user actions that are inherently remote (parent sign-in, creating a remote pairing)
 * call [firestore]/[auth] directly; background and child-side paths must check [remoteAllowed].
 */
object FirebaseGate {
    @Volatile private var app: Context? = null

    /** Called from Application.onCreate; stores the application context only (no Firebase work). */
    fun install(context: Context) { app = context.applicationContext }

    fun remoteAllowed(context: Context): Boolean = policy(
        FamilyLinkStore.mode(context), FamilyLinkStore.remoteFallbackAuthorized(context)
    )

    /** Pure policy, unit-tested. */
    fun policy(mode: FamilyLinkMode, remoteFallbackAuthorized: Boolean): Boolean = when (mode) {
        FamilyLinkMode.REMOTE -> true
        FamilyLinkMode.HYBRID -> remoteFallbackAuthorized
        FamilyLinkMode.NEARBY_ONLY -> false
    }

    @Synchronized
    private fun ensure(): FirebaseApp {
        val ctx = checkNotNull(app) { "FirebaseGate.install() was not called" }
        return FirebaseApp.getApps(ctx).firstOrNull() ?: checkNotNull(FirebaseApp.initializeApp(ctx)) {
            "Firebase configuration missing"
        }
    }

    fun firestore(): FirebaseFirestore = FirebaseFirestore.getInstance(ensure())
    fun auth(): FirebaseAuth = FirebaseAuth.getInstance(ensure())

    /** True once something has initialized Firebase in this process (diagnostics/tests). */
    fun isInitialized(context: Context): Boolean = FirebaseApp.getApps(context).isNotEmpty()
}
