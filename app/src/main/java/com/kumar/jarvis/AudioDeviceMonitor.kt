package com.kumar.jarvis

import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/** Показывает окно при подключении и отключении наушников: название и заряд (если наушники его сообщают). */
class AudioDeviceMonitor(private val ctx: Context) {

    private val main = Handler(Looper.getMainLooper())
    private val batteries = HashMap<String, Int>()
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            try { handle(i) } catch (e: Exception) { Bus.log("Наушники: ${e.message}") }
        }
    }

    fun start() {
        if (registered) return
        val f = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(AudioManager.ACTION_HEADSET_PLUG)
            addAction(BATTERY_ACTION)
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
            else ctx.registerReceiver(receiver, f)
            registered = true
        } catch (e: Exception) {
            Bus.log("Не удалось следить за наушниками: ${e.message}")
        }
    }

    fun stop() {
        if (!registered) return
        try { ctx.unregisterReceiver(receiver) } catch (_: Exception) { }
        registered = false
    }

    @Suppress("DEPRECATION")
    private fun device(i: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

    private fun isAudio(d: BluetoothDevice): Boolean = try {
        val major = d.bluetoothClass?.majorDeviceClass
        major == null || major == BluetoothClass.Device.Major.AUDIO_VIDEO
    } catch (_: SecurityException) { true }

    private fun nameOf(d: BluetoothDevice): String = try {
        (if (Build.VERSION.SDK_INT >= 30) d.alias else null) ?: d.name ?: "Bluetooth-устройство"
    } catch (_: SecurityException) { "Bluetooth-устройство" }

    private fun batteryOf(d: BluetoothDevice): Int {
        batteries[d.address]?.let { return it }
        return try {
            val v = BluetoothDevice::class.java.getMethod("getBatteryLevel").invoke(d) as? Int ?: -1
            if (v in 0..100) v else -1
        } catch (_: Throwable) { -1 }
    }

    private fun handle(i: Intent) {
        when (i.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                val d = device(i) ?: return
                if (!isAudio(d)) return
                // заряд приходит с небольшой задержкой после подключения
                main.postDelayed({
                    val b = batteryOf(d)
                    val battery = if (b >= 0) "Заряд: $b%" else "Заряд: устройство не сообщает"
                    Overlay.show(ctx, "🎧 Наушники подключены", nameOf(d) + "\n" + battery, 6000L)
                }, 3000L)
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                val d = device(i) ?: return
                if (!isAudio(d)) return
                Overlay.show(ctx, "🎧 Наушники отключены", nameOf(d), 3500L)
            }
            BATTERY_ACTION -> {
                val d = device(i) ?: return
                val level = i.getIntExtra(BATTERY_EXTRA, -1)
                if (level in 0..100) batteries[d.address] = level
            }
            AudioManager.ACTION_HEADSET_PLUG -> {
                val plugged = i.getIntExtra("state", 0) == 1
                Overlay.show(ctx, if (plugged) "🎧 Наушники подключены" else "🎧 Наушники отключены",
                    if (plugged) "Проводные наушники" else "Проводные наушники", 3500L)
            }
        }
    }

    companion object {
        private const val BATTERY_ACTION = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        private const val BATTERY_EXTRA = "android.bluetooth.device.extra.BATTERY_LEVEL"
    }
}
