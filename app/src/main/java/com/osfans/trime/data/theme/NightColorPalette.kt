/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.theme

/**
 * A matching dark palette, selected only when the theme authors provide an
 * explicit night accent. Compose colors by role instead of inverting colors:
 * the keyboard stays dark and recognizable, with readable candidate and key
 * labels. Do not recolor a palette with image assets.
 */
internal object NightColorPalette {
    fun adapt(scheme: ColorScheme): ColorScheme {
        val accent = scheme["night_accent"]?.let(::parseAccent) ?: return scheme
        if (scheme.values.any(ColorTable::isImageValue)) return scheme

        val panel = blend(0x101218, accent, 0.10)
        val key = blend(0x272A33, accent, 0.19)
        val keyOff = blend(0x1D2028, accent, 0.20)
        val selected = blend(0x252A38, accent, 0.32)
        val border = blend(0x101218, accent, 0.16)
        val ink = blend(0xFAFAFD, accent, 0.055)
        val secondary = blend(0xE3E6ED, accent, 0.21)
        val accentInk = blend(0xF4F4FF, accent, 0.26)

        return scheme.toMutableMap().apply {
            fun applyColor(value: Int, vararg keys: String) {
                val color = "0x%08x".format(0xFF000000L or value.toLong())
                keys.forEach { put(it, color) }
            }

            applyColor(
                panel,
                "back_color", "root_background", "keyboard_back_color", "keyboard_background", "candidate_background",
                "liquid_keyboard_background", "text_back_color", "bkg",
            )
            applyColor(border, "border_color", "candidate_border_color", "candidate_separator_color", "key_border_color")
            applyColor(
                key,
                "key_back_color", "preview_back_color", "popup_back_color", "long_text_back_color",
                "baoe", "bh1", "bh2", "bh3", "bh4",
            )
            applyColor(keyOff, "off_key_back_color", "off_key_border_color", "bgn", "bbs")
            applyColor(
                selected,
                "hilited_back_color", "hilited_candidate_back_color", "hilited_candidate_button_color",
                "hilited_key_back_color", "hilited_key_border_color", "hilited_off_key_back_color", "hilited_off_key_border_color",
                "hilited_on_key_back_color", "hilited_popup_back_color", "on_key_back_color", "on_key_border_color", "accent", "benter",
            )
            applyColor(
                ink,
                "candidate_text_color", "text_color", "key_text_color", "off_key_text_color", "preview_text_color",
                "popup_text_color", "long_text_color", "tkg", "tgn", "tbs", "th1", "th2", "th3", "th4",
            )
            applyColor(secondary, "comment_text_color", "label_color", "key_symbol_color", "off_key_symbol_color")
            applyColor(
                accentInk,
                "hilited_text_color", "hilited_candidate_text_color", "hilited_comment_text_color", "hilited_label_color",
                "hilited_key_text_color", "hilited_key_symbol_color", "hilited_off_key_text_color", "hilited_off_key_symbol_color",
                "hilited_on_key_text_color", "hilited_on_key_symbol_color", "hilited_popup_text_color",
                "on_key_text_color", "on_key_symbol_color", "taoe", "tenter",
            )
        }
    }

    private fun parseAccent(value: String): Int? {
        val hex =
            when {
                value.startsWith("0x", ignoreCase = true) -> value.drop(2)
                value.startsWith("#") -> value.drop(1)
                else -> return null
            }
        return when {
            hex.length == 6 -> hex.toIntOrNull(16)
            hex.length == 8 && hex.startsWith("ff", ignoreCase = true) -> hex.drop(2).toIntOrNull(16)
            else -> null
        }
    }

    private fun blend(base: Int, accent: Int, weight: Double): Int {
        fun channel(shift: Int): Int {
            val a = (base ushr shift) and 255
            val b = (accent ushr shift) and 255
            return (a * (1 - weight) + b * weight + 0.5).toInt()
        }
        return (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }
}
