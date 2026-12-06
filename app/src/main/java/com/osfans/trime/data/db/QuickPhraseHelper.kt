/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.db

import android.content.Context
import android.util.AtomicFile
import com.osfans.trime.TrimeApplication
import com.osfans.trime.util.appContext
import org.json.JSONArray
import java.io.File

/** Frequent phrases stay local; no device-bound key or plaintext is included in system backups. */
object QuickPhraseHelper {
    private const val PREF_NAME = "quick_phrases"
    private const val KEY_ITEMS = "items"
    private const val SCOPE = "quick-phrases/v1"

    private val prefs get() = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val file get() = AtomicFile(File(appContext.noBackupFilesDir, "quick-phrases-v1"))
    private val changeListeners = mutableListOf<() -> Unit>()
    private var cache: List<String>? = null

    fun addChangeListener(listener: () -> Unit) {
        if (listener !in changeListeners) changeListeners.add(listener)
    }

    fun removeChangeListener(listener: () -> Unit) {
        changeListeners.remove(listener)
    }

    @Synchronized
    fun list(): List<String> {
        if (TrimeApplication.getInstance().isDirectBootMode) return emptyList()
        cache?.let { return it }
        val encrypted = file
        val raw = try {
            requireNotNull(
                PrivateInputCrypto.forDevice(appContext)
                    .open(SCOPE, encrypted.readFully().toString(Charsets.UTF_8)),
            )
        } catch (e: java.io.FileNotFoundException) {
            if (encrypted.baseFile.exists() || File(encrypted.baseFile.path + ".bak").exists()) throw e
            val old = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
            // Validate old data before the durable ciphertext write; never remove the old
            // preference if decryption/validation or the new write fails.
            decode(old)
            write(old)
            old
        }
        val items = decode(raw)
        if (prefs.contains(KEY_ITEMS)) prefs.edit().remove(KEY_ITEMS).commit()
        cache = items
        return items
    }

    private fun decode(raw: String): List<String> {
        val array = JSONArray(raw)
        return (0 until array.length()).map { array.getString(it) }
    }

    private fun write(raw: String) {
        val crypto = PrivateInputCrypto.forDevice(appContext)
        val encoded = requireNotNull(crypto.seal(SCOPE, raw))
        check(crypto.open(SCOPE, encoded) == raw)
        val encrypted = file
        val stream = encrypted.startWrite()
        try {
            stream.write(encoded.toByteArray(Charsets.UTF_8))
            encrypted.finishWrite(stream)
        } catch (e: Exception) {
            encrypted.failWrite(stream)
            throw e
        }
        check(crypto.open(SCOPE, encrypted.readFully().toString(Charsets.UTF_8)) == raw)
    }

    private fun save(items: List<String>) {
        check(!TrimeApplication.getInstance().isDirectBootMode)
        val array = JSONArray()
        items.forEach { array.put(it) }
        write(array.toString())
        cache = items.toList()
        changeListeners.toList().forEach { it() }
    }

    @Synchronized
    fun add(text: String) {
        val value = text.trim()
        if (value.isNotEmpty()) save(list() + value)
    }

    @Synchronized
    fun update(index: Int, text: String) {
        val value = text.trim()
        val items = list().toMutableList()
        if (value.isEmpty() || index !in items.indices) return
        items[index] = value
        save(items)
    }

    @Synchronized
    fun remove(index: Int) {
        val items = list().toMutableList()
        if (index !in items.indices) return
        items.removeAt(index)
        save(items)
    }
}
