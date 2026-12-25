package com.kumar.jarvis

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.RTCStatsCollectorCallback
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

/**
 * Native WebRTC media core for Kumar Calls.
 * Signalling is deliberately injected through callbacks so it can use the authenticated
 * Messenger WebSocket rather than exposing credentials in SDP/ICE URLs.
 */
class KumarCallEngine(
    context: Context,
    iceServers: List<PeerConnection.IceServer>,
    private val onLocalIce: (IceCandidate) -> Unit,
    private val onRemoteVideo: (VideoTrack) -> Unit,
    private val onState: (PeerConnection.PeerConnectionState) -> Unit,
    private val onError: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private val egl = EglBase.create()
    private val factory: PeerConnectionFactory
    private val audioSource: AudioSource
    private val audioTrack: AudioTrack
    private val videoSource: VideoSource
    private val videoTrack: VideoTrack
    private val camera: CameraVideoCapturer?
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private val peer: PeerConnection
    private var cameraEnabled = false
    private var frontCamera = true
    private var videoQuality = VideoQuality.BALANCED
    private var videoSender: org.webrtc.RtpSender? = null
    private val statsHandler = Handler(Looper.getMainLooper())
    private var adaptiveEnabled = true
    private var lowNetworkSamples = 0
    private var goodNetworkSamples = 0
    private var measuredAvailableBps = 0.0
    @Volatile private var statsRequestInFlight = false
    private var lastDiagnosticsLogAt = 0L
    @Volatile private var networkDiagnostics = "СЕТЬ • СБОР ДАННЫХ"
    private val statsTask = object : Runnable {
        override fun run() {
            if (closed) return
            collectNetworkStats()
            statsHandler.postDelayed(this, 3000L)
        }
    }
    @Volatile private var closed = false

    /** Camera problems used to vanish silently (null handler): report them so the user sees why there is no video. */
    private val cameraEvents = object : CameraVideoCapturer.CameraEventsHandler {
        override fun onCameraError(errorDescription: String?) {
            Log.w("KumarCall", "camera error: $errorDescription")
            onError("Камера: ${errorDescription ?: "ошибка"}")
        }
        override fun onCameraDisconnected() {
            Log.w("KumarCall", "camera disconnected")
            onError("Камера отключилась")
        }
        override fun onCameraFreezed(errorDescription: String?) {
            Log.w("KumarCall", "camera froze: $errorDescription")
            onError("Камера зависла")
        }
        override fun onCameraOpening(cameraName: String?) { Log.i("KumarCall", "camera opening: $cameraName") }
        override fun onFirstFrameAvailable() { Log.i("KumarCall", "camera first frame") }
        override fun onCameraClosed() { Log.i("KumarCall", "camera closed") }
    }

    val eglContext get() = egl.eglBaseContext
    val localVideoTrack get() = videoTrack
    val isMicrophoneEnabled get() = audioTrack.enabled()
    val isCameraEnabled get() = cameraEnabled
    val currentVideoQuality get() = videoQuality.label
    val currentNetworkDiagnostics get() = networkDiagnostics

    init {
        synchronized(KumarCallEngine::class.java) {
            if (!initialized) {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(appContext)
                        .setEnableInternalTracer(false)
                        .createInitializationOptions()
                )
                initialized = true
            }
        }
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(org.webrtc.DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(org.webrtc.DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
        val audioConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googTypingNoiseDetection", "true"))
        }
        audioSource = factory.createAudioSource(audioConstraints)
        audioTrack = factory.createAudioTrack("kumar-audio", audioSource)
        videoSource = factory.createVideoSource(false)
        videoTrack = factory.createVideoTrack("kumar-video", videoSource)
        videoTrack.setEnabled(false)
        camera = createCamera()
        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        }
        peer = factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {}
            override fun onStandardizedIceConnectionChange(state: PeerConnection.IceConnectionState) {}
            override fun onConnectionChange(state: PeerConnection.PeerConnectionState) { onState(state) }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
            override fun onIceCandidate(candidate: IceCandidate) { onLocalIce(candidate) }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
            override fun onAddStream(stream: org.webrtc.MediaStream) {
                stream.videoTracks.firstOrNull()?.let(onRemoteVideo)
            }
            override fun onRemoveStream(stream: org.webrtc.MediaStream) {}
            override fun onDataChannel(channel: DataChannel) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver, streams: Array<out org.webrtc.MediaStream>) {
                (receiver.track() as? VideoTrack)?.let(onRemoteVideo)
            }
            override fun onTrack(transceiver: org.webrtc.RtpTransceiver) {
                (transceiver.receiver.track() as? VideoTrack)?.let(onRemoteVideo)
            }
        }) ?: throw IllegalStateException("Не удалось создать WebRTC-соединение")
        peer.addTrack(audioTrack, listOf("kumar-media"))
        videoSender = peer.addTrack(videoTrack, listOf("kumar-media"))
        applyVideoQuality()
        statsHandler.post(statsTask)
    }

    private fun createCamera(): CameraVideoCapturer? {
        val enumerator = Camera2Enumerator(appContext)
        val name = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
            ?: enumerator.deviceNames.firstOrNull()
            ?: return null
        frontCamera = enumerator.isFrontFacing(name)
        return enumerator.createCapturer(name, cameraEvents)
    }

    enum class VideoQuality(val label: String, val bitrate: Int, val fps: Int, val scale: Double) {
        DATA_SAVER("ЭКОНОМ", 350000, 15, 2.0),
        BALANCED("БАЛАНС", 900000, 24, 1.0),
        HIGH("ВЫСОКОЕ", 1800000, 30, 1.0)
    }

    val isAdaptiveVideoEnabled get() = adaptiveEnabled

    fun setAdaptiveVideoEnabled(enabled: Boolean): Boolean {
        adaptiveEnabled = enabled
        lowNetworkSamples = 0
        goodNetworkSamples = 0
        applyVideoQuality()
        return adaptiveEnabled
    }

    private fun collectNetworkStats() {
        if (closed || statsRequestInFlight) return
        statsRequestInFlight = true
        try {
            peer.getStats(object : RTCStatsCollectorCallback {
                override fun onStatsDelivered(report: org.webrtc.RTCStatsReport) {
                    statsRequestInFlight = false
                    var available = 0.0
                    var rtt = 0.0
                    var loss = 0.0
                    var hasLossSample = false
                    var hasSucceededPair = false
                    var jitter = 0.0
                    var localCandidateId = ""
                    var remoteCandidateId = ""
                    val stats = report.statsMap.values
                    stats.forEach { stat ->
                        val values = stat.members
                        if (stat.type == "candidate-pair" && values["state"]?.toString() == "succeeded") {
                            hasSucceededPair = true
                            if (values["nominated"]?.toString() == "true" || localCandidateId.isBlank()) {
                                localCandidateId = values["localCandidateId"]?.toString().orEmpty()
                                remoteCandidateId = values["remoteCandidateId"]?.toString().orEmpty()
                            }
                            val outgoing = values["availableOutgoingBitrate"]?.toString()?.toDoubleOrNull() ?: 0.0
                            if (outgoing > available) available = outgoing
                            val sampleRtt = values["currentRoundTripTime"]?.toString()?.toDoubleOrNull() ?: 0.0
                            if (sampleRtt > 0.0 && (rtt == 0.0 || sampleRtt < rtt)) rtt = sampleRtt
                        }
                        if (stat.type == "inbound-rtp") {
                            val sampleJitter = values["jitter"]?.toString()?.toDoubleOrNull() ?: 0.0
                            if (sampleJitter > jitter) jitter = sampleJitter
                        }
                        if (stat.type == "remote-inbound-rtp") {
                            val sampleLoss = values["fractionLost"]?.toString()?.toDoubleOrNull()
                            if (sampleLoss != null) {
                                hasLossSample = true
                                loss = maxOf(loss, sampleLoss)
                            }
                        }
                    }
                    val candidateTypes = stats.filter { it.type == "local-candidate" || it.type == "remote-candidate" }
                        .associate { it.id to it.members["candidateType"]?.toString().orEmpty() }
                    val localType = candidateTypes[localCandidateId].orEmpty()
                    val remoteType = candidateTypes[remoteCandidateId].orEmpty()
                    statsHandler.post {
                        if (closed) return@post
                        val now = android.os.SystemClock.elapsedRealtime()
                        val path = localType.ifBlank { "?" } + " → " + remoteType.ifBlank { "?" }
                        val quality = when {
                            !hasSucceededPair -> "ПОДКЛЮЧЕНИЕ"
                            (rtt > 0.35) || loss > 0.08 || jitter > 0.05 || (available > 0 && available < 250000.0) -> "СЛАБАЯ"
                            (rtt > 0.18) || loss > 0.025 || jitter > 0.03 || (available > 0 && available < 700000.0) -> "СРЕДНЯЯ"
                            else -> "ХОРОШАЯ"
                        }
                        networkDiagnostics = if (!hasSucceededPair) {
                            "СЕТЬ • $quality"
                        } else {
                            "СЕТЬ • $quality • $path | RTT ${(rtt * 1000).toInt()} мс | ПОТЕРИ ${String.format(java.util.Locale.US, "%.1f", loss * 100)}% | JITTER ${(jitter * 1000).toInt()} мс | ${(available / 1000).toInt()} Кбит/с"
                        }
                        if (now - lastDiagnosticsLogAt >= 15000L) {
                            lastDiagnosticsLogAt = now
                            val path = localType.ifBlank { "unknown" } + ">" + remoteType.ifBlank { "unknown" }
                            val line = "ice=" + (if (hasSucceededPair) "connected" else "checking") + " path=" + path + " rttMs=" + (rtt * 1000).toInt() + " lossPct=" + String.format(java.util.Locale.US, "%.1f", loss * 100) + " jitterMs=" + (jitter * 1000).toInt() + " bitrateKbps=" + (available / 1000).toInt()
                            Log.i("KumarCallNet", line)
                        }
                        if (!adaptiveEnabled || !cameraEnabled) return@post
                        measuredAvailableBps = available
                        val poor = (available > 0.0 && available < 650000.0) ||
                            (rtt > 0.35) || loss > 0.08
                        // Missing stats are not evidence of a healthy network. Upgrade only
                        // after the selected ICE pair reports usable bitrate, RTT and low loss.
                        val healthy = hasSucceededPair && hasLossSample && available >= 1500000.0 &&
                            rtt > 0.0 && rtt < 0.18 && loss < 0.025
                        if (poor) {
                            lowNetworkSamples++
                            goodNetworkSamples = 0
                        } else if (healthy) {
                            goodNetworkSamples++
                            lowNetworkSamples = 0
                        } else {
                            lowNetworkSamples = 0
                            goodNetworkSamples = 0
                        }
                        if (lowNetworkSamples >= 2 && videoQuality != VideoQuality.DATA_SAVER) {
                            videoQuality = VideoQuality.DATA_SAVER
                            applyVideoQuality()
                            lowNetworkSamples = 0
                        } else if (goodNetworkSamples >= 3 && videoQuality != VideoQuality.HIGH) {
                            videoQuality = if (videoQuality == VideoQuality.DATA_SAVER) VideoQuality.BALANCED else VideoQuality.HIGH
                            applyVideoQuality()
                            goodNetworkSamples = 0
                        }
                    }
                }
            })
        } catch (_: Exception) {
            statsRequestInFlight = false
        }
    }

    fun cycleVideoQuality(): String {
        videoQuality = when (videoQuality) {
            VideoQuality.DATA_SAVER -> VideoQuality.BALANCED
            VideoQuality.BALANCED -> VideoQuality.HIGH
            VideoQuality.HIGH -> VideoQuality.DATA_SAVER
        }
        applyVideoQuality()
        return videoQuality.label
    }

    private fun applyVideoQuality() {
        val sender = videoSender ?: return
        try {
            val parameters = sender.parameters
            parameters.encodings.forEach { encoding ->
                val networkCap = if (adaptiveEnabled && measuredAvailableBps > 0) (measuredAvailableBps * 0.75).toInt() else videoQuality.bitrate
                encoding.maxBitrateBps = minOf(videoQuality.bitrate, networkCap.coerceAtLeast(150000))
                encoding.maxFramerate = videoQuality.fps
                encoding.scaleResolutionDownBy = videoQuality.scale
            }
            sender.parameters = parameters
        } catch (error: Exception) {
            onError("Не удалось изменить качество видео")
        }
    }

    fun setMicrophoneEnabled(enabled: Boolean) {
        check(!closed)
        audioTrack.setEnabled(enabled)
    }

    fun setCameraEnabled(enabled: Boolean) {
        check(!closed)
        if (enabled == cameraEnabled) return
        val capturer = camera
        if (enabled) {
            if (capturer == null) {
                onError("Камера на устройстве не найдена.")
                return
            }
            val helper = SurfaceTextureHelper.create("KumarCamera", egl.eglBaseContext)
            surfaceTextureHelper = helper
            try {
                capturer.initialize(helper, appContext, videoSource.capturerObserver)
                capturer.startCapture(960, 540, 24)
                cameraEnabled = true
                videoTrack.setEnabled(true)
            } catch (e: Exception) {
                try { capturer.stopCapture() } catch (_: Exception) {}
                helper.dispose()
                surfaceTextureHelper = null
                videoTrack.setEnabled(false)
                cameraEnabled = false
                onError("Не удалось включить камеру: ${e.message ?: "ошибка"}")
            }
        } else {
            try { capturer?.stopCapture() } catch (_: Exception) {}
            videoTrack.setEnabled(false)
            cameraEnabled = false
            surfaceTextureHelper?.dispose()
            surfaceTextureHelper = null
        }
    }

    fun switchCamera() {
        val capturer = camera ?: return
        if (capturer is CameraVideoCapturer) {
            capturer.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
                override fun onCameraSwitchDone(isFrontCamera: Boolean) { frontCamera = isFrontCamera }
                override fun onCameraSwitchError(errorDescription: String) { onError(errorDescription) }
            })
        }
    }

    fun createOffer(callback: (SessionDescription?) -> Unit) {
        peer.createOffer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription) {
                peer.setLocalDescription(simpleObserver(callback, desc), desc)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String) { onError(error); callback(null) }
            override fun onSetFailure(error: String) { onError(error); callback(null) }
        }, MediaConstraints())
    }

    fun createIceRestartOffer(callback: (SessionDescription?) -> Unit) {
        if (closed) { callback(null); return }
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
        }
        peer.createOffer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription) {
                peer.setLocalDescription(simpleObserver(callback, desc), desc)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String) { onError(error); callback(null) }
            override fun onSetFailure(error: String) { onError(error); callback(null) }
        }, constraints)
    }

    fun createAnswer(callback: (SessionDescription?) -> Unit) {
        peer.createAnswer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription) {
                peer.setLocalDescription(simpleObserver(callback, desc), desc)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String) { onError(error); callback(null) }
            override fun onSetFailure(error: String) { onError(error); callback(null) }
        }, MediaConstraints())
    }

    fun setRemoteDescription(type: SessionDescription.Type, sdp: String, callback: (Boolean) -> Unit) {
        peer.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() { callback(true) }
            override fun onSetFailure(error: String) { onError(error); callback(false) }
            override fun onCreateSuccess(desc: SessionDescription) {}
            override fun onCreateFailure(error: String) { onError(error); callback(false) }
        }, SessionDescription(type, sdp))
    }

    fun addRemoteIce(candidate: IceCandidate) {
        if (!closed) peer.addIceCandidate(candidate)
    }

    private fun simpleObserver(
        callback: (SessionDescription?) -> Unit,
        localDescription: SessionDescription
    ) = object : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription) {}
        override fun onSetSuccess() { callback(localDescription) }
        override fun onCreateFailure(error: String) { onError(error); callback(null) }
        override fun onSetFailure(error: String) { onError(error); callback(null) }
    }

    fun close() {
        if (closed) return
        closed = true
        statsHandler.removeCallbacks(statsTask)
        try { camera?.stopCapture() } catch (_: Exception) {}
        camera?.dispose()
        videoSender = null
        surfaceTextureHelper?.dispose()
        surfaceTextureHelper = null
        peer.close()
        peer.dispose()
        audioTrack.dispose()
        audioSource.dispose()
        videoTrack.dispose()
        videoSource.dispose()
        factory.dispose()
        egl.release()
    }

    companion object {
        @Volatile private var initialized = false
    }
}
