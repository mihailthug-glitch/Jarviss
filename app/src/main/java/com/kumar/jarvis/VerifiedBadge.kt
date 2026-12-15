package com.kumar.jarvis

import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ImageSpan

/** The blue verification badge shown after a user's name. */
object VerifiedBadge {
    const val INFO = "Синяя галочка означает, что аккаунт верифицирован и подлинность аккаунта подтверждена."

    fun name(ctx: Context, name: String, verified: Boolean, sizeDp: Int = 17): CharSequence {
        if (!verified) return name
        val icon = ctx.getDrawable(R.drawable.ic_verified) ?: return name
        val size = (sizeDp * ctx.resources.displayMetrics.density).toInt()
        icon.setBounds(0, 0, size, size)
        return SpannableStringBuilder(name).append(" ✓").apply {
            setSpan(ImageSpan(icon, ImageSpan.ALIGN_BOTTOM), length - 1, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}
