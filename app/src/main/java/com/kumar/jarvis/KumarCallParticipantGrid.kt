package com.kumar.jarvis

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.TextView
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

/**
 * Reusable remote-participant surface for group calls.
 * Tracks are keyed by authenticated Kumar account ID, so a reconnect updates the
 * existing tile instead of creating duplicate renderers.
 */
internal class KumarCallParticipantGrid(
    context: Context,
    private val eglContext: EglBase.Context
) : GridLayout(context) {
    private data class Tile(
        val container: FrameLayout,
        val renderer: SurfaceViewRenderer,
        val label: TextView,
        var track: VideoTrack? = null
    )

    private val tiles = linkedMapOf<Int, Tile>()

    init {
        columnCount = 2
        rowCount = 1
        alignmentMode = ALIGN_BOUNDS
        useDefaultMargins = false
        setBackgroundColor(KumarTheme.background)
    }

    fun setParticipants(participants: Map<Int, Pair<String, VideoTrack?>>) {
        val removed = tiles.keys.filterNot { it in participants.keys }
        removed.forEach(::removeParticipant)
        participants.toSortedMap().forEach { (uid, participant) ->
            val tile = tiles[uid] ?: createTile(uid).also { tiles[uid] = it; addView(it.container) }
            tile.label.text = participant.first.ifBlank { "Участник $uid" }
            attach(tile, participant.second)
        }
        rebuildLayout()
    }

    fun removeParticipant(uid: Int) {
        val tile = tiles.remove(uid) ?: return
        attach(tile, null)
        removeView(tile.container)
        tile.renderer.release()
    }

    fun release() {
        tiles.keys.toList().forEach(::removeParticipant)
    }

    private fun createTile(uid: Int): Tile {
        val container = FrameLayout(context).apply {
            setBackgroundColor(Color.rgb(28, 12, 19))
            clipToOutline = true
            contentDescription = "Видео участника $uid"
        }
        val renderer = SurfaceViewRenderer(context).apply {
            init(eglContext, null)
            setZOrderMediaOverlay(true)
            setEnableHardwareScaler(true)
            setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
            setMirror(false)
        }
        container.addView(renderer, FrameLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT
        ))
        val label = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(5), dp(9), dp(5))
            setBackgroundColor(0x99080000.toInt())
        }
        container.addView(label, FrameLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, dp(30), Gravity.BOTTOM
        ))
        return Tile(container, renderer, label)
    }

    private fun attach(tile: Tile, track: VideoTrack?) {
        if (tile.track === track) return
        tile.track?.removeSink(tile.renderer)
        tile.track = track
        track?.addSink(tile.renderer)
        tile.renderer.visibility = if (track == null) View.INVISIBLE else View.VISIBLE
    }

    private fun rebuildLayout() {
        val count = tiles.size
        columnCount = if (count <= 1) 1 else 2
        rowCount = ((count + columnCount - 1) / columnCount).coerceAtLeast(1)
        tiles.values.forEachIndexed { index, tile ->
            val params = LayoutParams(
                spec(index / columnCount, 1f),
                spec(index % columnCount, 1f)
            ).apply {
                width = 0
                height = dp(160)
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
            tile.container.layoutParams = params
        }
        requestLayout()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
