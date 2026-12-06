// SPDX-FileCopyrightText: 2015 - 2026 Rime community
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import com.osfans.trime.TrimeApplication
import com.osfans.trime.data.db.PrivateInputCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import timber.log.Timber
import java.io.File
import java.io.FileNotFoundException

/** Main-thread snapshots; file work is serialized on IO, including the initial load. */
class SymbolHistory(private val capacity: Int) {
    companion object {
        const val FILE_NAME = "symbol_history"
        private const val ENCRYPTED_FILE_NAME = "symbol-history-v1"
        val shared by lazy { SymbolHistory(180) }
    }

    private val app = TrimeApplication.getInstance()
    private val scope = app.coroutineScope

    // While in Direct Boot, keep the ordinary symbol picker working without touching disk.
    private val storage = if (app.isDirectBootMode) null else protectedStorage(app.applicationContext)
    private val entries = linkedSetOf<String>()
    private val fileMutex = Mutex()
    private var loaded = false
    private var storageCanSave = false
    private var saveJob: Job? = null
    private val initial = scope.async(Dispatchers.IO) {
        fileMutex.withLock {
            runCatching { storage?.load().orEmpty() }
                .onFailure { Timber.w("Cannot read symbol history (%s)", it.javaClass.simpleName) }
        }
    }

    suspend fun load() {
        if (loaded) return
        val saved = initial.await()
        if (loaded) return
        storageCanSave = storage != null && saved.isSuccess
        val recent = entries.toList()
        entries.clear()
        (saved.getOrDefault(emptyList()) + recent).forEach { insert(it) }
        loaded = true
    }

    fun insert(text: String) {
        entries.remove(text)
        entries.add(text)
        while (entries.size > capacity) entries.remove(entries.first())
    }

    fun save() {
        saveJob?.cancel()
        saveJob = scope.launch {
            load()
            delay(300) // Debounce disk writes, never frames or input events.
            if (!storageCanSave) return@launch
            val snapshot = entries.toList()
            withContext(Dispatchers.IO) {
                fileMutex.withLock {
                    runCatching { storage?.save(snapshot) }
                        .onFailure { Timber.w("Cannot save symbol history (%s)", it.javaClass.simpleName) }
                }
            }
        }
    }

    fun toOrderedList() = entries.toList().asReversed()

    private fun protectedStorage(context: Context): SymbolHistoryPersistence {
        val protected = AtomicFile(File(context.noBackupFilesDir, ENCRYPTED_FILE_NAME))
        val legacy = buildList {
            add(context.filesDir.resolve(FILE_NAME))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                add(context.createDeviceProtectedStorageContext().filesDir.resolve(FILE_NAME))
            }
        }
        return createSymbolHistoryStorage(context, protected, legacy, capacity)
    }
}

private const val SEAL_SCOPE = "symbol-history/v1"

/** The same AtomicFile and Keystore path used by the picker, with injectable file locations for tests. */
internal fun createSymbolHistoryStorage(
    context: Context,
    protected: AtomicFile,
    legacy: List<File>,
    capacity: Int,
): SymbolHistoryPersistence {
    fun readProtected(): List<String>? {
        val encoded = try {
            protected.readFully().toString(Charsets.UTF_8)
        } catch (e: FileNotFoundException) {
            if (protected.baseFile.exists() || File(protected.baseFile.path + ".bak").exists()) throw e
            return null
        }
        val decoded = requireNotNull(PrivateInputCrypto.forDevice(context).open(SEAL_SCOPE, encoded))
        val array = JSONArray(decoded)
        return List(array.length()) { array.getString(it) }
    }
    return SymbolHistoryPersistence(
        legacy,
        capacity,
        ::readProtected,
        writeAndVerifyProtected = { entries ->
            val array = JSONArray()
            entries.forEach { array.put(it) }
            val encoded = requireNotNull(PrivateInputCrypto.forDevice(context).seal(SEAL_SCOPE, array.toString()))
            val output = protected.startWrite()
            try {
                output.write(encoded.toByteArray(Charsets.UTF_8))
                protected.finishWrite(output)
            } catch (e: Exception) {
                protected.failWrite(output)
                throw e
            }
            check(readProtected() == entries)
        },
        legacyRemovalFailed = { Timber.w("Cannot remove legacy symbol history") },
    )
}
