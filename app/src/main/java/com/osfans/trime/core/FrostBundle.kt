// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.core

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.zip.ZipInputStream

internal object FrostBundle {
    const val MAX_MANIFEST_BYTES = 256L * 1024
    const val MAX_SIGNATURE_BYTES = 128L
    const val MAX_ZIP_BYTES = 64L * 1024 * 1024
    const val MAX_EXTRACTED_BYTES = 128L * 1024 * 1024
    const val MAX_ENTRIES = 512

    private val hashPattern = Regex("[0-9a-f]{64}")
    private val versionPattern = Regex("[0-9a-f]{12}-([0-9]{14})")
    private val pathPattern = Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]*")
    private val dataFiles = setOf("rime_frost.dict.yaml", "rime_frost_aux.dict.yaml", "symbols_v.yaml", "zh-moqi.gram")

    fun verifySignature(manifest: ByteArray, signature: ByteArray, publicKey: ByteArray): Boolean {
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(publicKey))
        return Signature.getInstance("SHA256withECDSA").run {
            initVerify(key)
            update(manifest)
            verify(signature)
        }
    }

    fun issuedAt(version: String): String? = versionPattern.matchEntire(version)?.groupValues?.get(1)

    fun validateManifest(manifest: FrostUpdateManifest): Set<String> {
        if (issuedAt(manifest.version) == null || !hashPattern.matches(manifest.zipSha256) ||
            manifest.fileCount !in 1..MAX_ENTRIES || manifest.fileCount != manifest.files.size
        ) {
            throw IOException("更新清单不完整")
        }
        val paths = mutableSetOf<String>()
        for ((path, digest) in manifest.files) {
            if (!isDataPath(path) || !hashPattern.matches(digest) || !paths.add(path)) {
                throw IOException("更新清单包含非法条目：$path")
            }
        }
        return paths
    }

    private fun isDataPath(path: String): Boolean {
        if (path in dataFiles) return true
        val parts = path.split('/')
        if (parts.size != 2 || !pathPattern.matches(parts[1])) return false
        val (directory, file) = parts
        return when (directory) {
            "cn_dicts" -> file.endsWith(".dict.yaml")
            "opencc" -> file.substringAfterLast('.') in setOf("json", "txt", "ocd2")
            else -> false
        }
    }

    fun extract(
        source: InputStream,
        stageDir: File,
        expectedPaths: Set<String>,
        maxBytes: Long = MAX_EXTRACTED_BYTES,
    ) {
        if (!stageDir.mkdirs()) throw IOException("Cannot create stage dir: $stageDir")
        val remaining = expectedPaths.toMutableSet()
        var total = 0L
        ZipInputStream(source.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory || !remaining.remove(entry.name)) {
                    throw IOException("更新包包含未声明或重复的文件：${entry.name}")
                }
                val target = stageDir.resolve(entry.name)
                target.parentFile?.mkdirs()
                target.outputStream().use { output ->
                    total += copyBounded(zip, output, maxBytes - total)
                }
            }
        }
        if (remaining.isNotEmpty()) throw IOException("更新包缺少清单中的文件")
    }

    fun copyBounded(input: InputStream, output: OutputStream, limit: Long, onBytes: (Long) -> Unit = {}): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return total
            total += read
            if (total > limit) throw IOException("白霜更新超过大小限制")
            output.write(buffer, 0, read)
            onBytes(total)
        }
    }
}
