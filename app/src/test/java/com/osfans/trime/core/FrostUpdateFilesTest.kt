// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.core

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.IOException
import kotlin.io.path.createTempDirectory

class FrostUpdateFilesTest :
    StringSpec({
        "a partial write preserves the current file, rolls back earlier files, and does not commit state" {
            val root = createTempDirectory().toFile()
            try {
                val staged = root.resolve("stage").apply { mkdir() }
                val user = root.resolve("user").apply { mkdir() }
                val paths = listOf("old", "new", "last")
                paths.forEach { staged.resolve(it).writeText("updated $it") }
                user.resolve("old").writeText("original old")
                user.resolve("last").writeText("original last")
                var committed = false
                shouldThrow<IOException> {
                    FrostUpdateFiles.install(staged, user, root.resolve("backup"), paths, copy = { source, target ->
                        FrostUpdateFiles.replace(target) { out ->
                            out.write(source.readBytes())
                            if (target.name == "last") throw IOException("Simulated write failure")
                        }
                    }) { committed = true }
                }
                committed shouldBe false
                user.resolve("old").readText() shouldBe "original old"
                user.resolve("last").readText() shouldBe "original last"
                user.list().orEmpty().toSet() shouldBe setOf("old", "last")
            } finally {
                root.deleteRecursively()
            }
        }

        "failure committing metadata rolls back installed files without truncating previous state" {
            val root = createTempDirectory().toFile()
            try {
                val staged = root.resolve("stage").apply { mkdir() }
                val user = root.resolve("user").apply { mkdir() }
                val path = "rime_frost.dict.yaml"
                staged.resolve(path).writeText("updated")
                user.resolve(path).writeText("original")
                val state = root.resolve("state.json").apply { writeText("previous state") }
                shouldThrow<IOException> {
                    FrostUpdateFiles.install(staged, user, root.resolve("backup"), listOf(path)) {
                        FrostUpdateFiles.replace(state) { out ->
                            out.write("new state".encodeToByteArray())
                            throw IOException("Simulated metadata write failure")
                        }
                    }
                }
                user.resolve(path).readText() shouldBe "original"
                state.readText() shouldBe "previous state"
            } finally {
                root.deleteRecursively()
            }
        }
    })
