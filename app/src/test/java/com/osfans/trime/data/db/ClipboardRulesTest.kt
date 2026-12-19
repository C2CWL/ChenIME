package com.osfans.trime.data.db

import com.osfans.trime.util.removeRegexSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClipboardRulesTest {
    @Test
    fun badRulesBlockSavingUntilCorrected() {
        val rules = ClipboardRules()
        assertNull(rules.parse("["))
        assertNull(rules.parse("["))
        assertEquals("", "abc123".removeRegexSet(requireNotNull(rules.parse("[a-z]+\n[0-9]+"))))
        assertEquals("abc123", "abc123".removeRegexSet(requireNotNull(rules.parse(""))))
    }
}
