/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.popup

import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe

class PopupGridSizeTest :
    BehaviorSpec({
        Given("an eleven-key punctuation popup") {
            When("sizing the grid") {
                val (rows, columns) = popupGridSize(11)
                Then("it uses a centered 4x3 grid") {
                    rows shouldBe 4
                    columns shouldBe 3
                }
            }
        }

        Given("the bundled bottom punctuation menus") {
            val commaKeys = listOf(
                "comma",
                "semicolon",
                "colon",
                "Literal_left_book",
                "Literal_right_book",
                "Literal_left_parenthesis",
                "Literal_right_parenthesis",
                "Literal_left_double_quote",
                "Literal_right_double_quote",
                "Literal_left_single_quote",
                "Literal_right_single_quote",
                "Literal_ideographic_comma",
            )
            val periodKeys = listOf(
                "Literal_chinese_period",
                "Literal_period",
                "exclam",
                "question",
                "Literal_ellipsis",
                "Literal_percent",
                "Literal_plus",
                "Literal_minus",
                "Literal_multiply",
                "Literal_divide",
                "Literal_equal",
                "Literal_middle_dot",
            )
            When("laying out the comma and period popups") {
                val commaRows = bottomPunctuationRows(commaKeys).orEmpty().map { row -> row.map { it?.let(commaKeys::get) } }
                val periodRows = bottomPunctuationRows(periodKeys).orEmpty().map { row -> row.map { it?.let(periodKeys::get) } }
                Then("both use three four-column rows with the default keys on the inner columns") {
                    commaRows.map { it.size } shouldBe listOf(4, 4, 4)
                    periodRows.map { it.size } shouldBe listOf(4, 4, 4)
                    commaRows.first() shouldBe listOf("colon", "comma", "semicolon", "Literal_ideographic_comma")
                    periodRows.first() shouldBe listOf("Literal_middle_dot", "Literal_period", "Literal_chinese_period", "Literal_ellipsis")
                }
                Then("punctuation and operator pairs are adjacent without losing any key") {
                    commaRows[1] shouldBe listOf(
                        "Literal_left_parenthesis",
                        "Literal_right_parenthesis",
                        "Literal_left_double_quote",
                        "Literal_right_double_quote",
                    )
                    commaRows[2] shouldBe listOf(
                        "Literal_left_book",
                        "Literal_right_book",
                        "Literal_left_single_quote",
                        "Literal_right_single_quote",
                    )
                    periodRows[1].let { it[0] to it[1] } shouldBe ("exclam" to "question")
                    periodRows[2] shouldBe listOf("Literal_plus", "Literal_minus", "Literal_multiply", "Literal_divide")
                    commaRows.flatten().filterNotNull().sorted() shouldBe commaKeys.sorted()
                    periodRows.flatten().filterNotNull().sorted() shouldBe periodKeys.sorted()
                }
                Then("customized menus keep the existing generic layout") {
                    bottomPunctuationRows(commaKeys.dropLast(1) + "custom_key") shouldBe null
                    bottomPunctuationRows(commaKeys.dropLast(1))?.first()?.last() shouldBe null
                    bottomPunctuationRows(periodKeys.dropLast(1))?.first()?.first() shouldBe null
                    bottomPunctuationRows(periodKeys.dropLast(2)) shouldBe null
                }
            }
        }

        Given("punctuation with look-alike width variants") {
            Then("the hint distinguishes width without labeling an unrelated middle dot") {
                punctuationWidthHint("，") shouldBe "全"
                punctuationWidthHint(",") shouldBe "半"
                punctuationWidthHint("。") shouldBe "全"
                punctuationWidthHint(".") shouldBe "半"
                punctuationWidthHint("·") shouldBe null
                punctuationWidthHint("、") shouldBe null
            }
        }

        Given("the period popup with a Rime punctuation mapping") {
            val chinese = mapOf("!" to "！", "?" to "？", "%" to "％", "=" to "＝")
            Then("the keycap and badge follow the mapped exclamation and question marks") {
                popupPunctuationKeycap("exclam", "!", chinese::get) shouldBe PunctuationKeycap("！", "全")
                popupPunctuationKeycap("question", "?", chinese::get) shouldBe PunctuationKeycap("？", "全")
            }
            Then("literal percent and equal stay half width") {
                popupPunctuationKeycap("Literal_percent", "%", chinese::get) shouldBe PunctuationKeycap("%", "半")
                popupPunctuationKeycap("Literal_equal", "=", chinese::get) shouldBe PunctuationKeycap("=", "半")
            }
            Then("ASCII mode retains the half width keycaps") {
                popupPunctuationKeycap("exclam", "!") { it } shouldBe PunctuationKeycap("!", "半")
                popupPunctuationKeycap("question", "?") { it } shouldBe PunctuationKeycap("?", "半")
            }
            Then("an uncertain output does not get a misleading width badge") {
                popupPunctuationKeycap("exclam", "!") { null } shouldBe PunctuationKeycap("!", null)
                popupPunctuationKeycap("question", "?") { null } shouldBe PunctuationKeycap("?", null)
            }
        }

        Given("an eight-key popup") {
            When("sizing the grid") {
                val (rows, columns) = popupGridSize(8)
                Then("it uses a centered 3x3 grid") {
                    rows shouldBe 3
                    columns shouldBe 3
                }
            }
        }

        Given("a four-key math popup") {
            When("sizing the grid") {
                val (rows, columns) = popupGridSize(4)
                Then("it stays a single row") {
                    rows shouldBe 1
                    columns shouldBe 4
                }
            }
        }

        Given("an empty popup") {
            When("sizing the grid") {
                val (rows, columns) = popupGridSize(0)
                Then("it returns a safe fallback") {
                    rows shouldBe 1
                    columns shouldBe 1
                }
            }
        }
    })
