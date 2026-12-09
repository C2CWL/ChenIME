// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.core

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory

class FrostBundleTest :
    StringSpec({
        "verifies the exact manifest bytes with the publisher key" {
            val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
            val publisher = generator.generateKeyPair()
            val manifest = "{\"version\":\"example\"}\n".encodeToByteArray()
            val signature = Signature.getInstance("SHA256withECDSA").run {
                initSign(publisher.private)
                update(manifest)
                sign()
            }
            FrostBundle.verifySignature(manifest, signature, publisher.public.encoded) shouldBe true
            FrostBundle.verifySignature(manifest + byteArrayOf(0), signature, publisher.public.encoded) shouldBe false
            FrostBundle.verifySignature(manifest, signature, generator.generateKeyPair().public.encoded) shouldBe false
        }

        "accepts only bounded lists of unique data paths" {
            val valid = listOf("rime_frost.dict.yaml", "cn_dicts/base.dict.yaml", "opencc/t2s.json")
            FrostBundle.validateManifest(manifest(valid)) shouldBe valid.toSet()
            for (path in listOf("lua/script.lua", "rime_frost.schema.yaml", "opencc/../other.txt", "cn_dicts/custom.yaml", "opencc/script.lua")) {
                shouldThrow<IOException> { FrostBundle.validateManifest(manifest(listOf(path))) }
            }
            shouldThrow<IOException> { FrostBundle.validateManifest(manifest(valid + valid.first())) }
            shouldThrow<IOException> { FrostBundle.validateManifest(manifest(valid).copy(fileCount = 0)) }
            val tooMany = List(FrostBundle.MAX_ENTRIES + 1) { "cn_dicts/entry-$it.dict.yaml" }
            shouldThrow<IOException> { FrostBundle.validateManifest(manifest(tooMany)) }
        }

        "extracts the exact signed list and enforces a combined size limit" {
            val root = createTempDirectory().toFile()
            try {
                val paths = setOf("cn_dicts/base.dict.yaml", "opencc/t2s.json")
                val archive = zipOf("cn_dicts/base.dict.yaml" to "1234", "opencc/t2s.json" to "5678")
                val good = root.resolve("good")
                FrostBundle.extract(archive.inputStream(), good, paths, maxBytes = 8)
                good.resolve("opencc/t2s.json").readText() shouldBe "5678"
                shouldThrow<IOException> { FrostBundle.extract(archive.inputStream(), root.resolve("large"), paths, maxBytes = 7) }
                shouldThrow<IOException> { FrostBundle.extract(archive.inputStream(), root.resolve("extra"), setOf(paths.first())) }
                shouldThrow<IOException> {
                    FrostBundle.extract(zipOf("opencc/t2s.json" to "abc").inputStream(), root.resolve("missing"), paths)
                }
            } finally {
                root.deleteRecursively()
            }
        }
    })

private fun manifest(paths: List<String>): FrostUpdateManifest {
    val hash = "a".repeat(64)
    val version = "abcdef".repeat(2) + "-20261209101010"
    return FrostUpdateManifest(version, hash, paths.size, paths.map { FrostUpdateManifestEntry(it, hash) })
}

private fun zipOf(vararg files: Pair<String, String>): ByteArray {
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
        for ((path, contents) in files) {
            zip.putNextEntry(ZipEntry(path))
            zip.write(contents.encodeToByteArray())
            zip.closeEntry()
        }
    }
    return output.toByteArray()
}
