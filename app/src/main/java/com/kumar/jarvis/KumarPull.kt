package com.kumar.jarvis

import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/** Swipe-down-to-refresh for any scrollable screen, with one look everywhere. */
object KumarPull {
    /**
     * Wraps [child]. [onRefresh] must reload the screen and call `done` when the data arrived.
     * A screen without a completion callback may call it later; the spinner also stops by itself.
     */
    fun wrap(child: View, onRefresh: (done: () -> Unit) -> Unit): SwipeRefreshLayout {
        val layout = SwipeRefreshLayout(child.context)
        layout.setColorSchemeColors(KumarTheme.accent)
        layout.setProgressBackgroundColorSchemeColor(Color.rgb(28, 24, 32))
        layout.addView(child, ViewGroup.LayoutParams(-1, -1))
        // Screens like Market are containers: look at whatever is visible inside them.
        layout.setOnChildScrollUpCallback { _, _ -> scrolled(child) }
        val timeout = Runnable { layout.isRefreshing = false }
        layout.setOnRefreshListener {
            layout.removeCallbacks(timeout)
            layout.postDelayed(timeout, 12_000L)
            onRefresh {
                layout.removeCallbacks(timeout)
                layout.isRefreshing = false
            }
        }
        return layout
    }

    private fun scrolled(view: View): Boolean {
        if (view.visibility != View.VISIBLE) return false
        if (view.canScrollVertically(-1)) return true
        if (view is ViewGroup) for (i in 0 until view.childCount) if (scrolled(view.getChildAt(i))) return true
        return false
    }

    /** For screens whose loader reports nothing back. */
    fun later(view: View, done: () -> Unit) {
        view.postDelayed({ done() }, 1_200L)
    }
}
