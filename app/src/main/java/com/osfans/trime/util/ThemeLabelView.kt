// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.util

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ImageSpan
import android.widget.TextView
import com.mikepenz.iconics.IconicsDrawable

/** For ordinary TextViews, outside the keyboard's custom drawing path. */
fun TextView.setThemeLabel(label: String, fallback: String = "", centerIcon: Boolean = false) {
    val parsed = parseThemeLabel(label, fallback)
    val drawable = parsed.iconName?.let { name ->
        runCatching {
            IconicsDrawable(context, name).apply {
                require(icon != null)
                val size = textSize.toInt().coerceAtLeast(1)
                setBounds(0, 0, size, size)
                colorFilter = PorterDuffColorFilter(currentTextColor, PorterDuff.Mode.SRC_IN)
            }
        }.getOrNull()
    }
    text = if (drawable == null) {
        parsed.text
    } else {
        SpannableString("\uFFFC").apply {
            val span = if (centerIcon) CenteredThemeIconSpan(drawable) else ImageSpan(drawable, ImageSpan.ALIGN_BASELINE)
            setSpan(span, 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    contentDescription = parsed.text
}

/** Vertical line-box alignment instead of pushing a standalone key icon up to the baseline. */
private class CenteredThemeIconSpan(drawable: Drawable) : ImageSpan(drawable) {
    override fun draw(
        canvas: Canvas,
        text: CharSequence?,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        val icon = drawable
        val checkpoint = canvas.save()
        canvas.translate(x, (top + bottom) / 2f - icon.bounds.exactCenterY())
        icon.draw(canvas)
        canvas.restoreToCount(checkpoint)
    }
}
