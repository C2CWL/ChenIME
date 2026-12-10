/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.core.content.ContextCompat
import com.c2cwl.chenime.R
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.util.toast
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal class VoiceInputSession(private val service: TrimeInputMethodService) {
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val engine = VoiceRecognizer()
    private val models by lazy { VoiceModels(service) }
    private var active: Session? = null
    private val releaseCache = Runnable { executor.execute(engine::clear) }

    private class Session(val connection: InputConnection, val attributes: EditorInfo) {
        val cancelled = AtomicBoolean(false)
        val stop = AtomicBoolean(false)
        val preview = AtomicReference<String?>(null)
        var shown = false
    }

    fun prewarm() {
        val editor = service.currentInputEditorInfo ?: return
        if (active != null || !unlocked() || !allowed(editor) ||
            !service.canStartOfflineVoice() || !models.hasRuntime() || !hasMicPermission()
        ) {
            return
        }
        val model = models.selected
        if (!models.installed(model)) return
        val words = models.hotwords
        val silence = models.silenceMs
        val directory = models.directory(model)
        scheduleRelease()
        executor.execute {
            runCatching { engine.warm(directory, silence, VoiceText.hotwords(words).isNotEmpty()) }
        }
    }

    fun toggle() {
        if (active == null) start() else stop()
    }

    fun beginHold() {
        if (active == null) start()
    }

    fun stop() {
        active?.stop?.set(true)
    }

    fun selectionUpdate(newStart: Int, newEnd: Int, composingStart: Int, composingEnd: Int): Boolean {
        val session = active ?: return false
        if (!ownsEditor(session)) {
            cancel()
            return false
        }
        if (session.shown && (newStart != newEnd || composingStart < 0 || newEnd !in composingStart..composingEnd)) {
            // The editor already discarded or moved away from the preview. Never replace a new selection.
            session.shown = false
            cancel()
        }
        return true
    }

    fun cancel() {
        val session = active ?: return
        active = null
        session.cancelled.set(true)
        session.preview.set(null)
        if (ownsEditor(session) && session.shown) {
            session.connection.setComposingText("", 1)
            session.connection.finishComposingText()
        }
        scheduleRelease()
    }

    fun close() {
        cancel()
        main.removeCallbacksAndMessages(null)
        executor.execute(engine::clear)
        executor.shutdown()
    }

    private fun start() {
        val connection = service.currentInputConnection ?: return
        val editor = service.currentInputEditorInfo ?: return
        if (!unlocked() || !allowed(editor) || !service.canStartOfflineVoice()) {
            service.toast(R.string.offline_voice_finish_input)
            return
        }
        val model = models.selected
        if (!models.hasRuntime() || !models.installed(model) ||
            !hasMicPermission()
        ) {
            VoiceSettingsActivity.open(service)
            return
        }
        main.removeCallbacks(releaseCache)
        val session = Session(connection, editor)
        val directory = models.directory(model)
        val silenceMs = models.silenceMs
        val words = models.hotwords
        active = session
        service.toast(R.string.offline_voice_loading)
        executor.execute {
            if (session.cancelled.get()) return@execute
            val result = runCatching {
                engine.record(
                    directory,
                    model.chunkMs,
                    silenceMs,
                    words,
                    session.cancelled,
                    session.stop,
                    ready = {
                        main.post {
                            if (active === session && ownsEditor(session)) service.toast(R.string.offline_voice_recording)
                        }
                    },
                    partial = { text ->
                        if (session.preview.getAndSet(text) == null) {
                            main.post {
                                val latest = session.preview.getAndSet(null) ?: return@post
                                if (active === session && ownsEditor(session) && session.connection.setComposingText(latest, 1)) {
                                    session.shown = true
                                }
                            }
                        }
                    },
                )
            }
            main.post {
                if (active === session) {
                    active = null
                    if (ownsEditor(session)) {
                        val final = result.getOrNull().orEmpty()
                        if (final.isNotEmpty()) {
                            session.connection.commitText(final, 1)
                        } else if (session.shown) {
                            session.connection.setComposingText("", 1)
                            session.connection.finishComposingText()
                        }
                        if (result.isFailure) service.toast(R.string.offline_voice_error)
                    }
                    scheduleRelease()
                }
            }
        }
    }

    private fun unlocked(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.N ||
        service.getSystemService(UserManager::class.java)?.isUserUnlocked == true

    private fun hasMicPermission(): Boolean = ContextCompat.checkSelfPermission(service, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun ownsEditor(session: Session): Boolean = service.currentInputConnection === session.connection && service.currentInputEditorInfo === session.attributes

    private fun scheduleRelease() {
        main.removeCallbacks(releaseCache)
        main.postDelayed(releaseCache, 30_000)
    }

    private fun allowed(info: EditorInfo): Boolean {
        val type = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        if (type != InputType.TYPE_CLASS_TEXT) return false
        return variation !in setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        ) && info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0
    }
}
