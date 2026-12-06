/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.db

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

object CollectionHelper : CoroutineScope by CoroutineScope(SupervisorJob() + Dispatchers.Default) {
    private lateinit var cltDb: Database
    private lateinit var storage: PrivateHistory
    private lateinit var cltDao: DatabaseDao

    private val mutex = Mutex()

    private var lastBean: DatabaseBean? = null

    fun init(context: Context) {
        storage = PrivateHistory(context, "collection.db")
        cltDb = storage.database()
        cltDao = cltDb.databaseDao()
    }

    suspend fun insert(bean: DatabaseBean) = cltDao.insert(storage.encode(bean))

    suspend fun get(id: Int) = withContext(Dispatchers.IO) {
        cltDao.get(id)?.let(storage::decode)
    }

    suspend fun haveUnpinned() = cltDao.haveUnpinned()

    fun allBeans() = cltDao.allBeans()

    suspend fun decodeStored(bean: DatabaseBean) = withContext(Dispatchers.IO) {
        storage.decode(bean)
    }

    suspend fun pin(id: Int) = cltDao.updatePinned(id, true)

    suspend fun unpin(id: Int) = cltDao.updatePinned(id, false)

    suspend fun delete(id: Int) = cltDao.delete(id)

    suspend fun deleteAll(skipPinned: Boolean = true) {
        if (skipPinned) {
            cltDao.deleteAllUnpinned()
        } else {
            cltDao.deleteAll()
        }
    }

    suspend fun updateText(
        id: Int,
        text: String,
    ) {
        withContext(Dispatchers.IO) {
            val secured = storage.encode(DatabaseBean(text = text))
            cltDao.updateText(id, requireNotNull(secured.text), requireNotNull(secured.textDigest))
        }
        lastBean?.let {
            if (id == it.id) lastBean = it.copy(text = text)
        }
    }

    fun addNewBean(text: String) {
        launch {
            mutex.withLock {
                val bean = DatabaseBean(text = text)
                if (bean.text.isNullOrBlank()) return@withLock
                try {
                    cltDao.find(requireNotNull(storage.digest(text)))?.let(storage::decode)?.let {
                        lastBean = it.copy(time = bean.time)
                        cltDao.updateTime(it.id, bean.time)
                        return@withLock
                    }
                    val insertedBean = cltDb.withTransaction {
                        val rowId = cltDao.insert(storage.encode(bean))
                        cltDao.get(rowId)?.let(storage::decode) ?: bean
                    }
                    lastBean = insertedBean
                } catch (e: Exception) {
                    Timber.w("Saved phrase update failed (%s)", e.javaClass.simpleName)
                    lastBean = bean
                }
            }
        }
    }
}
