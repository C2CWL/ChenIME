// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.data.phrase

/** Lossless TSV editing: untouched comments, metadata, malformed lines and endings survive. */
class CustomPhraseDocument(private var source: String) {
    data class Entry(val text: String, val code: String, val weight: Int = 1) {
        fun serialize(): String {
            require(text.isNotBlank() && !text.startsWith('#') && text.none { it in "\t\r\n" })
            require(code.isNotBlank() && code.none { it in "\t\r\n" } && weight >= 0)
            return "$text\t$code\t$weight"
        }
    }

    /** New edits require positive positions; parsing/serialization remains lossless for legacy zero. */
    fun validateEdit(entry: Entry) {
        entry.serialize()
        require(entry.weight > 0)
    }

    data class Row(val line: Int, val entry: Entry)

    fun entries(): List<Row> = source.split('\n').mapIndexedNotNull { index, line ->
        val fields = line.removeSuffix("\r").split('\t')
        if (line.startsWith('#') || fields.size !in 2..3) return@mapIndexedNotNull null
        val entry = Entry(fields[0], fields[1], if (fields.size == 3) fields[2].toIntOrNull() ?: return@mapIndexedNotNull null else 1)
        if (runCatching { entry.serialize() }.isFailure) null else Row(index, entry)
    }

    /** The generated enhancement section shares the file but isn't user-editable here. */
    fun personalRows(text: String, code: String): List<Row> {
        val managedRows = mutableSetOf<Int>()
        var managed = false
        source.lineSequence().forEachIndexed { index, line ->
            when (line) {
                ENHANCEMENT_BEGIN -> managed = true
                ENHANCEMENT_END -> managed = false
                else -> if (managed) managedRows.add(index)
            }
        }
        return entries().filter { it.line !in managedRows && it.entry.text == text && it.entry.code.trim(' ') == code.trim(' ') }
    }

    /** Replace the exact personal row selected from a candidate, without touching other readings. */
    fun editPersonalRow(row: Row, entry: Entry) {
        val matches = personalRows(row.entry.text, row.entry.code)
        check(row in matches) { "Phrase changed; reopen the candidate menu" }
        val sameIdentity = entry.text == row.entry.text && entry.code.trim(' ') == row.entry.code.trim(' ')
        require(sameIdentity || personalRows(entry.text, entry.code).isEmpty()) { "Custom phrase already exists" }
        replace(row.line, entry)
    }

    fun forgetPersonalRows(rows: List<Row>) {
        require(rows.isNotEmpty())
        val entry = rows.first().entry
        check(personalRows(entry.text, entry.code) == rows) { "Phrase changed; reopen the candidate menu" }
        rows.asReversed().forEach { replace(it.line, null) }
    }

    fun replace(line: Int?, entry: Entry?) {
        entry?.let { validateEdit(it) }
        val serialized = entry?.serialize()
        if (line == null) {
            requireNotNull(serialized)
            if (source.isNotEmpty() && !source.endsWith('\n')) source += "\n"
            source += "$serialized\n"
        } else {
            val lines = source.split('\n').toMutableList()
            require(line in lines.indices)
            if (serialized == null) lines.removeAt(line) else lines[line] = serialized + if (lines[line].endsWith('\r')) "\r" else ""
            source = lines.joinToString("\n")
        }
    }

    override fun toString(): String = source

    companion object {
        internal const val ENHANCEMENT_BEGIN = "# >>> chen dictionary enhancement"
        internal const val ENHANCEMENT_END = "# <<< chen dictionary enhancement"
    }
}
