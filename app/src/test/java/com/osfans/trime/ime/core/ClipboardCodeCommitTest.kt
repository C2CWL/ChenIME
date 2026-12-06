// SPDX-FileCopyrightText: 2026 Rime community
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.core

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class ClipboardCodeCommitTest :
    StringSpec({
        "only enabled clipboard pastes of four to eight ASCII digits are split" {
            ClipboardCodeCommit.shouldSplit(false, "014219") shouldBe false
            listOf("0001", "014219", "12345678").forEach {
                ClipboardCodeCommit.shouldSplit(true, it) shouldBe true
            }
            listOf("", "123", "123456789", "12 34", "AB1234", "１２３４", "1234\n").forEach {
                ClipboardCodeCommit.shouldSplit(true, it) shouldBe false
            }
        }

        "digits are individually committed in order with leading zeros" {
            val calls = mutableListOf<String>()
            ClipboardCodeCommit.submit("0142", { true }, { calls.add(it) }, { calls.add("wait") })
            calls shouldBe listOf("0", "wait", "1", "wait", "4", "wait", "2")
        }

        "changing editor stops before sending another digit" {
            val calls = mutableListOf<String>()
            var sameEditor = true
            ClipboardCodeCommit.submit("0812", { sameEditor }, { calls.add(it) }, { sameEditor = false })
            calls shouldBe listOf("0")
        }

        "a failed commit does not retry the rest as a paste" {
            val calls = mutableListOf<String>()
            ClipboardCodeCommit.submit(
                "0912",
                sameEditor = { true },
                commitDigit = {
                    calls.add(it)
                    it != "9"
                },
                betweenDigits = {},
            )
            calls shouldBe listOf("0", "9")
        }
    })
