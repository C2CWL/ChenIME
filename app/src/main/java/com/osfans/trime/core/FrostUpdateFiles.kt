// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.core

import java.io.File
import java.io.IOException
import java.io.OutputStream

internal class FrostRollbackException(cause: Throwable) : IOException("写入白霜更新失败，部分文件未能恢复", cause)

/** The writer only replaces the destination after the entire new file has been written. */
internal object FrostUpdateFiles {
    fun replace(target: File, write: (OutputStream) -> Unit) {
        val parent = target.absoluteFile.parentFile!!
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Cannot create $parent")
        val temp = File.createTempFile(".frost-", ".tmp", parent)
        try {
            temp.outputStream().use { out ->
                write(out)
                out.fd.sync()
            }
            // Both paths live in the same directory. On Android rename atomically replaces the old file.
            if (!temp.renameTo(target)) throw IOException("Cannot replace $target")
        } finally {
            temp.delete()
        }
    }

    fun install(
        stageDir: File,
        userDir: File,
        backupDir: File,
        paths: List<String>,
        copy: (File, File) -> Unit = ::copyFile,
        commit: () -> Unit,
    ) {
        val root = userDir.canonicalFile
        val applied = mutableListOf<Pair<File, File?>>()
        try {
            for (path in paths) {
                val source = stageDir.resolve(path)
                val target = root.resolve(path)
                if (target.canonicalFile != target || (target.exists() && !target.isFile)) {
                    throw IOException("白霜文件与现有路径冲突：$path")
                }
                val backup = if (target.exists()) backupDir.resolve(path).also { copyFile(target, it) } else null
                copy(source, target)
                applied += target to backup
            }
            commit()
        } catch (e: Exception) {
            for ((target, backup) in applied.asReversed()) {
                try {
                    if (backup != null) {
                        copyFile(backup, target)
                    } else if (!target.delete()) {
                        throw IOException("Cannot remove $target during rollback")
                    }
                } catch (rollback: Exception) {
                    e.addSuppressed(rollback)
                }
            }
            if (e.suppressed.isNotEmpty()) throw FrostRollbackException(e)
            throw IOException("写入白霜更新失败，原有文件已保留或恢复", e)
        }
    }

    private fun copyFile(source: File, target: File) = replace(target) { output ->
        source.inputStream().use { input -> input.copyTo(output) }
    }
}
