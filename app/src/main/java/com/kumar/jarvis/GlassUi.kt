package com.kumar.jarvis

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Shared Blood Glass look for dialogs, toasts, switches and fields (replaces the grey system widgets). */
object Glass {
    val red: Int get() = KumarTheme.accent
    val redDeep: Int get() = KumarTheme.primary
    val text: Int get() = KumarTheme.text
    val muted: Int get() = KumarTheme.muted
    val rim: Int get() = KumarTheme.alpha(KumarTheme.divider, 190)
    val panelTop: Int get() = KumarTheme.alpha(KumarTheme.card, 246)
    val panelBottom: Int get() = KumarTheme.alpha(KumarTheme.surface, 250)

    fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    fun panel(ctx: Context, radius: Int = 24) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(panelTop, panelBottom)).apply {
        cornerRadius = dp(ctx, radius).toFloat()
        setStroke(dp(ctx, 1), rim)
    }

    /** Soft "squish" while a finger is down; clicks keep working because the event is not consumed. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    fun pressable(v: View) {
        v.setOnTouchListener { view, e ->
            if (!KumarTheme.animationsEnabled) return@setOnTouchListener false
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.94f).scaleY(0.94f).alpha(0.85f).setDuration(80).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(160).start()
            }
            false
        }
    }

    /** Fade and slide up, used when a screen, panel or new message appears. */
    fun appear(v: View, offsetDp: Int = 12, duration: Long = 220) {
        if (!KumarTheme.animationsEnabled) { v.alpha = 1f; v.translationY = 0f; return }
        v.alpha = 0f
        v.translationY = dp(v.context, offsetDp).toFloat()
        v.animate().alpha(1f).translationY(0f).setDuration(duration)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    /** Red when on, dark glass when off; the system Switch keeps its behaviour. */
    fun styleSwitch(sw: Switch) {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        sw.thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, Color.rgb(170, 125, 134)))
        sw.trackTintList = ColorStateList(states, intArrayOf(KumarTheme.primary, Color.rgb(58, 34, 44)))
    }

    fun styleField(et: EditText) {
        val ctx = et.context
        et.setTextColor(Color.WHITE)
        et.setHintTextColor(muted)
        et.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
        et.background = GradientDrawable().apply {
            setColor(KumarTheme.alpha(KumarTheme.surface, 235)); cornerRadius = dp(ctx, 12).toFloat(); setStroke(dp(ctx, 1), KumarTheme.alpha(KumarTheme.primary, 130))
        }
    }

    fun pillButton(ctx: Context, label: String, primary: Boolean, click: () -> Unit) = TextView(ctx).apply {
        text = label.uppercase(); textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(if (primary) Color.WHITE else muted)
        setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10))
        background = if (primary) GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(KumarTheme.accent, redDeep)).apply { cornerRadius = dp(ctx, 16).toFloat() }
        else GradientDrawable().apply { setColor(Color.argb(60, 255, 255, 255)); cornerRadius = dp(ctx, 16).toFloat() }
        setOnClickListener { click() }
        pressable(this)
    }
}

/** ScrollView that never grows taller than [maxFraction] of the screen. */
private class CappedScrollView(context: Context, private val maxFraction: Float) : ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val cap = (resources.displayMetrics.heightPixels * maxFraction).toInt()
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
    }
}

/** Drop-in replacement for AlertDialog.Builder with a Blood Glass panel. */
class GlassDialog private constructor(context: Context) : Dialog(context, android.R.style.Theme_Material_NoActionBar_TranslucentDecor) {
    class Builder(private val ctx: Context) {
        private var title: CharSequence? = null
        private var message: CharSequence? = null
        private var items: Array<out CharSequence>? = null
        private var itemListener: ((DialogInterface, Int) -> Unit)? = null
        private var multiChoiceItems: Array<out CharSequence>? = null
        private var multiChoiceChecked: BooleanArray? = null
        private var multiChoiceListener: ((DialogInterface, Int, Boolean) -> Unit)? = null
        private var custom: View? = null
        private var positive: Pair<CharSequence, ((DialogInterface, Int) -> Unit)?>? = null
        private var negative: Pair<CharSequence, ((DialogInterface, Int) -> Unit)?>? = null
        private var dismissOnPositive = true
        private var cancelable = true
        private var bottomSheet = false

