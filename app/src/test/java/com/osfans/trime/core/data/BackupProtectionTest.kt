// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.core.data

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.io.path.createTempDirectory

class BackupProtectionTest :
    StringSpec({
        val password = "独立的备份密码 – not reused"
        val wrong = "incorrect password"
        val payload = ByteArray(BackupProtection.chunkSize + 150) { (it % 251).toByte() }

        fun protectedBytes(content: ByteArray = payload): ByteArray =
            ByteArrayOutputStream().also { output ->
                BackupProtection.write(output, password.toCharArray()) { it.write(content) }
            }.toByteArray()

        "protected backups authenticate each of several records and use fresh salts" {
            val first = protectedBytes()
            val second = protectedBytes()
            first.contentEquals(second) shouldBe false
            BackupProtection.isProtected(first.inputStream().buffered()) shouldBe true
            val restored = BackupProtection.read(first.inputStream(), password.toCharArray()) { it.readBytes() }
            restored.contentEquals(payload) shouldBe true
        }

        "wrong password and changed or truncated tail cannot release data, even if the ZIP stopped reading" {
            val original = protectedBytes()
            shouldThrow<BackupAuthenticationException> {
                BackupProtection.read(original.inputStream(), wrong.toCharArray()) { it.read() }
            }
            val damaged = original.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
            shouldThrow<BackupAuthenticationException> {
                BackupProtection.read(damaged.inputStream(), password.toCharArray()) { it.read() }
            }
            shouldThrow<IOException> {
                BackupProtection.read(original.copyOf(original.size - 10).inputStream(), password.toCharArray()) { it.read() }
            }
            shouldThrowAny {
                BackupProtection.read((original + 1.toByte()).inputStream(), password.toCharArray()) { it.read() }
            }
        }

        "the existing backup writer and staged restore keep both protected archives and earlier ZIPs working" {
            val temp = createTempDirectory().toFile()
            try {
                val user = temp.resolve("user").apply { mkdir() }
                user.resolve("custom_phrase.txt").writeText("保护后的词汇")
                val metadata = BackupArchive.Metadata(versionName = "test", preferences = emptyMap())
                val old = ByteArrayOutputStream().also { BackupArchive.write(user, metadata, it) }.toByteArray()
                val secured = ByteArrayOutputStream().also { output ->
                    BackupProtection.write(output, password.toCharArray()) { BackupArchive.write(user, metadata, it) }
                }.toByteArray()
                for ((input, secret) in listOf(old to null, secured to password.toCharArray())) {
                    val stage = createTempDirectory(temp.toPath()).toFile()
                    val restored = BackupProtection.read(input.inputStream(), secret) { BackupArchive.read(it, stage) }
                    restored.versionName shouldBe metadata.versionName
                    stage.resolve("rime/custom_phrase.txt").readText() shouldBe "保护后的词汇"
                }

                shouldThrowAny {
                    BackupProtection.read(old.inputStream(), password.toCharArray()) { error("no downgrade") }
                }
                shouldThrowAny {
                    BackupProtection.write(ByteArrayOutputStream(), charArrayOf()) { error("no plaintext fallback") }
                }
            } finally {
                temp.deleteRecursively()
            }
        }
    })
