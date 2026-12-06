// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.db

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.spec.SecretKeySpec

class PrivateInputCryptoTest {
    private val crypto = PrivateInputCrypto(
        SecretKeySpec(ByteArray(32) { it.toByte() }, "AES"),
        SecretKeySpec(ByteArray(32) { (it + 32).toByte() }, "HmacSHA256"),
    )

    @Test
    fun roundTripWithFreshNonceAndRejectTampering() {
        val text = "测试剪贴板文本".toByteArray()
        val encoded = crypto.sealBytes("clipboard/text", text)
        val next = crypto.sealBytes("clipboard/text", text)
        assertArrayEquals(text, crypto.openBytes("clipboard/text", encoded))
        assertFalse(encoded.copyOf(12).contentEquals(next.copyOf(12)))
        assertTrue(runCatching { crypto.openBytes("collection/text", encoded) }.isFailure)
        encoded[encoded.lastIndex] = (encoded.last().toInt() xor 1).toByte()
        assertTrue(runCatching { crypto.openBytes("clipboard/text", encoded) }.isFailure)
    }

    @Test
    fun keyedIndexOnlyMatchesExactTextInTheSameScope() {
        val text = "same text".toByteArray()
        val first = crypto.digestBytes("clipboard/index", text)
        assertArrayEquals(first, crypto.digestBytes("clipboard/index", text))
        assertFalse(first.contentEquals(crypto.digestBytes("collection/index", text)))
        assertFalse(first.contentEquals(crypto.digestBytes("clipboard/index", "other".toByteArray())))
    }
}
