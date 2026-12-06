// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.core.data

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal class BackupAuthenticationException(cause: AEADBadTagException) : IOException("Backup authentication failed", cause)

/**
 * ChenIME protected backup v1. The inner backup is the existing ZIP format. A versioned
 * header (magic, version, salt and nonce prefix) is authenticated for every record.
 * Records are indexed and end with an authenticated empty record; neither reordered
 * records nor a valid prefix of a truncated backup can be accepted.
 */
internal object BackupProtection {
    private val MAGIC = "CHENBKUP".encodeToByteArray()
    private const val VERSION = 1
    internal const val ITERATIONS = 600_000
    private const val KEY_DERIVATION = "PBKDF2WithHmacSHA256"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val SALT_SIZE = 16
    private const val NONCE_PREFIX_SIZE = 8
    private const val TAG_SIZE = 16
    internal const val CHUNK_SIZE = 256 * 1024
    private const val MAX_RECORDS = 8192
    private val random = SecureRandom()

    fun available(): Boolean = runCatching {
        SecretKeyFactory.getInstance(KEY_DERIVATION)
        Cipher.getInstance(CIPHER_TRANSFORMATION).init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(ByteArray(32), "AES"),
            GCMParameterSpec(TAG_SIZE * 8, ByteArray(12)),
        )
        true
    }.getOrDefault(false)

    fun isProtected(input: BufferedInputStream): Boolean {
        input.mark(MAGIC.size)
        return try {
            MAGIC.all { input.read() == (it.toInt() and 0xff) }
        } finally {
            input.reset()
        }
    }

    fun write(output: OutputStream, password: CharArray, payload: (OutputStream) -> Unit) {
        require(password.isNotEmpty()) { "A backup password is required" }
        val salt = ByteArray(SALT_SIZE).also(random::nextBytes)
        val prefix = ByteArray(NONCE_PREFIX_SIZE).also(random::nextBytes)
        val header = MAGIC + byteArrayOf(VERSION.toByte()) + salt + prefix
        val key = key(password, salt)
        val stream = RecordWriter(DataOutputStream(output), key, header, prefix)
        try {
            stream.writeHeader()
            payload(stream)
            stream.finish()
        } finally {
            stream.clear()
        }
    }

    fun <T> read(input: InputStream, password: CharArray?, payload: (InputStream) -> T): T {
        val buffered = if (input is BufferedInputStream) input else input.buffered()
        if (!isProtected(buffered)) {
            require(password == null) { "Selected encrypted backup no longer has a recognized header" }
            return payload(buffered)
        }
        require(password != null && password.isNotEmpty()) { "This backup requires its original password" }
        val records = DataInputStream(buffered)
        try {
            val header = ByteArray(MAGIC.size + 1 + SALT_SIZE + NONCE_PREFIX_SIZE)
            records.readFully(header)
            require(header[MAGIC.size].toInt() == VERSION) { "Unsupported encrypted backup version" }
            val salt = header.copyOfRange(MAGIC.size + 1, MAGIC.size + 1 + SALT_SIZE)
            val prefix = header.copyOfRange(header.size - NONCE_PREFIX_SIZE, header.size)
            val stream = RecordReader(records, key(password, salt), header, prefix)
            try {
                val result = payload(stream)
                // ZIP parsing can stop at the central directory. Do not return extracted
                // data to the live-data installer until the authenticated terminal is seen.
                stream.authenticateToEnd()
                return result
            } finally {
                stream.clear()
            }
        } catch (e: AEADBadTagException) {
            throw BackupAuthenticationException(e)
        } catch (e: EOFException) {
            throw IOException("Truncated encrypted backup", e)
        }
    }

    private fun key(password: CharArray, salt: ByteArray): SecretKey {
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        try {
            val bytes = SecretKeyFactory.getInstance(KEY_DERIVATION).generateSecret(spec).encoded
            return try {
                SecretKeySpec(bytes, "AES")
            } finally {
                bytes.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }

    private fun Cipher.initRecord(
        mode: Int,
        key: SecretKey,
        header: ByteArray,
        prefix: ByteArray,
        index: Int,
        length: Int,
    ) {
        check(index in 0..MAX_RECORDS && (length == 0 || index < MAX_RECORDS)) { "Backup is too large" }
        val nonce = ByteBuffer.allocate(12).put(prefix).putInt(index).array()
        init(mode, key, GCMParameterSpec(TAG_SIZE * 8, nonce))
        updateAAD(header)
        updateAAD(ByteBuffer.allocate(8).putInt(index).putInt(length).array())
    }

    private class RecordWriter(
        private val output: DataOutputStream,
        private val key: SecretKey,
        private val header: ByteArray,
        private val prefix: ByteArray,
    ) : OutputStream() {
        private val cleartext = ByteArray(CHUNK_SIZE)
        private val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        private var length = 0
        private var index = 0

        fun writeHeader() = output.write(header)

        override fun write(value: Int) {
            cleartext[length++] = value.toByte()
            if (length == CHUNK_SIZE) writeRecord()
        }

        override fun write(bytes: ByteArray, offset: Int, size: Int) {
            var start = offset
            var remaining = size
            while (remaining > 0) {
                val count = minOf(remaining, cleartext.size - length)
                bytes.copyInto(cleartext, length, start, start + count)
                length += count
                start += count
                remaining -= count
                if (length == CHUNK_SIZE) writeRecord()
            }
        }

        private fun writeRecord() {
            cipher.initRecord(Cipher.ENCRYPT_MODE, key, header, prefix, index++, length)
            output.writeInt(length)
            output.write(cipher.doFinal(cleartext, 0, length))
            length = 0
        }

        // ZIP may close this stream on exceptional exit. Only a successful outer write gets a terminal.
        fun finish() {
            if (length > 0) writeRecord()
            writeRecord()
            output.flush()
        }

        fun clear() = cleartext.fill(0)
    }

    private class RecordReader(
        private val input: DataInputStream,
        private val key: SecretKey,
        private val header: ByteArray,
        private val prefix: ByteArray,
    ) : InputStream() {
        private val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        private var index = 0
        private var position = 0
        private var cleartext = ByteArray(0)
        private var ended = false

        override fun read(): Int {
            if (position == cleartext.size && !readRecord()) return -1
            return cleartext[position++].toInt() and 0xff
        }

        override fun read(bytes: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            if (position == cleartext.size && !readRecord()) return -1
            val count = minOf(size, cleartext.size - position)
            cleartext.copyInto(bytes, offset, position, position + count)
            position += count
            return count
        }

        private fun readRecord(): Boolean {
            cleartext.fill(0)
            if (ended) return false
            val size = input.readInt()
            require(size in 0..CHUNK_SIZE) { "Invalid encrypted backup record length" }
            val record = ByteArray(size + TAG_SIZE)
            input.readFully(record)
            cipher.initRecord(Cipher.DECRYPT_MODE, key, header, prefix, index++, size)
            cleartext = cipher.doFinal(record)
            position = 0
            if (size == 0) {
                require(input.read() == -1) { "Trailing encrypted backup data" }
                ended = true
            }
            return !ended
        }

        fun authenticateToEnd() {
            while (!ended) readRecord()
        }

        fun clear() = cleartext.fill(0)
    }
}
