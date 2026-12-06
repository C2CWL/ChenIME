// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data

import java.io.File

/** Internal migration policy, independent of Android storage and crypto implementations. */
internal class SymbolHistoryPersistence(
    private val legacyFiles: List<File>,
    private val capacity: Int,
    private val readProtected: () -> List<String>?,
    private val writeAndVerifyProtected: (List<String>) -> Unit,
    private val legacyRemovalFailed: () -> Unit,
) {
    /** Returns an authenticated snapshot; if loading fails, the caller must not replace it. */
    fun load(): List<String> {
        val protected = readProtected()
        val legacy = legacyFiles.distinct().filter(File::exists)
        if (protected != null) {
            // The authenticated snapshot is authoritative even if legacy cleanup was interrupted.
            retireLegacy(legacy)
            return protected
        }
        if (legacy.isEmpty()) return emptyList()

        val ordered = LinkedHashSet<String>()
        legacy.sortedBy(File::lastModified).forEach { path ->
            path.forEachLine { symbol ->
                if (symbol.isNotBlank()) {
                    ordered.remove(symbol)
                    ordered.add(symbol)
                    if (ordered.size > capacity) ordered.remove(ordered.first())
                }
            }
        }
        val snapshot = ordered.toList()
        writeAndVerifyProtected(snapshot)
        retireLegacy(legacy)
        return snapshot
    }

    fun save(snapshot: List<String>) {
        writeAndVerifyProtected(snapshot)
    }

    private fun retireLegacy(files: List<File>) {
        files.forEach { if (!it.delete() && it.exists()) legacyRemovalFailed() }
    }
}
