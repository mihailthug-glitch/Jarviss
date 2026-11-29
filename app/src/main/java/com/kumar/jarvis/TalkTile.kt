package com.kumar.jarvis

import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

/** Плитка «Кумар» в шторке быстрых настроек: нажал — говори команду. */
class TalkTile : TileService() {
    override fun onStartListening() {
        qsTile?.let {
            it.state = Tile.STATE_INACTIVE
            it.label = "Кумар"
            it.updateTile()
        }
    }

    override fun onClick() {
        val i = Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_LISTEN)
        try {
            if (JarvisService.running) startService(i) else startForegroundService(i)
        } catch (e: Exception) {
            Toast.makeText(this, "Открой Jarviss и нажми «Говорить»", Toast.LENGTH_LONG).show()
        }
    }
}
