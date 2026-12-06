// SPDX-FileCopyrightText: 2026 Rime community
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.core

/** Opt-in compatibility for short codes explicitly pasted from the IME's clipboard. */
internal object ClipboardCodeCommit {
    fun shouldSplit(enabled: Boolean, text: String): Boolean = enabled && text.length in 4..8 && text.all { it in '0'..'9' }

    /** Never retry as a single paste after a partial write or a change of target. */
    suspend fun submit(
        code: String,
        sameEditor: () -> Boolean,
        commitDigit: (String) -> Boolean,
        betweenDigits: suspend () -> Unit,
    ) {
        for ((index, digit) in code.withIndex()) {
            if (!sameEditor() || !commitDigit(digit.toString())) return
            if (index < code.lastIndex) betweenDigits()
        }
    }
}
