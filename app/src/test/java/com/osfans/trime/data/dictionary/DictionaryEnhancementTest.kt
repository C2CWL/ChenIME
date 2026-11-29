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

            "parses imported entries and rejects bad lines" {
                DictionaryEnhancement.parseImport("# comment\n阿莫西林\ta mo xi lin\n布洛芬\tbu luo fen\t2\n") shouldHaveSize
                    2
                runCatching { DictionaryEnhancement.parseImport("badline\n") }.isFailure shouldBe true
            }
        },
    )
