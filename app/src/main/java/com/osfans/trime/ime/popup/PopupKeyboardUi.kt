/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.osfans.trime.ime.popup

import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import androidx.appcompat.widget.AppCompatImageView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.view.isVisible
import com.mikepenz.iconics.IconicsDrawable
import com.mikepenz.iconics.utils.sizeDp
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.core.AutoScaleTextView
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.keyboard.isIconFont
import com.osfans.trime.ime.keyboard.toIconName
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.view
import splitties.views.gravityCenter
import splitties.views.gravityEnd
import splitties.views.gravityStart
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Popup grids use an odd column count when they are wide enough, so the focused
 * column can be centered on the trigger key instead of leaving one extra column
 * on either side.
 */
internal fun popupGridSize(keyCount: Int): Pair<Int, Int> {
    if (keyCount <= 0) return 1 to 1
    val rowCount = ceil(keyCount / 5f).toInt().coerceAtLeast(1)
    var columnCount = (keyCount / rowCount.toFloat()).roundToInt().coerceAtLeast(1)
    if (keyCount >= 7 && columnCount >= 4 && columnCount % 2 == 0) columnCount--
    val adjustedRowCount = ceil(keyCount / columnCount.toFloat()).toInt()
    return adjustedRowCount to columnCount
}

// Width hints are display-only; the original key action is still triggered.
internal fun punctuationWidthHint(label: String): String? = when (label) {
    "，", "。", "！", "？", "：", "；", "（", "）", "＋", "－", "％", "＝" -> "全"
    ",", ".", "!", "?", ":", ";", "(", ")", "+", "-", "%", "=" -> "半"
    else -> null
}

internal data class PunctuationKeycap(val label: String, val width: String?)

// Only Rime-routed !/? in the period popup are remapped. Literal operators
// still show the characters their explicit commit actions insert.
internal fun popupPunctuationKeycap(
    action: String,
    label: String,
    punctuationPreview: (String) -> String?,
): PunctuationKeycap {
    val followsRime = (action == "exclam" && label == "!") || (action == "question" && label == "?")
    val committed = if (followsRime) punctuationPreview(label) else label
    return PunctuationKeycap(committed ?: label, committed?.let(::punctuationWidthHint))
}

// Explicit physical columns for the two bundled bottom punctuation menus.
internal fun bottomPunctuationRows(keys: List<String>): List<List<Int?>>? {
    val visualRows = when (keys.firstOrNull()) {
        "comma" -> listOf(
            listOf("colon", "comma", "semicolon", "Literal_ideographic_comma"),
            listOf("Literal_left_parenthesis", "Literal_right_parenthesis", "Literal_left_double_quote", "Literal_right_double_quote"),
            listOf("Literal_left_book", "Literal_right_book", "Literal_left_single_quote", "Literal_right_single_quote"),
        )

        "Literal_chinese_period" -> listOf(
            listOf("Literal_middle_dot", "Literal_period", "Literal_chinese_period", "Literal_ellipsis"),
            listOf("exclam", "question", "Literal_percent", "Literal_equal"),
            listOf("Literal_plus", "Literal_minus", "Literal_multiply", "Literal_divide"),
        )

        else -> return null
    }
    val optionalKey = if (keys.first() == "comma") "Literal_ideographic_comma" else "Literal_middle_dot"
    val actualRows = if (optionalKey !in keys) {
        // Preserve four columns on older generated themes that still lack the fill key.
        visualRows.map { row -> row.map { if (it == optionalKey) null else it } }
    } else {
        visualRows
    }
    val expected = actualRows.flatten().filterNotNull()
    if (keys.size != expected.size || keys.toSet() != expected.toSet()) return null
    return actualRows.map { row -> row.map { key -> key?.let(keys::indexOf) } }
}

/**
 * @param ctx [Context]
 * @param scope [ThemeScope]
 * @param outerBounds bound [Rect] of [PopupDelegate] root view.
 * @param triggerBounds bound [Rect] of popup trigger view. Used to calculate free space of both sides and
 * determine column order. See [focusColumn] and [columnOrder].
 * @param onDismissSelf callback when popup keyboard wants to close
 * @param radius popup keyboard and key radius
 * @param keyWidth key width in popup keyboard
 * @param keyHeight key height in popup keyboard
 * @param popupHeight popup preview view height. Used to transform gesture coordinate from
 * trigger view to popup keyboard view. See [offsetX] and [offsetY].
 * @param keys character to commit when triggered
 * @param labels symbols to show on keys
 */
