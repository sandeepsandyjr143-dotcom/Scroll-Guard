package com.scrollguard.protection

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Decides whether device-owner release / uninstall-unblocking may run (DEC04 §7).
 *
 * Arithmetic commitment verification is behavioural friction ONLY and is never an input here.
 *
 *  - Paired child (remote or nearby): always refused on the device. The parent removes the child
 *    from the family (Firestore unpair or the Nearby "unpair" message), which clears the pairing;
 *    only then does the personal rule below apply.
 *  - Personal device with a secure lock screen: requires the device credential (PIN / pattern /
 *    password, or strong biometric) to have been entered in the last [AUTH_WINDOW_SECONDS],
 *    proven by an authentication-bound Android Keystore key rather than a flag the UI could set.
 *  - Personal device without a secure lock screen: there is no stronger local credential than
 *    possession of the device; the caller's explicit confirmation is sufficient.
 *
 * Factory reset and Android's own recovery paths are never affected.
 */
object OwnerReleaseGate {
    private const val TAG = "OwnerReleaseGate"
    private const val KEY_ALIAS = "mm_owner_release_gate_v1"
    const val AUTH_WINDOW_SECONDS = 30

    enum class Decision {
        ALLOWED,
        /** This device is a paired child; the parent must remove it from the family first. */
        REFUSED_PAIRED_CHILD,
        /** A secure lock screen exists but the device credential was not entered recently. */
        REQUIRES_DEVICE_CREDENTIAL
    }

    data class Inputs(
        val pairedChild: Boolean,
        val deviceSecure: Boolean,
        val credentialRecentlyVerified: Boolean
    )

    /** Pure policy, unit-tested. */
    fun decide(i: Inputs): Decision = when {
        i.pairedChild -> Decision.REFUSED_PAIRED_CHILD
        i.deviceSecure && !i.credentialRecentlyVerified -> Decision.REQUIRES_DEVICE_CREDENTIAL
        else -> Decision.ALLOWED
    }

    /** Test seam for the Keystore probe (Robolectric has no auth-bound keystore). */
    @Volatile var credentialProbe: (Context) -> Boolean = ::keystoreCredentialRecent
    @Volatile var pairedChildProbe: (Context) -> Boolean = ::isPairedChild
    @Volatile var deviceSecureProbe: (Context) -> Boolean = { ctx ->
        (ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceSecure ?: false
    }

    fun evaluate(context: Context): Decision {
        val app = context.applicationContext
        val secure = deviceSecureProbe(app)
        return decide(Inputs(
            pairedChild = pairedChildProbe(app),
            deviceSecure = secure,
            credentialRecentlyVerified = secure && credentialProbe(app)
        ))
    }

    fun isPairedChild(context: Context): Boolean {
        val remote = com.scrollguard.ParentalControlState.isPaired &&
            com.scrollguard.ParentalControlState.role == "child"
        val nearby = runCatching { com.scrollguard.nearby.NearbyChild.isPaired(context) }.getOrDefault(false)
        return remote || nearby
    }

    /**
     * Call before launching KeyguardManager.createConfirmDeviceCredentialIntent so that the
     * confirmation unlocks the key. Returns false when the device has no secure lock screen.
     */
    fun prepare(context: Context): Boolean = runCatching { ensureKey(); true }
        .onFailure { Log.w(TAG, "Keystore key unavailable", it) }.getOrDefault(false)

    private fun ensureKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setUserAuthenticationParameters(
                        AUTH_WINDOW_SECONDS,
                        KeyProperties.AUTH_DEVICE_CREDENTIAL or KeyProperties.AUTH_BIOMETRIC_STRONG
                    )
                } else {
                    @Suppress("DEPRECATION") setUserAuthenticationValidityDurationSeconds(AUTH_WINDOW_SECONDS)
                }
            }
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
    }

    /** True only if the Keystore accepts the auth-bound key, i.e. the user authenticated recently. */
    private fun keystoreCredentialRecent(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = try {
        Cipher.getInstance("AES/GCM/NoPadding").init(Cipher.ENCRYPT_MODE, ensureKey())
        true
    } catch (e: UserNotAuthenticatedException) {
        false
    } catch (e: Exception) {
        Log.w(TAG, "Credential probe failed", e); false
    }
}
