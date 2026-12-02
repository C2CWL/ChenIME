/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.symbol

import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe

class LiquidLabelSizingTest :
    BehaviorSpec({
        Given("labels drawn in a fixed symbol cell") {
            Then("short labels keep the roomy default padding") {
                LiquidLabelSizing.horizontalPaddingDp("@") shouldBe 10
                LiquidLabelSizing.horizontalPaddingDp(".com") shouldBe 10
            }

            Then("long labels give their padding back so auto sizing can fit the whole text") {
                LiquidLabelSizing.horizontalPaddingDp("@gmail.com") shouldBe 2
                LiquidLabelSizing.horizontalPaddingDp("https://") shouldBe 2
            }
        }
    })
