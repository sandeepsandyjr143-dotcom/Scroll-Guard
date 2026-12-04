package com.scrollguard.nearby

import com.scrollguard.nearby.FamilyLinkMode.HYBRID
import com.scrollguard.nearby.FamilyLinkMode.NEARBY_ONLY
import com.scrollguard.nearby.FamilyLinkMode.REMOTE
import com.scrollguard.nearby.TransportKind.BLUETOOTH
import com.scrollguard.nearby.TransportKind.LAN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePlannerTest {
    @Test fun nearbyOnlyNeverFallsBackToFirebase() {
        assertEquals(listOf(Route.Nearby(LAN), Route.Nearby(BLUETOOTH)), RoutePlanner.plan(NEARBY_ONLY, true, setOf(BLUETOOTH, LAN)))
        assertTrue(RoutePlanner.plan(NEARBY_ONLY, true, emptySet()).isEmpty())
    }

    @Test fun hybridUsesFirebaseOnlyWhenAuthorizedAndAfterLocal() {
        assertEquals(listOf(Route.Nearby(LAN)), RoutePlanner.plan(HYBRID, false, setOf(LAN)))
        assertEquals(listOf(Route.Nearby(LAN), Route.Remote), RoutePlanner.plan(HYBRID, true, setOf(LAN)))
        assertEquals(listOf(Route.Remote), RoutePlanner.plan(HYBRID, true, emptySet()))
    }

    @Test fun manualSelectionIsHonouredExactly() {
        assertEquals(listOf(Route.Nearby(BLUETOOTH)), RoutePlanner.plan(HYBRID, true, setOf(LAN, BLUETOOTH), manual = BLUETOOTH))
        assertTrue("unavailable manual choice is not silently replaced",
            RoutePlanner.plan(HYBRID, true, setOf(LAN), manual = BLUETOOTH).isEmpty())
    }

    @Test fun unimplementedTransportsAreNeverPlanned() {
        val all = TransportKind.values().toSet()
        assertEquals(listOf(Route.Nearby(LAN), Route.Nearby(BLUETOOTH)), RoutePlanner.plan(NEARBY_ONLY, false, all))
        assertTrue(RoutePlanner.plan(NEARBY_ONLY, false, all, manual = TransportKind.WIFI_DIRECT).isEmpty())
        assertTrue(RoutePlanner.plan(NEARBY_ONLY, false, all, manual = TransportKind.BLE).isEmpty())
    }

    @Test fun remoteModeUsesFirebase() {
        assertEquals(listOf(Route.Remote), RoutePlanner.plan(REMOTE, false, setOf(LAN)))
    }
}
