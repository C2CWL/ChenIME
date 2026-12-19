// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.core.data

import java.io.File
import java.util.UUID

/** Private journal survives process death. Never store preference snapshots on external storage. */
internal class RestoreSwap(private val live: File, private val privateDir: File) {
    private val journal = privateDir.resolve("chenime-restore.pending")
    val pending get() = journal.exists()

    fun install(source: File, preferences: String) {
        check(!pending)
        val id = UUID.randomUUID().toString()
        val incoming = live.resolveSibling(".chenime-incoming-$id")
        val previous = live.resolveSibling(".chenime-previous-$id")
        val temp = privateDir.resolve("chenime-restore.tmp")
        temp.outputStream().use {
            it.write("$id\n${live.absolutePath}\n$preferences".encodeToByteArray())
            it.fd.sync()
        }
        check(temp.renameTo(journal))
        check(source.copyRecursively(incoming))
        check(live.renameTo(previous)) { "Cannot preserve current user data" }
        check(incoming.renameTo(live)) { "Cannot install restored user data" }
    }

    fun rollback(restorePreferences: (String) -> Unit) {
        val (id, path, preferences) = journal.readText().split('\n', limit = 3)
        check(path == live.absolutePath) { "Restore storage is unavailable" }
        val previous = live.resolveSibling(".chenime-previous-$id")
        val incoming = live.resolveSibling(".chenime-incoming-$id")
        if (previous.exists()) {
            restorePreferences(preferences)
            if (live.exists()) check(live.renameTo(incoming))
            check(previous.renameTo(live)) { "Previous data retained at ${previous.name}" }
        }
        check(live.exists() && journal.delete())
        incoming.deleteRecursively()
    }

    fun commit() {
        val id = journal.bufferedReader().use { it.readLine() }
        check(journal.delete())
        live.resolveSibling(".chenime-previous-$id").deleteRecursively()
    }
}
