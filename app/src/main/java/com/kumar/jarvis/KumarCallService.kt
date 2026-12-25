package com.kumar.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Binder
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UI callbacks are detachable; the media/signalling session remains owned by the service. */
interface KumarCallUiListener {
    fun onRemoteVideo(track: VideoTrack)
    fun onParticipantVideo(uid: Int, track: VideoTrack) { onRemoteVideo(track) }
    fun onParticipantState(uid: Int, state: PeerConnection.PeerConnectionState) {}
    fun onParticipantLeft(uid: Int) {}
    fun onCameraChanged(enabled: Boolean) {}
    fun onPeerState(state: PeerConnection.PeerConnectionState)
    fun onCallError(message: String)
    fun onMicrophoneChanged(enabled: Boolean)
}

/** Foreground-process protection and a persistent return-to-call notification. */
class KumarCallService : Service() {
    private var callSession: KumarCallSession? = null
    private var callSessionGeneration = 0L
    private var meshMedia: KumarCallSharedMedia? = null
    private var meshCoordinator: KumarCallMeshCoordinator? = null
    private var meshSelfId: Int? = null
    private val meshRoster = linkedSetOf<Int>()
    private val meshRemoteVideos = linkedMapOf<Int, VideoTrack>()
    private val meshPeerStates = linkedMapOf<Int, PeerConnection.PeerConnectionState>()
    private var callUiListener: KumarCallUiListener? = null
    private var lastRemoteVideo: VideoTrack? = null
    private var lastPeerState = PeerConnection.PeerConnectionState.NEW
    private var serviceIceRecoveryTask: Runnable? = null
    private var iceRestartTimeoutTask: Runnable? = null
    private var callSetupTimeoutTask: Runnable? = null
    private var audioRouter: KumarAudioRouter? = null
    private var restoreMicAfterFocus = false
    private var activeCallId: String? = null
    private var activeCallVideo = false
    private var apiBaseUrl: String? = null
    private var accessToken: String? = null
    private val network = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val socketClient = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private var signalingSocket: WebSocket? = null
    private var signalingConnecting = false
    private var reconnectDelay = 2500L
    private var reconnectTask: Runnable? = null
    private val pendingSignals = ArrayDeque<String>()
    private val pendingRemoteSignals = ArrayDeque<Pair<String, JSONObject>>()
    private val pendingRemoteIce = mutableListOf<IceCandidate>()
    private val pendingLocalIceDuringRestart = mutableListOf<IceCandidate>()
    private var remoteSdpReady = false
    private var callInitiator = false
    private var iceRestartInProgress = false
    private var bufferLocalIceForRestart = false
    private var lastIceRestartRequestHandledAt = 0L
    private var hasSignalingConnected = false
    private var pendingCallJoined = false
    private var initialOfferCreated = false
    private var signalingListener: ((JSONObject) -> Unit)? = null
    private val recentInboundEvents = LinkedHashSet<String>()

    inner class LocalBinder : Binder() {
        fun adoptSession(session: KumarCallSession) { this@KumarCallService.adoptSession(session) }
        fun createSession(iceServers: List<PeerConnection.IceServer>): KumarCallSession {
            return this@KumarCallService.createSession(iceServers)
        }
        fun setCallUiListener(listener: KumarCallUiListener?) { this@KumarCallService.setCallUiListener(listener) }
        fun setCallCameraEnabled(enabled: Boolean) { this@KumarCallService.setCallCameraEnabled(enabled) }
        fun nextAudioRoute(): String = this@KumarCallService.audioRouter?.nextRoute().orEmpty()
        fun currentAudioRoute(): String = this@KumarCallService.audioRouter?.routeLabel.orEmpty()
        fun clearSession(session: KumarCallSession?) { this@KumarCallService.clearSession(session) }
        fun setActiveCall(callId: String, baseUrl: String, token: String) { this@KumarCallService.setActiveCall(callId, baseUrl, token) }
        fun setSignalingListener(listener: ((JSONObject) -> Unit)?) { this@KumarCallService.signalingListener = listener }
        fun acceptSignalingEvent(event: JSONObject) { this@KumarCallService.dispatchSignalingEvent(event) }
        fun setCallInitiator(initiator: Boolean) { this@KumarCallService.callInitiator = initiator }
        fun restartIce() { this@KumarCallService.restartIceNegotiation() }
        fun sendCallSignal(kind: String, data: JSONObject) { this@KumarCallService.sendCallSignal(kind, data) }
        fun endCall(notifyServer: Boolean = false) { this@KumarCallService.endCall(notifyServer) }
        fun activeCallId(): String? = this@KumarCallService.activeCallId
        fun activeCallVideo(): Boolean = this@KumarCallService.activeCallVideo
        fun activeCallInitiator(): Boolean = this@KumarCallService.callInitiator
        fun activeSession(): KumarCallSession? = this@KumarCallService.callSession
        fun activePeerState(): PeerConnection.PeerConnectionState = this@KumarCallService.lastPeerState
        fun startGroupMesh(iceServers: List<PeerConnection.IceServer>, selfId: Int, roster: List<Int>) =
            this@KumarCallService.startGroupMesh(iceServers, selfId, roster)
        fun updateGroupRoster(roster: List<Int>) = this@KumarCallService.updateGroupRoster(roster)
        fun setGroupMicrophoneEnabled(enabled: Boolean) = this@KumarCallService.meshMedia?.setMicrophoneEnabled(enabled)
        fun setGroupCameraEnabled(enabled: Boolean) = this@KumarCallService.setGroupCameraEnabled(enabled)
        fun groupPeerIds(): List<Int> = this@KumarCallService.meshCoordinator?.peerIds().orEmpty()
        fun groupEglContext(): org.webrtc.EglBase.Context? = this@KumarCallService.meshMedia?.egl?.eglBaseContext
        fun groupLocalVideoTrack(): VideoTrack? = this@KumarCallService.meshMedia?.videoTrack
        fun switchGroupCamera() = this@KumarCallService.meshMedia?.switchCamera()
        fun isGroupMeshActive(): Boolean = this@KumarCallService.meshCoordinator != null
        fun groupMicrophoneEnabled(): Boolean = this@KumarCallService.meshMedia?.audioTrack?.enabled() == true
        fun groupCameraEnabled(): Boolean = this@KumarCallService.meshMedia?.videoTrack?.enabled() == true
        fun groupRemoteVideos(): Map<Int, VideoTrack> = this@KumarCallService.meshRemoteVideos.toMap()
    }
    private val binder = LocalBinder()

