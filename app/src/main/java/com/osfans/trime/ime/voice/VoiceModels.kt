/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal enum class VoiceModel(
    val chunkMs: Int,
    val archiveSize: Long,
    val sha256: String,
) {
    Fast(160, 133_898_007, "8a6fca056e1a342546edd78be4d50274e2c01898e7b8ae8fc336f6410319c399"),
    Balanced(480, 133_895_136, "fa5f63d618e5a01526e275a358bb7772e403f84808a4769fba52cffd8160bf74"),
    Accurate(960, 133_895_831, "0a92b798bd6801c333c7ce8aebf5ba769bfe7f3f3511699a67837b2288428603"),
    ;

    val releaseName get() = "sherpa-onnx-x-asr-${chunkMs}ms-streaming-zipformer-transducer-zh-en-punct-int8-2026-06-05"
    val downloadUrl get() = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$releaseName.tar.bz2"
}

internal class VoiceModels(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("offline_voice", Context.MODE_PRIVATE)
    private val base = File(app.noBackupFilesDir, "x-asr")

    @Suppress("DEPRECATION")
    fun hasRuntime(): Boolean = app.packageManager.getPackageInfo(app.packageName, 0).splitNames.orEmpty().contains("config.chenime_voice")

    var selected: VoiceModel
        get() = VoiceModel.entries.firstOrNull { it.chunkMs == prefs.getInt("chunk_ms", 480) } ?: VoiceModel.Balanced
        set(value) = prefs.edit().putInt("chunk_ms", value.chunkMs).apply()

    var silenceMs: Int
        get() = prefs.getInt("silence_ms", 1500).coerceIn(500, 5000)
        set(value) = prefs.edit().putInt("silence_ms", value.coerceIn(500, 5000)).apply()

    var hotwords: String
        get() = prefs.getString("hotwords", "").orEmpty()
        set(value) = prefs.edit().putString("hotwords", value.take(2048)).apply()

    fun directory(model: VoiceModel): File = File(base, model.releaseName)

    fun installed(model: VoiceModel): Boolean = directory(model).let { dir ->
        File(dir, "verified").isFile && File(dir, "bpe.vocab").isFile && modelFiles.all { File(dir, it).isFile }
    }

    suspend fun delete(model: VoiceModel) = installLock.withLock {
        check(directory(model).deleteRecursively())
    }

    suspend fun download(model: VoiceModel, onProgress: (Int) -> Unit) = installLock.withLock {
        val conn = URL(model.downloadUrl).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = true
            check(conn.responseCode == HttpURLConnection.HTTP_OK)
            check(conn.url.protocol == "https")
            conn.inputStream.use { install(model, it, onProgress) }
        } finally {
            conn.disconnect()
        }
    }

    suspend fun import(model: VoiceModel, uri: Uri, onProgress: (Int) -> Unit) = installLock.withLock {
        require(uri.scheme == "content")
        checkNotNull(app.contentResolver.openInputStream(uri)).use { install(model, it, onProgress) }
    }

    private suspend fun install(model: VoiceModel, source: InputStream, onProgress: (Int) -> Unit) {
        if (installed(model)) return
        check(base.isDirectory || base.mkdirs())
        val target = directory(model)
        val staging = File(base, "${target.name}.staging")
        check(staging.deleteRecursively() && staging.mkdir())
        try {
            val temp = File(staging, "archive.tar.bz2")
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            var lastProgress = -1
            temp.outputStream().buffered().use { output ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = source.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= model.archiveSize)
                    digest.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                    val progress = (total * 99 / model.archiveSize).toInt()
                    if (progress != lastProgress) {
                        lastProgress = progress
                        onProgress(progress)
                    }
                }
            }
            check(total == model.archiveSize && digest.digest().hex() == model.sha256)
            val extracted = mutableSetOf<String>()
            TarArchiveInputStream(BZip2CompressorInputStream(temp.inputStream().buffered())).use { tar ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val entry = tar.nextEntry ?: break
                    // Copy only known paths from a verified official archive.
                    val name = entry.name.substringAfterLast('/')
                    if (name !in modelFiles || entry.name != "${model.releaseName}/$name") continue
                    check(entry.isFile && !entry.isSymbolicLink && !entry.isLink && entry.size in 1..180_000_000)
                    check(extracted.add(name))
                    File(staging, name).outputStream().buffered().use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = tar.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
            check(extracted == modelFiles && temp.delete())
            // All three pinned releases use the same SentencePiece tokenizer. The Android SDK
            // needs the exported piece/score vocabulary, not the binary SentencePiece model.
            app.assets.open("offline_voice/bpe.vocab").use { source ->
                File(staging, "bpe.vocab").outputStream().use { source.copyTo(it) }
            }
            check(target.deleteRecursively())
            File(staging, "verified").writeText(model.sha256)
            check(staging.renameTo(target))
            onProgress(100)
        } finally {
            staging.deleteRecursively()
        }
    }

    companion object {
        private val installLock = Mutex()
        private val modelFiles = setOf("encoder.int8.onnx", "decoder.onnx", "joiner.int8.onnx", "tokens.txt")
        private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
