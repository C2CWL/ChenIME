// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.core.data

internal object SyncDeletionPolicy {
    data class Survivor(val isDir: Boolean, val length: Long, val digest: suspend () -> String?)

    /** Children precede parents so a changed descendant protects the whole remaining directory. */
    suspend fun conflicts(
        deepestFirst: List<String>,
        baseline: Map<String, SyncManifest.Entry>,
        surviving: (String) -> Survivor?,
    ): Set<String> {
        val changed = mutableSetOf<String>()
        for (path in deepestFirst) {
            val current = surviving(path) ?: continue
            val previous = baseline[path]
            val unchanged = previous != null && previous.isDir == current.isDir &&
                (current.isDir || matchesFile(previous, current))
            if (!unchanged) changed += path
            if (path in changed) {
                val parent = path.substringBeforeLast('/', "")
                if (parent.isNotEmpty()) changed += parent
            }
        }
        return changed
    }

    private suspend fun matchesFile(previous: SyncManifest.Entry, current: Survivor): Boolean = previous.length == current.length && !previous.hash.isNullOrEmpty() && previous.hash == current.digest()
}
