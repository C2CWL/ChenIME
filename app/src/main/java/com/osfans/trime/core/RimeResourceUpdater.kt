/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.core

import android.content.Context
import android.util.Base64
import com.c2cwl.chenime.R
import com.osfans.trime.core.data.FrostUpdateState
import com.osfans.trime.core.data.FrostUpdateStateStore
import com.osfans.trime.core.data.UserDataManager
import com.osfans.trime.util.customFormatTimeInDefault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

@Serializable
data class FrostUpdateManifest(
    val version: String,
    val zipSha256: String,
    val fileCount: Int = 0,
    val files: List<FrostUpdateManifestEntry> = emptyList(),
)

@Serializable
data class FrostUpdateManifestEntry(
    val path: String,
    val sha256: String,
)

data class StagedFrostUpdate(
    val manifest: FrostUpdateManifest,
    val stageDir: File,
    val paths: List<String>,
    private val workDir: File,
) : Closeable {
    override fun close() {
        workDir.deleteRecursively()
    }
}

sealed class FrostUpdateFetchResult {
    data class Staged(
        val update: StagedFrostUpdate,
    ) : FrostUpdateFetchResult()

    object UpToDate : FrostUpdateFetchResult()
}

object RimeResourceUpdater {
    private const val DOWNLOAD_DIR_NAME = "frost-update-download"
    private const val BACKUP_DIR_NAME = "frost-update-backup"
    private const val MANIFEST_NAME = "manifest.json"
    private const val SIGNATURE_NAME = "manifest.sig"
    private const val ZIP_NAME = "frost-update.zip"
    private const val PREFS_NAME = "frost_update"
    private const val KEY_STATUS = "status"
    private const val KEY_DETAIL = "detail"
    private const val KEY_VERSION = "version"
    private const val KEY_APPLIED_AT = "applied_at"

    private const val RAW_BASE = "https://raw.githubusercontent.com/C2CWL/ChenIME/gh-pages/frost-update/"
    private const val CDN_BASE = "https://cdn.jsdelivr.net/gh/C2CWL/ChenIME@gh-pages/frost-update/"

    private val json = Json { ignoreUnknownKeys = true }
    private val sources =
        listOf(
            Source("raw.githubusercontent.com", RAW_BASE),
            Source("jsDelivr", CDN_BASE),
        )

    private data class Source(
        val name: String,
        val baseUrl: String,
    )

    suspend fun fetch(
        context: Context,
        onProgress: (String) -> Unit = {},
    ): FrostUpdateFetchResult = withContext(Dispatchers.IO) {
        val workDir = newCacheDir(context, DOWNLOAD_DIR_NAME)
        var keepStaged = false
        try {
            val result = fetchFromSources(context, workDir, onProgress)
            keepStaged = result is FrostUpdateFetchResult.Staged
            result
        } finally {
            if (!keepStaged) workDir.deleteRecursively()
        }
    }

