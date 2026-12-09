package com.osfans.trime.data.db

internal enum class ClipboardHistoryMode {
    Skip,
    HistoryOnly,
    WithSuggestion,
}

internal fun clipboardHistoryMode(sensitive: Boolean, saveSensitive: Boolean): ClipboardHistoryMode =
    when {
        !sensitive -> ClipboardHistoryMode.WithSuggestion
        saveSensitive -> ClipboardHistoryMode.HistoryOnly
        else -> ClipboardHistoryMode.Skip
    }
