package com.kumar.jarvis

import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack

/** A single remote participant connection backed by call-wide shared local media. */
internal class KumarCallMeshPeerConnection(
    private val remoteId: Int,
    media: KumarCallSharedMedia,
    iceServers: List<PeerConnection.IceServer>,
    private val onLocalIce: (Int, IceCandidate) -> Unit,
    private val onRemoteVideo: (Int, VideoTrack) -> Unit,
    private val onState: (Int, PeerConnection.PeerConnectionState) -> Unit,
    private val onError: (Int, String) -> Unit
) : KumarCallMeshCoordinator.Peer {
    @Volatile private var closed = false
    private val peer: PeerConnection = media.createPeerConnection(iceServers, object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {}
        override fun onStandardizedIceConnectionChange(state: PeerConnection.IceConnectionState) {}
        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
            onState(remoteId, state)
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
        override fun onIceCandidate(candidate: IceCandidate) { onLocalIce(remoteId, candidate) }
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
        override fun onAddStream(stream: org.webrtc.MediaStream) {
            stream.videoTracks.firstOrNull()?.let { onRemoteVideo(remoteId, it) }
        }
        override fun onRemoveStream(stream: org.webrtc.MediaStream) {}
        override fun onDataChannel(channel: DataChannel) {}
        override fun onRenegotiationNeeded() {}
        override fun onAddTrack(receiver: RtpReceiver, streams: Array<out org.webrtc.MediaStream>) {
            (receiver.track() as? VideoTrack)?.let { onRemoteVideo(remoteId, it) }
        }
        override fun onTrack(transceiver: org.webrtc.RtpTransceiver) {
            (transceiver.receiver.track() as? VideoTrack)?.let { onRemoteVideo(remoteId, it) }
        }
    })

    override fun createOffer(callback: (String?) -> Unit) {
        createOfferWithConstraints(MediaConstraints(), callback)
    }

    override fun createIceRestartOffer(callback: (String?) -> Unit) {
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
        }
        createOfferWithConstraints(constraints, callback)
    }

    private fun createOfferWithConstraints(constraints: MediaConstraints, callback: (String?) -> Unit) {
        if (closed) { callback(null); return }
        peer.createOffer(observer(callback), constraints)
    }

    override fun createAnswer(callback: (String?) -> Unit) {
        if (closed) { callback(null); return }
        peer.createAnswer(observer(callback), MediaConstraints())
    }

    private fun observer(callback: (String?) -> Unit) = object : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) {
            if (closed) { callback(null); return }
            peer.setLocalDescription(object : SdpObserver {
                override fun onCreateSuccess(desc: SessionDescription) {}
                override fun onSetSuccess() { callback(description.description) }
                override fun onCreateFailure(error: String) { onError(remoteId, error); callback(null) }
                override fun onSetFailure(error: String) { onError(remoteId, error); callback(null) }
            }, description)
        }
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String) { onError(remoteId, error); callback(null) }
        override fun onSetFailure(error: String) { onError(remoteId, error); callback(null) }
    }

    override fun setRemoteDescription(
        type: SessionDescription.Type,
        sdp: String,
        callback: (Boolean) -> Unit
    ) {
        if (closed) { callback(false); return }
        peer.setRemoteDescription(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription) {}
            override fun onSetSuccess() { callback(true) }
            override fun onCreateFailure(error: String) { onError(remoteId, error); callback(false) }
            override fun onSetFailure(error: String) { onError(remoteId, error); callback(false) }
        }, SessionDescription(type, sdp))
    }

    override fun addIce(candidate: IceCandidate) {
        if (!closed) peer.addIceCandidate(candidate)
    }

    override fun close() {
        if (closed) return
        closed = true
        peer.close()
        peer.dispose()
    }
}
