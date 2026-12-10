/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

internal object VoiceText {
    private const val DIGIT_CHARS = "零〇一二两三四五六七八九"
    private val digits = DIGIT_CHARS.toList().zip(listOf(0, 0, 1, 2, 2, 3, 4, 5, 6, 7, 8, 9)).toMap()
    private val units = mapOf('十' to 10L, '百' to 100L, '千' to 1000L)
    private val large = mapOf('万' to 10_000L, '亿' to 100_000_000L)
    private val spokenNumber = Regex("[零〇一二两三四五六七八九十百千万亿]{1,18}(?:点[零〇一二三四五六七八九]{1,12})?(?=年|月|日|点|时|分|秒|个|元|块|米|公里|公斤|岁|台|件|人|[，。！？；、,!?;]|$)")
    private val obviousSequence = Regex("[零〇一二三四五六七八九]{3,18}")
    private val percentage = Regex("百分之([零〇一二两三四五六七八九十百千万亿]{1,18}(?:点[零〇一二三四五六七八九]{1,12})?)")
    private val cjkOrWord = Regex("[㐀-鿿]|[A-Za-z]+")
    private val cjkSpaces = Regex("(?<=[㐀-鿿，。！？；：、])\\s+(?=[㐀-鿿，。！？；：、])")
    private val sentenceEnd = setOf('。', '！', '？', '…', '.', '!', '?')

    fun hotwords(input: String): String = input.lineSequence()
        .map(String::trim)
        // The SDK uses "/" to delimit phrases. Restrict to words the bilingual model can tokenize.
        .filter { it.length in 1..32 && it.all { ch -> ch in '\u4e00'..'\u9fff' || ch in 'a'..'z' || ch in 'A'..'Z' || ch == ' ' } }
        // X-ASR trains SentencePiece with spaces between Chinese characters.
        .map { phrase -> cjkOrWord.findAll(phrase).joinToString(" ") { it.value.lowercase() } }
        .filter(String::isNotEmpty)
        .distinct()
        .take(50)
        .joinToString("/")

    fun normalize(input: String, final: Boolean = false): String {
        val spoken = cjkSpaces.replace(input.trim(), "")
        if (spoken.isEmpty()) return ""
        val percentages = percentage.replace(spoken) { match -> number(match.groupValues[1]) + "%" }
        val words = spokenNumber.replace(percentages) { match ->
            val value = match.value
            // Do not turn idiomatic single digits before punctuation or at the end into Arabic numerals.
            if (value.length == 1 && digits.containsKey(value[0]) &&
                percentages.getOrNull(match.range.last + 1) !in "年月日点时分秒个元块米公岁台件人".toList()
            ) {
                value
            } else {
                number(value)
            }
        }
        val text = obviousSequence.replace(words) { number(it.value) }
        return if (final && text.last() !in sentenceEnd) "$text。" else text
    }

    private fun number(raw: String): String {
        val parts = raw.split('点', limit = 2)
        val integer = parts[0]
        val whole = if (integer.all(digits::containsKey)) {
            integer.map { digits.getValue(it) }.joinToString("")
        } else {
            var total = 0L
            var section = 0L
            var current: Long? = null
            for (char in integer) {
                when {
                    digits.containsKey(char) -> current = digits.getValue(char).toLong()

                    units.containsKey(char) -> {
                        section += (current ?: 1L) * units.getValue(char)
                        current = null
                    }

                    else -> {
                        val unit = large.getValue(char)
                        val value = section + (current ?: 0)
                        if (unit == 100_000_000L) {
                            total = (total + value).coerceAtLeast(1) * unit
                        } else {
                            total += value.coerceAtLeast(1) * unit
                        }
                        section = 0
                        current = null
                    }
                }
            }
            (total + section + (current ?: 0)).toString()
        }
        return if (parts.size == 2) whole + "." + parts[1].map { digits.getValue(it) }.joinToString("") else whole
    }
}
