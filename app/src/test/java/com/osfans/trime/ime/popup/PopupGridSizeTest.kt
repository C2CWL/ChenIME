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
            )
            When("laying out the comma and period popups") {
                val commaRows = bottomPunctuationRows(commaKeys).orEmpty().map { row -> row.map { it?.let(commaKeys::get) } }
                val periodRows = bottomPunctuationRows(periodKeys).orEmpty().map { row -> row.map { it?.let(periodKeys::get) } }
                Then("both use three four-column rows with the default keys on the inner columns") {
                    commaRows.map { it.size } shouldBe listOf(4, 4, 4)
                    periodRows.map { it.size } shouldBe listOf(4, 4, 4)
                    commaRows.first()[1] shouldBe "comma"
                    periodRows.first()[2] shouldBe "Literal_chinese_period"
                }
                Then("matching punctuation and operators are mirrored without losing any key") {
                    commaRows[1] shouldBe listOf(
                        "Literal_left_parenthesis", "Literal_left_double_quote",
                        "Literal_right_double_quote", "Literal_right_parenthesis",
                    )
                    commaRows[2] shouldBe listOf(
                        "Literal_left_book", "Literal_left_single_quote",
                        "Literal_right_single_quote", "Literal_right_book",
                    )
                    periodRows[1].let { it.first() to it.last() } shouldBe ("exclam" to "question")
                    periodRows[2] shouldBe listOf("Literal_plus", "Literal_multiply", "Literal_divide", "Literal_minus")
                    commaRows.flatten().filterNotNull().sorted() shouldBe commaKeys.sorted()
                    periodRows.flatten().filterNotNull().sorted() shouldBe periodKeys.sorted()
                }
                Then("customized menus keep the existing generic layout") {
                    bottomPunctuationRows(commaKeys.dropLast(1) + "custom_key") shouldBe null
                    bottomPunctuationRows(periodKeys.dropLast(1)) shouldBe null
                }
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
