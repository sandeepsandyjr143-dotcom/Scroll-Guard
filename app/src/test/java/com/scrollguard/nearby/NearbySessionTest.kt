package com.scrollguard.nearby

import com.scrollguard.parental.PolicyApplier
import com.scrollguard.parental.PolicySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Real TCP loopback sockets — the same byte path the LAN / hotspot transport uses. */
@RunWith(RobolectricTestRunner::class)
class NearbySessionTest {
    private val secret = NearbyCrypto.newSecret()
    private val pool = Executors.newCachedThreadPool()

    private class SocketLink(private val s: Socket) : Link {
        override val kind = TransportKind.LAN
        override val input get() = s.getInputStream()
        override val output get() = s.getOutputStream()
        override val description = "loopback"
        override fun close() = s.close()
    }

    /** Runs [child] on an accepted loopback connection and [parent] on the client side. */
    private fun <T> connect(child: (Link) -> Unit, parent: (Link) -> T): T {
        ServerSocket(0).use { server ->
            server.soTimeout = 5000
            val f = pool.submit { server.accept().use { s -> s.soTimeout = 5000; runCatching { child(SocketLink(s)) } } }
            val r = Socket("127.0.0.1", server.localPort).use { s -> s.soTimeout = 5000; parent(SocketLink(s)) }
            f.get(5, TimeUnit.SECONDS)
            return r
        }
    }

    // ── Pairing payload ──────────────────────────────────────────────

    @Test fun pairingPayloadRoundTripAndValidation() {
        val p = PairingPayload(secret, "fam-123", "Alex's phone")
        assertEquals(p, PairingPayload.decode(p.encode()))
        assertNull(PairingPayload.decode("mm1|short|fam|x"))
        assertNull(PairingPayload.decode("mm2|" + p.encode().substringAfter("|")))
        assertNull(PairingPayload.decode(p.encode().replace("fam-123", "../etc")))
        assertNull(PairingPayload.decode(null))
    }

    // ── Handshake ────────────────────────────────────────────────────

    @Test fun pairedDevicesAuthenticateAndExchangeEncryptedMessages() {
        val got = connect(
            child = { link ->
                val s = NearbySession.asChild(link) { pid -> if (pid == NearbyCrypto.pairingId(secret)) secret else null }
                s.send(org.json.JSONObject().put("t", "echo").put("v", s.receive().getString("v")))
            },
            parent = { link ->
                val s = NearbySession.asParent(link, secret)
                s.send(org.json.JSONObject().put("t", "ping").put("v", "hi"))
                s.receive().getString("v")
            })
        assertEquals("hi", got)
    }

    @Test fun unpairedDeviceIsRejectedBeforeAnyData() {
        var childAccepted = false
        try {
            connect(
                child = { link -> NearbySession.asChild(link) { secret }; childAccepted = true },
                parent = { link -> NearbySession.asParent(link, NearbyCrypto.newSecret()) })
            fail("attacker session must not authenticate")
        } catch (e: SecurityException) { /* expected */ }
        assertTrue("child must not accept an unauthenticated parent", !childAccepted)
    }

    @Test fun unknownPairingIdRejectedByChild() {
        try {
            connect(child = { link -> NearbySession.asChild(link) { null } },
                parent = { link -> NearbySession.asParent(link, secret) })
            fail("expected rejection")
        } catch (e: SecurityException) { /* expected */ }
    }

    // ── Exchange idempotency ─────────────────────────────────────────

