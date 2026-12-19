package com.osfans.trime.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RestoreSwapTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun interruptedActivationRestoresBothSnapshots() {
        val live = folder.newFolder("rime")
        val source = folder.newFolder("source")
        live.resolve("dict").writeText("old")
        source.resolve("dict").writeText("new")
        RestoreSwap(live, folder.root).install(source, "settings")
        assertEquals("new", live.resolve("dict").readText())
        val restarted = RestoreSwap(live, folder.root)
        var preferences = ""
        restarted.rollback { preferences = it }
        assertEquals("settings", preferences)
        assertEquals("old", live.resolve("dict").readText())
        assertFalse(restarted.pending)
    }

    @Test
    fun successfulActivationKeepsNewData() {
        val live = folder.newFolder("rime")
        val source = folder.newFolder("source")
        source.resolve("dict").writeText("new")
        val swap = RestoreSwap(live, folder.root)
        swap.install(source, "settings")
        swap.commit()
        assertFalse(swap.pending)
        assertEquals("new", live.resolve("dict").readText())
    }
}
