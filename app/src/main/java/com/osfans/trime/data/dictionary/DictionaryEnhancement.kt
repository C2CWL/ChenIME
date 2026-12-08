// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.data.dictionary

import android.content.Context
import androidx.core.util.AtomicFile
import com.c2cwl.chenime.R
import com.osfans.trime.core.data.UserDataManager
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.data.phrase.CustomPhraseDocument.Companion.ENHANCEMENT_BEGIN
import com.osfans.trime.data.phrase.CustomPhraseDocument.Companion.ENHANCEMENT_END
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Narrow, opt-in dictionaries appended to the existing custom phrase table. */
object DictionaryEnhancement {
    const val IMPORT_FILE = "chen_dict_import.txt"
    private const val MAX_IMPORT_BYTES = 1024 * 1024
    private const val MAX_ENTRIES = 10000
    private const val CANDIDATE_POSITION = "3"

    data class Category(val id: String, val labelRes: Int, val asset: String)

    val categories =
        listOf(
            Category("medicine", R.string.dict_cat_medicine, "medicine.txt"),
            Category("finance", R.string.dict_cat_finance, "finance.txt"),
            Category("legal", R.string.dict_cat_legal, "legal.txt"),
            Category("tech", R.string.dict_cat_tech, "tech.txt"),
            Category("life", R.string.dict_cat_life, "life.txt"),
        )

    private val file get() = UserDataManager.userDataDir.resolve("custom_phrase.txt")
    private val importFile get() = UserDataManager.userDataDir.resolve(IMPORT_FILE)

    fun decode(value: String): Set<String> = value.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun encode(ids: Collection<String>): String = ids.joinToString(",")

    /** Accepts `text<TAB>code` or `text<TAB>code<TAB>position`, ignores comments. */
    fun parseImport(text: String): List<Triple<String, String, String>> {
        val result = mutableListOf<Triple<String, String, String>>()
        text.lineSequence().forEachIndexed { index, raw ->
            val line = raw.trimEnd('\r')
            if (line.isBlank() || line.startsWith("#")) return@forEachIndexed
            val parts = line.split('\t')
            require(parts.size in 2..3) { "第 ${index + 1} 行格式应为 词语<TAB>编码" }
            val word = parts[0].trim()
            val code = parts[1].trim(' ')
            require(word.isNotEmpty() && word.length <= 64 && !word.contains('\t')) {
                "第 ${index + 1} 行词语无效"
            }
            require(code.isNotEmpty() && code.length <= 128 && !code.contains('\t')) {
                "第 ${index + 1} 行编码无效"
            }
            val position = if (parts.size == 3) parts[2].trim() else CANDIDATE_POSITION
            require(position.toIntOrNull() != null) { "第 ${index + 1} 行候选位置无效" }
            require(result.size < MAX_ENTRIES) { "词条过多，上限 $MAX_ENTRIES" }
            result.add(Triple(word, code, position))
        }
        return result
    }

    internal fun removeManaged(text: String): String {
        val lines = text.lineSequence().toList()
        val out = mutableListOf<String>()
        var skipping = false
        for (line in lines) {
            when {
                line == ENHANCEMENT_BEGIN -> skipping = true
                line == ENHANCEMENT_END -> skipping = false
                !skipping -> out.add(line)
            }
        }
        return out.joinToString("\n").trimEnd('\n') + "\n"
    }

    /** Never let a generated row overwrite the slot of the same personal text/code in stabledb. */
    internal fun excludePersonalEntries(base: String, generated: List<String>): List<String> {
        fun key(line: String): Pair<String, String>? {
            if (line.startsWith("#")) return null
            val fields = line.trimEnd('\r').split('\t')
            if (fields.size !in 2..3) return null
            return fields[0] to fields[1].trim(' ')
        }

        val personal = base.lineSequence().mapNotNull(::key).toSet()
        return generated.filter { line -> key(line)?.let { it !in personal } == true }
    }

    private fun readCustomPhrase(context: Context): String = if (file.exists()) {
        file.readText()
    } else {
        context.assets.open("shared/custom_phrase.txt").bufferedReader().use { it.readText() }
    }

    private fun writeAtomic(target: java.io.File, content: String) {
        val atomic = AtomicFile(target)
        val output = atomic.startWrite()
        try {
            output.write(content.toByteArray(Charsets.UTF_8))
            atomic.finishWrite(output)
        } catch (e: Exception) {
            atomic.failWrite(output)
            throw e
        }
    }

    suspend fun saveImport(text: String) = withContext(Dispatchers.IO) {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_IMPORT_BYTES) { "文件超过 1 MiB" }
        parseImport(text)
        writeAtomic(importFile, text)
    }

    suspend fun clearImport() = withContext(Dispatchers.IO) {
        if (importFile.exists()) check(importFile.delete()) { "无法删除导入词典" }
    }

    suspend fun apply(
        context: Context,
        rime: RimeSession,
        enabled: Boolean,
        selected: Set<String>,
    ) = withContext(Dispatchers.IO) {
        val presetLines = buildList {
            if (enabled) {
                categories.filter { it.id in selected }.forEach { category ->
                    runCatching {
                        context.assets.open("shared/chen_dicts/${category.asset}")
                            .bufferedReader()
                            .use { reader ->
                                reader.lineSequence().forEach { line ->
                                    val trimmed = line.trimEnd('\r')
                                    if (trimmed.isBlank() || trimmed.startsWith("#")) return@forEach
                                    val parts = trimmed.split('\t')
                                    if (parts.size == 2 && parts[1].isNotBlank()) {
                                        add("${parts[0].trim()}\t${parts[1].trim(' ')}\t$CANDIDATE_POSITION")
                                    }
                                }
                            }
                    }
                }
                if (importFile.exists()) {
                    parseImport(importFile.readText()).forEach { (word, code, position) ->
                        add("$word\t$code\t$position")
                    }
                }
            }
        }
        rime.runOnReady {
            withUserDataClosed {
                val base = removeManaged(readCustomPhrase(context))
                val supplementary = excludePersonalEntries(base, presetLines)
                val managed =
                    if (supplementary.isEmpty()) {
                        ""
                    } else {
                        buildString {
                            append('\n').append(ENHANCEMENT_BEGIN).append('\n')
                            supplementary.forEach { append(it).append('\n') }
                            append(ENHANCEMENT_END).append('\n')
                        }
                    }
                writeAtomic(file, base + managed)
            }
            deploy()
        }
    }
}
