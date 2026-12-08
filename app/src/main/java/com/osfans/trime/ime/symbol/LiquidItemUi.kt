/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.symbol

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.graphics.drawable.StateListDrawable
import android.text.Spanned
import android.text.style.ImageSpan
import android.util.TypedValue
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.text.PrecomputedTextCompat
import androidx.core.widget.TextViewCompat
import com.osfans.trime.data.theme.CornerRadiusOverrides
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.keyboard.GestureFrame
import com.osfans.trime.util.setThemeLabel
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.gravityCenter
import splitties.views.setPaddingDp
import kotlin.math.roundToInt

class LiquidItemUi(
    override val ctx: Context,
    private val scope: ThemeScope,
) : Ui {
    private val theme: Theme get() = scope.theme

    val mainText: AppCompatTextView = view(::LiquidLabelView) {
        gravity = gravityCenter
        isSingleLine = true
        isClickable = false
        isFocusable = false
        background = null
        val maxTextSize = theme.style.keyTextSize.roundToInt().coerceAtLeast(6)
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
            this,
            6,
            maxTextSize,
            1,
            TypedValue.COMPLEX_UNIT_SP,
        )
        textSize = theme.style.keyTextSize
        typeface = theme.fonts.key
        setPaddingDp(10, 6, 10, 6)
        setTextColor(scope.colors.keyTextColor)
    }

    private val content = constraintLayout {
        background = scope.decorDrawable(
            "key_back_color",
            "key_border_color",
            dp(theme.style.keyBorder),
            dp(CornerRadiusOverrides.current().popup(theme.style.roundCorner)),
        )
        add(
            mainText,
            lParams(wrapContent, wrapContent) {
                centerInParent()
            },
        )
    }

    override val root = view(::GestureFrame) {
        add(content, lParams(matchParent, matchParent))
    }

    internal var fixedKeyStyle: FixedKeyStyle? = null

    private var label = ""
    private var fallback = ""

    private var emailLabelSize: Int? = null

    internal fun setEmailLabelSize(size: Int?) {
        if (emailLabelSize == size) return
        emailLabelSize = size
        // Single-line TextView normally measures as horizontally scrollable, which
        // prevents auto-size from fitting to the actual key width.
        mainText.setHorizontallyScrolling(size == null)
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
            mainText,
            6,
            size ?: theme.style.keyTextSize.roundToInt().coerceAtLeast(6),
            1,
            TypedValue.COMPLEX_UNIT_SP,
        )
    }

    fun setLabel(value: String, fallback: String = "", prepared: PrecomputedTextCompat? = null) {
        if (label == value && this.fallback == fallback) return
        label = value
        this.fallback = fallback
        val horizontalPadding = LiquidLabelSizing.horizontalPaddingDp(value)
        mainText.setPaddingDp(horizontalPadding, 6, horizontalPadding, 6)
        if (prepared != null) {
            mainText.text = prepared
            mainText.contentDescription = value
        } else {
            mainText.setThemeLabel(value, fallback, centerIcon = fixedKeyStyle != null)
        }
    }

    /** Restyles the item after a scheme switch. */
    fun refreshColors() {
        val style = fixedKeyStyle
        if (style != null) {
            mainText.includeFontPadding = false
            mainText.setTypeface(theme.fonts.key, if (style.bold) Typeface.BOLD else Typeface.NORMAL)
            mainText.isDuplicateParentStateEnabled = true
            content.isDuplicateParentStateEnabled = true
            mainText.setTextColor(
                ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()),
                    intArrayOf(scope.color(style.pressedText), scope.color(style.text)),
                ),
            )
            content.background = StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    scope.decorDrawable(
                        style.pressedBackground,
                        style.pressedBorder,
                        ctx.dp(theme.style.keyBorder),
                        ctx.dp(CornerRadiusOverrides.current().popup(theme.style.roundCorner)),
                    ),
                )
                addState(
                    intArrayOf(),
                    scope.decorDrawable(
                        style.background,
                        style.border,
                        ctx.dp(theme.style.keyBorder),
                        ctx.dp(CornerRadiusOverrides.current().popup(theme.style.roundCorner)),
                    ),
                )
            }
            mainText.setThemeLabel(label, fallback, centerIcon = true)
            return
        }
        mainText.setTextColor(scope.colors.keyTextColor)
        mainText.setThemeLabel(label, fallback)
        content.background = scope.decorDrawable(
            "key_back_color",
            "key_border_color",
            ctx.dp(theme.style.keyBorder),
            ctx.dp(CornerRadiusOverrides.current().popup(theme.style.roundCorner)),
        )
    }
}

/** ImageSpan drawables do not inherit TextView's stateful text colors. */
private class LiquidLabelView(context: Context) : AppCompatTextView(context) {
    override fun drawableStateChanged() {
        super.drawableStateChanged()
        val label = text as? Spanned ?: return
        label.getSpans(0, label.length, ImageSpan::class.java).forEach {
            it.drawable.colorFilter = PorterDuffColorFilter(currentTextColor, PorterDuff.Mode.SRC_IN)
        }
        invalidate()
    }
}
