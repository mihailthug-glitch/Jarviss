package com.kumar.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KumarCallMeshTopologyTest {
    @Test fun buildsOneDeterministicOffererForEveryPeerPair() {
        val roster = listOf(14, 3, 9, 3)
        val pairs = roster.flatMap { self -> KumarCallMeshTopology.pairs(roster, self) }
            .distinctBy { it.key }
            .sortedWith(compareBy<KumarCallMeshTopology.PeerPair> { it.offerer }.thenBy { it.answerer })
        assertEquals(listOf("3:9", "3:14", "9:14"), pairs.map { it.key })
        assertTrue(KumarCallMeshTopology.shouldCreateOffer(3, 9))
        assertFalse(KumarCallMeshTopology.shouldCreateOffer(9, 3))
    }

    @Test fun normalizesRosterAndAlwaysIncludesCurrentUser() {
        assertEquals(listOf(-1, 2, 4, 7), KumarCallMeshTopology.normalizeRoster(listOf(7, 2, 2, -1), 4))
    }

    @Test fun enforcesGroupCallParticipantLimit() {
        val eight = (1..8).toList()
        assertEquals(8, KumarCallMeshTopology.normalizeRoster(eight, 1).size)
        try {
            KumarCallMeshTopology.normalizeRoster((1..9).toList(), 1)
            throw AssertionError("Ожидалось ограничение в 8 участников")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun supportsNegativeJarvissAccountIdsInMeshPairs() {
        assertTrue(KumarCallMeshTopology.shouldCreateOffer(-20, -10))
        assertFalse(KumarCallMeshTopology.shouldCreateOffer(-10, -20))
        assertEquals(listOf("-20:-10"), KumarCallMeshTopology.pairs(listOf(-20, -10), -20).map { it.key })
    }

    @Test fun computesRosterChangesWithoutDuplicateEvents() {
        assertEquals(listOf(5, 8), KumarCallMeshTopology.newlyJoined(listOf(1, 2), listOf(2, 5, 8, 8)))
        assertEquals(listOf(1, 3), KumarCallMeshTopology.departed(listOf(1, 2, 3), listOf(2)))
    }
}
