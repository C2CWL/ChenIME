// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data

import android.util.AtomicFile
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class ProtectedSymbolHistoryTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun withFixture(block: (File) -> Unit) {
        // Synthetic files, never the app's actual history or the system clipboard.
        val dir = File(context.cacheDir, "symbol-migration-test-${UUID.randomUUID()}")
        check(dir.mkdirs())
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun testProtectedSnapshotReopensWithoutLegacy() {
        withFixture { dir ->
            val first = File(dir, "device-legacy").apply {
                writeText("legacy sentinel first\nold symbol\n")
                check(setLastModified(1_000))
            }
            val second = File(dir, "credential-legacy").apply {
                writeText("legacy sentinel first\nnew selected symbol\n")
                check(setLastModified(2_000))
            }
            val encrypted = File(dir, "sealed")
            val expected = listOf("legacy sentinel first", "new selected symbol")

            assertEquals(expected, createSymbolHistoryStorage(context, AtomicFile(encrypted), listOf(first, second), 2).load())
            assertFalse(first.exists())
            assertFalse(second.exists())
            assertTrue(encrypted.isFile)
            assertFalse(encrypted.readText().contains(expected.first()))

            val reopened = createSymbolHistoryStorage(context, AtomicFile(encrypted), listOf(first, second), 2)
            assertEquals(expected, reopened.load())
            reopened.save(listOf("explicit newline\ninside symbol"))
            assertEquals(
                listOf("explicit newline\ninside symbol"),
                createSymbolHistoryStorage(context, AtomicFile(encrypted), listOf(first, second), 2).load(),
            )
        }
    }

    @Test
    fun testCorruptSnapshotLeavesLegacyUntouched() {
        withFixture { dir ->
            val legacy = File(dir, "legacy").apply { writeText("original contents") }
            val encrypted = File(dir, "sealed").apply { writeText("intentionally invalid ciphertext") }

            val store = createSymbolHistoryStorage(context, AtomicFile(encrypted), listOf(legacy), 180)
            assertTrue(runCatching { store.load() }.isFailure)
            assertEquals("original contents", legacy.readText())
            assertEquals("intentionally invalid ciphertext", encrypted.readText())
        }
    }

    @Test
    fun testFailedWriteLeavesLegacyUntouched() {
        withFixture { dir ->
            val legacy = File(dir, "legacy").apply { writeText("original contents") }
            val notADirectory = File(dir, "blocked-parent").apply { writeText("leave parent intact") }
            val encrypted = File(notADirectory, "sealed")

            val store = createSymbolHistoryStorage(context, AtomicFile(encrypted), listOf(legacy), 180)
            assertTrue(runCatching { store.load() }.isFailure)
            assertEquals("original contents", legacy.readText())
            assertEquals("leave parent intact", notADirectory.readText())
            assertFalse(encrypted.exists())
        }
    }
}
