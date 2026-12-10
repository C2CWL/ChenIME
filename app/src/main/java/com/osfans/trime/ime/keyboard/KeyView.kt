/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.c2cwl.chenime.R
import com.mikepenz.iconics.IconicsDrawable
import com.mikepenz.iconics.utils.sizeDp
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.popup.PopupAction
import com.osfans.trime.ime.popup.PopupDelegate
import com.osfans.trime.util.sp
import splitties.dimensions.dp
import timber.log.Timber

@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
class KeyView(
    context: Context,
    private val theme: Theme,
    private val key: Key,
    private val keyboard: Keyboard,
    private val keyboardView: KeyboardView,
    private val keyboardActionListener: KeyboardActionListener,
) : GestureFrame(context) {

    private val service: TrimeInputMethodService
        get() = keyboardView.service

    private val popup: PopupDelegate
        get() = keyboardView.popup

    private val usesSpaceLongPress = key.popup.isEmpty() && key.click?.let {
        it.code == KeyEvent.KEYCODE_SPACE && it.modifier == 0 && it.commit.isEmpty() && it.text.isEmpty()
    } == true
    private val spaceLongPressSwitchLanguage by AppPrefs.defaultInstance().keyboard.spaceLongPressSwitchLanguage

    private val symbolLabel: String
        get() = if (usesSpaceLongPress) {
            if (spaceLongPressSwitchLanguage) context.getString(R.string.input_language_short) else ""
        } else {
            key.symbolLabel
        }

    private var deleteGesture = DeleteGesture()

    private val deletedTextBuffer = ArrayDeque<String>()

    private var keyPressed = false
    override fun isPressed(): Boolean = keyPressed

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val symbolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    private var cachedIcon: IconicsDrawable? = null
    private var cachedIconName: String? = null

    private val cachedLocation = intArrayOf(0, 0)
    private val cachedBounds = Rect()
    private var boundsValid = false

    val bounds: Rect
        get() = cachedBounds.also {
            if (!boundsValid) updateBounds()
        }

    fun updateBounds() {
        val (x, y) = cachedLocation.also { getLocationInWindow(it) }
        cachedBounds.set(x + key.extraWidthLeft, y, x + width - key.extraWidthRight, y + height)
        boundsValid = true
    }

    init {
        setWillNotDraw(false)
        isRepeatable = if (usesSpaceLongPress) !spaceLongPressSwitchLanguage else key.click?.isRepeatable ?: false
        isSlideCursor = key.click?.isSlideCursor ?: false
        isSlideDelete = key.click?.isSlideDelete ?: false
        hasLongPress = usesSpaceLongPress || key.hasAction(KeyBehavior.LONG_CLICK)
        hasDouble = key.hasAction(KeyBehavior.DOUBLE_CLICK)
        hasLazyDouble = key.hasAction(KeyBehavior.LAZY_DOUBLE_CLICK)
        hasPopup = key.popup.isNotEmpty()

        onPress = {
            // Snapshot the preference on touch-down for both new and cached layouts.
            if (usesSpaceLongPress) isRepeatable = !spaceLongPressSwitchLanguage
            deleteGesture = DeleteGesture()
            if (keyboard.firstPressedKeyIndex == -1) keyboard.firstPressedKeyIndex = id
            setPressedState(true)
            key.getCode(KeyBehavior.CLICK).let { keyboardActionListener.onPress(it) }
            showPopupPreview()
        }

        onRelease = { behavior, isFromLongPress ->
            Timber.d("KeyView release: label=${key.getLabel()}, behavior=$behavior, fromLongPress=$isFromLongPress")
            if (isFromLongPress) {
                if (usesSpaceLongPress) {
                    if (behavior == KeyBehavior.CLICK) {
                        // Use normal Rime space handling, including candidate selection.
                        // LONG_CLICK on lift is cleanup, not one extra space.
                        keyboardActionListener.onKey(KeyEvent.KEYCODE_SPACE, 0)
                    } else {
                        setPressedState(false)
                        dismissPopupPreview()
                    }
                } else if (hasPopup) {
                    val triggerAction = PopupAction.TriggerAction(id)
                    popup.listener.onPopupAction(triggerAction)
                    triggerAction.outAction?.let { action ->
                        keyboardActionListener.onPopupAction(theme.resolveAction(action))
                        dismissPopupPreview()
                    }
                    setPressedState(false)
                } else if (isRepeatable) {
                    key.getAction(KeyBehavior.CLICK)?.let { processKeyAction(it, KeyBehavior.CLICK) }
                }
            } else {
                when (behavior) {
                    KeyBehavior.CLICK -> {
                        val pressedIdx = keyboard.firstPressedKeyIndex
                        val actionBehavior = if (pressedIdx != -1 && pressedIdx != id) KeyBehavior.COMBO else behavior
                        key.getAction(actionBehavior)?.let { processKeyAction(it, actionBehavior) }
                    }

                    KeyBehavior.DOUBLE_CLICK, KeyBehavior.LAZY_DOUBLE_CLICK,
                    KeyBehavior.SWIPE_UP, KeyBehavior.SWIPE_DOWN, KeyBehavior.SWIPE_LEFT, KeyBehavior.SWIPE_RIGHT,
                    -> {
                        key.getAction(behavior)?.let { processKeyAction(it, behavior) }
                    }

                    else -> Unit
                }

                setPressedState(false)
                dismissPopupPreview()
            }
            if (keyboard.firstPressedKeyIndex == id) keyboard.firstPressedKeyIndex = -1
        }

        hasClearSwipe = key.getAction(KeyBehavior.SWIPE_UP)?.command == "clear_all"

        onSwipe = { direction ->
            setPressedState(true)
            if (direction == KeyBehavior.CLICK) {
                dismissPopupPreview()
            } else {
                showPopupPreview(direction)
            }
        }

        onSlide = { delta, _, _ ->
            if (isSlideCursor) {
                when {
                    delta > 0 -> keyboardActionListener.onAction(theme.resolveAction("Right"))
                    delta < 0 -> keyboardActionListener.onAction(theme.resolveAction("Left"))
                }
            } else if (isSlideDelete) {
                val gesture = deleteGesture
                service.postRimeJob {
                    // Latch for the whole gesture: later steps must not reach the editor
                    // after the first step has cleared preedit.
                    val isComposing = statusCached.isComposing
                    if (gesture.consume(isComposing)) {
                        if (isComposing) clearComposition()
                        return@postRimeJob
                    }
                    val ic = service.currentInputConnection ?: return@postRimeJob
                    when {
                        delta < 0 -> {
                            val beforeText = ic.getTextBeforeCursor(1, 0) ?: ""
                            if (beforeText.isNotEmpty()) {
                                deletedTextBuffer.addFirst(beforeText.toString())
                                ic.deleteSurroundingText(1, 0)
                            }
                        }

                        delta > 0 -> {
                            if (deletedTextBuffer.isNotEmpty()) {
                                ic.commitText(deletedTextBuffer.removeFirst(), 1)
                            }
                        }
                    }
                }
            }
        }

        onLongClick = {
            if (usesSpaceLongPress) {
                if (!isRepeatable) keyboardActionListener.onSwitchInputLanguage()
                setPressedState(false)
                dismissPopupPreview()
            } else if (key.popup.isNotEmpty()) {
                dismissPopupPreview()
                showPopupKeyboard()
            } else if (hasLongPress) {
                key.getAction(KeyBehavior.LONG_CLICK)?.let {
                    processKeyAction(it, KeyBehavior.LONG_CLICK)
                    setPressedState(false)
                    dismissPopupPreview()
                }
            }
        }

        onPopupDrag = { x, y ->
            // Popup coordinates are relative to the visible key, not its extended hit area.
            popup.listener.onPopupAction(PopupAction.ChangeFocusAction(id, x - key.extraWidthLeft, y))
        }

        onCancel = {
            service.postRimeJob { deletedTextBuffer.clear() }
            setPressedState(false)
            dismissPopupPreview()
        }
    }

    override fun onDetachedFromWindow() {
        if (usesSpaceLongPress) {
            cancelTouchGesture()
            if (keyboard.firstPressedKeyIndex == id) keyboard.firstPressedKeyIndex = -1
        }
        super.onDetachedFromWindow()
    }

    fun setPressedState(pressed: Boolean) {
        if (keyPressed != pressed) {
            keyPressed = pressed
            if (pressed) {
                key.onPressed()
            } else {
                key.onReleased()
            }
            invalidate()
        }
    }

    private fun processKeyAction(action: KeyAction, behavior: KeyBehavior) {
        Timber.d("processKeyAction: type=$behavior")

        if (action.isModifierKey) {
            keyboard.clickModifierKey(
                action.isShiftLock xor (behavior == KeyBehavior.LONG_CLICK),
                action.modifierKeyOnMask,
            )
            keyboardView.invalidateAllKeys()
            return
        }

        if (behavior == KeyBehavior.LONG_CLICK) {
            keyboardActionListener.onPopupAction(action)
        } else {
            keyboardActionListener.onAction(action)
        }

        val hookArrow = if (keyboardView.hookShiftArrow) {
            when (action.code) {
                in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT -> true
                KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END -> true
                else -> false
            }
        } else {
            false
        }

        if (!hookArrow) {
            if (keyboard.refreshModifier()) {
                keyboardView.invalidateAllKeys()
            }
        }
    }

    private fun showPopupKeyboard() {
        val popupKeys = key.popup
        if (popupKeys.isEmpty()) return

        popup.listener.onPopupAction(
            PopupAction.ShowKeyboardAction(id, popupKeys, bounds),
        )
    }

    private fun showPopupPreview(behavior: KeyBehavior = KeyBehavior.CLICK) {
        val action = key.getAction(behavior)
        val hint = when (action?.command) {
            "clear_all" -> context.getString(R.string.swipe_clear)
            "restore_cleared" -> context.getString(R.string.swipe_restore_clear)
            else -> null
        }
        if (!keyboardView.popupOnKeyPress && (behavior == KeyBehavior.CLICK || hint == null)) return
        if (behavior != KeyBehavior.CLICK && action == null) {
            dismissPopupPreview()
            return
        }
        val text = hint ?: key.getPreviewText(behavior).let {
            if (behavior == KeyBehavior.CLICK) keyLabelForDisplay(it, keyboardView.uppercaseKeyLabels, keyboard.isShifted) else it
        }
        if (text.isNotEmpty()) popup.listener.onPopupAction(PopupAction.PreviewAction(id, text, bounds, capsule = hint != null && behavior != KeyBehavior.CLICK))
    }

    private fun dismissPopupPreview() {
        popup.listener.onPopupAction(
            PopupAction.DismissAction(id),
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val totalWidth = key.width + key.extraWidthLeft + key.extraWidthRight
        val desiredWidth = totalWidth + paddingLeft + paddingRight
        val desiredHeight = key.height + paddingTop + paddingBottom

        setMeasuredDimension(
            resolveSize(desiredWidth, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        boundsValid = false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        drawBackground(canvas, key)

        val label = key.getLabel().let {
            if (it == "enter_labels") {
                keyboardView.labelEnter
            } else if (key.isShift && key.isOn) {
                "ic@apple_keyboard_caps"
            } else if (it == "ic@apple_keyboard_shift" && keyboard.isShifted) {
                "ic@arrow_up_bold"
            } else {
                keyLabelForDisplay(it, keyboardView.uppercaseKeyLabels, keyboard.isShifted)
            }
        }

        if (label.isNotEmpty() || key.icon.isNotEmpty()) {
            drawLabel(canvas, label)
        }

        val symbol = symbolLabel
        if (symbol.isNotEmpty()) {
            drawSymbol(canvas, symbol)
        }

        val hint = key.hint
        if (hint.isNotEmpty()) {
            drawSymbol(canvas, hint, isTop = false)
        }
    }

    private fun drawBackground(canvas: Canvas, k: Key) {
        val bg = k.getBackgroundDrawable() ?: return

        if (bg is GradientDrawable) {
            if (k.roundCornerOverridden) {
                bg.cornerRadius = dp(k.roundCorner)
            } else {
                k.roundCorner.takeIf { it > 0f }?.let { bg.cornerRadius = dp(it) }
            }
            k.keyBorder.takeIf { it > 0 }?.let { bg.setStroke(dp(it), k.getBorderColor()) }
        }

        bg.setBounds(
            paddingLeft,
            paddingTop,
            width - paddingRight,
            height - paddingBottom,
        )
        bg.draw(canvas)
    }

    private val labelOffsetY: Float
        get() = if (key.hasExplicitTextOffsetY ||
            (!keyboardView.hideKeySymbol && symbolLabel.isNotEmpty()) ||
            (!keyboardView.hideKeyHint && key.hint.isNotEmpty())
        ) {
            key.keyTextOffsetY
        } else {
            if (key.isPressed) key.keyPressOffsetY else 0f
        }

    private fun drawLabel(canvas: Canvas, label: String) {
        val textColor = key.getTextColor()
        val textSize = sp(key.keyTextSize.takeIf { it > 0 } ?: if (label.length > 1 && !label.isIconFont) keyboardView.keyLongTextSize else keyboardView.keyTextSize)

        if (key.icon.isNotEmpty() && !label.isIconFont) {
            drawLabelWithIcon(canvas, label, key.icon, textSize, textColor)
        } else if (label.isIconFont) {
            drawIcon(canvas, label, textSize.toInt(), textColor, key.keyTextOffsetX, labelOffsetY)
        } else {
            textPaint.apply {
                color = textColor
                this.textSize = textSize
                typeface = theme.fonts.key
                clearShadowLayer()
            }

            val centerX = (width - paddingLeft - paddingRight) / 2f + paddingLeft
            val centerY = (height - paddingTop - paddingBottom) / 2f + paddingTop
            val fontMetrics = textPaint.fontMetrics
            val adjustmentY = -(fontMetrics.ascent + fontMetrics.descent) / 2f

            val x = centerX + sp(key.keyTextOffsetX)
            val y = centerY + adjustmentY + sp(labelOffsetY)
            if (DistinctLetterGlyph.enabled(label)) {
                DistinctLetterGlyph.draw(canvas, label, x, y, textPaint)
            } else {
                canvas.drawText(label, x, y, textPaint)
            }
        }
    }

    private var cachedLabelIconName: String? = null
    private var cachedLabelIcon: Drawable? = null

    private fun drawableByName(name: String): Drawable? {
        if (name.isEmpty()) return null
        if (cachedLabelIconName == name) return cachedLabelIcon
        val resId = context.resources.getIdentifier(name, "drawable", context.packageName)
        val drawable = if (resId != 0) ContextCompat.getDrawable(context, resId) else null
        cachedLabelIconName = name
        cachedLabelIcon = drawable
        return drawable
    }

    /**
     * Draw a resource icon stacked above the label, always visible (unlike
     * key symbols, which concise mode hides). Used for 剪切 / 复制 / 粘贴.
     */
    private fun drawLabelWithIcon(
        canvas: Canvas,
        label: String,
        iconName: String,
        textSize: Float,
        textColor: Int,
    ) {
        val icon = drawableByName(iconName)
        val centerX = (width - paddingLeft - paddingRight) / 2f + paddingLeft + sp(key.keyTextOffsetX)
        val centerY = (height - paddingTop - paddingBottom) / 2f + paddingTop + sp(labelOffsetY)
        val contentWidth = (width - paddingLeft - paddingRight).coerceAtLeast(1)
        val contentHeight = (height - paddingTop - paddingBottom).coerceAtLeast(1)

        if (icon == null || label.isEmpty()) {
            if (icon != null) {
                val size = minOf(contentWidth, contentHeight, textSize.toInt() * 2).coerceAtLeast(1)
                icon.colorFilter = PorterDuffColorFilter(textColor, PorterDuff.Mode.SRC_IN)
                icon.setBounds(
                    (centerX - size / 2f).toInt(),
                    (centerY - size / 2f).toInt(),
                    (centerX + size / 2f).toInt(),
                    (centerY + size / 2f).toInt(),
                )
                icon.draw(canvas)
            } else if (label.isNotEmpty()) {
                textPaint.apply {
                    color = textColor
                    this.textSize = textSize
                    typeface = theme.fonts.key
                    clearShadowLayer()
                }
                val fontMetrics = textPaint.fontMetrics
                val y = centerY - (fontMetrics.ascent + fontMetrics.descent) / 2f
                canvas.drawText(label, centerX, y, textPaint)
            }
            return
        }

        textPaint.apply {
            color = textColor
            this.textSize = textSize * 0.85f
            typeface = theme.fonts.key
            clearShadowLayer()
        }
        val fontMetrics = textPaint.fontMetrics
        val textHeight = fontMetrics.descent - fontMetrics.ascent
        val gap = dp(3)
        val maxIcon = (contentHeight * 0.42f).toInt().coerceAtLeast(1)
        val iconSize = minOf(maxIcon, (contentWidth * 0.45f).toInt(), (textSize * 1.15f).toInt()).coerceAtLeast(1)
        val total = iconSize + gap + textHeight
        val top = centerY - total / 2f

        icon.colorFilter = PorterDuffColorFilter(textColor, PorterDuff.Mode.SRC_IN)
        icon.setBounds(
            (centerX - iconSize / 2f).toInt(),
            top.toInt(),
            (centerX + iconSize / 2f).toInt(),
            (top + iconSize).toInt(),
        )
        icon.draw(canvas)

        val textY = top + iconSize + gap - fontMetrics.ascent
        canvas.drawText(label, centerX, textY, textPaint)
    }

    private fun drawIcon(
        canvas: Canvas,
        iconName: String,
        size: Int,
        color: Int,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        isTop: Boolean? = null,
    ) {
        val halfSize = size / 2

        val cmdName = iconName.toIconName()
        val icon = if (cachedIconName == cmdName) {
            cachedIcon!!
        } else {
            IconicsDrawable(context, cmdName).apply {
                sizeDp = size
            }.also {
                cachedIcon = it
                cachedIconName = cmdName
            }
        }

        icon.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)

        val centerX = (width - paddingLeft - paddingRight) / 2f + paddingLeft + sp(offsetX)

        val centerY = when (isTop) {
            true -> paddingTop + halfSize + sp(offsetY)
            false -> height - paddingBottom - size + sp(offsetY)
            null -> (height - paddingTop - paddingBottom) / 2f + paddingTop + sp(offsetY)
        }

        icon.setBounds(
            (centerX - halfSize).toInt(),
            (centerY - halfSize).toInt(),
            (centerX + halfSize).toInt(),
            (centerY + halfSize).toInt(),
        )
        icon.draw(canvas)
    }

    private fun drawSymbol(canvas: Canvas, text: String, isTop: Boolean = true) {
        if (isTop && keyboardView.hideKeySymbol) return
        if (!isTop && keyboardView.hideKeyHint) return

        val textColor = key.getSymbolColor()
        val textSize = sp(key.symbolTextSize.takeIf { it > 0f } ?: keyboardView.symbolTextSize)
        val offsetX = if (isTop) key.keySymbolOffsetX else key.keyHintOffsetX
        val offsetY = if (isTop) key.keySymbolOffsetY else key.keyHintOffsetY

        if (text.isIconFont) {
            drawIcon(canvas, text, textSize.toInt(), textColor, offsetX, offsetY, isTop)
        } else {
            symbolPaint.apply {
                color = textColor
                this.textSize = textSize
                typeface = theme.fonts.symbol
            }

            val lines = text.split("\n")
            val fontMetrics = symbolPaint.fontMetrics
            val lineHeight = fontMetrics.descent - fontMetrics.ascent
            val totalHeight = lineHeight * lines.size

            val centerX = (width - paddingLeft - paddingRight) / 2f + paddingLeft + sp(offsetX)
            val startY = if (isTop) {
                paddingTop - fontMetrics.top + sp(offsetY) - (totalHeight - lineHeight) / 2
            } else {
                height - paddingBottom - fontMetrics.bottom + sp(offsetY) - (totalHeight - lineHeight) / 2
            }

            for (i in lines.indices) {
                val lineY = startY + lineHeight * i
                canvas.drawText(lines[i], centerX, lineY, symbolPaint)
            }
        }
    }
}
