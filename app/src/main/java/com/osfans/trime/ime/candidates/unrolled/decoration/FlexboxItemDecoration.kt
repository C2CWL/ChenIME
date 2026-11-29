// SPDX-FileCopyrightText: 2015 - 2026 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.candidates.unrolled.decoration

/**
 * Whether [position] should receive a trailing vertical separator.
 * When [decorateLast] is false, the last item has no extra width after it,
 * so a horizontal row cannot scroll into an empty gap.
 */
fun flexboxDecoratesItem(position: Int, itemCount: Int, decorateLast: Boolean): Boolean {
    if (itemCount <= 0 || position < 0 || position >= itemCount) return false
    return decorateLast || position != itemCount - 1
}
