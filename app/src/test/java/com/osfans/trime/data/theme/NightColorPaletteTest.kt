/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.theme

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.File
import kotlin.math.pow

class NightColorPaletteTest :
    StringSpec({
        "dark variants retain their accent with readable text on every keyboard surface" {
            val root = File("src/main/assets/shared")
            val sources = ThemeLoader.SourceLoader { resource -> ThemeLoader.findSourceFile(resource, listOf(root)) }
            val adapted =
                listOf("iflytek.trime", "tongwenfeng.trime").associateWith { id ->
                    val theme = ThemeLoader.decodeSource(id, sources.load(id, null)!!) { sources.load(it, null) }
                    val schemes = theme.presetColorSchemes
                    val optIn = schemes.filterValues { "night_accent" in it }
                    optIn.forEach { (key, original) ->
                        val night = ColorSchemeResolver.resolve(schemes, key, followSystemDayNight = true, isNightMode = true)
                        night["name"] shouldBe original["name"]
                        (night["key_back_color"] != original["key_back_color"]) shouldBe true
                        ColorSchemeResolver.resolve(schemes, key, true, false) shouldBe original
                        ColorSchemeResolver.resolve(schemes, key, false, true) shouldBe original
                        listOf(
                            "candidate_text_color" to "candidate_background",
                            "key_text_color" to "key_back_color",
                            "key_symbol_color" to "key_back_color",
                            "off_key_text_color" to "off_key_back_color",
                            "hilited_candidate_text_color" to "hilited_candidate_back_color",
                            "popup_text_color" to "popup_back_color",
                            "tgn" to "bgn",
                            "tenter" to "benter",
                        ).forEach { (text, background) ->
                            val l = luminance(night.getValue(background))
                            (l < 0.16) shouldBe true
                            ((luminance(night.getValue(text)) + 0.05) / (l + 0.05) >= 4.5) shouldBe true
                        }
                    }
                    optIn.mapValues { (id, _) -> ColorSchemeResolver.resolve(schemes, id, true, true) }
                }
            val newLayout = adapted.getValue("iflytek.trime")
            newLayout.keys shouldBe setOf("light_blue", "light_green")
            val blue = newLayout.getValue("light_blue")
            val green = newLayout.getValue("light_green")
            (blue["accent"] != green["accent"]) shouldBe true
            listOf("root_background", "keyboard_back_color", "key_back_color", "off_key_back_color").forEach { role ->
                blue[role] shouldBe green[role]
                val rgb = green.getValue(role).takeLast(6).chunked(2).map { it.toInt(16) }
                (rgb.max() - rgb.min() <= 10) shouldBe true
            }
            val panelY = luminance(green.getValue("root_background"))
            val keysY = luminance(green.getValue("key_back_color"))
            (keysY >= panelY * 2) shouldBe true
            ("aqua" in adapted.getValue("tongwenfeng.trime")) shouldBe true
        }

        "custom fixed and image schemes stay unmodified, and curated links take precedence" {
            val custom = mapOf("name" to "Imported", "back_color" to "0xffffffff")
            val imageTheme = custom + mapOf("night_accent" to "0xff3366ff", "root_background" to "photo.png")
            val invalid = custom + ("night_accent" to "unknown")
            val original = custom + mapOf("night_accent" to "0xff3366ff", "dark_scheme" to "linkedDark")
            val linkedDark = mapOf("back_color" to "0xff101010")
            val schemes = mapOf("default" to original, "linkedDark" to linkedDark, "custom" to custom, "image" to imageTheme, "invalid" to invalid)
            ColorSchemeResolver.resolve(schemes, "default", true, true) shouldBe linkedDark
            ColorSchemeResolver.resolve(schemes, "custom", true, true) shouldBe custom
            ColorSchemeResolver.resolve(schemes, "image", true, true) shouldBe imageTheme
            ColorSchemeResolver.resolve(schemes, "invalid", true, true) shouldBe invalid
        }
    }) {
    companion object {
        private fun luminance(color: String): Double {
            val rgb = color.takeLast(6).toInt(16)
            fun linear(shift: Int): Double {
                val channel = ((rgb ushr shift) and 255) / 255.0
                return if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
        }
    }
}
