/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.symbol

import kotlin.math.roundToInt

/**
 * Long email and URL fragments would otherwise be clipped by the fixed symbol
 * cell. They use tighter padding so Android's auto-sizing can shrink the label
 * just enough to keep the whole text visible.
 */
internal object LiquidLabelSizing {
    private const val COMPACT_LABEL_LENGTH = 5

    fun emailTextSizeSp(themeSize: Float, label: String): Int =
        themeSize.roundToInt().coerceAtLeast(6).let { if (label.length >= COMPACT_LABEL_LENGTH) it.coerceAtMost(16) else it }

    fun horizontalPaddingDp(label: String): Int = if (label.length >= COMPACT_LABEL_LENGTH) 2 else 10
}
