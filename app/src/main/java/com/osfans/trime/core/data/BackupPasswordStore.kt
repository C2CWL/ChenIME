// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.core.data

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The preset is never part of default/direct-boot preferences, the Rime tree, or an archive. */
internal object BackupPasswordStore {
    private const val KEY_ALIAS = "chenime_backup_preset_v1"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_SIZE = 12
    private val PURPOSE = "chenime backup password v1".encodeToByteArray()

    val available get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M

    private fun file(context: Context): AtomicFile {
        val app = context.applicationContext
        // Trime's application context is credential-protected; do not fall back to its
        // directBootAwareContext if the user is locked.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            check(!app.isDeviceProtectedStorage) { "Backup password needs unlocked app storage" }
        }
        return AtomicFile(File(app.noBackupFilesDir, "backup-preset.v1"))
    }

    @Synchronized
    fun read(context: Context): CharArray? {
        if (!available) return null
        val file = file(context)
        val encrypted = try {
            file.openRead().use { input ->
                check(input.available() in (IV_SIZE + 16)..8192)
                input.readBytes()
            }
        } catch (_: java.io.FileNotFoundException) {
            return null
        }
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, encrypted, 0, IV_SIZE))
        cipher.updateAAD(PURPOSE)
        val clear = cipher.doFinal(encrypted, IV_SIZE, encrypted.size - IV_SIZE)
        val decoded = Charsets.UTF_8.decode(ByteBuffer.wrap(clear))
        return try {
            CharArray(decoded.remaining()).also(decoded::get)
        } finally {
            clear.fill(0)
            if (decoded.hasArray()) decoded.array().fill('\u0000')
        }
    }

    @Synchronized
    fun save(context: Context, password: CharArray) {
        require(available)
        require(password.isNotEmpty() && password.size <= 1024)
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        cipher.updateAAD(PURPOSE)
        val encoded = Charsets.UTF_8.encode(CharBuffer.wrap(password))
        val clear = ByteArray(encoded.remaining()).also(encoded::get)
        val encrypted = try {
            check(cipher.iv.size == IV_SIZE)
            cipher.iv + cipher.doFinal(clear)
        } finally {
            clear.fill(0)
            if (encoded.hasArray()) encoded.array().fill(0)
        }
        val file = file(context)
        val output = file.startWrite()
        try {
            output.write(encrypted)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }

    @Synchronized
    fun clear(context: Context) {
        file(context).delete()
        check(!file(context).baseFile.exists())
    }

    @android.annotation.TargetApi(23)
    private fun key(create: Boolean): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        check(create) { "Saved backup password key is unavailable" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER).run {
            init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }
}
