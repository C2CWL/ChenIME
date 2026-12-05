// SPDX-FileCopyrightText: 2026 Rime community
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.keyboard

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class PopupDragGestureTest :
    StringSpec({
        "slight jitter near an adjacent symbol keeps the default choice" {
            val gesture = PopupDragGesture(touchSlop = 8f)
            gesture.start(x = 27f, y = 38f)
            gesture.move(x = 28f, y = 38f) shouldBe false
            gesture.move(x = 33f, y = 41f) shouldBe false
            gesture.move(x = 19f, y = 38f) shouldBe false
        }

        "deliberate drag can select an alternate and slide back" {
            val gesture = PopupDragGesture(touchSlop = 8f)
            gesture.start(x = 18f, y = 38f)
            gesture.move(x = 27f, y = 38f) shouldBe true
            gesture.move(x = 18f, y = 38f) shouldBe true
        }

        "diagonal motion can select an alternate" {
            val gesture = PopupDragGesture(touchSlop = 8f)
            gesture.start(x = 18f, y = 38f)
            gesture.move(x = 24f, y = 32f) shouldBe true
        }

        "next hold does not inherit drag state from the previous hold" {
            val gesture = PopupDragGesture(touchSlop = 8f)
            gesture.start(x = 18f, y = 38f)
            gesture.move(x = 18f, y = 28f) shouldBe true

            gesture.start(x = 28f, y = 37f)
            gesture.move(x = 28f, y = 37f) shouldBe false
            gesture.move(x = 21f, y = 37f) shouldBe false
        }
    })
