/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class VoiceTextTest :
    StringSpec({
        "normalizes Chinese numbers and percentages" {
            VoiceText.normalize("二〇二六年十二月十日，打折百分之八点五", final = true) shouldBe "2026年12月10日，打折8.5%。"
            VoiceText.normalize("电池5000毫安") shouldBe "电池5000毫安"
            VoiceText.normalize("十二个人") shouldBe "12个人"
            VoiceText.normalize("五十元") shouldBe "50元"
        }

        "only punctuates final text and closes spaces inside Chinese" {
            VoiceText.normalize("我 到家了") shouldBe "我到家了"
            VoiceText.normalize("我到家了", final = true) shouldBe "我到家了。"
            VoiceText.normalize("真的吗？", final = true) shouldBe "真的吗？"
            VoiceText.normalize(" ", final = true) shouldBe ""
        }

        "pretokenizes safe distinct phrases for X-ASR" {
            VoiceText.hotwords(" 陈输入法 \nAndroid\n陈输入法\nbad/word\n") shouldBe "陈 输 入 法/android"
        }

        "uses pinned punctuated streaming packs in all three slots" {
            VoiceModel.entries.map(VoiceModel::chunkMs) shouldBe listOf(160, 480, 960)
            VoiceModel.entries.map(VoiceModel::sha256).toSet().size shouldBe 3
            VoiceModel.entries.all { it.downloadUrl.endsWith("-punct-int8-2026-06-05.tar.bz2") } shouldBe true
        }
    })
