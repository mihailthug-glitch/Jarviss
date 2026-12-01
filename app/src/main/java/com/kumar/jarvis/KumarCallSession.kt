package com.kumar.jarvis

import android.content.Context
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack

/**
 * Owns one complete local WebRTC media session.
 *
 * MessengerView talks to this boundary instead of owning PeerConnection resources directly.
 * The class intentionally has no Activity/View references so it can be transferred to
 * KumarCallService in the next lifecycle refactor without changing signalling consumers.
 */
class KumarCallSession(
    context: Context,
    iceServers: List<PeerConnection.IceServer>,
    onLocalIce: (IceCandidate) -> Unit,
    onRemoteVideo: (VideoTrack) -> Unit,
    onState: (PeerConnection.PeerConnectionState) -> Unit,
    onError: (String) -> Unit
) {
    @Volatile private var localIceListener: ((IceCandidate) -> Unit)? = onLocalIce
    private val media = KumarCallEngine(
        context = context,
        iceServers = iceServers,
        onLocalIce = { candidate -> localIceListener?.invoke(candidate) },
        onRemoteVideo = onRemoteVideo,
        onState = onState,
        onError = onError
    )
    private var closed = false

    val eglContext get() = media.eglContext
    val localVideoTrack get() = media.localVideoTrack
    val isMicrophoneEnabled get() = !closed && media.isMicrophoneEnabled
    val isCameraEnabled get() = !closed && media.isCameraEnabled
    val isAdaptiveVideoEnabled get() = !closed && media.isAdaptiveVideoEnabled
    val networkDiagnostics get() = if (closed) "СЕТЬ • ЗВОНОК ЗАВЕРШЁН" else media.currentNetworkDiagnostics

    /** Rebinds ICE delivery to the foreground service after the session is adopted. */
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
        media.close()
    }
}
