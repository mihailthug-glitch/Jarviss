package com.kumar.jarvis

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.webrtc.IceCandidate
import org.webrtc.SessionDescription

class KumarCallMeshCoordinatorTest {
    private class FakePeer : KumarCallMeshCoordinator.Peer {
        var offers = 0
        var answers = 0
        var restartOffers = 0
        var closed = false
        val remoteIce = mutableListOf<IceCandidate>()
        private var remoteCallback: ((Boolean) -> Unit)? = null
        override fun createOffer(callback: (String?) -> Unit) {
            offers++
            callback("offer-sdp")
        }
        override fun createAnswer(callback: (String?) -> Unit) {
            answers++
            callback("answer-sdp")
        }
        override fun createIceRestartOffer(callback: (String?) -> Unit) {
            restartOffers++
            callback("restart-sdp")
        }
        override fun setRemoteDescription(
            type: SessionDescription.Type,
            sdp: String,
            callback: (Boolean) -> Unit
        ) {
            remoteCallback = callback
            callback(true)
        }
        override fun addIce(candidate: IceCandidate) { remoteIce += candidate }
        override fun close() { closed = true }
    }

    @Test fun onlyLowerAccountIdCreatesOfferAndSignalsAreTargeted() {
        val peers = mutableMapOf<Int, FakePeer>()
        val sent = mutableListOf<Pair<String, JSONObject>>()
        val mesh = KumarCallMeshCoordinator(9, { id -> FakePeer().also { peers[id] = it } }) { kind, data ->
            sent += kind to JSONObject(data.toString())
        }
        mesh.updateRoster(listOf(2, 5, 9))
        assertEquals(2, mesh.peerIds().size)
        assertEquals(0, peers.getValue(2).offers)
        assertEquals(0, peers.getValue(5).offers)
        mesh.close()

        val callerPeers = mutableMapOf<Int, FakePeer>()
        val caller = KumarCallMeshCoordinator(2, { id -> FakePeer().also { callerPeers[id] = it } }) { kind, data ->
            sent += kind to JSONObject(data.toString())
        }
        caller.updateRoster(listOf(2, 5, 9))
        assertEquals(1, callerPeers.getValue(5).offers)
        assertEquals(1, callerPeers.getValue(9).offers)
        assertTrue(sent.filter { it.first == "offer" }.all { it.second.has("to") })
        caller.close()
    }

    @Test fun queuesIceUntilRemoteDescriptionIsAppliedAndClosesDepartedPeers() {
        val peers = mutableMapOf<Int, FakePeer>()
        val mesh = KumarCallMeshCoordinator(10, { id -> FakePeer().also { peers[id] = it } }) { _, _ -> }
        mesh.updateRoster(listOf(10, 11, 12))
        val ice = IceCandidate("0", 0, "candidate:1")
        mesh.onSignal(11, "ice", JSONObject()
            .put("mid", ice.sdpMid).put("mline", ice.sdpMLineIndex).put("candidate", ice.sdp))
        assertTrue(peers.getValue(11).remoteIce.isEmpty())
        mesh.onSignal(11, "offer", JSONObject().put("sdp", "remote-offer"))
        assertEquals(1, peers.getValue(11).remoteIce.size)
        mesh.updateRoster(listOf(10, 12))
        assertTrue(peers.getValue(11).closed)
        mesh.close()
        assertTrue(peers.getValue(12).closed)
    }
    @Test fun onlyOffererCreatesIceRestartAndOtherSideRequestsIt() {
        val offererPeers = mutableMapOf<Int, FakePeer>()
        val sent = mutableListOf<Pair<String, JSONObject>>()
        val offerer = KumarCallMeshCoordinator(2, { id -> FakePeer().also { offererPeers[id] = it } }) { kind, data ->
            sent += kind to JSONObject(data.toString())
        }
        offerer.updateRoster(listOf(2, 5))
        offerer.restartPeer(5)
        offerer.restartPeer(5)
        assertEquals(1, offererPeers.getValue(5).restartOffers)
        assertTrue(sent.any { it.first == "offer" && it.second.optInt("to") == 5 })
        offerer.close()

        val answerer = KumarCallMeshCoordinator(5, { FakePeer() }) { kind, data ->
            sent += kind to JSONObject(data.toString())
        }
        answerer.updateRoster(listOf(2, 5))
        answerer.restartPeer(2)
        answerer.restartPeer(2)
        assertEquals(1, sent.count { it.first == "ice_restart_request" && it.second.optInt("to") == 2 })
        answerer.close()
    }

}
