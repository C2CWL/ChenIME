// SPDX-FileCopyrightText: 2026 ChenIME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.candidates.unrolled

import com.osfans.trime.ime.candidates.unrolled.decoration.flexboxDecoratesItem
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe

class FlexboxItemDecorationTest :
    BehaviorSpec({
        given("a compact row that skips the last separator") {
            then("every item except the last keeps its separator") {
                flexboxDecoratesItem(position = 0, itemCount = 5, decorateLast = false) shouldBe true
                flexboxDecoratesItem(position = 3, itemCount = 5, decorateLast = false) shouldBe true
                flexboxDecoratesItem(position = 4, itemCount = 5, decorateLast = false) shouldBe false
            }

            then("a single candidate has no trailing gap") {
                flexboxDecoratesItem(position = 0, itemCount = 1, decorateLast = false) shouldBe false
            }

            then("invalid positions are not decorated") {
                flexboxDecoratesItem(position = -1, itemCount = 5, decorateLast = false) shouldBe false
                flexboxDecoratesItem(position = 5, itemCount = 5, decorateLast = false) shouldBe false
                flexboxDecoratesItem(position = 0, itemCount = 0, decorateLast = false) shouldBe false
            }
        }

        given("a decoration that includes the last item") {
            then("the last item still has a separator") {
                flexboxDecoratesItem(position = 4, itemCount = 5, decorateLast = true) shouldBe true
                flexboxDecoratesItem(position = 0, itemCount = 1, decorateLast = true) shouldBe true
            }
        }
    })