        fun setTitle(t: CharSequence?) = apply { title = t }
        fun setMessage(m: CharSequence?) = apply { message = m }
        fun setView(v: View?) = apply { custom = v }
        /** Slide-up sheet anchored to the bottom edge instead of a centred dialog. */
        fun bottom() = apply { bottomSheet = true }
        fun setCancelable(c: Boolean) = apply { cancelable = c }
        fun setItems(list: Array<out CharSequence>, l: ((DialogInterface, Int) -> Unit)?) = apply {
            items = list; itemListener = l
            multiChoiceItems = null; multiChoiceChecked = null; multiChoiceListener = null
        }
        fun setMultiChoiceItems(
            list: Array<out CharSequence>,
            checkedItems: BooleanArray? = null,
            l: ((DialogInterface, Int, Boolean) -> Unit)? = null
        ) = apply {
            items = null; itemListener = null
            multiChoiceItems = list
            multiChoiceChecked = checkedItems?.copyOf(list.size) ?: BooleanArray(list.size)
            multiChoiceListener = l
        }
        fun setPositiveButton(t: CharSequence, l: ((DialogInterface, Int) -> Unit)? = null) = apply {
            positive = t to l; dismissOnPositive = true
        }
        /** Runs validation first and leaves the dialog open until the callback dismisses it. */
        fun setPositiveButtonStayOpen(t: CharSequence, l: ((DialogInterface, Int) -> Unit)? = null) = apply {
            positive = t to l; dismissOnPositive = false
        }
        fun setNegativeButton(t: CharSequence, l: ((DialogInterface, Int) -> Unit)? = null) = apply { negative = t to l }

