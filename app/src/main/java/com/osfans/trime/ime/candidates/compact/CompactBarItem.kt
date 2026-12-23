/*
 * SPDX-FileCopyrightText: 2026 ChenIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

import android.graphics.Paint

/**
 * Width of one compact-bar candidate's text and comment, not including cell padding.
 *
 * A right-side comment (correction hint, completion code) still counts:
 * omitting it makes the cell too narrow and clips both the text and the
 * comment. [commentGap] is the space between text and a right-side
 * comment, matching [com.osfans.trime.ime.candidates.CANDIDATE_COMMENT_GAP_DP].
 */
fun compactCandidateContentWidth(
    text: Float,
    comment: String,
    measuredCommentWidth: Float,
    commentOnRight: Boolean,
    commentGap: Float = 0f,
): Float {
    if (comment.isEmpty()) return text
    val commentWidth = measuredCommentWidth.coerceAtLeast(0f)
    return if (commentOnRight) {
        text + commentGap.coerceAtLeast(0f) + commentWidth
    } else {
        maxOf(text, commentWidth)
    }
}

/**
 * Pack compact-bar candidates onto a single row.
 * A candidate that is wider than the remaining space is still shown, shrunk
 * (to be ellipsized or auto-scaled) into that space, and later items wait
 * for the expanded panel. Long items are never skipped, and they must not
 * hide the candidates after them by wrapping off the row.
 */
fun packedCompactCount(
    widths: List<Float>,
    available: Float,
): Int {
    var used = 0f
    var count = 0
    for (width in widths) {
        val next = used + width
        if (count > 0 && next > available) break
        used = next
        count++
    }
    return count
}