    companion object {
        const val ACTION_START_VOICE = "com.kumar.jarvis.call.START_VOICE"
        const val ACTION_START_VIDEO = "com.kumar.jarvis.call.START_VIDEO"
        const val ACTION_HANGUP = "com.kumar.jarvis.call.HANGUP"
        const val ACTION_HANGUP_EVENT = "com.kumar.jarvis.call.HANGUP_EVENT"
        private const val CHANNEL_ID = "kumar_calls"
        private const val NOTIFICATION_ID = 42
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_VOICE, ACTION_START_VIDEO -> {
                activeCallVideo = intent.action == ACTION_START_VIDEO
                startCallNotification(activeCallVideo)
                return START_NOT_STICKY
            }
            ACTION_HANGUP -> {
                endCall(notifyServer = true)
                sendBroadcast(Intent(ACTION_HANGUP_EVENT).setPackage(packageName))
                return START_NOT_STICKY
            }
            else -> {
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
    }

    private fun startCallNotification(video: Boolean) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Звонки Kumar", NotificationManager.IMPORTANCE_LOW)
        )
        val openApp = PendingIntent.getActivity(
            this, NOTIFICATION_ID,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val hangupIntent = PendingIntent.getService(
            this, NOTIFICATION_ID + 1,
            Intent(this, KumarCallService::class.java).setAction(ACTION_HANGUP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(if (video) "Видеозвонок Kumar активен" else "Звонок Kumar активен")
            .setContentText("Нажми, чтобы вернуться к управлению звонком")
            .setCategory(Notification.CATEGORY_CALL)
            .setContentIntent(openApp)
            .addAction(
                Notification.Action.Builder(
                    null,
                    "Завершить",
                    hangupIntent
                ).build()
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        if (Build.VERSION.SDK_INT >= 30) {
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (video) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            startForeground(NOTIFICATION_ID, notification, types)
        } else if (Build.VERSION.SDK_INT >= 29) {
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (video) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            startForeground(NOTIFICATION_ID, notification, types)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureAudioRouter() {
        if (audioRouter != null) return
        restoreMicAfterFocus = false
        audioRouter = KumarAudioRouter(applicationContext) { hasFocus ->
            handler.post {
                val sessionNow = callSession
                val micEnabled = sessionNow?.isMicrophoneEnabled ?: (meshMedia?.audioTrack?.enabled() == true)
                if (!hasFocus) {
                    restoreMicAfterFocus = micEnabled
                    sessionNow?.setMicrophoneEnabled(false)
                    meshMedia?.setMicrophoneEnabled(false)
                } else if (restoreMicAfterFocus) {
                    sessionNow?.setMicrophoneEnabled(true)
                    meshMedia?.setMicrophoneEnabled(true)
                    restoreMicAfterFocus = false
                }
                callUiListener?.onMicrophoneChanged(
                    sessionNow?.isMicrophoneEnabled ?: (meshMedia?.audioTrack?.enabled() == true)
                )
            }
        }.also { it.start() }
    }

    private fun setCallUiListener(listener: KumarCallUiListener?) {
        callUiListener = listener
        if (listener != null) {
            lastRemoteVideo?.let(listener::onRemoteVideo)
            meshRemoteVideos.forEach { (uid, track) -> listener.onParticipantVideo(uid, track) }
            meshPeerStates.forEach { (uid, state) -> listener.onParticipantState(uid, state) }
            listener.onPeerState(lastPeerState)
            listener.onMicrophoneChanged(callSession?.isMicrophoneEnabled ?: (meshMedia?.audioTrack?.enabled() == true))
            listener.onCameraChanged(callSession?.isCameraEnabled ?: (meshMedia?.videoTrack?.enabled() == true))
        }
    }

    /** Create PeerConnection resources with application context; no Activity/View is captured. */
    private fun createSession(iceServers: List<PeerConnection.IceServer>): KumarCallSession {
        val sessionGeneration = ++callSessionGeneration
        closeGroupMesh()
        callSession?.close()
        ensureAudioRouter()
        lastRemoteVideo = null
        lastPeerState = PeerConnection.PeerConnectionState.NEW
        val sessionCallId = activeCallId
        val session = KumarCallSession(
            applicationContext,
            iceServers,
            onLocalIce = { candidate ->
                handler.post {
                    if (callSessionGeneration != sessionGeneration ||
                        activeCallId != sessionCallId || sessionCallId == null
                    ) return@post
                    synchronized(pendingLocalIceDuringRestart) {
                        if (bufferLocalIceForRestart) {
                            if (pendingLocalIceDuringRestart.size < 512) {
                                pendingLocalIceDuringRestart.add(candidate)
                            }
                        } else {
                            sendLocalIceCandidate(candidate)
                        }
                    }
                }
            },
            onRemoteVideo = { track ->
                handler.post {
                    if (callSessionGeneration != sessionGeneration) return@post
                    lastRemoteVideo = track
                    callUiListener?.onRemoteVideo(track)
                }
            },
            onState = { state ->
                handler.post {
                    if (callSessionGeneration != sessionGeneration) return@post
                    lastPeerState = state
                    when (state) {
                        PeerConnection.PeerConnectionState.CONNECTED -> {
                            cancelServiceCallSetupTimeout()
                            iceRestartInProgress = false
                            cancelIceRestartTimeout()
                            serviceIceRecoveryTask?.let(handler::removeCallbacks)
                            serviceIceRecoveryTask = null
                        }
                        PeerConnection.PeerConnectionState.DISCONNECTED -> scheduleServiceIceRecovery(false)
                        PeerConnection.PeerConnectionState.FAILED -> scheduleServiceIceRecovery(true)
                        else -> Unit
                    }
                    callUiListener?.onPeerState(state)
                }
            },
            onError = { message ->
                handler.post {
                    if (callSessionGeneration == sessionGeneration) callUiListener?.onCallError(message)
                }
            }
        )
        callSession = session
        val queued = pendingRemoteSignals.toList()
        pendingRemoteSignals.clear()
        queued.forEach { (kind, data) -> handleRemoteSignal(kind, data) }
        if (pendingCallJoined && callInitiator) createCallOffer(false)
        return session
    }

    /** Start a true mesh using one shared microphone/camera source and one PeerConnection per remote UID. */
    private fun startGroupMesh(
        iceServers: List<PeerConnection.IceServer>,
        selfId: Int,
        roster: List<Int>
    ) {
        require(selfId != 0) { "Некорректный ID текущего участника" }
        callSessionGeneration++
        closeGroupMesh()
        callSession?.close()
        callSession = null
        ensureAudioRouter()
        meshSelfId = selfId
        val rosterEventsReceivedBeforeMedia = meshRoster.toList()
        meshRoster.clear()
        meshRoster.addAll(roster.filter { it != 0 })
        meshRoster.addAll(rosterEventsReceivedBeforeMedia)
        meshRoster.add(selfId)
        lateinit var media: KumarCallSharedMedia
        media = KumarCallSharedMedia(applicationContext) { message ->
            handler.post {
                if (meshMedia !== media) return@post
                try { media.setCameraEnabled(false) } catch (_: Exception) { }
                callUiListener?.onCameraChanged(media.videoTrack.enabled())
                callUiListener?.onCallError(message)
            }
        }
        meshMedia = media
        lateinit var coordinator: KumarCallMeshCoordinator
        coordinator = KumarCallMeshCoordinator(
            selfId = selfId,
            peerFactory = { remoteId ->
                KumarCallMeshPeerConnection(
                    remoteId = remoteId,
                    media = media,
                    iceServers = iceServers,
                    onLocalIce = { peerId, candidate -> coordinator.onLocalIce(peerId, candidate) },
                    onRemoteVideo = { uid, track -> handler.post {
                        if (meshCoordinator?.peerIds()?.contains(uid) == true) {
                            meshRemoteVideos[uid] = track
                            callUiListener?.onParticipantVideo(uid, track)
                        }
                    } },
                    onState = { uid, state -> handler.post {
                        if (meshCoordinator?.peerIds()?.contains(uid) == true) {
                            meshPeerStates[uid] = state
                            if (state == PeerConnection.PeerConnectionState.CONNECTED) {
                                cancelServiceCallSetupTimeout()
                            }
                            callUiListener?.onParticipantState(uid, state)
                            if (state == PeerConnection.PeerConnectionState.DISCONNECTED ||
                                state == PeerConnection.PeerConnectionState.FAILED
                            ) meshCoordinator?.restartPeer(uid)
                        }
                    } },
                    onError = { uid, message -> handler.post { callUiListener?.onCallError("Участник $uid: $message") } }
                )
            },
            sendSignal = { kind, data ->
                // WebRTC callbacks run on native threads. Serialize WebSocket writes
                // and pending-signal queue access on the service handler thread.
                handler.post {
                    if (meshCoordinator === coordinator) sendCallSignal(kind, data)
                }
            }
        )
        meshCoordinator = coordinator
        coordinator.updateRoster(meshRoster)
        handler.post {
            callUiListener?.onMicrophoneChanged(media.audioTrack.enabled())
        }
    }

    private fun updateGroupRoster(roster: List<Int>) {
        val selfId = meshSelfId ?: return
        meshRoster.clear()
        meshRoster.addAll(roster.filter { it != 0 })
        meshRoster.add(selfId)
        val departed = (meshRemoteVideos.keys + meshPeerStates.keys).filterNot { it in meshRoster }.distinct()
        departed.forEach { uid ->
            meshRemoteVideos.remove(uid)
            meshPeerStates.remove(uid)
            callUiListener?.onParticipantLeft(uid)
        }
        meshCoordinator?.updateRoster(meshRoster)
    }

    private fun setGroupCameraEnabled(enabled: Boolean) {
        val media = meshMedia ?: return
        try {
            media.setCameraEnabled(enabled)
            val cameraEnabled = media.videoTrack.enabled()
            callUiListener?.onCameraChanged(cameraEnabled)
            updateCallNotificationForCamera(cameraEnabled)
        } catch (error: Exception) {
            val cameraEnabled = media.videoTrack.enabled()
            callUiListener?.onCameraChanged(cameraEnabled)
            updateCallNotificationForCamera(cameraEnabled)
            callUiListener?.onCallError("Не удалось включить камеру: ${error.message ?: "ошибка"}")
        }
    }

    private fun setCallCameraEnabled(enabled: Boolean) {
        val session = callSession ?: return
        try {
            session.setCameraEnabled(enabled)
            val cameraEnabled = session.isCameraEnabled
            callUiListener?.onCameraChanged(cameraEnabled)
            updateCallNotificationForCamera(cameraEnabled)
        } catch (error: Exception) {
            callUiListener?.onCameraChanged(session.isCameraEnabled)
            updateCallNotificationForCamera(session.isCameraEnabled)
            callUiListener?.onCallError("Не удалось включить камеру: ${error.message ?: "ошибка"}")
        }
    }

    private fun updateCallNotificationForCamera(cameraEnabled: Boolean) {
        if (activeCallVideo == cameraEnabled) return
        activeCallVideo = cameraEnabled
        startCallNotification(cameraEnabled)
    }

    private fun closeGroupMesh() {
        meshCoordinator?.close()
        meshCoordinator = null
        meshRemoteVideos.clear()
        meshPeerStates.clear()
        meshMedia?.close()
        meshMedia = null
        meshSelfId = null
        meshRoster.clear()
    }

    private fun hasConnectedCallPeer(): Boolean =
        lastPeerState == PeerConnection.PeerConnectionState.CONNECTED ||
            meshPeerStates.values.any { it == PeerConnection.PeerConnectionState.CONNECTED }

    private fun armServiceCallSetupTimeout() {
        cancelServiceCallSetupTimeout()
        val callId = activeCallId ?: return
        val task = Runnable {
            callSetupTimeoutTask = null
            if (activeCallId == callId && !hasConnectedCallPeer()) {
                callUiListener?.onCallError("Не удалось установить соединение за 45 секунд.")
                signalingListener?.invoke(JSONObject().put("t", "call_ended").put("call_id", callId))
                endCall(notifyServer = true)
            }
        }
        callSetupTimeoutTask = task
        handler.postDelayed(task, 45_000L)
    }

    private fun cancelServiceCallSetupTimeout() {
        callSetupTimeoutTask?.let(handler::removeCallbacks)
        callSetupTimeoutTask = null
    }

    private fun scheduleServiceIceRecovery(immediate: Boolean) {
        if (callSession == null || iceRestartInProgress) return
        serviceIceRecoveryTask?.let(handler::removeCallbacks)
        val task = Runnable {
            serviceIceRecoveryTask = null
            if (callInitiator) {
                restartIceNegotiation()
            } else if (lastPeerState == PeerConnection.PeerConnectionState.DISCONNECTED ||
                lastPeerState == PeerConnection.PeerConnectionState.FAILED
            ) {
                // The offerer owns ICE restart negotiation. Ask it to create a fresh offer.
                sendCallSignal("ice_restart_request", JSONObject())
                val retry = Runnable {
                    serviceIceRecoveryTask = null
                    scheduleServiceIceRecovery(false)
                }
                serviceIceRecoveryTask = retry
                handler.postDelayed(retry, 8000L)
            }
        }
        serviceIceRecoveryTask = task
        handler.postDelayed(task, if (immediate) 0L else 3500L)
    }

    private fun adoptSession(session: KumarCallSession) {
        val sessionGeneration = ++callSessionGeneration
        closeGroupMesh()
        if (callSession !== session) callSession?.close()
        callSession = session
        ensureAudioRouter()
        // Preserve the actual negotiation state. Resetting this to NEW can make a connected
        // adopted session look like it never connected and incorrectly fire the setup timeout.
        lastPeerState = session.currentPeerState
        remoteSdpReady = false
        val sessionCallId = activeCallId
        session.setLocalIceListener { candidate ->
            handler.post {
                if (callSessionGeneration != sessionGeneration ||
                    activeCallId != sessionCallId || sessionCallId == null || callSession !== session
                ) return@post
                synchronized(pendingLocalIceDuringRestart) {
                    if (bufferLocalIceForRestart) {
                        if (pendingLocalIceDuringRestart.size < 512) pendingLocalIceDuringRestart.add(candidate)
                    } else {
                        sendLocalIceCandidate(candidate)
                    }
                }
            }
        }
        // Transfer media callbacks too: otherwise ICE recovery and the foreground service's
        // watchdog stop receiving state changes when a session was first created by the UI.
        session.setEventListeners(
            onRemoteVideo = { track ->
                handler.post {
                    if (callSessionGeneration != sessionGeneration || callSession !== session) return@post
                    lastRemoteVideo = track
                    callUiListener?.onRemoteVideo(track)
                }
            },
            onState = { state ->
                handler.post {
                    if (callSessionGeneration != sessionGeneration || callSession !== session) return@post
                    lastPeerState = state
                    when (state) {
                        PeerConnection.PeerConnectionState.CONNECTED -> {
                            cancelServiceCallSetupTimeout()
                            iceRestartInProgress = false
                            cancelIceRestartTimeout()
                            serviceIceRecoveryTask?.let(handler::removeCallbacks)
                            serviceIceRecoveryTask = null
                        }
                        PeerConnection.PeerConnectionState.DISCONNECTED -> scheduleServiceIceRecovery(false)
                        PeerConnection.PeerConnectionState.FAILED -> scheduleServiceIceRecovery(true)
                        else -> Unit
                    }
                    callUiListener?.onPeerState(state)
                }
            },
            onError = { message -> handler.post {
                if (callSessionGeneration == sessionGeneration && callSession === session) {
                    callUiListener?.onCallError(message)
                }
            } }
        )
        val queued = pendingRemoteSignals.toList()
        pendingRemoteSignals.clear()
        queued.forEach { (kind, data) -> handleRemoteSignal(kind, data) }
        if (pendingCallJoined && callInitiator) createCallOffer(false)
        callUiListener?.onPeerState(lastPeerState)
    }

    private fun clearSession(session: KumarCallSession?) {
        if (session == null || callSession === session) {
            callSessionGeneration++
            callSession?.close()
            callSession = null
            audioRouter?.close()
            audioRouter = null
            restoreMicAfterFocus = false
            lastRemoteVideo = null
            lastPeerState = PeerConnection.PeerConnectionState.CLOSED
            closeGroupMesh()
            activeCallVideo = false
        }
    }

    private fun setActiveCall(callId: String, baseUrl: String, token: String) {
        val normalizedBase = baseUrl.trimEnd('/')
        val changed = activeCallId != callId || apiBaseUrl != normalizedBase || accessToken != token
        if (changed) {
            pendingCallJoined = false
            initialOfferCreated = false
            remoteSdpReady = false
            iceRestartInProgress = false
            synchronized(pendingLocalIceDuringRestart) {
                pendingLocalIceDuringRestart.clear()
                bufferLocalIceForRestart = false
            }
        }
        activeCallId = callId
        apiBaseUrl = normalizedBase
        accessToken = token
        if (changed) {
            armServiceCallSetupTimeout()
            connectSignaling()
        }
    }

    /** The foreground service owns the call-only WebSocket, independently of MessengerView. */
    private fun connectSignaling() {
        if (activeCallId.isNullOrBlank() || signalingSocket != null || signalingConnecting) return
        val base = apiBaseUrl ?: return
        val token = accessToken ?: return
        signalingConnecting = true
        network.execute {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL("$base/jarvis/messenger/ws-ticket").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8000
                    readTimeout = 8000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $token")
                }
                val status = connection.responseCode
                val raw = (if (status in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val json = if (raw.isBlank()) JSONObject() else JSONObject(raw)
                if (status !in 200..299 || !json.optBoolean("ok")) {
                    throw IllegalStateException(json.optString("msg", "Не удалось получить билет сигнализации"))
                }
                val ticket = URLEncoder.encode(json.optString("ticket"), "UTF-8")
                val wsBase = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
                val request = Request.Builder().url("$wsBase/jarvis/messenger/ws?ticket=$ticket").build()
                handler.post {
                    if (activeCallId == null) {
                        signalingConnecting = false
                        return@post
                    }
                    signalingSocket = socketClient.newWebSocket(request, object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            handler.post {
                                if (signalingSocket === webSocket) {
                                    signalingConnecting = false
                                    reconnectDelay = 2500L
                                    flushPendingSignals()
                                    val wasConnected = hasSignalingConnected
                                    hasSignalingConnected = true
                                    if (wasConnected) restartIceNegotiation() else requestCallState()
                                }
                            }
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            try {
                                val event = JSONObject(text)
                                if (event.optString("t") in setOf(
                                        "call_joined", "call_signal", "call_left", "call_ended", "call_error"
                                    )
                                ) handler.post { dispatchSignalingEvent(event) }
                            } catch (_: Exception) { }
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            handler.post {
                                if (signalingSocket === webSocket) signalingSocket = null
                                signalingConnecting = false
                                scheduleSignalingReconnect()
                            }
                        }

                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            handler.post {
                                if (signalingSocket === webSocket) signalingSocket = null
                                signalingConnecting = false
                                scheduleSignalingReconnect()
                            }
                        }
                    })
                }
            } catch (_: Exception) {
                handler.post {
                    signalingConnecting = false
                    scheduleSignalingReconnect()
                }
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun dispatchSignalingEvent(event: JSONObject) {
        val key = event.toString()
        if (!recentInboundEvents.add(key)) return
        if (recentInboundEvents.size > 256) {
            val iterator = recentInboundEvents.iterator()
            if (iterator.hasNext()) { iterator.next(); iterator.remove() }
        }
        when (event.optString("t")) {
            "hello" -> {
                if (meshCoordinator != null) meshCoordinator?.restartAll()
                else if (callInitiator && callSession != null) restartIceNegotiation()
            }
            "call_joined" -> {
                if (event.optString("call_id") == activeCallId) {
                    val uid = event.optInt("uid")
                    if (uid != 0) {
                        meshRoster.add(uid)
                        meshSelfId?.let { meshCoordinator?.updateRoster(meshRoster) }
                    }
                    if (callInitiator && callSession != null) {
                        pendingCallJoined = true
                        createCallOffer(false)
                    }
                }
            }
            "call_signal" -> {
                if (event.optString("call_id") == activeCallId) {
                    val kind = event.optString("kind")
                    val data = event.optJSONObject("data") ?: JSONObject()
                    val from = event.optInt("from")
                    if (meshCoordinator != null && from != 0) {
                        meshCoordinator?.onSignal(from, kind, data)
                    } else {
                        handleRemoteSignal(kind, data)
                    }
                }
            }
            "call_left" -> {
                val uid = event.optInt("uid")
                if (uid != 0) {
                    meshRoster.remove(uid)
                    meshRemoteVideos.remove(uid)
                    meshPeerStates.remove(uid)
                    meshCoordinator?.updateRoster(meshRoster)
                    callUiListener?.onParticipantLeft(uid)
                }
                signalingListener?.invoke(event)
            }
            "call_ended" -> {
                if (event.optString("call_id") == activeCallId && activeCallId != null) {
                    signalingListener?.invoke(event)
                    endCall(notifyServer = false)
                }
            }
            "call_error" -> signalingListener?.invoke(event)
        }
    }

    /** SDP and ICE negotiation stay with the foreground service, not the Messenger screen. */
    private fun createCallOffer(iceRestart: Boolean) {
        val session = callSession ?: return
        val callId = activeCallId ?: return
        if (iceRestart && iceRestartInProgress) return
        if (!iceRestart && initialOfferCreated) return
        if (iceRestart) {
            iceRestartInProgress = true
            synchronized(pendingLocalIceDuringRestart) { bufferLocalIceForRestart = true }
            // ICE candidates gathered for the new generation must wait for its matching SDP answer.
            remoteSdpReady = false
            armIceRestartTimeout()
        } else {
            initialOfferCreated = true
        }
        val callback: (SessionDescription?) -> Unit = { offer ->
            handler.post {
                if (activeCallId != callId || callSession !== session) return@post
                if (offer != null) {
                    sendCallSignal("offer", JSONObject()
                        .put("sdp", offer.description)
                        .put("type", offer.type.canonicalForm()))
                    if (iceRestart) synchronized(pendingLocalIceDuringRestart) {
                        bufferLocalIceForRestart = false
                        pendingLocalIceDuringRestart.toList().forEach(::sendLocalIceCandidate)
                        pendingLocalIceDuringRestart.clear()
                    }
                } else {
                    if (iceRestart) {
                        synchronized(pendingLocalIceDuringRestart) {
                            pendingLocalIceDuringRestart.clear()
                            bufferLocalIceForRestart = false
                        }
                        iceRestartInProgress = false
                        cancelIceRestartTimeout()
                        scheduleServiceIceRecovery(false)
                    } else {
                        initialOfferCreated = false
                    }
                }
            }
        }
        if (iceRestart) session.createIceRestartOffer(callback) else session.createOffer(callback)
    }

    /** Recover the join event if it happened before this service socket finished connecting. */
    private fun requestCallState() {
        val id = activeCallId ?: return
        val base = apiBaseUrl ?: return
        val token = accessToken ?: return
        network.execute {
            var connection: HttpURLConnection? = null
            try {
                val body = JSONObject().put("action", "state").put("call_id", id)
                    .toString().toByteArray(Charsets.UTF_8)
                connection = (URL("$base/jarvis/messenger/call").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 7000
                    readTimeout = 7000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                connection.outputStream.use { it.write(body) }
                val status = connection.responseCode
                val raw = (if (status in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val result = if (raw.isBlank()) JSONObject() else JSONObject(raw)
                val call = result.optJSONObject("call")
                if (status in 200..299 && result.optBoolean("ok") && call != null) {
                    val joined = call.optJSONArray("joined")
                    val joinedIds = (0 until (joined?.length() ?: 0))
                        .mapNotNull { index -> joined?.optInt(index)?.takeIf { it != 0 } }
                    handler.post {
                        if (activeCallId == id) {
                            if (meshCoordinator != null) updateGroupRoster(joinedIds)
                            if (joinedIds.size > 1 && callInitiator) {
                                pendingCallJoined = true
                                if (callSession != null) createCallOffer(false)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // A later call_joined event or reconnect will reconcile state.
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun armIceRestartTimeout() {
        cancelIceRestartTimeout()
        val callId = activeCallId
        val task = Runnable {
            iceRestartTimeoutTask = null
            if (activeCallId == callId && iceRestartInProgress) {
                iceRestartInProgress = false
                scheduleServiceIceRecovery(false)
            }
        }
        iceRestartTimeoutTask = task
        handler.postDelayed(task, 12_000L)
    }

    private fun cancelIceRestartTimeout() {
        iceRestartTimeoutTask?.let(handler::removeCallbacks)
        iceRestartTimeoutTask = null
    }

    private fun restartIceNegotiation() {
        if (!callInitiator || callSession == null || !initialOfferCreated || iceRestartInProgress) return
        createCallOffer(true)
    }

    private fun handleRemoteSignal(kind: String, data: JSONObject) {
        val session = callSession
        if (session == null) {
            if (pendingRemoteSignals.size >= 256) pendingRemoteSignals.removeFirst()
            pendingRemoteSignals.addLast(kind to JSONObject(data.toString()))
            return
        }
        val callId = activeCallId ?: return
        when (kind) {
            "ice_restart_request" -> {
                val now = android.os.SystemClock.elapsedRealtime()
                if (callInitiator && now - lastIceRestartRequestHandledAt >= 5000L) {
                    lastIceRestartRequestHandledAt = now
                    restartIceNegotiation()
                }
            }
            "offer" -> {
                // A restart offer replaces the remote ICE generation. Queue candidates until it is applied.
                remoteSdpReady = false
                session.setRemoteDescription(
                    SessionDescription.Type.OFFER, data.optString("sdp")
                ) { ok ->
                    handler.post {
                        if (activeCallId != callId || callSession !== session) return@post
                        if (!ok) return@post
                        remoteSdpReady = true
                        pendingRemoteIce.toList().forEach(session::addRemoteIce)
                        pendingRemoteIce.clear()
                        session.createAnswer { answer ->
                            handler.post {
                                if (activeCallId != callId || callSession !== session) return@post
                                if (answer != null) sendCallSignal("answer", JSONObject()
                                    .put("sdp", answer.description)
                                    .put("type", answer.type.canonicalForm()))
                            }
                        }
                    }
                }
            }
            "answer" -> session.setRemoteDescription(
                SessionDescription.Type.ANSWER, data.optString("sdp")
            ) { ok ->
                handler.post {
                    if (activeCallId != callId || callSession !== session) return@post
                    if (!ok) return@post
                    remoteSdpReady = true
                    iceRestartInProgress = false
                    cancelIceRestartTimeout()
                    pendingRemoteIce.toList().forEach(session::addRemoteIce)
                    pendingRemoteIce.clear()
                }
            }
            "ice" -> {
                val candidate = IceCandidate(
                    data.optString("mid"),
                    data.optInt("mline"),
                    data.optString("candidate")
                )
                if (remoteSdpReady) session.addRemoteIce(candidate)
                else if (pendingRemoteIce.size < 512) pendingRemoteIce.add(candidate)
            }
        }
    }

    private fun sendLocalIceCandidate(candidate: IceCandidate) {
        sendCallSignal("ice", JSONObject()
            .put("candidate", candidate.sdp)
            .put("mid", candidate.sdpMid)
            .put("mline", candidate.sdpMLineIndex))
    }

    private fun sendCallSignal(kind: String, data: JSONObject) {
        val id = activeCallId ?: return
        val wire = JSONObject().put("t", "call_signal").put("call_id", id)
            .put("kind", kind).put("data", data).toString()
        val ws = signalingSocket
        if (ws == null || !ws.send(wire)) {
            if (pendingSignals.size >= 256) pendingSignals.removeFirst()
            pendingSignals.addLast(wire)
            if (!signalingConnecting) connectSignaling()
        }
    }

    private fun flushPendingSignals() {
        val ws = signalingSocket ?: return
        while (pendingSignals.isNotEmpty()) {
            if (!ws.send(pendingSignals.first())) break
            pendingSignals.removeFirst()
        }
    }

    private fun scheduleSignalingReconnect() {
        if (activeCallId == null) return
        reconnectTask?.let { handler.removeCallbacks(it) }
        val delay = reconnectDelay
        reconnectDelay = (reconnectDelay * 2).coerceAtMost(30000L)
        val task = Runnable { connectSignaling() }
        reconnectTask = task
        handler.postDelayed(task, delay)
    }

    private fun closeSignaling() {
        reconnectTask?.let { handler.removeCallbacks(it) }
        reconnectTask = null
        serviceIceRecoveryTask?.let(handler::removeCallbacks)
        serviceIceRecoveryTask = null
        cancelIceRestartTimeout()
        cancelServiceCallSetupTimeout()
        audioRouter?.close()
        audioRouter = null
        restoreMicAfterFocus = false
        signalingSocket?.close(1000, "Call ended")
        signalingSocket = null
        signalingConnecting = false
        pendingSignals.clear()
        pendingRemoteSignals.clear()
        pendingRemoteIce.clear()
        synchronized(pendingLocalIceDuringRestart) {
            pendingLocalIceDuringRestart.clear()
            bufferLocalIceForRestart = false
        }
        remoteSdpReady = false
        callInitiator = false
        iceRestartInProgress = false
        lastIceRestartRequestHandledAt = 0L
        pendingCallJoined = false
        initialOfferCreated = false
        hasSignalingConnected = false
        recentInboundEvents.clear()
    }

    private fun endCall(notifyServer: Boolean) {
        if (notifyServer) sendLeaveRequest()
        closeSignaling()
        closeGroupMesh()
        activeCallId = null
        activeCallVideo = false
        apiBaseUrl = null
        accessToken = null
        clearSession(null)
        callUiListener = null
        signalingListener = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Notification hangup also releases the server-side call when the UI is gone. */
    private fun sendLeaveRequest() {
        val id = activeCallId ?: return
        val base = apiBaseUrl ?: return
        val token = accessToken ?: return
        network.execute {
            val body = org.json.JSONObject().put("action", "leave").put("call_id", id)
                .toString().toByteArray(Charsets.UTF_8)
            // A transient radio handoff must not leave the remote participant ringing.
            for (attempt in 0 until 3) {
                var connection: HttpURLConnection? = null
                try {
                    connection = (URL(base + "/jarvis/messenger/call").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 5000
                        readTimeout = 5000
                        doOutput = true
                        setRequestProperty("Authorization", "Bearer " + token)
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    }
                    connection.outputStream.use { it.write(body) }
                    val status = connection.responseCode
                    if (status in 200..299 || status in 400..499) break
                } catch (_: Exception) {
                    // Retry below; the peer-side timeout remains the final fallback.
                } finally {
                    connection?.disconnect()
                }
                if (attempt < 2) {
                    try { Thread.sleep(500L * (attempt + 1)) } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        closeSignaling()
        closeGroupMesh()
        activeCallId = null
        apiBaseUrl = null
        accessToken = null
        signalingListener = null
        callUiListener = null
        cancelServiceCallSetupTimeout()
        clearSession(null)
        network.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder = binder
}
