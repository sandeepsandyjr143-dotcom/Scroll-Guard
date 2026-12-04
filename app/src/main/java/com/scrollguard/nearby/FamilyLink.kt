package com.scrollguard.nearby

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * How a family communicates. Chosen by the parent at pairing; stored on both devices.
 *  - NEARBY_ONLY: LAN / hotspot / Bluetooth only. Firebase is NEVER used, not even as fallback.
 *  - REMOTE: today's Firebase flow (Auth + Firestore).
 *  - HYBRID: nearby first; Firebase only when the parent explicitly allowed remote fallback.
 */
enum class FamilyLinkMode { NEARBY_ONLY, REMOTE, HYBRID }

sealed class Route {
    data class Nearby(val kind: TransportKind) : Route()
    object Remote : Route()
}

/**
 * Pure route planning (unit-tested). Automatic selection prefers local links — no internet, no
 * Firebase reads/writes/cost — in order of throughput and reach; a manual choice is honoured
 * exactly (no silent substitution). Remote is appended only when the family mode permits it.
 */
object RoutePlanner {
    /**
     * Transports with a working implementation (NearbyTransports.kt). WIFI_DIRECT and BLE remain
     * enum values only so stored preferences still decode; they are never planned, offered or
     * reported as operational until implemented (DEC04 §11).
     */
    val IMPLEMENTED = setOf(TransportKind.LAN, TransportKind.BLUETOOTH)
    val AUTO_ORDER = listOf(TransportKind.LAN, TransportKind.BLUETOOTH)

    fun plan(
        mode: FamilyLinkMode,
        remoteFallbackAuthorized: Boolean,
        available: Set<TransportKind>,
        manual: TransportKind? = null
    ): List<Route> {
        if (mode == FamilyLinkMode.REMOTE) return listOf(Route.Remote)
        val usable = available intersect IMPLEMENTED
        val nearby = if (manual != null) listOfNotNull(manual.takeIf { it in usable }?.let { Route.Nearby(it) })
            else AUTO_ORDER.filter { it in usable }.map { Route.Nearby(it) }
        val remote = mode == FamilyLinkMode.HYBRID && remoteFallbackAuthorized && manual == null
        return nearby + if (remote) listOf(Route.Remote) else emptyList()
    }
}

/**
 * Wraps nearby pairing secrets with a non-exportable AES-GCM key held in the Android Keystore,
 * so the raw secret is never stored in plain text in app storage or backups.
 */
object SecretBox {
    private const val ALIAS = "mm_nearby_wrap_v1"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }

    fun wrap(plain: ByteArray): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(c.doFinal(plain), Base64.NO_WRAP)
    }

    fun unwrap(wrapped: String): ByteArray? = runCatching {
        val (iv, ct) = wrapped.split(":").let { Base64.decode(it[0], Base64.NO_WRAP) to Base64.decode(it[1], Base64.NO_WRAP) }
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }.doFinal(ct)
    }.getOrNull()
}

/** Family link settings shared by both roles (SharedPreferences; secrets only via [SecretBox]). */
object FamilyLinkStore {
    private const val PREFS = "mm_family_link"

    fun mode(context: Context): FamilyLinkMode = runCatching {
        FamilyLinkMode.valueOf(prefs(context).getString("mode", null)!!)
    }.getOrDefault(FamilyLinkMode.REMOTE)

    fun setMode(context: Context, mode: FamilyLinkMode, remoteFallbackAuthorized: Boolean) {
        prefs(context).edit().putString("mode", mode.name).putBoolean("remoteFallback", remoteFallbackAuthorized).apply()
    }

    fun remoteFallbackAuthorized(context: Context) = prefs(context).getBoolean("remoteFallback", false)

    fun manualTransport(context: Context): TransportKind? =
        prefs(context).getString("manual", null)?.let { runCatching { TransportKind.valueOf(it) }.getOrNull() }

    fun setManualTransport(context: Context, kind: TransportKind?) {
        prefs(context).edit().putString("manual", kind?.name).apply()
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
