package com.kumar.jarvis

/**
 * Deterministic topology rules for the Kumar group-call mesh.
 *
 * A mesh with N members has N*(N-1)/2 directed peer relationships, but exactly
 * one side of each pair creates the offer. Keeping this rule independent from
 * UI and WebRTC makes roster changes and negotiation ownership testable.
 */
internal object KumarCallMeshTopology {
    const val MAX_PARTICIPANTS = 8

    data class PeerPair(val offerer: Int, val answerer: Int) {
        init {
            require(offerer != answerer)
            require(offerer < answerer)
        }

        val key: String get() = "$offerer:$answerer"
    }

    fun normalizeRoster(ids: Collection<Int>, selfId: Int): List<Int> {
        require(selfId != 0) { "Некорректный ID участника" }
        val roster = ids.asSequence()
            .filter { it != 0 }
            .plus(selfId)
            .distinct()
            .sorted()
            .toList()
        require(roster.size in 2..MAX_PARTICIPANTS) {
            "Групповой звонок поддерживает от 2 до $MAX_PARTICIPANTS участников"
        }
        return roster
    }

    fun pairs(roster: Collection<Int>, selfId: Int): List<PeerPair> {
        val members = normalizeRoster(roster, selfId)
        return members.asSequence()
            .filter { it != selfId }
            .map { remoteId ->
                if (selfId < remoteId) PeerPair(selfId, remoteId)
                else PeerPair(remoteId, selfId)
            }
            .distinctBy { it.key }
            .sortedWith(compareBy<PeerPair> { it.offerer }.thenBy { it.answerer })
            .toList()
    }

    fun shouldCreateOffer(selfId: Int, remoteId: Int): Boolean =
        selfId != 0 && remoteId != 0 && selfId < remoteId

    fun newlyJoined(previous: Collection<Int>, current: Collection<Int>): List<Int> =
        current.asSequence().filter { it != 0 }.distinct().filterNot { it in previous }.sorted().toList()

    fun departed(previous: Collection<Int>, current: Collection<Int>): List<Int> =
        previous.asSequence().filter { it != 0 }.distinct().filterNot { it in current }.sorted().toList()
}