    private class FakeChild : ChildEndpoint {
        var version = 0L
        var applied = 0
        val bonusGrants = HashMap<String, Int>()
        var unpaired = false
        val requests = mutableListOf(TimeRequest("r1", "com.yt", 15, 1L))
        override fun applyPolicy(p: PolicySnapshot): PolicyApplier.Outcome =
            PolicyApplier.gate(p, "fam", version, force = false) ?: run { version = p.configVersion; applied++; PolicyApplier.Outcome.Applied }
        override fun appliedVersion() = version
        override fun usage() = UsageReport(100, mapOf("com.yt" to 600L), mapOf(99L to mapOf("com.yt" to 1200L)), true, 5L)
        override fun pendingRequests() = requests.toList()
        override fun onDecisions(ds: List<TimeDecision>) {
            ds.forEach { d -> if (bonusGrants.putIfAbsent(d.id, d.minutes) == null) requests.removeAll { it.id == d.id } }
        }
        override fun onUnpaired() { unpaired = true }
    }

    private class FakeParent(var version: Long) : ParentEndpoint {
        var lastState: NearbyProtocol.ChildState? = null
        val undelivered = mutableListOf(TimeDecision("r1", true, 15))
        var unpairNow = false
        var unpairDelivered = false
        override fun policy() = if (unpairNow) null else
            PolicySnapshot("fam", true, version, true, null, mapOf("com.yt" to mapOf("enabled" to true, "allowanceSeconds" to 1800L)))
        override fun onChildState(state: NearbyProtocol.ChildState, transport: TransportKind) { lastState = state }
        override fun decisionsToDeliver() = undelivered.toList()
        override fun onDecisionsAcknowledged(ids: List<String>) { undelivered.removeAll { it.id in ids } }
        override fun onUnpairDelivered() { unpairDelivered = true }
    }

    private fun exchange(child: FakeChild, parent: FakeParent) = connect(
        child = { link -> NearbyExchange.runChild(NearbySession.asChild(link) { secret }, child) },
        parent = { link -> NearbyExchange.runParent(NearbySession.asParent(link, secret), parent) })

    @Test fun policyUsageAndDecisionFlow_isIdempotentAcrossRetries() {
        val child = FakeChild(); val parent = FakeParent(version = 3)
        val st = exchange(child, parent)!!
        assertEquals(3L, child.version)
        assertEquals(600L, st.usage.consumedSeconds["com.yt"])
        assertEquals(1200L, st.usage.history[99L]!!["com.yt"])
        assertEquals(listOf("r1"), st.requests.map { it.id })
        assertEquals(mapOf("r1" to 15), child.bonusGrants)
        assertTrue("acknowledged decisions are not re-sent", parent.undelivered.isEmpty())

        // Retry with the same version and a re-delivered decision: nothing applied twice.
        parent.undelivered += TimeDecision("r1", true, 15)
        val st2 = exchange(child, parent)!!
        assertEquals("Duplicate", st2.outcome)
        assertEquals(1, child.applied)
        assertEquals(mapOf("r1" to 15), child.bonusGrants)
    }

    @Test fun staleSnapshotFromAnotherTransportIsIgnored() {
        val child = FakeChild().apply { version = 7 }
        val st = exchange(child, FakeParent(version = 5))!!
        assertEquals("Stale", st.outcome)
        assertEquals(7L, child.version)
    }

    @Test fun unpairIsDeliveredAndConfirmed() {
        val child = FakeChild(); val parent = FakeParent(1).apply { unpairNow = true }
        assertNull(exchange(child, parent))
        assertTrue(child.unpaired)
        assertTrue(parent.unpairDelivered)
    }

    @Test fun versionGate() {
        val p = PolicySnapshot("fam", true, 5, true, null, emptyMap())
        assertNull(PolicyApplier.gate(p, "fam", 4, false))
        assertEquals(PolicyApplier.Outcome.Duplicate, PolicyApplier.gate(p, "fam", 5, false))
        assertNull(PolicyApplier.gate(p, "fam", 5, true))
        assertEquals(PolicyApplier.Outcome.Stale, PolicyApplier.gate(p, "fam", 6, true))
        assertEquals(PolicyApplier.Outcome.WrongFamily, PolicyApplier.gate(p, "other", 0, true))
        assertEquals(PolicyApplier.Outcome.NotPaired, PolicyApplier.gate(p, null, 0, true))
    }
}