class PopupKeyboardUi(
    override val ctx: Context,
    scope: ThemeScope,
    outerBounds: Rect,
    triggerBounds: Rect,
    onDismissSelf: PopupContainerUi.() -> Unit = {},
    private val radius: Float,
    private val keyWidth: Int,
    private val keyHeight: Int,
    private val popupHeight: Int,
    private val keys: List<String>,
    private val labels: List<String>,
    private val punctuationPreview: (String) -> String? = { null },
) : PopupContainerUi(ctx, scope, outerBounds, triggerBounds, onDismissSelf) {

    val theme: Theme get() = scope.theme

    inner class PopupKeyUi(val text: String, widthHint: String?) : Ui {
        override val ctx: Context = this@PopupKeyboardUi.ctx

        val textView = view(::AutoScaleTextView) {
            distinctLetterLabels = true
            scaleMode = AutoScaleTextView.Mode.Proportional
            textSize = theme.style.popupTextSize
            setTextColor(scope.colors.popupTextColor)
            typeface = theme.fonts.popup
        }

        val imageView = view(::AppCompatImageView) {}

        val hintView = widthHint?.let { hint ->
            view(::AppCompatTextView) {
                this.text = hint
                textSize = 9f
                setTextColor(scope.colors.popupTextColor)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        }

        override val root = frameLayout {
            add(
                textView,
                lParams {
                    gravity = gravityCenter
                },
            )
            add(
                imageView,
                lParams {
                    gravity = gravityCenter
                },
            )
            hintView?.let { hint ->
                add(
                    hint,
                    lParams {
                        gravity = Gravity.TOP or Gravity.END
                        rightMargin = ctx.dp(4)
                        topMargin = ctx.dp(2)
                    },
                )
            }
        }

        init {
            if (text.isIconFont) {
                imageView.setImageDrawable(
                    IconicsDrawable(ctx, text.toIconName()).apply {
                        sizeDp = theme.style.popupTextSize.toInt()
                        colorFilter = PorterDuffColorFilter(scope.colors.popupTextColor, PorterDuff.Mode.SRC_IN)
                    },
                )
                imageView.isVisible = true
                textView.isVisible = false
            } else {
                textView.text = text
                textView.isVisible = true
                imageView.isVisible = false
            }
        }
    }

    private val inactiveBackground = GradientDrawable().apply {
        cornerRadius = radius
        setColor(scope.colors.popupBackColor)
    }

    private val focusBackground = GradientDrawable().apply {
        cornerRadius = radius
        setColor(scope.colors.hilitedPopupBackColor)
    }

    private val punctuationRows = bottomPunctuationRows(keys)
    private val cellWidth = if (punctuationRows != null) {
        val available = outerBounds.width() / punctuationRows.first().size
        if (available > 0) keyWidth.coerceIn(1, available) else keyWidth
    } else {
        keyWidth
    }

    private val rowCount: Int
    private val columnCount: Int

    // those 2 variables meas initial focus row/column during initialization
    private val focusRow: Int
    private val focusColumn: Int

    init {
        val (rows, columns) = punctuationRows?.let { it.size to it.first().size } ?: popupGridSize(keys.size)
        rowCount = rows
        columnCount = columns

        focusRow = 0
        focusColumn = punctuationRows?.first()?.indexOf(0)
            ?: calcInitialFocusedColumn(columnCount, cellWidth, outerBounds, triggerBounds)
    }

    /**
     * Offset on X axis made up of 2 parts:
     *  1. from trigger view bounds left to popup entry view left
     *  2. from left-most column to initial focused column
     *
     * Offset on Y axis made up of 2 parts as well:
     *  1. from trigger view top to popup entry view top
     *  2. from top-most row to initial focused row (bottom row)
     *
     * ```
     *                    c───┬───┬───┐
     *                    │   │ 4 │ 5 │
     *                 ┌─ ├───p───┼───┤ ─┐
     *   popupKeyHeight│  │ 3 │ 1 │ 2 │  │
     *                 └─ └───┼───┼───┘  │
     *                        │   │      │popupHeight
     *                 ┌───── │o─┐│      │
     *  bounds.height()│      ││a││      │
     *                 └───── └┴─┴┘ ─────┘
     * ```
     * o: trigger view top-left origin
     *
     * p: popup preview ([PopupEntryUi]) top-left origin
     *
     * c: container view top-left origin
     *
     * Applying only `1.` parts of both X and Y offset, the origin should transform from `o` to `p`.
     * `2.` parts of both offset transform it from `p` to `c`.
     */
    override val offsetX = (((triggerBounds.width() - cellWidth) / 2) - (cellWidth * focusColumn)).let { centered ->
        if (punctuationRows != null && outerBounds.width() > 0) {
            val min = outerBounds.left - triggerBounds.left
            val max = (outerBounds.right - triggerBounds.left - cellWidth * columnCount).coerceAtLeast(min)
            centered.coerceIn(min, max)
        } else {
            centered
        }
    }
    override val offsetY = (triggerBounds.height() - popupHeight) - (keyHeight * (rowCount - 1))

    private val columnOrder = createColumnOrder(columnCount, focusColumn)

    /**
     * row with smaller index displays at bottom.
     * for example, keyOrders array:
     * ```
     * [[2, 0, 1, 3], [6, 4, 5, 7]]
     * ```
     * displays as
     * ```
     * | 6 | 4 | 5 | 7 |
     * | 2 | 0 | 1 | 3 |
     * ```
     * in which `0` indicates default focus
     */
    private val keyOrders = Array(rowCount) { row ->
        IntArray(columnCount) { col -> if (punctuationRows != null) punctuationRows[row][col] ?: -1 else row * columnCount + columnOrder[col] }
    }

    private var focusedIndex = keyOrders[focusRow][focusColumn]

    private val keyUis = labels.mapIndexed { index, label ->
        val displayLabel =
            if (label.length == 1 && label[0].code < 128) {
                label
            } else {
                val action = theme.resolveAction(label)
                // Literal letter choices keep their case even when the keyboard is shifted.
                val literalLetter = action.commit.takeIf { it.length == 1 && (it[0] in 'a'..'z' || it[0] in 'A'..'Z') }
                (literalLetter ?: action.getLabel(KeyboardWindow.currentKeyboard)).let {
                    when {
                        it.isIconFont -> it
                        it.isNotEmpty() -> String(Character.toChars(it.codePointAt(0)))
                        else -> ""
                    }
                }
            }

        val keycap = if (punctuationRows != null) {
            popupPunctuationKeycap(keys[index], displayLabel, punctuationPreview)
        } else {
            PunctuationKeycap(displayLabel, null)
        }
        PopupKeyUi(keycap.label, keycap.width)
    }

    init {
        markFocus(focusedIndex)
    }

    override val root = verticalLayout root@{
        background = inactiveBackground
        outlineProvider = ViewOutlineProvider.BACKGROUND
        elevation = dp(2f)
        // add rows in reverse order, because newly added view shows at bottom
        for (i in rowCount - 1 downTo 0) {
            val order = keyOrders[i]
            add(
                horizontalLayout row@{
                    for (j in 0 until columnCount) {
                        val keyUi = keyUis.getOrNull(order[j])
                        if (keyUi == null && punctuationRows != null) {
                            add(View(ctx), lParams(cellWidth, keyHeight))
                        } else if (keyUi == null) {
                            // align columns to right (end) when first column is empty, eg.
                            // |   | 6 | 5 | 4 |(no free space)
                            // | 3 | 2 | 1 | 0 |(no free space)
                            gravity = if (j == 0) gravityEnd else gravityStart
                        } else {
                            add(keyUi.root, lParams(cellWidth, keyHeight))
                        }
                    }
                },
                lParams(width = matchParent),
            )
        }
    }

    private fun markFocus(index: Int) {
        keyUis.getOrNull(index)?.apply {
            root.background = focusBackground
            val color = scope.colors.hilitedPopupTextColor
            textView.setTextColor(color)
            hintView?.setTextColor(color)
            imageView.drawable?.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        }
    }

    private fun markInactive(index: Int) {
        keyUis.getOrNull(index)?.apply {
            root.background = null
            val color = scope.colors.popupTextColor
            textView.setTextColor(color)
            hintView?.setTextColor(color)
            imageView.drawable?.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        }
    }

    override fun refreshColors() {
        inactiveBackground.setColor(scope.colors.popupBackColor)
        focusBackground.setColor(scope.colors.hilitedPopupBackColor)
        keyUis.forEachIndexed { index, _ ->
            if (index == focusedIndex) markFocus(index) else markInactive(index)
        }
    }

    override fun onChangeFocus(x: Float, y: Float): Boolean {
        // move to next row when gesture moves above 30% from bottom of current row
        var newRow = rowCount - (y / keyHeight - 0.2).roundToInt()
        // move to next column when gesture moves out of current column
        var newColumn = floor(x / cellWidth).toInt()
        // retain focus when gesture moves between ±2 rows/columns of range
        if (newRow < -2 || newRow > rowCount + 1 || newColumn < -2 || newColumn > columnCount + 1) {
            onDismissSelf(this)
            return true
        }
        newRow = limitIndex(newRow, rowCount)
        newColumn = limitIndex(newColumn, columnCount)
        val newFocus = keyOrders[newRow][newColumn]
        if (newFocus in keyUis.indices) {
            markInactive(focusedIndex)
            markFocus(newFocus)
            focusedIndex = newFocus
        }
        return false
    }

    override fun onTrigger(): String? = keys.getOrNull(focusedIndex)
}
