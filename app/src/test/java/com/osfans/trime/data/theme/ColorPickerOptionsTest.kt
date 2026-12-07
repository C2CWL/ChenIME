// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.theme

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class ColorPickerOptionsTest :
    StringSpec({
        val paired = mapOf("light_scheme" to "light", "dark_scheme" to "default")

        "follow system collapses the two explicit New layout variants but retains independent accents" {
            val schemes = linkedMapOf(
                "default" to paired,
                "light" to paired,
                "light_blue" to mapOf("night_accent" to "#3984ff"),
                "light_green" to mapOf("night_accent" to "#339955"),
            )
            val rows = ColorPickerOptions.entries(schemes, true)
            rows.map { it.primary } shouldBe listOf("default", "light_blue", "light_green")
            rows.single { "light" in it.ids }.primary shouldBe "default"
            ColorPickerOptions.entries(schemes, false).map { it.primary } shouldBe schemes.keys.toList()
        }

        "one-sided reciprocal links collapse but absent or mismatched links remain separate" {
            val schemes = linkedMapOf(
                "default" to mapOf("dark_scheme" to "steam"),
                "steam" to mapOf("light_scheme" to "default"),
                "custom" to mapOf("dark_scheme" to "missing"),
                "other" to mapOf("dark_scheme" to "steam"),
            )
            ColorPickerOptions.entries(schemes, true).map { it.ids } shouldBe
                listOf(listOf("default", "steam"), listOf("custom"), listOf("other"))
        }
    })
