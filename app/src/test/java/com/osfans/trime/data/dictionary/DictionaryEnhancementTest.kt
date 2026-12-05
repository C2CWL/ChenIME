// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.data.dictionary

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe

class DictionaryEnhancementTest :
    StringSpec(
        {
            "removes only the managed block" {
                val input =
                    "a\tb\t1\n# >>> chen dictionary enhancement\nx\ty\t3\n# <<< chen dictionary enhancement\nc\td\t1\n"
                DictionaryEnhancement.removeManaged(input) shouldBe "a\tb\t1\nc\td\t1\n"
            }

            "keeps personal entries authoritative without dropping a different code" {
                val base = "# Rime table\r\n自定义\tzdy\t6\r\n同词\tother\r\n"
                val generated = listOf("自定义\tzdy\t1", "同词\tother\t3", "同词\tnew\t3", "补充\tb c\t3")
                DictionaryEnhancement.excludePersonalEntries(base, generated) shouldBe
                    listOf("同词\tnew\t3", "补充\tb c\t3")
            }

            "parses imported entries and rejects bad lines" {
                DictionaryEnhancement.parseImport("# comment\n阿莫西林\ta mo xi lin\n布洛芬\tbu luo fen\t2\n") shouldHaveSize
                    2
                runCatching { DictionaryEnhancement.parseImport("badline\n") }.isFailure shouldBe true
            }
        },
    )
