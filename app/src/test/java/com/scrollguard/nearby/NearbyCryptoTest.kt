package com.scrollguard.nearby

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.fail
import org.junit.Test

class NearbyCryptoTest {
    private val secret = ByteArray(32) { it.toByte() }
    private val pn = ByteArray(16) { 1 }
    private val cn = ByteArray(16) { 2 }

    private fun pair(): Pair<NearbyCrypto.Channel, NearbyCrypto.Channel> {
        val k = NearbyCrypto.SessionKeys(secret, pn, cn)
        return NearbyCrypto.Channel(k.parentToChild, NearbyCrypto.Direction.PARENT_TO_CHILD) to
            NearbyCrypto.Channel(k.parentToChild, NearbyCrypto.Direction.PARENT_TO_CHILD)
    }

    private fun expectSecurity(block: () -> Unit) {
        try { block(); fail("expected SecurityException") } catch (e: SecurityException) { /* ok */ }
    }

    @Test fun hkdfMatchesRfc5869TestCase1() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = ByteArray(13) { it.toByte() }
        val info = ByteArray(10) { (0xf0 + it).toByte() }
        val okm = NearbyCrypto.hkdf(ikm, salt, info, 42).joinToString("") { "%02x".format(it) }
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", okm)
    }

    @Test fun roundTrip() {
        val (s, r) = pair()
        assertArrayEquals("hello".toByteArray(), r.open(s.seal("hello".toByteArray())))
        assertArrayEquals("again".toByteArray(), r.open(s.seal("again".toByteArray())))
    }

    @Test fun tamperedFrameRejected() {
        val (s, r) = pair()
        val f = s.seal("policy".toByteArray()); f[f.size - 1] = (f[f.size - 1].toInt() xor 1).toByte()
        expectSecurity { r.open(f) }
    }

    @Test fun replayAndReorderRejected() {
        val (s, r) = pair()
        val f1 = s.seal("1".toByteArray()); val f2 = s.seal("2".toByteArray())
        r.open(f2)
        expectSecurity { r.open(f1) } // reordered
        expectSecurity { r.open(f2) } // replayed
    }

    @Test fun wrongSecretOrReflectedFrameRejected() {
        val k = NearbyCrypto.SessionKeys(secret, pn, cn)
        val other = NearbyCrypto.SessionKeys(ByteArray(32) { 9 }, pn, cn)
        val f = NearbyCrypto.Channel(k.parentToChild, NearbyCrypto.Direction.PARENT_TO_CHILD).seal("x".toByteArray())
        expectSecurity { NearbyCrypto.Channel(other.parentToChild, NearbyCrypto.Direction.PARENT_TO_CHILD).open(f) }
        // A parent->child frame echoed back as child->parent fails (different key and direction).
        expectSecurity { NearbyCrypto.Channel(k.childToParent, NearbyCrypto.Direction.CHILD_TO_PARENT).open(f) }
    }

    @Test fun keysDifferPerSessionAndDirection() {
        val a = NearbyCrypto.SessionKeys(secret, pn, cn)
        val b = NearbyCrypto.SessionKeys(secret, pn, ByteArray(16) { 3 })
        assertNotEquals(a.parentToChild.toList(), b.parentToChild.toList())
        assertNotEquals(a.parentToChild.toList(), a.childToParent.toList())
    }
}
