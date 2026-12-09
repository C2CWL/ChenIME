// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.core.data

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class SyncDeletionPolicyTest :
    StringSpec({
        "only deletes a surviving file when its content matches the last sync" {
            val baseline = listOf("unchanged", "changed", "resized", "unknown", "unreadable", "retyped").associateWith {
                SyncManifest.Entry(0, 0, 12, false, if (it == "unknown") null else "original")
            }
            val surviving = mapOf(
                "unchanged" to SyncDeletionPolicy.Survivor(false, 12) { "original" },
                "changed" to SyncDeletionPolicy.Survivor(false, 12) { "new" },
                "resized" to SyncDeletionPolicy.Survivor(false, 13) { error("No need to hash a different size") },
                "unknown" to SyncDeletionPolicy.Survivor(false, 12) { error("No baseline to compare") },
                "unreadable" to SyncDeletionPolicy.Survivor(false, 12) { null },
                "retyped" to SyncDeletionPolicy.Survivor(true, 0) { error("Not a file") },
            )
            SyncDeletionPolicy.conflicts(surviving.keys.toList(), baseline, surviving::get) shouldBe
                setOf("changed", "resized", "unknown", "unreadable", "retyped")
        }

        "protects surviving ancestors of a new or modified file but not unrelated trees" {
            val dir = SyncManifest.Entry(0, 0, 0, true)
            val file = SyncManifest.Entry(0, 0, 12, false, "original")
            val baseline = mapOf("a" to dir, "a/b" to dir, "a/b/changed" to file, "other" to dir, "other/file" to file)
            val survivingDir = SyncDeletionPolicy.Survivor(true, 0) { error("Not a file") }
            val surviving = mapOf(
                "a/b/changed" to SyncDeletionPolicy.Survivor(false, 12) { "new" },
                "other/file" to SyncDeletionPolicy.Survivor(false, 12) { "original" },
                "a/b" to survivingDir,
                "other" to survivingDir,
                "a" to survivingDir,
                "new-tree/new-file" to SyncDeletionPolicy.Survivor(false, 12) { error("New file") },
                "new-tree" to survivingDir,
            )
            SyncDeletionPolicy.conflicts(surviving.keys.toList(), baseline, surviving::get) shouldBe
                setOf("a/b/changed", "a/b", "a", "new-tree/new-file", "new-tree")
        }
    })
