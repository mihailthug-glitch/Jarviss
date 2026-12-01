package com.kumar.jarvis

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/** Owns Android communication audio routing for one call and restores the previous state. */
class KumarAudioRouter(context: Context, private val onFocusChanged: (Boolean) -> Unit = {}) {
    private val audio = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val previousMode = audio.mode
    private val previousSpeaker = audio.isSpeakerphoneOn
    private var focusRequest: AudioFocusRequest? = null
    private var closed = false
    private var speaker = false
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> onFocusChanged(true)
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> onFocusChanged(false)
        }
    }

    val routeLabel: String
        get() = if (Build.VERSION.SDK_INT >= 31) audio.communicationDevice?.let(::label) ?: "АВТО"
        else if (speaker) "ГРОМКАЯ СВЯЗЬ" else "ТЕЛЕФОН"

    fun start() {
        if (closed) return
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= 26) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setOnAudioFocusChangeListener(focusListener)
                .setWillPauseWhenDucked(false)
                .build()
            focusRequest = request
            audio.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            audio.requestAudioFocus(focusListener, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN)
        }
        if (Build.VERSION.SDK_INT >= 31) {
            audio.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                ?.let { audio.setCommunicationDevice(it) }
        } else {
            @Suppress("DEPRECATION")
            run { audio.isSpeakerphoneOn = false }
        }
    }

    /** Cycle through the phone earpiece, loudspeaker and connected Bluetooth headset. */
    fun nextRoute(): String {
        if (closed) return routeLabel
        if (Build.VERSION.SDK_INT >= 31) {
            val devices = audio.availableCommunicationDevices.filter {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE ||
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            if (devices.isNotEmpty()) {
                val current = audio.communicationDevice?.id
                val index = devices.indexOfFirst { it.id == current }
                audio.setCommunicationDevice(devices[(index + 1).mod(devices.size)])
            }
        } else {
            @Suppress("DEPRECATION")
            run {
                speaker = !audio.isSpeakerphoneOn
                audio.isSpeakerphoneOn = speaker
            }
        }
        return routeLabel
    }

    private fun label(device: AudioDeviceInfo): String = when (device.type) {
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "ТЕЛЕФОН"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "ГРОМКАЯ СВЯЗЬ"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> "BLUETOOTH"
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET -> "НАУШНИКИ"
        else -> "АУДИО"
    }

    fun close() {
        if (closed) return
        closed = true
        if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice()
        else {
            @Suppress("DEPRECATION")
            run { audio.isSpeakerphoneOn = previousSpeaker }
        }
        audio.mode = previousMode
        if (Build.VERSION.SDK_INT >= 26) focusRequest?.let { audio.abandonAudioFocusRequest(it) }
        else {
            @Suppress("DEPRECATION")
            audio.abandonAudioFocus(focusListener)
        }
        focusRequest = null
    }
}
