// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.db

import android.content.Context
import android.os.Build
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal class PrivateHistory(private val context: Context, private val name: String) {
    val deviceLocked = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && context.isDeviceProtectedStorage
    private val crypto by lazy { PrivateInputCrypto.forDevice(context) }

    fun database(): Database {
        val builder = if (deviceLocked) {
            // Direct Boot never creates a persistent unprotected history. The process restarts on unlock.
            Room.inMemoryDatabaseBuilder(context, Database::class.java)
        } else {
            Room.databaseBuilder(context, Database::class.java, name)
                .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
                .addMigrations(Database.MIGRATION_3_4, migration { crypto })
        }
        return builder.addCallback(object : RoomDatabase.Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                db.query("PRAGMA secure_delete=ON").use { check(it.moveToFirst() && it.getInt(0) == 1) }
            }
        }).build()
    }

    fun encode(bean: DatabaseBean) = if (deviceLocked) {
        bean.copy(textDigest = bean.text)
    } else {
        bean.copy(
            text = crypto.seal("$name/text", bean.text),
            html = crypto.seal("$name/html", bean.html),
            textDigest = digest(bean.text),
        )
    }

    fun decode(bean: DatabaseBean) = if (deviceLocked) bean.copy(textDigest = null) else bean.copy(
        text = crypto.open("$name/text", bean.text),
        html = crypto.open("$name/html", bean.html),
        textDigest = null,
    )

    fun digest(text: String?) = if (deviceLocked) text else crypto.digest("$name/index", text)

    internal fun migration(cipher: () -> PrivateInputCrypto) =
        object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Room executes migration transactionally. Any encryption failure rolls back all rows.
                val crypt = cipher()
                val table = DatabaseBean.TABLE_NAME
                db.query("PRAGMA secure_delete=ON").use { check(it.moveToFirst() && it.getInt(0) == 1) }
                db.execSQL("ALTER TABLE $table ADD COLUMN textDigest TEXT")
                var last = Long.MIN_VALUE
                while (true) {
                    val rows = db.query(
                        "SELECT id, text, html FROM $table WHERE id > ? ORDER BY id LIMIT 64",
                        arrayOf(last),
                    ).use { cursor ->
                        buildList {
                            while (cursor.moveToNext()) {
                                add(Triple(cursor.getLong(0), cursor.getString(1), cursor.getString(2)))
                            }
                        }
                    }
                    if (rows.isEmpty()) break
                    for ((id, text, html) in rows) {
                        db.execSQL(
                            "UPDATE $table SET text=?, html=?, textDigest=? WHERE id=?",
                            arrayOf<Any?>(
                                crypt.seal("$name/text", text),
                                crypt.seal("$name/html", html),
                                crypt.digest("$name/index", text),
                                id,
                            ),
                        )
                    }
                    last = rows.last().first
                }
                db.execSQL("CREATE INDEX IF NOT EXISTS index_${table}_textDigest ON $table (textDigest)")
            }
        }
}
