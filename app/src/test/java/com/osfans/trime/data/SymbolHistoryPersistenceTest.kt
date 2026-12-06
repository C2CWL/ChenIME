// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.nio.file.Files

class SymbolHistoryPersistenceTest :
    FunSpec({
        test("migrates both legacy stores in order, dedupes and caps before removing them") {
            val dir = Files.createTempDirectory("symbol-history-test").toFile()
            try {
                val older = dir.resolve("device").apply {
                    writeText("α\nβ\n")
                    setLastModified(1_000)
                }
                val newer = dir.resolve("credential").apply {
                    writeText("α\nγ\n")
                    setLastModified(2_000)
                }
                var sealed: List<String>? = null
                val store =
                    SymbolHistoryPersistence(listOf(older, newer), 2, { sealed }, { sealed = it }, { error("unexpected cleanup failure") })
                store.load() shouldBe listOf("α", "γ")
                sealed shouldBe listOf("α", "γ")
                older.exists() shouldBe false
                newer.exists() shouldBe false
                store.load() shouldBe listOf("α", "γ")
            } finally {
                dir.deleteRecursively()
            }
        }

        test("a failed encryption or an unreadable sealed history never removes the legacy file") {
            val dir = Files.createTempDirectory("symbol-history-test").toFile()
            try {
                val legacy = dir.resolve("input").apply { writeText("★") }
                val failWrite = SymbolHistoryPersistence(listOf(legacy), 180, { null }, { error("disk full") }, {})
                runCatching { failWrite.load() }.isFailure shouldBe true
                legacy.readText() shouldBe "★"
                val failRead = SymbolHistoryPersistence(listOf(legacy), 180, { error("key unavailable") }, { error("never rewrite") }, {})
                runCatching { failRead.load() }.isFailure shouldBe true
                legacy.readText() shouldBe "★"
            } finally {
                dir.deleteRecursively()
            }
        }
    })
