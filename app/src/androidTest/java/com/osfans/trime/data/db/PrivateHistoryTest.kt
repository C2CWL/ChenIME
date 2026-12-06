// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import javax.crypto.spec.SecretKeySpec

class PrivateHistoryTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun testExistingHistoryMigratesAndCanBeEdited() = runBlocking {
        val name = "private-history-test-${UUID.randomUUID()}.db"
        val file = context.getDatabasePath(name)
        val text = "migration sentinel 纸上文字"
        val html = "<b>private HTML</b>"
        try {
            file.parentFile?.mkdirs()
            SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
                old.execSQL(
                    "CREATE TABLE t_data (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "text TEXT, html TEXT, type INTEGER NOT NULL, time INTEGER NOT NULL, pinned INTEGER NOT NULL)",
                )
                old.execSQL("INSERT INTO t_data VALUES(17, ?, ?, 1, 42, 1)", arrayOf(text, html))
                old.version = 4
            }
            val store = PrivateHistory(context, name)
            val database = store.database()
            try {
                val dao = database.databaseDao()
                val raw = requireNotNull(dao.get(17))
                assertFalse(raw.text!!.contains(text))
                assertFalse(raw.html!!.contains(html))
                val loaded = store.decode(raw)
                assertEquals(text, loaded.text)
                assertEquals(html, loaded.html)
                assertEquals(DatabaseBean.BeanType.HTML, loaded.type)
                assertEquals(42L, loaded.time)
                assertTrue(loaded.pinned)
                assertEquals(17, dao.find(requireNotNull(store.digest(text)))?.id)
                val new = store.encode(DatabaseBean(text = "changed value"))
                dao.updateText(17, requireNotNull(new.text), requireNotNull(new.textDigest))
                assertNull(dao.find(requireNotNull(store.digest(text))))
                assertEquals("changed value", store.decode(requireNotNull(dao.get(17))).text)
                dao.delete(17)
                assertNull(dao.get(17))
            } finally {
                database.close()
            }
            listOf(file, File(file.path + "-wal"), File(file.path + "-journal")).filter(File::exists).forEach {
                assertFalse(it.readBytes().toString(Charsets.ISO_8859_1).contains("migration sentinel"))
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun testCipherFailureRollsBackSchemaAndKeepsLegacyData() = runBlocking {
        val name = "private-history-rollback-${UUID.randomUUID()}.db"
        val file = context.getDatabasePath(name)
        try {
            file.parentFile?.mkdirs()
            SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
                old.execSQL(
                    "CREATE TABLE t_data (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "text TEXT, html TEXT, type INTEGER NOT NULL, time INTEGER NOT NULL, pinned INTEGER NOT NULL)",
                )
                old.execSQL("INSERT INTO t_data VALUES(1, 'must survive', NULL, 0, 15, 0)")
                old.version = 4
            }
            val invalidKey = PrivateInputCrypto(
                SecretKeySpec(ByteArray(8), "AES"),
                SecretKeySpec(ByteArray(32), "HmacSHA256"),
            )
            val store = PrivateHistory(context, name)
            val broken =
                Room.databaseBuilder(context, Database::class.java, name)
                    .addMigrations(store.migration { invalidKey })
                    .build()
            try {
                assertTrue(runCatching { broken.databaseDao().itemCount() }.isFailure)
            } finally {
                broken.close()
            }
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { restored ->
                assertEquals(4, restored.version)
                restored.rawQuery("SELECT text FROM t_data WHERE id=1", null).use {
                    assertTrue(it.moveToFirst())
                    assertEquals("must survive", it.getString(0))
                }
                restored.rawQuery("PRAGMA table_info(t_data)", null).use {
                    while (it.moveToNext()) assertFalse("textDigest" == it.getString(1))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun testCiphertextIsRandomizedAndAuthenticatedByScope() {
        val cipher = PrivateInputCrypto.forDevice(context)
        val plaintext = "known phrase 123"
        val sealed = requireNotNull(cipher.seal("test/clipboard", plaintext))
        assertFalse(sealed == cipher.seal("test/clipboard", plaintext))
        assertEquals(plaintext, cipher.open("test/clipboard", sealed))
        assertTrue(runCatching { cipher.open("test/phrases", sealed) }.isFailure)
        assertEquals(cipher.digest("test/index", plaintext), cipher.digest("test/index", plaintext))
        assertFalse(cipher.digest("test/other", plaintext) == cipher.digest("test/index", plaintext))
    }
}
