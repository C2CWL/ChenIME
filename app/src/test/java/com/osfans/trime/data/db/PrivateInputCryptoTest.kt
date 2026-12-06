// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.db

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import javax.crypto.spec.SecretKeySpec

class PrivateInputCryptoTest :
    FunSpec({
        val crypto = PrivateInputCrypto(
            SecretKeySpec(ByteArray(32) { it.toByte() }, "AES"),
            SecretKeySpec(ByteArray(32) { (it + 32).toByte() }, "HmacSHA256"),
        )

        test("round trip with fresh nonce and reject tampering") {
            val text = "测试剪贴板文本".toByteArray()
            val encoded = crypto.sealBytes("clipboard/text", text)
            val next = crypto.sealBytes("clipboard/text", text)
            crypto.openBytes("clipboard/text", encoded).contentEquals(text) shouldBe true
            encoded.copyOf(12).contentEquals(next.copyOf(12)) shouldBe false
            runCatching { crypto.openBytes("collection/text", encoded) }.isFailure shouldBe true
            encoded[encoded.lastIndex] = (encoded.last().toInt() xor 1).toByte()
            runCatching { crypto.openBytes("clipboard/text", encoded) }.isFailure shouldBe true
        }

        test("keyed index only matches exact text in the same scope") {
            val text = "same text".toByteArray()
            val first = crypto.digestBytes("clipboard/index", text)
            first.contentEquals(crypto.digestBytes("clipboard/index", text)) shouldBe true
            first.contentEquals(crypto.digestBytes("collection/index", text)) shouldBe false
            first.contentEquals(crypto.digestBytes("clipboard/index", "other".toByteArray())) shouldBe false
        }
    })
