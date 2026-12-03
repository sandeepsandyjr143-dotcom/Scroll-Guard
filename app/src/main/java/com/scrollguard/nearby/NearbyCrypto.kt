package com.scrollguard.nearby

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Nearby Family link cryptography (pure JVM, unit-tested). Uses only standard primitives:
 *  - pairing secret: 32 random bytes, shown once as a QR code by the child, never transmitted
 *    over any link;
 *  - per-session keys: HKDF-SHA256(secret, salt = both hello nonces, info = direction) so every
 *    connection uses fresh keys even though the secret is long-lived;
 *  - AES-256-GCM per message with a 96-bit nonce = 4-byte direction tag || 8-byte counter.
 *    Counters start at 1 and must strictly increase: replayed, reordered or reflected frames
 *    fail (the direction tag stops a frame being echoed back to its sender).
 * This is a small, conventional construction, not a novel protocol; it has not had an external
 * security review (see docs) — a recognised library protocol (e.g. Noise) is the upgrade path.
 */
object NearbyCrypto {
    const val SECRET_BYTES = 32
    const val NONCE_BYTES = 16
    private const val GCM_TAG_BITS = 128
    private val rng = SecureRandom()

    fun newSecret(): ByteArray = ByteArray(SECRET_BYTES).also { rng.nextBytes(it) }
    fun newNonce(): ByteArray = ByteArray(NONCE_BYTES).also { rng.nextBytes(it) }

    fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

    /** RFC 5869 HKDF-SHA256. */
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int = 32): ByteArray {
        val prk = hmac(if (salt.isEmpty()) ByteArray(32) else salt, ikm)
        val out = java.io.ByteArrayOutputStream()
        var t = ByteArray(0)
        var i = 1
        while (out.size() < length) {
            t = hmac(prk, t + info + byteArrayOf(i.toByte()))
            out.write(t); i++
        }
        return out.toByteArray().copyOf(length)
    }

    /** Short, non-secret identifier of a pairing (safe to log / advertise). */
    fun pairingId(secret: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest("mm-pairing-id".toByteArray() + secret)
            .take(8).joinToString("") { "%02x".format(it) }

    fun constantTimeEquals(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)

    enum class Direction(val tag: Int) { PARENT_TO_CHILD(0x50324331), CHILD_TO_PARENT(0x43325031) }

    /** Keys for one connection, derived from the pairing secret and both sides' hello nonces. */
    class SessionKeys(private val secret: ByteArray, parentNonce: ByteArray, childNonce: ByteArray) {
        private val salt = parentNonce + childNonce
        val parentToChild = hkdf(secret, salt, "mm-nearby-v1 p2c".toByteArray())
        val childToParent = hkdf(secret, salt, "mm-nearby-v1 c2p".toByteArray())
        /** Proves possession of the secret for this exact handshake (bound to both nonces). */
        fun proof(role: String): ByteArray = hmac(hkdf(secret, salt, "mm-nearby-v1 proof".toByteArray()), role.toByteArray())
    }

    /** One direction of an established session. Not thread-safe; one sender / one receiver. */
    class Channel(private val key: ByteArray, private val direction: Direction) {
        private var sendCounter = 0L
        private var lastReceived = 0L

        fun seal(plaintext: ByteArray): ByteArray {
            val counter = ++sendCounter
            val nonce = nonce(counter)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
            c.updateAAD(aad(counter))
            return ByteBuffer.allocate(8 + plaintext.size + 16).putLong(counter).put(c.doFinal(plaintext)).array()
        }

        /** @throws SecurityException on tampering, wrong key, replay or reordering. */
        fun open(frame: ByteArray): ByteArray {
            if (frame.size < 8 + 16) throw SecurityException("frame too short")
            val buf = ByteBuffer.wrap(frame)
            val counter = buf.long
            if (counter <= lastReceived) throw SecurityException("replayed or reordered frame")
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce(counter)))
            c.updateAAD(aad(counter))
            val plain = try { c.doFinal(frame, 8, frame.size - 8) } catch (e: AEADBadTagException) {
                throw SecurityException("authentication failed")
            }
            lastReceived = counter
            return plain
        }

        private fun nonce(counter: Long) = ByteBuffer.allocate(12).putInt(direction.tag).putLong(counter).array()
        private fun aad(counter: Long) = ByteBuffer.allocate(12).putInt(direction.tag).putLong(counter).array()
    }
}
