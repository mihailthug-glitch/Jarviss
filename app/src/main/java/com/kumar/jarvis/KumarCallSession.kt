package com.kumar.jarvis

import android.content.Context
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack

/** Owns one WebRTC media session and allows its lifecycle callbacks to move to the foreground service. */
class KumarCallSession(
    context: Context,
    iceServers: List<PeerConnection.IceServer>,
    onLocalIce: (IceCandidate) -> Unit,
    onRemoteVideo: (VideoTrack) -> Unit,
    onState: (PeerConnection.PeerConnectionState) -> Unit,
    onError: (String) -> Unit
) {
    @Volatile private var localIceListener: ((IceCandidate) -> Unit)? = onLocalIce
    @Volatile private var remoteVideoListener: ((VideoTrack) -> Unit)? = onRemoteVideo
    @Volatile private var stateListener: ((PeerConnection.PeerConnectionState) -> Unit)? = onState
    @Volatile private var errorListener: ((String) -> Unit)? = onError
    @Volatile var currentPeerState: PeerConnection.PeerConnectionState = PeerConnection.PeerConnectionState.NEW
        private set

    private val media = KumarCallEngine(
        context = context,
        iceServers = iceServers,
        onLocalIce = { candidate -> localIceListener?.invoke(candidate) },
        onRemoteVideo = { track -> remoteVideoListener?.invoke(track) },
        onState = { state ->
            currentPeerState = state
            stateListener?.invoke(state)
        },
        onError = { message -> errorListener?.invoke(message) }
    )
    @Volatile private var closed = false

    val eglContext get() = media.eglContext
    val localVideoTrack get() = media.localVideoTrack
    val isMicrophoneEnabled get() = !closed && media.isMicrophoneEnabled
    val isCameraEnabled get() = !closed && media.isCameraEnabled
    val isAdaptiveVideoEnabled get() = !closed && media.isAdaptiveVideoEnabled
    val networkDiagnostics get() = if (closed) "СЕТЬ • ЗВОНОК ЗАВЕРШЁН" else media.currentNetworkDiagnostics

    /** Rebind callbacks when a session created by MessengerView is adopted by KumarCallService. */
    fun setEventListeners(
        onRemoteVideo: ((VideoTrack) -> Unit)?,
        onState: ((PeerConnection.PeerConnectionState) -> Unit)?,
        onError: ((String) -> Unit)?
    ) {
        remoteVideoListener = onRemoteVideo
        stateListener = onState
        errorListener = onError
    }

    fun setLocalIceListener(listener: ((IceCandidate) -> Unit)?) {
        localIceListener = listener
    }

    fun setAdaptiveVideoEnabled(enabled: Boolean): Boolean {
        if (closed) return false
        return media.setAdaptiveVideoEnabled(enabled)
    }

    fun cycleVideoQuality(): String = if (closed) "" else media.cycleVideoQuality()
    fun setMicrophoneEnabled(enabled: Boolean) { if (!closed) media.setMicrophoneEnabled(enabled) }
    fun setCameraEnabled(enabled: Boolean) { if (!closed) media.setCameraEnabled(enabled) }
    fun switchCamera() { if (!closed) media.switchCamera() }
    fun createOffer(callback: (SessionDescription?) -> Unit) {
        if (closed) callback(null) else media.createOffer(callback)
    }
    fun createIceRestartOffer(callback: (SessionDescription?) -> Unit) {
        if (closed) callback(null) else media.createIceRestartOffer(callback)
    }
    fun createAnswer(callback: (SessionDescription?) -> Unit) {
        if (closed) callback(null) else media.createAnswer(callback)
    }
    fun setRemoteDescription(type: SessionDescription.Type, sdp: String, callback: (Boolean) -> Unit) {
        if (closed) callback(false) else media.setRemoteDescription(type, sdp, callback)
    }
    fun addRemoteIce(candidate: IceCandidate) { if (!closed) media.addRemoteIce(candidate) }

    fun close() {
        if (closed) return
        closed = true
        localIceListener = null
        remoteVideoListener = null
        stateListener = null
        errorListener = null
        media.close()
    }
}
