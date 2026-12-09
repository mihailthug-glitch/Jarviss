package com.kumar.jarvis

import org.json.JSONObject
import org.webrtc.IceCandidate
import org.webrtc.SessionDescription
import java.util.ArrayDeque

/**
 * Signalling coordinator for a mesh call. It deliberately depends on a small Peer
 * interface so negotiation ordering can be tested without Android/WebRTC devices.
 * A production Peer adapter must use the shared local-media factory.
 */
internal class KumarCallMeshCoordinator(
    private val selfId: Int,
    private val peerFactory: (Int) -> Peer,
    private val sendSignal: (kind: String, data: JSONObject) -> Unit
) {
    interface Peer {
        fun createOffer(callback: (String?) -> Unit)
        fun createAnswer(callback: (String?) -> Unit)
        fun createIceRestartOffer(callback: (String?) -> Unit) { createOffer(callback) }
        fun setRemoteDescription(type: SessionDescription.Type, sdp: String, callback: (Boolean) -> Unit)
        fun addIce(candidate: IceCandidate)
        fun close()
    }

    private data class Link(
        val peer: Peer,
        val pendingIce: ArrayDeque<IceCandidate> = ArrayDeque(),
        var remoteSdpReady: Boolean = false,
        var offerStarted: Boolean = false,
        var lastRestartAt: Long = 0L
    )

    private val links = linkedMapOf<Int, Link>()
    private var closed = false

    @Synchronized
    fun updateRoster(roster: Collection<Int>) {
        check(!closed)
        require(selfId != 0) { "Некорректный ID участника" }
        val members = (roster.asSequence().filter { it != 0 }.plus(selfId).distinct().sorted().toList())
        require(members.size in 1..KumarCallMeshTopology.MAX_PARTICIPANTS) {
            "Групповой звонок поддерживает до ${KumarCallMeshTopology.MAX_PARTICIPANTS} участников"
        }
        val wanted = members.filter { it != selfId }.toSet()
        (links.keys - wanted).toList().forEach { id ->
            links.remove(id)?.peer?.close()
        }
        wanted.sorted().forEach { id ->
            if (id !in links) links[id] = Link(peerFactory(id))
        }
        wanted.sorted().filter { KumarCallMeshTopology.shouldCreateOffer(selfId, it) }
            .forEach(::startOffer)
    }

    @Synchronized
    fun onSignal(from: Int, kind: String, data: JSONObject) {
        if (closed || from <= 0 || from == selfId) return
        val link = links[from] ?: run {
            // A join notification can race a targeted SDP packet. Create only a known,
            // positive peer link; the server already authenticates group membership.
            Link(peerFactory(from)).also { links[from] = it }
        }
        when (kind) {
            "offer" -> {
                link.remoteSdpReady = false
                link.peer.setRemoteDescription(SessionDescription.Type.OFFER, data.optString("sdp")) { ok ->
                    if (!ok) return@setRemoteDescription
                    synchronized(this) {
                        if (closed || links[from] !== link) return@synchronized
                        link.remoteSdpReady = true
                        drainIce(link)
                        link.peer.createAnswer { answer ->
                            if (answer != null) sendTo(from, "answer", JSONObject().put("sdp", answer))
                        }
                    }
                }
            }
            "answer" -> {
                link.peer.setRemoteDescription(SessionDescription.Type.ANSWER, data.optString("sdp")) { ok ->
                    if (!ok) return@setRemoteDescription
                    synchronized(this) {
                        if (closed || links[from] !== link) return@synchronized
                        link.remoteSdpReady = true
                        drainIce(link)
                    }
                }
            }
            "ice_restart_request" -> {
                if (KumarCallMeshTopology.shouldCreateOffer(selfId, from)) startIceRestart(from, link)
            }
            "ice" -> {
                val candidate = IceCandidate(
                    data.optString("mid"),
                    data.optInt("mline"),
                    data.optString("candidate")
                )
                if (link.remoteSdpReady) link.peer.addIce(candidate)
                else if (link.pendingIce.size < 512) link.pendingIce.addLast(candidate)
            }
        }
    }

    @Synchronized
    fun onLocalIce(peerId: Int, candidate: IceCandidate) {
        if (closed || peerId !in links) return
        sendTo(peerId, "ice", JSONObject()
            .put("candidate", candidate.sdp)
            .put("mid", candidate.sdpMid)
            .put("mline", candidate.sdpMLineIndex))
    }

    @Synchronized
    fun restartPeer(remoteId: Int) {
        if (closed) return
        val link = links[remoteId] ?: return
        if (KumarCallMeshTopology.shouldCreateOffer(selfId, remoteId)) {
            startIceRestart(remoteId, link)
        } else {
            val now = (System.nanoTime() / 1_000_000L)
            if (link.lastRestartAt != 0L && now - link.lastRestartAt < 5000L) return
            link.lastRestartAt = now
            sendTo(remoteId, "ice_restart_request", JSONObject())
        }
    }

    @Synchronized
    fun restartAll() {
        links.keys.toList().forEach(::restartPeer)
    }

    @Synchronized
    fun peerIds(): List<Int> = links.keys.sorted()

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        links.values.forEach { it.peer.close() }
        links.clear()
    }

    private fun startOffer(peerId: Int) {
        val link = links[peerId] ?: return
        if (link.offerStarted) return
        link.offerStarted = true
        link.peer.createOffer { offer ->
            if (offer == null) {
                synchronized(this) { if (links[peerId] === link) link.offerStarted = false }
            } else {
                sendTo(peerId, "offer", JSONObject().put("sdp", offer))
            }
        }
    }

    private fun startIceRestart(peerId: Int, link: Link) {
        val now = (System.nanoTime() / 1_000_000L)
        if (link.lastRestartAt != 0L && now - link.lastRestartAt < 5000L) return
        link.lastRestartAt = now
        link.remoteSdpReady = false
        link.peer.createIceRestartOffer { offer ->
            if (offer != null && !closed && links[peerId] === link) {
                sendTo(peerId, "offer", JSONObject().put("sdp", offer))
            }
        }
    }

    private fun drainIce(link: Link) {
        while (link.pendingIce.isNotEmpty()) link.peer.addIce(link.pendingIce.removeFirst())
    }

    private fun sendTo(peerId: Int, kind: String, data: JSONObject) {
        data.put("to", peerId)
        sendSignal(kind, data)
    }
}
