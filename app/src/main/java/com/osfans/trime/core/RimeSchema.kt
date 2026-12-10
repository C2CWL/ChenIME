/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.core

class RimeSchema(val schemaId: String) {
    data class Switch(
        val name: String = "",
        val options: List<String> = listOf(),
        val reset: Int = -1,
        val states: List<String> = listOf(),
    )

    val switches: List<Switch>
    val alphabet: String
    private val halfShapePunctuation: Map<String, String>
    private val fullShapePunctuation: Map<String, String>

    internal fun popupPunctuationCommit(label: String, fullShape: Boolean): String? = (if (fullShape) fullShapePunctuation else halfShapePunctuation)[label]

    init {
        val schemaConfig = when {
            schemaId.isEmpty() -> RimeConfig.openConfig("default")

            schemaId.startsWith('.') ->
                RimeConfig.openSchema(schemaId.substring(1))

            else -> RimeConfig.openSchema(schemaId)
        }
        schemaConfig.use {
            switches = it.getList("switches") { path ->
                Switch(
                    name = getString("$path/name") ?: "",
                    options = getList("$path/options", RimeConfig::getString),
                    reset = getInt("$path/reset") ?: -1,
                    states = getList("$path/states", RimeConfig::getString),
                )
            }
            alphabet = it.getString("speller/alphabet") ?: ""
            halfShapePunctuation = it.readPopupPunctuation("half_shape")
            fullShapePunctuation = it.readPopupPunctuation("full_shape")
        }
    }

    private fun RimeConfig.readPopupPunctuation(shape: String): Map<String, String> = buildMap {
        for (key in listOf("!", "?")) {
            // Only deterministic one-character commits can replace the keycap.
            val path = "punctuator/$shape/$key"
            val commit = getString("$path/commit") ?: getString(path)
            if (commit?.length == 1) put(key, commit)
        }
    }
}
