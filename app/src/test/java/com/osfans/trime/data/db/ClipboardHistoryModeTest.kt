package com.osfans.trime.data.db

import org.junit.Assert.assertEquals
import org.junit.Test

class ClipboardHistoryModeTest {
    @Test
    fun sensitiveClipsAreExcludedWhenDisabledAndNeverSuggested() {
        assertEquals(ClipboardHistoryMode.Skip, clipboardHistoryMode(sensitive = true, saveSensitive = false))
        assertEquals(ClipboardHistoryMode.HistoryOnly, clipboardHistoryMode(sensitive = true, saveSensitive = true))
    }

    @Test
    fun ordinaryClipsAreUnchanged() {
        assertEquals(ClipboardHistoryMode.WithSuggestion, clipboardHistoryMode(sensitive = false, saveSensitive = false))
        assertEquals(ClipboardHistoryMode.WithSuggestion, clipboardHistoryMode(sensitive = false, saveSensitive = true))
    }
}
