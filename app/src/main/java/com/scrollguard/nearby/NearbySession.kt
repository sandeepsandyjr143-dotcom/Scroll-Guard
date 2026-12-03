package com.scrollguard.nearby

import android.util.Base64
import org.json.JSONObject
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/** How a nearby link was established (all work without internet service). */
enum class TransportKind { LAN, WIFI_DIRECT, BLUETOOTH, BLE }

/** A bidirectional byte stream between two devices, whatever carried it. */
interface Link : Closeable {
    val kind: TransportKind
    val input: InputStream
    val output: OutputStream
    /** Human-readable peer description for diagnostics (never contains secrets). */
    val description: String
}

/**
 * QR pairing payload shown by the child: `mm1|<pairingSecret b64url>|<familyId>|<childLabel>`.
 * The secret never travels over any network link — only the QR code (camera, in person).
 * Manual entry is supported with the same text.
 */
data class PairingPayload(val secret: ByteArray, val familyId: String, val childLabel: String) {
    fun encode(): String = listOf(
        "mm1",
        Base64.encodeToString(secret, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
        familyId,
        childLabel.replace("|", " ").take(60)
    ).joinToString("|")

    val pairingId: String get() = NearbyCrypto.pairingId(secret)

    override fun equals(other: Any?) = other is PairingPayload && secret.contentEquals(other.secret) &&
        familyId == other.familyId && childLabel == other.childLabel
    override fun hashCode() = secret.contentHashCode() * 31 + familyId.hashCode()

    companion object {
        fun decode(text: String?): PairingPayload? {
            val parts = text?.trim()?.split("|") ?: return null
            if (parts.size != 4 || parts[0] != "mm1") return null
            val secret = runCatching { Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) }
                .getOrNull() ?: return null
            if (secret.size != NearbyCrypto.SECRET_BYTES) return null
            val familyId = parts[2]
            if (familyId.isEmpty() || familyId.length > 64 || !familyId.all { it.isLetterOrDigit() || it == '-' || it == '_' }) return null
            return PairingPayload(secret, familyId, parts[3])
        }
    }
}

/** Length-prefixed frames with a hard size cap (no unbounded allocation from a peer). */
object Framing {
    const val MAX_FRAME = 512 * 1024

    fun write(out: OutputStream, bytes: ByteArray) {
        require(bytes.size <= MAX_FRAME) { "frame too large" }
        val d = DataOutputStream(out)
        d.writeInt(bytes.size); d.write(bytes); d.flush()
    }

    fun read(input: InputStream): ByteArray {
        val d = DataInputStream(input)
        val len = try { d.readInt() } catch (e: EOFException) { throw EOFException("link closed") }
        if (len < 0 || len > MAX_FRAME) throw SecurityException("bad frame length $len")
        return ByteArray(len).also { d.readFully(it) }
    }
}

/**
 * Mutually authenticated, encrypted message session over any [Link].
 *
 * Handshake: parent → `hello{pairingId, nonce}`; child looks the pairing up and replies
 * `hello{nonce}`; both derive [NearbyCrypto.SessionKeys]; each then sends a sealed `auth` proof
 * bound to both nonces. A peer that does not hold the pairing secret cannot produce a valid
 * proof or decrypt anything, and the session is closed before any policy or usage data flows.
 */
class NearbySession private constructor(
    private val link: Link,
    private val send: NearbyCrypto.Channel,
    private val recv: NearbyCrypto.Channel,
    val pairingId: String
) : Closeable {

    val kind: TransportKind get() = link.kind

    @Synchronized
    fun send(message: JSONObject) = Framing.write(link.output, send.seal(message.toString().toByteArray(Charsets.UTF_8)))

    fun receive(): JSONObject = JSONObject(String(recv.open(Framing.read(link.input)), Charsets.UTF_8))

    override fun close() { runCatching { link.close() } }

    companion object {
        private const val VERSION = 1

        private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
        private fun unb64(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP)
        private fun plain(link: Link, o: JSONObject) = Framing.write(link.output, o.toString().toByteArray(Charsets.UTF_8))
        private fun readPlain(link: Link) = JSONObject(String(Framing.read(link.input), Charsets.UTF_8))

        /** Parent side: initiates. Throws SecurityException if the peer is not the paired child. */
        fun asParent(link: Link, secret: ByteArray): NearbySession {
            try {
                val pid = NearbyCrypto.pairingId(secret)
                val pNonce = NearbyCrypto.newNonce()
                plain(link, JSONObject().put("t", "hello").put("v", VERSION).put("role", "parent")
                    .put("pairingId", pid).put("nonce", b64(pNonce)))
                val hello = readPlain(link)
                if (hello.optString("t") != "hello" || hello.optString("role") != "child" ||
                    hello.optInt("v") != VERSION) throw SecurityException("unexpected hello")
                val cNonce = unb64(hello.getString("nonce"))
                if (cNonce.size != NearbyCrypto.NONCE_BYTES) throw SecurityException("bad nonce")
                val keys = NearbyCrypto.SessionKeys(secret, pNonce, cNonce)
                val session = NearbySession(link,
                    NearbyCrypto.Channel(keys.parentToChild, NearbyCrypto.Direction.PARENT_TO_CHILD),
                    NearbyCrypto.Channel(keys.childToParent, NearbyCrypto.Direction.CHILD_TO_PARENT), pid)
                session.send(JSONObject().put("t", "auth").put("proof", b64(keys.proof("parent"))))
                val auth = session.receive()
                if (auth.optString("t") != "auth" ||
                    !NearbyCrypto.constantTimeEquals(unb64(auth.getString("proof")), keys.proof("child"))) {
                    throw SecurityException("child failed authentication")
                }
                return session
            } catch (e: Exception) {
                runCatching { link.close() }
                throw if (e is SecurityException) e else SecurityException("handshake failed: ${e.message}")
            }
        }

        /** Child side: [lookup] returns the secret for a pairingId this device holds, else null. */
        fun asChild(link: Link, lookup: (String) -> ByteArray?): NearbySession {
            try {
                val hello = readPlain(link)
                if (hello.optString("t") != "hello" || hello.optString("role") != "parent" ||
                    hello.optInt("v") != VERSION) throw SecurityException("unexpected hello")
                val pid = hello.getString("pairingId")
                val secret = lookup(pid) ?: throw SecurityException("unknown pairing")
                val pNonce = unb64(hello.getString("nonce"))
                if (pNonce.size != NearbyCrypto.NONCE_BYTES) throw SecurityException("bad nonce")
                val cNonce = NearbyCrypto.newNonce()
                plain(link, JSONObject().put("t", "hello").put("v", VERSION).put("role", "child").put("nonce", b64(cNonce)))
                val keys = NearbyCrypto.SessionKeys(secret, pNonce, cNonce)
                val session = NearbySession(link,
                    NearbyCrypto.Channel(keys.childToParent, NearbyCrypto.Direction.CHILD_TO_PARENT),
                    NearbyCrypto.Channel(keys.parentToChild, NearbyCrypto.Direction.PARENT_TO_CHILD), pid)
                val auth = session.receive()
                if (auth.optString("t") != "auth" ||
                    !NearbyCrypto.constantTimeEquals(unb64(auth.getString("proof")), keys.proof("parent"))) {
                    throw SecurityException("parent failed authentication")
                }
                session.send(JSONObject().put("t", "auth").put("proof", b64(keys.proof("child"))))
                return session
            } catch (e: Exception) {
                runCatching { link.close() }
                throw if (e is SecurityException) e else SecurityException("handshake failed: ${e.message}")
            }
        }
    }
}
