// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.db

import android.content.Context
import android.os.Build
import android.security.KeyPairGeneratorSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Calendar
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.security.auth.x500.X500Principal

internal class PrivateInputCrypto(
    private val encryption: SecretKey,
    private val index: SecretKey,
) {
    fun seal(scope: String, text: String?): String? =
        text?.let { Base64.encodeToString(sealBytes(scope, it.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP) }

    fun open(scope: String, encoded: String?): String? =
        encoded?.let { openBytes(scope, Base64.decode(it, Base64.NO_WRAP)).toString(Charsets.UTF_8) }

    fun digest(scope: String, text: String?): String? =
        text?.let { Base64.encodeToString(digestBytes(scope, it.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP) }

    internal fun sealBytes(scope: String, bytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, encryption)
        cipher.updateAAD(scope.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        check(iv.size == IV_SIZE)
        return iv + cipher.doFinal(bytes)
    }

    internal fun openBytes(scope: String, encoded: ByteArray): ByteArray {
        check(encoded.size >= IV_SIZE + 16)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, encryption, GCMParameterSpec(128, encoded.copyOf(IV_SIZE)))
        cipher.updateAAD(scope.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(encoded, IV_SIZE, encoded.size - IV_SIZE)
    }

    internal fun digestBytes(scope: String, bytes: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(index)
        mac.update(scope.toByteArray(Charsets.UTF_8))
        mac.update(0.toByte())
        return mac.doFinal(bytes)
    }

    companion object {
        private const val IV_SIZE = 12
        private const val KEYSTORE = "AndroidKeyStore"
        private const val AES_ALIAS = "chenime-private-input-aes-v1"
        private const val HMAC_ALIAS = "chenime-private-input-hmac-v1"
        private const val LEGACY_ALIAS = "chenime-private-input-rsa-v1"

        @Volatile
        private var instance: PrivateInputCrypto? = null

        @Synchronized
        fun forDevice(context: Context): PrivateInputCrypto =
            instance ?: run {
                val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !hasLegacyWrapped(context)) {
                    val aes = store.getKey(AES_ALIAS, null) as? SecretKey
                        ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
                            init(
                                KeyGenParameterSpec.Builder(
                                    AES_ALIAS,
                                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                                ).setKeySize(256)
                                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                                    .build(),
                            )
                            generateKey()
                        }
                    val hmac = store.getKey(HMAC_ALIAS, null) as? SecretKey
                        ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, KEYSTORE).run {
                            init(KeyGenParameterSpec.Builder(HMAC_ALIAS, KeyProperties.PURPOSE_SIGN).setKeySize(256).build())
                            generateKey()
                        }
                    PrivateInputCrypto(aes, hmac)
                } else {
                    legacyKeys(context, store)
                }.also { instance = it }
            }

        private fun hasLegacyWrapped(context: Context): Boolean {
            val file = File(context.noBackupFilesDir, "private-input-wrapped-v1")
            return file.exists() || File(file.path + ".bak").exists()
        }

        @Suppress("DEPRECATION")
        private fun legacyKeys(context: Context, store: KeyStore): PrivateInputCrypto {
            val wrappedFile = AtomicFile(File(context.noBackupFilesDir, "private-input-wrapped-v1"))
            val hasWrapped = hasLegacyWrapped(context)
            val material: ByteArray = if (hasWrapped) {
                val key = requireNotNull(store.getKey(LEGACY_ALIAS, null))
                Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
                    init(Cipher.DECRYPT_MODE, key)
                    doFinal(wrappedFile.readFully())
                }
            } else {
                val publicKey = store.getCertificate(LEGACY_ALIAS)?.publicKey
                    ?: KeyPairGenerator.getInstance("RSA", KEYSTORE).run {
                        val start = Calendar.getInstance()
                        val end = Calendar.getInstance().apply { add(Calendar.YEAR, 30) }
                        initialize(
                            KeyPairGeneratorSpec.Builder(context)
                                .setAlias(LEGACY_ALIAS)
                                .setSubject(X500Principal("CN=ChenIME private storage"))
                                .setSerialNumber(BigInteger.ONE)
                                .setStartDate(start.time)
                                .setEndDate(end.time)
                                .setKeySize(2048)
                                .build(),
                        )
                        generateKeyPair().public
                    }
                ByteArray(64).also { key ->
                    SecureRandom().nextBytes(key)
                    val wrapped = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
                        init(Cipher.ENCRYPT_MODE, publicKey)
                        doFinal(key)
                    }
                    val stream = wrappedFile.startWrite()
                    try {
                        stream.write(wrapped)
                        wrappedFile.finishWrite(stream)
                    } catch (e: Exception) {
                        wrappedFile.failWrite(stream)
                        key.fill(0)
                        throw e
                    }
                }
            }
            try {
                check(material.size == 64)
                return PrivateInputCrypto(
                    SecretKeySpec(material, 0, 32, "AES"),
                    SecretKeySpec(material, 32, 32, "HmacSHA256"),
                )
            } finally {
                material.fill(0)
            }
        }
    }
}