    private fun fetchFromSources(context: Context, workDir: File, onProgress: (String) -> Unit): FrostUpdateFetchResult {
        val publicKey = context.resources.openRawResource(R.raw.frost_update_public_key).bufferedReader().useLines { lines ->
            Base64.decode(lines.filterNot { it.startsWith("-----") }.joinToString(""), Base64.DEFAULT)
        }
        val currentState = FrostUpdateStateStore.read(context)
        var lastError: Exception? = null

        for (source in sources) {
            try {
                onProgress("正在从 ${source.name} 检查更新")
                val manifestFile = File(workDir, MANIFEST_NAME)
                val signatureFile = File(workDir, SIGNATURE_NAME)
                download(source.baseUrl + MANIFEST_NAME, manifestFile, FrostBundle.MAX_MANIFEST_BYTES)
                download(source.baseUrl + SIGNATURE_NAME, signatureFile, FrostBundle.MAX_SIGNATURE_BYTES)
                val manifestBytes = manifestFile.readBytes()
                if (!FrostBundle.verifySignature(manifestBytes, signatureFile.readBytes(), publicKey)) {
                    throw IOException("更新清单签名无效（${source.name}）")
                }
                val manifest = json.decodeFromString<FrostUpdateManifest>(manifestBytes.decodeToString())
                val paths = FrostBundle.validateManifest(manifest)
                if (currentState?.zipSha256 == manifest.zipSha256) {
                    return FrostUpdateFetchResult.UpToDate
                }
                requireNewer(manifest, currentState)

                val zipFile = File(workDir, ZIP_NAME)
                download(source.baseUrl + ZIP_NAME, zipFile, FrostBundle.MAX_ZIP_BYTES) { percent ->
                    onProgress("正在从 ${source.name} 下载 $percent%")
                }

                val zipSha256 = sha256(zipFile)
                if (!zipSha256.equals(manifest.zipSha256, ignoreCase = true)) {
                    throw IOException("更新包校验失败（${source.name}）")
                }

                val stageDir = File(workDir, "stage-${source.safeName()}")
                zipFile.inputStream().use { FrostBundle.extract(it, stageDir, paths) }
                verifyExtracted(stageDir, manifest)
                Timber.i("Frost update staged: ${manifest.version} from ${source.name}, ${paths.size} files")
                return FrostUpdateFetchResult.Staged(
                    StagedFrostUpdate(manifest, stageDir, paths.sorted(), workDir),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Frost update failed from ${source.name}")
                lastError = e
            }
        }
        throw IOException("所有更新源均失败：${lastError?.localizedMessage ?: "未知错误"}", lastError)
    }

    /** Apply a staged update. Must run while Rime is closed. */
    fun apply(
        context: Context,
        staged: StagedFrostUpdate,
    ) {
        val currentState = FrostUpdateStateStore.read(context)
        if (currentState?.zipSha256 == staged.manifest.zipSha256) return
        requireNewer(staged.manifest, currentState)
        val userDataDir = UserDataManager.userDataDir
        if (!userDataDir.isDirectory && !userDataDir.mkdirs()) {
            throw IOException("Cannot create user data dir: ${userDataDir.absolutePath}")
        }

        val backupRoot = newCacheDir(context, BACKUP_DIR_NAME)
        var keepBackup = false
        try {
            FrostUpdateFiles.install(staged.stageDir, userDataDir, backupRoot, staged.paths) {
                FrostUpdateStateStore.write(
                    context,
                    FrostUpdateState(
                        version = staged.manifest.version,
                        zipSha256 = staged.manifest.zipSha256,
                        appliedAt = System.currentTimeMillis(),
                        paths = staged.paths,
                    ),
                )
            }
        } catch (e: FrostRollbackException) {
            keepBackup = true
            Timber.e(e, "Frost update backup retained at $backupRoot")
            throw e
        } finally {
            if (!keepBackup) backupRoot.deleteRecursively()
        }
        recordSuccess(context, staged)
    }

    private fun requireNewer(manifest: FrostUpdateManifest, installed: FrostUpdateState?) {
        val issuedAt = checkNotNull(FrostBundle.issuedAt(manifest.version))
        val installedAt = installed?.version?.let(FrostBundle::issuedAt)
        if (installedAt != null && issuedAt <= installedAt) {
            throw IOException("更新源提供的白霜资源早于或等于已安装版本")
        }
    }

    private fun newCacheDir(context: Context, prefix: String): File = File(context.cacheDir, "$prefix-${UUID.randomUUID()}").also {
        if (!it.mkdir()) throw IOException("Cannot create update cache: ${it.absolutePath}")
    }

    fun recordChecking(context: Context) {
        saveStatus(context, "checking")
    }

    fun recordUpToDate(context: Context) {
        saveStatus(context, "up_to_date")
    }

    fun recordFailure(
        context: Context,
        error: Throwable,
    ) {
        Timber.w(error, "Frost update failed")
        saveStatus(context, "failed", error.localizedMessage ?: error.javaClass.simpleName)
    }

    fun recordDownloading(context: Context) {
        saveStatus(context, "downloading")
    }

    fun statusSummary(context: Context): String {
        val prefs = statusPrefs(context)
        val status = prefs.getString(KEY_STATUS, "idle") ?: "idle"
        val detail = prefs.getString(KEY_DETAIL, "").orEmpty()
        val version = prefs.getString(KEY_VERSION, "").orEmpty()
        val appliedAt = prefs.getLong(KEY_APPLIED_AT, 0L)
        val lastUpdated =
            if (appliedAt > 0L) {
                "\n" + context.getString(R.string.frost_update_status_last_updated, customFormatTimeInDefault("yyyy-MM-dd HH:mm", appliedAt))
            } else {
                ""
            }
        return when (status) {
            "checking" -> context.getString(R.string.frost_update_status_checking)
            "downloading" -> context.getString(R.string.frost_update_status_downloading)
            "up_to_date" -> context.getString(R.string.frost_update_status_up_to_date) + lastUpdated
            "success" -> context.getString(R.string.frost_update_status_success, version) + lastUpdated
            "failed" -> context.getString(R.string.frost_update_status_failed, detail) + lastUpdated
            else -> context.getString(R.string.frost_update_status_idle)
        }
    }

    private fun recordSuccess(
        context: Context,
        staged: StagedFrostUpdate,
    ) {
        saveStatus(
            context,
            "success",
            version = staged.manifest.version,
            appliedAt = System.currentTimeMillis(),
        )
    }

    private fun saveStatus(
        context: Context,
        status: String,
        detail: String = "",
        version: String = statusPrefs(context).getString(KEY_VERSION, "").orEmpty(),
        appliedAt: Long = statusPrefs(context).getLong(KEY_APPLIED_AT, 0L),
    ) {
        statusPrefs(context).edit()
            .putString(KEY_STATUS, status)
            .putString(KEY_DETAIL, detail)
            .putString(KEY_VERSION, version)
            .putLong(KEY_APPLIED_AT, appliedAt)
            .apply()
    }

    private fun statusPrefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun Source.safeName(): String = name.replace(Regex("[^A-Za-z0-9]"), "_")

    private fun download(
        url: String,
        destination: File,
        maxBytes: Long,
        onProgress: (Int) -> Unit = {},
    ) {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.setRequestProperty("Accept", "*/*")
        connection.setRequestProperty("Accept-Encoding", "identity")
        connection.setRequestProperty("Cache-Control", "no-cache")
        connection.setRequestProperty("User-Agent", "ChenIME-FrostUpdater")
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("下载失败（HTTP $code）：$url")
            val contentLength = connection.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
            if (contentLength > maxBytes) throw IOException("白霜更新超过大小限制")
            connection.inputStream.use { input ->
                destination.outputStream().use { output ->
                    FrostBundle.copyBounded(input, output, maxBytes) { total ->
                        if (contentLength > 0L) {
                            onProgress(((total * 100) / contentLength).toInt().coerceIn(0, 100))
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun verifyExtracted(
        stageDir: File,
        manifest: FrostUpdateManifest,
    ) {
        for ((path, expectedHash) in manifest.files) {
            if (sha256(stageDir.resolve(path)) != expectedHash) {
                throw IOException("更新文件校验失败：$path")
            }
        }
    }
}
