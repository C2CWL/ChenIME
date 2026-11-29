// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.data.dictionary

import android.content.Context
import androidx.core.util.AtomicFile
import com.c2cwl.chenime.R
import com.osfans.trime.core.RimeApi
import com.osfans.trime.core.data.UserDataManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Narrow, opt-in dictionaries appended to the existing custom phrase table. */
object DictionaryEnhancement {
    const val IMPORT_FILE = "chen_dict_import.txt"
    private const val BEGIN = "# >>> chen dictionary enhancement"
    private const val END = "# <<< chen dictionary enhancement"
    private const val MAX_IMPORT_BYTES = 1024 * 1024
    private const val MAX_ENTRIES = 10000
    private const val CANDIDATE_POSITION = "3"

    data class Category(val id: String, val labelRes: Int, val asset: String)

    val categories =
        listOf(
            Category("drug_generic", R.string.dict_cat_drug_generic, "drug_generic.txt"),
            Category("drug_usage", R.string.dict_cat_drug_usage, "drug_usage.txt"),
            Category("exam_lab", R.string.dict_cat_exam_lab, "exam_lab.txt"),
            Category("common_disease", R.string.dict_cat_common_disease, "common_disease.txt"),
            Category("symptom_sign", R.string.dict_cat_symptom_sign, "symptom_sign.txt"),
            Category("emergency", R.string.dict_cat_emergency, "emergency.txt"),
            Category("procedure", R.string.dict_cat_procedure, "procedure.txt"),
            Category("vaccine", R.string.dict_cat_vaccine, "vaccine.txt"),
            Category("mental_health", R.string.dict_cat_mental_health, "mental_health.txt"),
            Category("finance", R.string.dict_cat_finance, "finance.txt"),
            Category("banking", R.string.dict_cat_banking, "banking.txt"),
            Category("legal", R.string.dict_cat_legal, "legal.txt"),
            Category("it", R.string.dict_cat_it, "it.txt"),
            Category("education", R.string.dict_cat_education, "education.txt"),
            Category("transport", R.string.dict_cat_transport, "transport.txt"),
            Category("property", R.string.dict_cat_property, "property.txt"),
            Category("workplace", R.string.dict_cat_workplace, "workplace.txt"),
            Category("tech", R.string.dict_cat_tech, "tech.txt"),
            Category("sports", R.string.dict_cat_sports, "sports.txt"),
            Category("food", R.string.dict_cat_food, "food.txt"),
        )

    private val file get() = UserDataManager.userDataDir.resolve("custom_phrase.txt")
    private val importFile get() = UserDataManager.userDataDir.resolve(IMPORT_FILE)

    fun decode(value: String): Set<String> =
        value.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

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
                line == BEGIN -> skipping = true
                line == END -> skipping = false
                !skipping -> out.add(line)
            }
        }
        return out.joinToString("\n").trimEnd('\n') + "\n"
    }

    private fun readCustomPhrase(context: Context): String =
        if (file.exists()) {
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

    suspend fun saveImport(text: String) =
        withContext(Dispatchers.IO) {
            require(text.toByteArray(Charsets.UTF_8).size <= MAX_IMPORT_BYTES) { "文件超过 1 MiB" }
            parseImport(text)
            writeAtomic(importFile, text)
        }

    suspend fun clearImport() =
        withContext(Dispatchers.IO) {
            if (importFile.exists()) check(importFile.delete()) { "无法删除导入词典" }
        }

    suspend fun apply(
        context: Context,
        rime: RimeApi,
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
        rime.withUserDataClosed {
            val base = removeManaged(readCustomPhrase(context))
            val managed =
                if (presetLines.isEmpty()) {
                    ""
                } else {
                    buildString {
                        append('\n').append(BEGIN).append('\n')
                        presetLines.forEach { append(it).append('\n') }
                        append(END).append('\n')
                    }
                }
            writeAtomic(file, base + managed)
        }
        rime.deploy()
    }
}