        fun create(): GlassDialog {
            val d = GlassDialog(ctx)
            d.requestWindowFeature(Window.FEATURE_NO_TITLE)
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = Glass.panel(ctx)
                setPadding(Glass.dp(ctx, 20), Glass.dp(ctx, 18), Glass.dp(ctx, 20), Glass.dp(ctx, 14))
            }
            col.addView(View(ctx).apply { background = GradientDrawable().apply { setColor(Glass.red); cornerRadius = Glass.dp(ctx, 3).toFloat() } },
                LinearLayout.LayoutParams(Glass.dp(ctx, 34), Glass.dp(ctx, 3)))
            title?.let {
                col.addView(TextView(ctx).apply { text = it; textSize = 18f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE); setPadding(0, Glass.dp(ctx, 12), 0, Glass.dp(ctx, 6)) })
            }
            val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            message?.let { body.addView(TextView(ctx).apply { text = it; textSize = 14f; setTextColor(Glass.text); setLineSpacing(0f, 1.12f); setPadding(0, Glass.dp(ctx, 4), 0, Glass.dp(ctx, 8)) }) }
            custom?.let {
                (it.parent as? ViewGroup)?.removeView(it)
                body.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            items?.forEachIndexed { index, label ->
                if (index > 0) body.addView(View(ctx).apply { setBackgroundColor(Color.argb(46, 255, 160, 175)) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
                body.addView(TextView(ctx).apply {
                    text = label; textSize = 15f; setTextColor(Glass.text)
                    setPadding(Glass.dp(ctx, 6), Glass.dp(ctx, 14), Glass.dp(ctx, 6), Glass.dp(ctx, 14))
                    background = StateListDrawable().apply {
                        addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(Color.argb(80, 224, 18, 49)))
                        addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
                    }
                    setOnClickListener { d.dismiss(); itemListener?.invoke(d, index) }
                })
            }
            multiChoiceItems?.let { choices ->
                val checked = multiChoiceChecked?.copyOf(choices.size) ?: BooleanArray(choices.size)
                choices.forEachIndexed { index, label ->
                    if (index > 0) body.addView(View(ctx).apply {
                        setBackgroundColor(Color.argb(38, 255, 160, 175))
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
                    val row = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(Glass.dp(ctx, 2), Glass.dp(ctx, 4), Glass.dp(ctx, 6), Glass.dp(ctx, 4))
                        background = StateListDrawable().apply {
                            addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(Color.argb(54, 224, 18, 49)))
                            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
                        }
                    }
                    val check = CheckBox(ctx).apply {
                        buttonTintList = ColorStateList.valueOf(Glass.red)
                        isChecked = checked[index]
                        contentDescription = label.toString()
                    }
                    val titleView = TextView(ctx).apply {
                        text = label
                        textSize = 14f
                        setTextColor(Glass.text)
                        setPadding(Glass.dp(ctx, 6), Glass.dp(ctx, 10), 0, Glass.dp(ctx, 10))
                    }
                    row.addView(check, LinearLayout.LayoutParams(Glass.dp(ctx, 42), Glass.dp(ctx, 44)))
                    row.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    row.setOnClickListener { check.isChecked = !check.isChecked }
                    check.setOnCheckedChangeListener { _, isChecked ->
                        checked[index] = isChecked
                        multiChoiceChecked = checked
                        multiChoiceListener?.invoke(d, index, isChecked)
                    }
                    body.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
            }
            col.addView(CappedScrollView(ctx, 0.62f).apply { addView(body) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (positive != null || negative != null) {
                val row = LinearLayout(ctx).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL; setPadding(0, Glass.dp(ctx, 10), 0, 0) }
                negative?.let { (label, l) -> row.addView(Glass.pillButton(ctx, label.toString(), false) { d.dismiss(); l?.invoke(d, DialogInterface.BUTTON_NEGATIVE) }) }
                positive?.let { (label, l) ->
                    row.addView(Glass.pillButton(ctx, label.toString(), true) {
                        if (dismissOnPositive) d.dismiss()
                        l?.invoke(d, DialogInterface.BUTTON_POSITIVE)
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        .apply { leftMargin = Glass.dp(ctx, 8) })
                }
                col.addView(row)
            }
            d.setContentView(col)
            d.setOnShowListener { Glass.appear(col, if (bottomSheet) 60 else 18) }
            d.setCancelable(cancelable)
            d.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setDimAmount(0.62f)
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setLayout((ctx.resources.displayMetrics.widthPixels * (if (bottomSheet) 0.94f else 0.9f)).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
                if (bottomSheet) {
                    setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                    attributes = attributes.apply { y = Glass.dp(ctx, 12) }
                }
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
            return d
        }

        fun show(): GlassDialog = create().also { it.show() }
    }
}

/** Small pill message at the bottom of the screen instead of the grey system Toast. */
object GlassToast {
    private val ui = Handler(Looper.getMainLooper())
    private var current: View? = null

    fun show(ctx: Context, message: String, long: Boolean = false) {
        val activity = ctx as? Activity
        val host = activity?.findViewById<ViewGroup>(android.R.id.content)
        if (host == null) { Toast.makeText(ctx, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show(); return }
        ui.post {
            (current?.parent as? ViewGroup)?.removeView(current)
            val pill = TextView(ctx).apply {
                text = message; textSize = 13.5f; setTextColor(Glass.text); gravity = Gravity.CENTER
                setPadding(Glass.dp(ctx, 18), Glass.dp(ctx, 11), Glass.dp(ctx, 18), Glass.dp(ctx, 11))
                background = GradientDrawable().apply {
                    setColor(KumarTheme.alpha(KumarTheme.card, 238)); cornerRadius = Glass.dp(ctx, 22).toFloat(); setStroke(Glass.dp(ctx, 1), Glass.red)
                }
                elevation = Glass.dp(ctx, 8).toFloat()
                alpha = 0f
                maxWidth = (ctx.resources.displayMetrics.widthPixels * 0.88f).toInt()
            }
            host.addView(pill, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                .apply { bottomMargin = Glass.dp(ctx, 96) })
            current = pill
            pill.animate().alpha(1f).setDuration(160).start()
            ui.postDelayed({
                if (pill.parent != null) pill.animate().alpha(0f).setDuration(220).withEndAction { (pill.parent as? ViewGroup)?.removeView(pill) }.start()
            }, if (long) 3600L else 2200L)
        }
    }
}
