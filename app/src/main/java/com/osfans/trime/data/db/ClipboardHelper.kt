/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.db

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.annotation.Keep
import androidx.room.withTransaction
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegate
import com.osfans.trime.util.WeakHashSet
import com.osfans.trime.util.matchesAny
import com.osfans.trime.util.removeRegexSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import splitties.systemservices.clipboardManager
import timber.log.Timber

object ClipboardHelper :
    ClipboardManager.OnPrimaryClipChangedListener,
    CoroutineScope by CoroutineScope(SupervisorJob() + Dispatchers.Default) {
    private lateinit var clbDb: Database
    private lateinit var storage: PrivateHistory
    private lateinit var clbDao: DatabaseDao

    fun interface OnClipboardUpdateListener {
        fun onUpdate(bean: DatabaseBean?)
    }

    private val mutex = Mutex()

    var itemCount: Int = 0
        private set

    private suspend fun updateItemCount() {
        itemCount = clbDao.itemCount()
    }

    private val onUpdateListeners = WeakHashSet<OnClipboardUpdateListener>()

    fun addOnUpdateListener(listener: OnClipboardUpdateListener) {
        onUpdateListeners.add(listener)
    }

    fun removeOnUpdateListener(listener: OnClipboardUpdateListener) {
        onUpdateListeners.remove(listener)
    }

    private val clipPref = AppPrefs.defaultInstance().clipboard

    private val enabledPref = clipPref.clipboardListening

    @Keep
    private val enabledListener = PreferenceDelegate.OnChangeListener<Boolean> { _, value ->
        if (value && !storage.deviceLocked) {
            clipboardManager.addPrimaryClipChangedListener(this)
        } else {
            clipboardManager.removePrimaryClipChangedListener(this)
            updateLastBean(null)
        }
    }

    private val limitPref = clipPref.clipboardLimit

    @Keep
    private val limitListener = PreferenceDelegate.OnChangeListener<Int> { _, _ ->
        launch {
            mutex.withLock {
                removeOutdated()
                updateItemCount()
            }
        }
    }

    private val compareRules = ClipboardRules()
    private val outputRules = ClipboardRules()

    @Volatile
    var lastBean: DatabaseBean? = null
        private set

    private fun updateLastBean(bean: DatabaseBean?) {
        lastBean = bean
        onUpdateListeners.forEach { it.onUpdate(bean) }
    }

    fun init(context: Context) {
        storage = PrivateHistory(context, "clipboard.db")
        clbDb = storage.database()
        clbDao = clbDb.databaseDao()
        enabledListener.onChange(enabledPref.key, enabledPref.getValue())
        enabledPref.registerOnChangeListener(enabledListener)
        limitListener.onChange(limitPref.key, limitPref.getValue())
        limitPref.registerOnChangeListener(limitListener)
        launch { updateItemCount() }
    }

    suspend fun get(id: Int) = withContext(Dispatchers.IO) {
        clbDao.get(id)?.let(storage::decode)
    }

    suspend fun haveUnpinned() = clbDao.haveUnpinned()

    fun allBeans() = clbDao.allBeans()

    suspend fun decodeStored(bean: DatabaseBean) = withContext(Dispatchers.IO) {
        storage.decode(bean)
    }

    suspend fun pin(id: Int) = setPinned(id, true)

    suspend fun unpin(id: Int) = setPinned(id, false)

    private suspend fun setPinned(id: Int, pinned: Boolean) = mutex.withLock {
        clbDao.updatePinned(id, pinned)
        if (!pinned) {
            removeOutdated()
            updateItemCount()
        }
    }

    suspend fun updateText(
        id: Int,
        text: String,
    ) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val secured = storage.encode(DatabaseBean(text = text))
            clbDao.updateText(id, requireNotNull(secured.text), requireNotNull(secured.textDigest))
        }
        lastBean?.let {
            if (id == it.id) updateLastBean(it.copy(text = text))
        }
    }

    suspend fun delete(id: Int) = mutex.withLock {
        clbDao.delete(id)
        if (lastBean?.id == id) updateLastBean(null)
        updateItemCount()
    }

    suspend fun deleteAll(skipUnpinned: Boolean = true) = mutex.withLock {
        if (skipUnpinned) {
            clbDao.deleteAllUnpinned()
        } else {
            clbDao.deleteAll()
        }
        invalidateDeletedSuggestion()
        updateItemCount()
    }

    private var lastClipTimestamp = -1L
    private var lastClipHash = 0

    /**
     * 此方法设置监听剪贴板变化，如有新的剪贴内容，就启动选定的剪贴板管理器
     *
     * - [compareRules] 比较规则。每次通知剪贴板管理器，都会保存 ClipBoardCompare 处理过的 string。
     * 如果两次处理过的内容不变，则不通知。
     *
     * - [outputRules] 输出规则。如果剪贴板内容与规则匹配，则不通知剪贴板管理器。
     */
    override fun onPrimaryClipChanged() {
        if (!enabledPref.getValue() || storage.deviceLocked) return
        val clip = clipboardManager.primaryClip ?: return
        val sensitive = clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true
        if (clipboardHistoryMode(sensitive, clipPref.clipboardSaveSensitive.getValue()) == ClipboardHistoryMode.Skip) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val timestamp = clip.description.timestamp
            if (timestamp == lastClipTimestamp) return
            lastClipTimestamp = timestamp
        } else {
            val timestamp = System.currentTimeMillis()
            val hash = clip.hashCode()
            if (timestamp - lastClipTimestamp < 100L && hash == lastClipHash) return
            lastClipTimestamp = timestamp
            lastClipHash = hash
        }
        launch {
            mutex.withLock {
                if (!enabledPref.getValue() || storage.deviceLocked) return@withLock
                // Recheck opt-in before handling text after an asynchronous dispatch.
                val mode = clipboardHistoryMode(sensitive, clipPref.clipboardSaveSensitive.getValue())
                if (mode == ClipboardHistoryMode.Skip) return@withLock
                val bean = DatabaseBean.fromClipData(clip) ?: return@withLock
                if (bean.text.isNullOrBlank()) return@withLock
                val output = outputRules.parse(clipPref.clipboardOutputRules.getValue()) ?: return@withLock
                val compare = compareRules.parse(clipPref.clipboardCompareRules.getValue()) ?: return@withLock
                if (bean.text.matchesAny(output) ||
                    bean.text.removeRegexSet(compare).isEmpty()
                ) {
                    return@withLock
                }
                try {
                    clbDao.find(requireNotNull(storage.digest(bean.text)))?.let(storage::decode)?.let {
                        clbDao.updateTime(it.id, bean.time)
                        if (mode == ClipboardHistoryMode.WithSuggestion && enabledPref.getValue()) {
                            updateLastBean(it.copy(time = bean.time))
                        }
                        return@withLock
                    }
                    val insertedBean =
                        clbDb.withTransaction {
                            val rowId = clbDao.insert(storage.encode(bean))
                            clbDao.trimUnpinned(limitPref.getValue().coerceAtLeast(0))
                            clbDao.get(rowId)?.let(storage::decode)
                        }
                    if (mode == ClipboardHistoryMode.WithSuggestion && enabledPref.getValue()) {
                        updateLastBean(insertedBean)
                    } else {
                        invalidateDeletedSuggestion()
                    }
                    updateItemCount()
                } catch (exception: Exception) {
                    Timber.w("Clipboard history save failed (%s)", exception.javaClass.simpleName)
                }
            }
        }
    }

    private suspend fun removeOutdated() {
        if (clbDao.trimUnpinned(limitPref.getValue().coerceAtLeast(0)) > 0) invalidateDeletedSuggestion()
    }

    private suspend fun invalidateDeletedSuggestion() {
        val current = lastBean ?: return
        if (clbDao.get(current.id) == null) updateLastBean(null)
    }
}
