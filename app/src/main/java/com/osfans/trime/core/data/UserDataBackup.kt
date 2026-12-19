// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.core.data

import android.os.Build
import androidx.preference.PreferenceManager
import com.c2cwl.chenime.BuildConfig
import com.osfans.trime.TrimeApplication
import com.osfans.trime.core.RimeApi
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream

object UserDataBackup {
    private val context get() = TrimeApplication.getInstance().directBootAwareContext
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(context)

    suspend fun export(rime: RimeApi, output: OutputStream, password: CharArray) {
        rime.withUserDataClosed {
            val snapshot = preferences.all.mapNotNull { (key, value) ->
                value?.let { key to BackupArchive.PreferenceValue.encode(it) }
            }.toMap()
            BackupProtection.write(output, password) { encryptedOutput ->
                BackupArchive.write(
                    UserDataManager.userDataDir,
                    BackupArchive.Metadata(versionName = BuildConfig.VERSION_NAME, preferences = snapshot),
                    encryptedOutput,
                )
            }
        }
    }

    suspend fun restore(rime: RimeApi, input: InputStream, password: CharArray?) {
        val staging = withContext(Dispatchers.IO) {
            File.createTempFile("chenime-import-", "", context.cacheDir).apply {
                check(delete() && mkdir()) { "Cannot create backup staging directory" }
            }
        }
        try {
            val metadata = withContext(Dispatchers.IO) {
                BackupProtection.read(input, password) { cleartext ->
                    BackupArchive.read(cleartext, staging)
                }
            }
            // Complete or roll back once mutation starts, even if the activity goes away.
            withContext(NonCancellable) {
                restoreLock.withLock {
                    val userDir = UserDataManager.userDataDir
                    val swap = RestoreSwap(userDir, context.noBackupFilesDir)
                    check(!swap.pending) { "Previous restore requires recovery" }
                    try {
                        rime.withUserDataClosed {
                            val snapshot = preferences.all.mapNotNull { (key, value) ->
                                value?.let { key to BackupArchive.PreferenceValue.encode(it) }
                            }.toMap()
                            swap.install(staging.resolve("rime"), Json.encodeToString(snapshot))
                            val restored = metadata.preferences.mapValues { it.value.decode() }.toMutableMap()
                            // SAF grants are device specific. Prevent an old external folder from
                            // overwriting the restored files during deploy or background sync.
                            restored[AppPrefs.Profile.DATA_STORAGE_MODE] = DataStorageMode.APP_STORAGE.name
                            restored[AppPrefs.Profile.PERIODIC_BACKGROUND_SYNC] = false
                            restored.remove(AppPrefs.Profile.EXTERNAL_RIME_TREE_URI)
                            restored.remove(AppPrefs.Profile.EXTERNAL_RIME_DISPLAY_NAME)
                            snapshot[AppPrefs.Internal.PID]?.decode()?.let { restored[AppPrefs.Internal.PID] = it }
                            check(replacePreferences(restored)) { "Cannot save restored preferences" }
                        }
                        activate(rime)
                        withContext(Dispatchers.IO) { swap.commit() }
                    } catch (failure: Throwable) {
                        if (swap.pending) {
                            try {
                                rime.withUserDataClosed { rollback(swap) }
                                activate(rime)
                            } catch (rollbackFailure: Throwable) {
                                failure.addSuppressed(rollbackFailure)
                            }
                        }
                        throw failure
                    }
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { staging.deleteRecursively() }
        }
    }

    private val restoreLock = Mutex()

    private suspend fun activate(rime: RimeApi) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            AppPrefs.defaultInstance().syncToDeviceEncryptedStorage()
            ThemeManager.syncToDeviceEncryptedStorage()
        }
        rime.deploy()
        ThemeManager.selectTheme(ThemeManager.prefs.selectedTheme.getValue())
    }

    fun recoverInterruptedRestore() {
        val root = TrimeApplication.getInstance().externalFilesDir
        val swap = RestoreSwap(root.resolve("rime"), context.noBackupFilesDir)
        if (swap.pending) {
            try {
                rollback(swap)
            } catch (failure: Exception) {
                timber.log.Timber.e("Restore recovery deferred (%s)", failure.javaClass.simpleName)
            }
        }
    }

    private fun rollback(swap: RestoreSwap) {
        swap.rollback { json ->
            val snapshot = Json.decodeFromString<Map<String, BackupArchive.PreferenceValue>>(json)
            check(replacePreferences(snapshot.mapValues { it.value.decode() })) { "Cannot roll back preferences" }
        }
    }

    private fun replacePreferences(values: Map<String, *>): Boolean {
        val editor = preferences.edit().clear()
        values.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.map { it as String }.toSet())
            }
        }
        return editor.commit()
    }
}
