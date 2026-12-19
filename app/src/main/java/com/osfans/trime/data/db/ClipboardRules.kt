// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.db

/** Called under ClipboardHelper's mutex. Fail closed rather than storing filtered text. */
internal class ClipboardRules {
    private var source: String? = null
    private var compiled: Set<Regex>? = null

    fun parse(value: String): Set<Regex>? {
        if (value != source) {
            compiled = try {
                value.lineSequence().filter { it.isNotEmpty() }.map { Regex(it) }.toSet()
            } catch (_: IllegalArgumentException) {
                null
            }
            source = value
        }
        return compiled
    }
}
