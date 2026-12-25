package com.kumar.jarvis

import android.content.Context
import android.util.Log
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.EglBase
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

/**
 * One media owner shared by every PeerConnection in a mesh call.
 * It captures microphone/camera exactly once; closing an individual peer never
 * disposes tracks that are still attached to other peers.
 */
internal class KumarCallSharedMedia(
    context: Context,
    private val onCameraFailure: (String) -> Unit = {}
) : AutoCloseable {
    private val appContext = context.applicationContext
    val egl = EglBase.create()
    val factory: PeerConnectionFactory
    private val audioSource: AudioSource
    val audioTrack: AudioTrack
    private val videoSource: VideoSource
    val videoTrack: VideoTrack
    private val camera: CameraVideoCapturer?
    private var textureHelper: SurfaceTextureHelper? = null
    private var cameraEnabled = false
    private var closed = false

    init {
        synchronized(KumarCallSharedMedia::class.java) {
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
        }
        audioSource = factory.createAudioSource(audioConstraints)
        audioTrack = factory.createAudioTrack("kumar-mesh-audio", audioSource)
        videoSource = factory.createVideoSource(false)
        videoTrack = factory.createVideoTrack("kumar-mesh-video", videoSource)
        videoTrack.setEnabled(false)
        val enumerator = Camera2Enumerator(appContext)
        val cameraName = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
            ?: enumerator.deviceNames.firstOrNull()
        camera = cameraName?.let { enumerator.createCapturer(it, object : CameraVideoCapturer.CameraEventsHandler {
            override fun onCameraError(errorDescription: String?) {
                Log.w("KumarCallMesh", "camera: $errorDescription")
                onCameraFailure("Камера: ${errorDescription ?: "ошибка"}")
            }
            override fun onCameraDisconnected() {
                Log.w("KumarCallMesh", "camera disconnected")
                onCameraFailure("Камера отключилась")
            }
            override fun onCameraFreezed(errorDescription: String?) {
                Log.w("KumarCallMesh", "camera frozen: $errorDescription")
                onCameraFailure("Камера зависла")
            }
            override fun onCameraOpening(cameraName: String?) {}
            override fun onFirstFrameAvailable() {}
            override fun onCameraClosed() {}
        }) }
    }

    @Synchronized
    fun setMicrophoneEnabled(enabled: Boolean) {
        check(!closed)
        audioTrack.setEnabled(enabled)
    }

    @Synchronized
    fun switchCamera() {
        camera?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) {}
            override fun onCameraSwitchError(errorDescription: String) {
                Log.w("KumarCallMesh", "camera switch: $errorDescription")
            }
        })
    }

    @Synchronized
    fun setCameraEnabled(enabled: Boolean) {
        check(!closed)
        if (enabled == cameraEnabled) return
        val capturer = camera
        if (enabled) {
            if (capturer == null) throw IllegalStateException("Камера на устройстве не найдена")
            val helper = SurfaceTextureHelper.create("KumarMeshCamera", egl.eglBaseContext)
            textureHelper = helper
            try {
                capturer.initialize(helper, appContext, videoSource.capturerObserver)
                capturer.startCapture(960, 540, 24)
                cameraEnabled = true
                videoTrack.setEnabled(true)
            } catch (error: Exception) {
                try { capturer.stopCapture() } catch (_: Exception) {}
                helper.dispose()
                textureHelper = null
                throw error
            }
        } else {
            try { capturer?.stopCapture() } catch (_: Exception) {}
            videoTrack.setEnabled(false)
            cameraEnabled = false
            textureHelper?.dispose()
            textureHelper = null
        }
    }

    fun createPeerConnection(
        iceServers: List<PeerConnection.IceServer>,
        observer: PeerConnection.Observer
    ): PeerConnection {
        check(!closed)
        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        }
        val peer = factory.createPeerConnection(config, observer)
            ?: throw IllegalStateException("Не удалось создать WebRTC PeerConnection")
        peer.addTrack(audioTrack, listOf("kumar-mesh-media"))
        val videoSender = peer.addTrack(videoTrack, listOf("kumar-mesh-media"))
        // Mesh duplicates the local video stream to every remote peer. Keep each
        // outgoing leg deliberately modest so a full 8-person call does not saturate uplink.
        try {
            val parameters = videoSender.parameters
            parameters.encodings.forEach { encoding ->
                encoding.maxBitrateBps = 450_000
                encoding.maxFramerate = 18
                encoding.scaleResolutionDownBy = 1.5
            }
            videoSender.parameters = parameters
        } catch (error: Exception) {
            Log.w("KumarCallMesh", "Could not apply mesh video limits", error)
        }
        return peer
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        try { camera?.stopCapture() } catch (_: Exception) {}
        camera?.dispose()
        textureHelper?.dispose()
        textureHelper = null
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
