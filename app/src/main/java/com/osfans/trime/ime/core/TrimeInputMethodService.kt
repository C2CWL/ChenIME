/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.core

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.RectF
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.widget.FrameLayout
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.core.KeyModifiers
import com.osfans.trime.core.KeyValue
import com.osfans.trime.core.RimeApi
import com.osfans.trime.core.RimeKeyMapping
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegate
import com.osfans.trime.data.prefs.PreferenceDelegateProvider
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.composition.CandidatesView
import com.osfans.trime.ime.keyboard.EnglishLanguageSession
import com.osfans.trime.ime.keyboard.InputFeedbackManager
import com.osfans.trime.ime.keyboard.UndoRedoShortcut
import com.osfans.trime.ime.keyboard.undoRedoShortcut
import com.osfans.trime.ime.voice.VoiceInputSession
import com.osfans.trime.receiver.RimeIntentReceiver
import com.osfans.trime.util.InputLatency
import com.osfans.trime.util.any
import com.osfans.trime.util.diagnostics.LagDiagnostics
import com.osfans.trime.util.findSectionFrom
import com.osfans.trime.util.forceShowSelf
import com.osfans.trime.util.monitorCursorAnchor
import com.osfans.trime.util.styledFloat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import splitties.systemservices.clipboardManager
import splitties.systemservices.inputMethodManager
import timber.log.Timber

/** [輸入法][InputMethodService]主程序  */

open class TrimeInputMethodService : LifecycleInputMethodService() {
    private lateinit var rime: RimeSession
    private val jobs = Channel<Job>(capacity = Channel.UNLIMITED)

    private val prefs = AppPrefs.defaultInstance()
    private lateinit var decorView: View
    private lateinit var contentView: FrameLayout
    private lateinit var lastKnownConfig: Configuration
    private var inputView: InputView? = null
    private var candidatesView: CandidatesView? = null
    private val navBarManager = NavigationBarManager()
    private val inputDeviceManager = InputDeviceManager { useVirtualKeyboard, useCandidatesView ->
        postRimeJob {
            setCandidatePagingMode(useCandidatesView)
        }
        currentInputConnection?.monitorCursorAnchor(useCandidatesView)
        val scope = themeScope ?: return@InputDeviceManager
        window.window?.let {
            navBarManager.evaluate(it, useVirtualKeyboard, scope.colors)
        }
    }
    private val rimeIntentReceiver = RimeIntentReceiver()

    private var lastCommittedText: String = ""
    private var clipboardCodeJob: Job? = null

    private var offlineVoice: VoiceInputSession? = null

    internal fun prewarmOfflineVoice() = voiceSession().prewarm()

    internal fun toggleOfflineVoice() = voiceSession().toggle()

    internal fun beginOfflineVoiceHold() = voiceSession().beginHold()

    internal fun stopOfflineVoice() {
        offlineVoice?.stop()
    }

    internal fun cancelOfflineVoice() {
        offlineVoice?.cancel()
    }

    internal fun canStartOfflineVoice(): Boolean = composingText.isEmpty() && !hasPendingComposing && !editHistory.mayHaveSelection &&
        !rime.run { statusCached.isComposing }

    private fun voiceSession(): VoiceInputSession = offlineVoice ?: VoiceInputSession(this).also { offlineVoice = it }

    private var composingText: String = ""

    // Latest inline preedit waiting to be sent to the editor. Flushed after the
    // current animation frame so candidate layout/draw is not blocked by Binder IPC.
    private var hasPendingComposing = false
    private var pendingComposingText: String = ""
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val flushComposingRunnable = Runnable { flushScheduledComposing() }

    /** IME-side undo/redo steps for the toolbar buttons, see [ImeEditHistory]. */
    private val editHistory = ImeEditHistory()

    /** Survives InputView recreation; not written to disk, so it lasts only for this service session. */
    internal val englishLanguageSession = EnglishLanguageSession()

    private var cursorUpdateIndex = 0

    private val recreateInputViewPrefs: Array<PreferenceDelegate<*>> = arrayOf(
        prefs.keyboard.heightPercent,
        prefs.keyboard.expandKeypressArea,
        prefs.keyboard.uppercaseKeyLabels,
        prefs.keyboard.hideInputBar,
        prefs.advanced.ignoreSystemGestureInsets,
    )

    private val redrawKeyboardPrefs: Array<PreferenceDelegate<*>> = arrayOf(
        prefs.keyboard.hideKeySymbol,
        prefs.keyboard.hideKeyHint,
        prefs.keyboard.spaceLongPressSwitchLanguage,
    )

    @Keep
    private val redrawKeyboardListener =
        PreferenceDelegate.OnChangeListener<Any> { _, _ ->
            ContextCompat.getMainExecutor(this).execute {
                // Keep KeyboardWindow and its saved letter ASCII mode alive.
                inputView?.invalidateAllKeys()
            }
        }

    private val themeScope: ThemeScope?
        get() = ColorManager.currentScope()

    @Keep
    private val recreateInputViewListener =
        PreferenceDelegate.OnChangeListener<Any> { key, _ ->
            themeScope?.let { replaceInputView(it, "pref:$key") }
        }

    @Keep
    private val recreateCandidatesViewListener =
        PreferenceDelegateProvider.OnChangeListener {
            themeScope?.let { replaceCandidateView(it) }
        }

    @Keep
    private val cornerRadiusListener =
        PreferenceDelegate.OnChangeListener<Int> { key, _ ->
            ContextCompat.getMainExecutor(this).execute {
                themeScope?.let { replaceInputViews(it, "pref:$key") }
            }
        }

    @Keep
    private val onThemeChangeListener =
        ThemeManager.OnThemeChangeListener {
            themeScope?.let { replaceInputViews(it, "theme_changed") }
        }

    @Keep
    private val onColorChangeListener =
        ColorManager.OnColorChangeListener {
            ContextCompat.getMainExecutor(this).execute {
                // A scheme-only change restyles the tree in place; theme
                // switches rebuild it through onThemeChangeListener.
                val scope = themeScope ?: return@execute
                inputView?.refreshColors()
                candidatesView?.refreshColors()
                window.window?.let {
                    navBarManager.evaluate(it, inputDeviceManager.useVirtualKeyboard, scope.colors)
                }
            }
        }

    private fun postJob(
        scope: CoroutineScope,
        block: suspend () -> Unit,
    ): Job {
        // Keep the Rime lifecycle parent, but avoid a Default-pool hop per operation.
        val job = scope.launch(Dispatchers.Main.immediate, start = CoroutineStart.LAZY) { block() }
        jobs.trySend(job)
        return job
    }

    /**
     * Post a rime operation to [jobs] to be executed
     *
     * Unlike `rime.runOnReady` or `rime.launchOnReady` where
     * subsequent operations can start if the prior operation is not finished (suspended),
     * [postRimeJob] ensures that operations are executed sequentially.
     */
    fun postRimeJob(block: suspend RimeApi.() -> Unit) = postJob(rime.lifecycleScope) { rime.runOnReady(block) }

    private suspend fun updateRimeOption(api: RimeApi) {
        try {
            api.setRuntimeOption("soft_cursor", prefs.keyboard.useSoftCursor.getValue()) // 軟光標
        } catch (e: Exception) {
            Timber.e(e)
        }
    }

    private fun registerReceiver() {
        val intentFilter =
            IntentFilter().apply {
                addAction(RimeIntentReceiver.ACTION_DEPLOY)
                addAction(RimeIntentReceiver.ACTION_SYNC_USER_DATA)
            }
        ContextCompat.registerReceiver(
            this,
            rimeIntentReceiver,
            intentFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onCreate() {
        val createAt = LagDiagnostics.start()
        rime = RimeDaemon.createSession(javaClass.name)
        lifecycleScope.launch {
            jobs.consumeEach { it.join() }
        }
        lifecycleScope.launch {
            rime.run { messageFlow }.collect {
                handleRimeMessage(it)
            }
        }
        recreateInputViewPrefs.forEach {
            it.registerOnChangeListener(recreateInputViewListener)
        }
        redrawKeyboardPrefs.forEach {
            it.registerOnChangeListener(redrawKeyboardListener)
        }
        prefs.candidates.registerOnChangeListener(recreateCandidatesViewListener)
        ThemeManager.prefs.cornerRadiusPrefs.forEach {
            it.registerOnChangeListener(cornerRadiusListener)
        }
        // ensure theme and color managers are initialized after rime is ready
        lifecycleScope.launch {
            rime.runOnReady {
                LagDiagnostics.measure("theme_init") { ThemeManager.init(resources.configuration) }
                ThemeManager.addOnChangedListener(onThemeChangeListener)
                ColorManager.addOnChangedListener(onColorChangeListener)
            }
        }
        InputFeedbackManager.init(this)
        registerReceiver()
        super.onCreate()
        Timber.d("onCreate")
        decorView = window.window!!.decorView
        contentView = decorView.findViewById(android.R.id.content)
        lastKnownConfig = Configuration(resources.configuration)
        LagDiagnostics.duration("service_create", createAt)
    }

    private fun handleRimeMessage(it: RimeMessage<*>) {
        when (it) {
            is RimeMessage.CommitTextMessage -> {
                if (!it.data.text.isNullOrEmpty()) {
                    commitText(it.data.text)
                }
            }

            is RimeMessage.InlinePreeditMessage -> {
                scheduleComposingText(it.data)
            }

            is RimeMessage.KeyMessage ->
                it.data.let msg@{
                    if (it.isVirtual) {
                        when (it.value.value) {
                            RimeKeyMapping.RimeKey_Return ->
                                if (it.modifiers.isReturnChord()) {
                                    sendDownUpKeyEvent(
                                        it.value.keyCode,
                                        it.modifiers.metaState or meta(
                                            alt = it.modifiers.alt,
                                            shift = it.modifiers.shift,
                                            ctrl = it.modifiers.ctrl,
                                            meta = it.modifiers.meta,
                                        ),
                                    )
                                } else {
                                    handleReturnKey()
                                }

                            else -> {
                                val keyCode = it.value.keyCode
                                if (keyCode != KeyEvent.KEYCODE_UNKNOWN) {
                                    // recognized keyCode
                                    val metaState = it.modifiers.metaState or meta(
                                        alt = it.modifiers.alt,
                                        shift = it.modifiers.shift,
                                        ctrl = it.modifiers.ctrl,
                                        meta = it.modifiers.meta,
                                    )
                                    if (keyCode == KeyEvent.KEYCODE_DEL && metaState == 0) recordBackspace()
                                    sendDownUpKeyEvent(keyCode, metaState)
                                    if (it.modifiers.ctrl && keyCode == KeyEvent.KEYCODE_C) clearTextSelection()
                                } else {
                                    if (it.value.value > 0) {
                                        runCatching {
                                            commitText(Character.toString(it.value.value))
                                        }.getOrElse { t -> Timber.w("Unhandled virtual key event (%s)", t.javaClass.simpleName) }
                                    } else {
                                        Timber.w("Unhandled virtual key event")
                                    }
                                }
                            }
                        }
                    } else {
                        val keyCode = it.value.keyCode
                        if (keyCode != KeyEvent.KEYCODE_UNKNOWN) {
                            // recognized keyCode
                            val eventTime = SystemClock.uptimeMillis()
                            if (it.modifiers.release) {
                                sendUpKeyEvent(eventTime, keyCode, it.modifiers.metaState)
                            } else {
                                sendDownKeyEvent(eventTime, keyCode, it.modifiers.metaState)
                            }
                        } else {
                            if (!it.modifiers.release && it.value.value > 0) {
                                runCatching {
                                    commitText(Character.toString(it.value.value))
                                }.getOrElse { t -> Timber.w("Unhandled Rime key event (%s)", t.javaClass.simpleName) }
                            } else {
                                Timber.w("Unhandled Rime key event")
                            }
                        }
                    }
                }

            is RimeMessage.DeployMessage -> {
                if (it.data == RimeMessage.DeployMessage.State.Success) {
                    // The deployment may have refreshed the current theme's artifact.
                    val themeId = ThemeManager.prefs.selectedTheme.getValue()
                    lifecycleScope.launch { ThemeManager.selectTheme(themeId) }
                }
            }

            else -> {}
        }
    }

    private fun replaceInputView(scope: ThemeScope, reason: String): InputView {
        val buildAt = LagDiagnostics.start()
        inputView?.dispose()
        val newInputView = InputView(this, rime, scope)
        setInputView(newInputView)
        inputDeviceManager.setInputView(newInputView)
        inputView = newInputView
        LagDiagnostics.inputViewBuilt(buildAt, reason)
        return newInputView
    }

    private fun replaceCandidateView(scope: ThemeScope): CandidatesView {
        val newCandidatesView = CandidatesView(this, rime, scope)
        contentView.removeView(candidatesView)
        contentView.addView(newCandidatesView)
        inputDeviceManager.setCandidatesView(newCandidatesView)
        candidatesView = newCandidatesView
        if (decorLocationUpdated) {
            candidatesView?.updateCursorAnchor(anchorPosition, contentSize)
        } else {
            candidatesView?.updateCursorAnchor(contentSize)
        }
        return newCandidatesView
    }

    private fun replaceInputViews(scope: ThemeScope, reason: String) {
        navBarManager.evaluate(window.window!!, inputDeviceManager.useVirtualKeyboard, scope.colors)
        replaceInputView(scope, reason)
        LagDiagnostics.measure("candidates_view_build") { replaceCandidateView(scope) }
        inputView?.updateEnterKeyLabel(currentInputEditorInfo)
    }

    override fun onDestroy() {
        offlineVoice?.close()
        offlineVoice = null
        InputFeedbackManager.destroy()
        inputView?.dispose()
        inputView = null
        recreateInputViewPrefs.forEach {
            it.unregisterOnChangeListener(recreateInputViewListener)
        }
        redrawKeyboardPrefs.forEach {
            it.unregisterOnChangeListener(redrawKeyboardListener)
        }
        prefs.candidates.unregisterOnChangeListener(recreateCandidatesViewListener)
        ThemeManager.prefs.cornerRadiusPrefs.forEach {
            it.unregisterOnChangeListener(cornerRadiusListener)
        }
        ThemeManager.removeOnChangedListener(onThemeChangeListener)
        ColorManager.removeOnChangedListener(onColorChangeListener)
        super.onDestroy()
        unregisterReceiver(rimeIntentReceiver)
        RimeDaemon.destroySession(javaClass.name)
    }

    private fun handleReturnKey() {
        val info = currentInputEditorInfo
        val action = EditorEnterAction.resolve(info.inputType, info.imeOptions, info.actionId, info.actionLabel)
        if (action == null) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        } else {
            currentInputConnection.performEditorAction(action)
        }
    }

    /**
     * https://github.com/fcitx5-android/fcitx5-android/blob/fe3a618c8fd18842305d2f8ec2880fcc67ec1679/app/src/main/java/org/fcitx/fcitx5/android/input/FcitxInputMethodService.kt#L523-#L547
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        postRimeJob { clearComposition() }
        val keyboardUiModeMask = ActivityInfo.CONFIG_KEYBOARD or
            ActivityInfo.CONFIG_KEYBOARD_HIDDEN or
            ActivityInfo.CONFIG_UI_MODE
        val diff = lastKnownConfig.diff(newConfig)
        Timber.d("onConfigurationChanged diff=$diff")
        LagDiagnostics.log("config_changed", "diff=0x${Integer.toHexString(diff)}")
        if (diff and keyboardUiModeMask != diff) {
            super.onConfigurationChanged(newConfig)
        }
        lastKnownConfig.setTo(newConfig)
        if (isInputViewShown) updatePreferredRefreshRate(true)
    }

    private val contentSize = floatArrayOf(0f, 0f)
    private val decorLocation = floatArrayOf(0f, 0f)
    private val decorLocationInt = intArrayOf(0, 0)
    private var decorLocationUpdated = false

    private fun updateDecorLocation() {
        contentSize[0] = contentView.width.toFloat()
        contentSize[1] =
            if (inputDeviceManager.useVirtualKeyboard) {
                inputViewLocation[1].toFloat()
            } else {
                contentView.height.toFloat()
            }
        decorView.getLocationOnScreen(decorLocationInt)
        decorLocation[0] = decorLocationInt[0].toFloat()
        decorLocation[1] = decorLocationInt[1].toFloat()
        // contentSize and decorLocation can be completely wrong,
        // when measuring right after the very first onStartInputView() of an IMS' lifecycle
        if (contentSize[0] > 0 && contentSize[1] > 0) {
            decorLocationUpdated = true
        }
    }

    private val anchorPosition = RectF()

    override fun onUpdateCursorAnchorInfo(info: CursorAnchorInfo) {
        val bounds = info.getCharacterBounds(0)
        // update anchorPosition
        if (bounds == null) {
            // composing is disabled in target app or trime settings
            // use the position of the insertion marker instead
            anchorPosition.top = info.insertionMarkerTop
            anchorPosition.left = info.insertionMarkerHorizontal
            anchorPosition.bottom = info.insertionMarkerBottom
            anchorPosition.right = info.insertionMarkerHorizontal
        } else {
            // for different writing system (e.g. right to left languages),
            // we have to calculate the correct RectF
            val horizontal = if (candidatesView?.layoutDirection == View.LAYOUT_DIRECTION_RTL) bounds.right else bounds.left
            anchorPosition.top = bounds.top
            anchorPosition.left = horizontal
            anchorPosition.bottom = bounds.bottom
            anchorPosition.right = horizontal
        }
        if (!decorLocationUpdated) {
            updateDecorLocation()
        }
        if (anchorPosition.any(Float::isNaN)) {
            candidatesView?.updateCursorAnchor(contentSize)
            return
        }
        info.matrix.mapRect(anchorPosition)
        val (dX, dY) = decorLocation
        anchorPosition.offset(-dX, -dY)
        candidatesView?.updateCursorAnchor(anchorPosition, contentSize)
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(
            oldSelStart,
            oldSelEnd,
            newSelStart,
            newSelEnd,
            candidatesStart,
            candidatesEnd,
        )
        editHistory.onSelectionUpdate(oldSelStart, newSelStart, newSelEnd)
        cursorUpdateIndex += 1
        if (offlineVoice?.selectionUpdate(newSelStart, newSelEnd, candidatesStart, candidatesEnd) != true) {
            handleCursorUpdate(newSelStart, newSelEnd, candidatesStart, candidatesEnd, cursorUpdateIndex)
        }
        inputView?.updateSelection(newSelStart, newSelEnd)
    }

    private fun handleCursorUpdate(
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
        updateIndex: Int,
    ) {
        if (newSelStart != newSelEnd) return
        if (candidatesStart == candidatesEnd) return
        if (newSelStart in candidatesStart..candidatesEnd) {
            val position = newSelStart - candidatesStart
            if (position != composingText.length) {
                postRimeJob {
                    if (updateIndex != cursorUpdateIndex) return@postRimeJob
                    Timber.d("handleCursorUpdate: move rime cursor to $position")
                    moveCursorPos(position)
                }
            }
        } else {
            Timber.d("handleCursorUpdate: clear composition")
            postRimeJob {
                clearComposition()
            }
        }
    }

    private val inputViewLocation = intArrayOf(0, 0)

    override fun onComputeInsets(outInsets: Insets) {
        if (inputDeviceManager.useVirtualKeyboard) {
            inputView?.keyboardView?.getLocationInWindow(inputViewLocation)
            outInsets.apply {
                contentTopInsets = inputViewLocation[1]
                visibleTopInsets = inputViewLocation[1]
                touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE
            }
        } else {
            val n = decorView.findViewById<View>(android.R.id.navigationBarBackground)?.height ?: 0
            val h = decorView.height - n
            outInsets.apply {
                contentTopInsets = h
                visibleTopInsets = h
                touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE
            }
        }
    }

    // always show InputView since we delegate CandidatesView's visibility to it
    @SuppressLint("MissingSuperCall")
    override fun onEvaluateInputViewShown() = true

    fun superEvaluateInputViewShown() = super.onEvaluateInputViewShown()

    override fun onCreateInputView(): View? {
        Timber.d("onCreateInputView")
        val scope = themeScope
        if (scope == null) {
            Timber.w("ThemeScope is not ready yet; deferring input view creation")
            return null
        }
        replaceInputViews(scope, "create_input_view")
        // We will call `setInputView` by ourselves. This is fine.
        return null
    }

    override fun setInputView(view: View) {
        super.setInputView(view)
        val inputArea = contentView.findViewById<FrameLayout>(android.R.id.inputArea)
        inputArea.updateLayoutParams<ViewGroup.LayoutParams> {
            height = ViewGroup.LayoutParams.MATCH_PARENT
        }
        view.updateLayoutParams<ViewGroup.LayoutParams> {
            height = ViewGroup.LayoutParams.MATCH_PARENT
        }
    }

    override fun onConfigureWindow(
        win: Window,
        isFullscreen: Boolean,
        isCandidatesOnly: Boolean,
    ) {
        win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        updatePreferredRefreshRate(isInputViewShown, win)
    }

    override fun onStartInput(
        attribute: EditorInfo,
        restarting: Boolean,
    ) {
        cancelOfflineVoice()
        cancelClipboardCodeCommit()
        cancelScheduledComposing()
        composingText = ""
        // A new field, or the same field restarted (often after the app replaced its text).
        editHistory.reset(attribute.initialSelStart, attribute.initialSelEnd)
        Timber.d("onStartInput: restarting=$restarting")
        val isNullType = attribute.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_NULL
        postRimeJob {
            if (restarting) {
                // when input restarts in the same editor, clear previous composition
                clearComposition()
            }
            setNullInputType(isNullType)
        }
    }

    private val inlineSuggestions by prefs.general.inlineSuggestions

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (!inlineSuggestions || !inputDeviceManager.useVirtualKeyboard) return null
        val colors = themeScope?.colors ?: return null
        return InlineSuggestions.createRequest(this, colors)
    }

    @SuppressLint("NewApi")
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        if (!inputDeviceManager.useVirtualKeyboard) return false
        return inputView?.handleInlineSuggestions(response) == true
    }

    override fun onWindowShown() {
        super.onWindowShown()
        updatePreferredRefreshRate(true)
        LagDiagnostics.onWindowShown(decorView)
    }

    override fun onWindowHidden() {
        cancelOfflineVoice()
        cancelClipboardCodeCommit()
        LagDiagnostics.onWindowHidden()
        inputView?.animate()?.cancel()
        candidatesView?.animate()?.cancel()
        updatePreferredRefreshRate(false)
        super.onWindowHidden()
    }

    fun updatePreferredRefreshRate(shown: Boolean, targetWindow: Window? = window.window) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val imeWindow = targetWindow ?: return
        val mode = if (shown) {
            val display = imeWindow.decorView.display ?: return
            val currentMode = display.mode
            // Keep the current resolution; only request a higher refresh rate.
            display.supportedModes
                .filter { it.physicalWidth == currentMode.physicalWidth && it.physicalHeight == currentMode.physicalHeight }
                .maxByOrNull { it.refreshRate } ?: return
        } else {
            null // Release the request while hidden so the system can conserve power.
        }
        val rate = mode?.refreshRate ?: 0f
        val modeId = mode?.modeId ?: 0
        val attributes = imeWindow.attributes
        if (attributes.preferredRefreshRate != rate || attributes.preferredDisplayModeId != modeId) {
            attributes.preferredDisplayModeId = modeId
            attributes.preferredRefreshRate = rate
            imeWindow.attributes = attributes
        }
        // The IME uses an ordinary View hierarchy, not an owned SurfaceView.
        // Surface frame-rate hints apply to surfaces we own; View hints are API 35+.
        if (Build.VERSION.SDK_INT >= 35) {
            // View uses DEFAULT to clear a hint; WindowManager.LayoutParams uses zero.
            imeWindow.decorView.setRequestedFrameRate(if (shown) rate else View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT)
        }
    }

    override fun onStartInputView(
        attribute: EditorInfo,
        restarting: Boolean,
    ) {
        Timber.d("onStartInputView: restarting=$restarting")
        val viewStartAt = if (InputLatency.enabled) System.nanoTime() else 0L
        LagDiagnostics.startInputView()
        if (viewStartAt != 0L) {
            InputLatency.log("input_view_start_ns=%d restarting=%b", viewStartAt, restarting)
        }
        InputFeedbackManager.startInput()
        postRimeJob {
            updateRimeOption(this)
        }
        val (useVirtualKeyboard, useCandidatesView) =
            inputDeviceManager.evaluateOnStartInputView(attribute, this)
        if (useVirtualKeyboard) {
            inputView?.startInput(attribute, restarting)
        }
        if (useCandidatesView) {
            if (currentInputConnection?.monitorCursorAnchor() != true) {
                if (!decorLocationUpdated) {
                    updateDecorLocation()
                }
                // anchor CandidatesView to bottom-left corner in case InputConnection does not
                // support monitoring CursorAnchorInfo
                candidatesView?.updateCursorAnchor(contentSize)
            }
        }
        if (viewStartAt != 0L) {
            InputLatency.log("input_view_setup_us=%d", (System.nanoTime() - viewStartAt) / 1_000)
        }
        LagDiagnostics.duration("start_input_view", viewStartAt, extra = "restarting=$restarting")
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        cancelOfflineVoice()
        cancelClipboardCodeCommit()
        Timber.d("onFinishInputView: finishingInput=$finishingInput")
        decorLocationUpdated = false
        inputView?.dismissCandidateActionMenu()
        candidatesView?.dismissCandidateActionMenu()
        inputDeviceManager.onFinishInputView()
        currentInputConnection?.apply {
            finishComposingText()
            monitorCursorAnchor(false)
        }
        cancelScheduledComposing()
        composingText = ""
        postRimeJob {
            clearComposition()
        }
        InputFeedbackManager.finishInput()
    }

    override fun onFinishInput() {
        cancelOfflineVoice()
        cancelClipboardCodeCommit()
        super.onFinishInput()
    }

    internal fun cancelClipboardCodeCommit() {
        clipboardCodeJob?.cancel()
        clipboardCodeJob = null
    }

    internal fun commitClipboardText(text: String) {
        cancelClipboardCodeCommit()
        if (!ClipboardCodeCommit.shouldSplit(prefs.clipboard.pasteCodeDigitByDigit.getValue(), text)) {
            commitText(text)
            return
        }
        val connection = currentInputConnection ?: return
        val editor = currentInputEditorInfo ?: return
        clipboardCodeJob = lifecycleScope.launch {
            // Let the first digit replace any preedit, and keep the code out of IME-side
            // undo history, speech feedback and last-committed-text shortcuts.
            cancelScheduledComposing()
            composingText = ""
            editHistory.clear()
            lastCommittedText = ""
            ClipboardCodeCommit.submit(
                code = text,
                sameEditor = {
                    currentInputConnection === connection && currentInputEditorInfo === editor
                },
                commitDigit = { connection.commitText(it, 1) },
                betweenDigits = { delay(35) },
            )
        }
    }

    fun commitText(text: String) {
        flushScheduledComposing()
        val ic = currentInputConnection ?: return

        val hadComposing = composingText.isNotEmpty()
        val replaced = if (!hadComposing && editHistory.mayHaveSelection) ic.getSelectedText(0)?.toString().orEmpty() else ""
        // Record first: this may run off the main thread, and the editor's
        // selection update must find the expected cursor move already queued.
        editHistory.recordCommit(text, replaced, cursorKnown = !hadComposing)
        // when composing text equals commit content, finish composing text as-is
        if (hadComposing && composingText == text) {
            ic.finishComposingText()
        } else {
            ic.commitText(text, 1)
        }
        lastCommittedText = text
        composingText = ""
        InputFeedbackManager.textCommitSpeak(text)
    }

    /**
     * Constructs a meta state integer flag which can be used for setting the `metaState` field when sending a KeyEvent
     * to the input connection. If this method is called without a meta modifier set to true, the default value `0` is
     * returned.
     *
     * @param ctrl Set to true to enable the CTRL meta modifier. Defaults to false.
     * @param alt Set to true to enable the ALT meta modifier. Defaults to false.
     * @param shift Set to true to enable the SHIFT meta modifier. Defaults to false.
     *
     * @return An integer containing all meta flags passed and formatted for use in a [KeyEvent].
     */
    fun meta(
        alt: Boolean = false,
        ctrl: Boolean = false,
        shift: Boolean = false,
        meta: Boolean = false,
        sym: Boolean = false,
    ): Int {
        var metaState = 0
        if (alt) metaState = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        if (ctrl) metaState = metaState or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        if (shift) metaState = metaState or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        if (meta) metaState = metaState or KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON
        if (sym) metaState = metaState or KeyEvent.META_SYM_ON
        return metaState
    }

    private fun sendDownKeyEvent(
        eventTime: Long,
        keyEventCode: Int,
        metaState: Int = 0,
    ): Boolean {
        val ic = currentInputConnection ?: return false
        return ic.sendKeyEvent(
            KeyEvent(
                eventTime,
                eventTime,
                KeyEvent.ACTION_DOWN,
                keyEventCode,
                0,
                metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE,
                InputDevice.SOURCE_KEYBOARD,
            ),
        )
    }

    private fun sendUpKeyEvent(
        eventTime: Long,
        keyEventCode: Int,
        metaState: Int = 0,
    ): Boolean {
        val ic = currentInputConnection ?: return false
        return ic.sendKeyEvent(
            KeyEvent(
                eventTime,
                SystemClock.uptimeMillis(),
                KeyEvent.ACTION_UP,
                keyEventCode,
                0,
                metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE,
                InputDevice.SOURCE_KEYBOARD,
            ),
        )
    }

    /**
     * Same as [InputMethodService.sendDownUpKeyEvents] but also allows to set meta state.
     *
     * @param keyEventCode The key code to send, use a key code defined in Android's [KeyEvent].
     * @param metaState Flags indicating which meta keys are currently pressed.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun sendDownUpKeyEvent(
        keyEventCode: Int,
        metaState: Int = meta(),
    ): Boolean {
        val eventTime = SystemClock.uptimeMillis()
        if (metaState and KeyEvent.META_ALT_ON != 0) {
            sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_ALT_LEFT)
        }
        if (metaState and KeyEvent.META_CTRL_ON != 0) {
            sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_CTRL_LEFT)
        }
        if (metaState and KeyEvent.META_SHIFT_ON != 0) {
            sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_SHIFT_LEFT)
        }
        if (metaState and KeyEvent.META_META_ON != 0) {
            sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_META_LEFT)
        }
        if (metaState and KeyEvent.META_SYM_ON != 0) {
            sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_SYM)
        }
        sendDownKeyEvent(eventTime, keyEventCode, metaState)
        sendUpKeyEvent(eventTime, keyEventCode, metaState)
        if (metaState and KeyEvent.META_SYM_ON != 0) {
            sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_SYM)
        }
        if (metaState and KeyEvent.META_META_ON != 0) {
            sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_META_LEFT)
        }
        if (metaState and KeyEvent.META_SHIFT_ON != 0) {
            sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_SHIFT_LEFT)
        }
        if (metaState and KeyEvent.META_CTRL_ON != 0) {
            sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_CTRL_LEFT)
        }
        if (metaState and KeyEvent.META_ALT_ON != 0) {
            sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_ALT_LEFT)
        }
        return true
    }

    private fun forwardKeyEvent(event: KeyEvent): Boolean {
        val keyVal = KeyValue.fromKeyEvent(event)
        if (keyVal.value != RimeKeyMapping.RimeKey_VoidSymbol) {
            val modifiers = KeyModifiers.fromKeyEvent(event)
            postRimeJob {
                processKey(keyVal, modifiers, isVirtual = false)
            }
            return true
        }
        Timber.d("Skipped unsupported hardware key event")
        return false
    }

    override fun onKeyDown(
        keyCode: Int,
        event: KeyEvent,
    ): Boolean {
        cancelOfflineVoice()
        if (inputDeviceManager.evaluateOnKeyDown(event, this)) {
            decorLocationUpdated = false
            forceShowSelf()
        }
        return forwardKeyEvent(event) || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(
        keyCode: Int,
        event: KeyEvent,
    ): Boolean = forwardKeyEvent(event) || super.onKeyUp(keyCode, event)

    // Added in API level 14, deprecated in 29
    // it's needed because editors still use it even on API 36
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onViewClicked(focusChanged: Boolean) {
        super.onViewClicked(focusChanged)
        if (focusChanged) cancelOfflineVoice()
        inputDeviceManager.evaluateOnViewClicked(this)
    }

    @RequiresApi(34)
    override fun onUpdateEditorToolType(toolType: Int) {
        super.onUpdateEditorToolType(toolType)
        inputDeviceManager.evaluateOnUpdateEditorToolType(toolType, this)
    }

    fun switchToPrevIme() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                switchToPreviousInputMethod()
            } else {
                @Suppress("DEPRECATION")
                inputMethodManager.switchToLastInputMethod(window.window!!.attributes.token)
            }
        } catch (e: Exception) {
            Timber.e(e, "Unable to switch to the previous IME.")
            inputMethodManager.showInputMethodPicker()
        }
    }

    fun switchToNextIme() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                switchToNextInputMethod(false)
            } else {
                @Suppress("DEPRECATION")
                inputMethodManager.switchToNextInputMethod(window.window!!.attributes.token, false)
            }
        } catch (e: Exception) {
            Timber.e(e, "Unable to switch to the next IME.")
            inputMethodManager.showInputMethodPicker()
        }
    }

    fun shareText(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val ic = currentInputConnection ?: return false
            val cs = ic.getSelectedText(0)
            if (cs == null) ic.performContextMenuAction(android.R.id.selectAll)
            return ic.performContextMenuAction(android.R.id.shareText)
        }
        return false
    }

    /** 編輯操作 */
    fun hookKeyboard(
        code: Int,
        mask: Int,
    ): Boolean {
        val ic = currentInputConnection ?: return false
        val ctrl = mask and KeyEvent.META_CTRL_ON != 0
        val shift = mask and KeyEvent.META_SHIFT_ON != 0
        val otherModifiers = mask and (KeyEvent.META_ALT_MASK or KeyEvent.META_META_MASK or KeyEvent.META_SYM_ON)
        val shortcut = undoRedoShortcut(code, mask)
        if (shortcut != null) {
            // Run on the main thread, in order with commits and selection updates.
            ContextCompat.getMainExecutor(this).execute {
                undoRedoImeEdit(redo = shortcut == UndoRedoShortcut.REDO)
            }
            return true
        }
        if (!ctrl || shift || otherModifiers != 0) return false

        when (code) {
            KeyEvent.KEYCODE_A -> {
                // 全选
                return if (prefs.keyboard.hookCtrlA.getValue()) {
                    ic.performContextMenuAction(android.R.id.selectAll)
                } else {
                    false
                }
            }

            KeyEvent.KEYCODE_X -> {
                // 剪切
                if (prefs.keyboard.hookCtrlCV.getValue()) {
                    val etr = ExtractedTextRequest()
                    etr.token = 0
                    val et = ic.getExtractedText(etr, 0)
                    if (et != null) {
                        if (et.selectionStart != et.selectionEnd) return ic.performContextMenuAction(android.R.id.cut)
                    }
                }
                Timber.w("hookKeyboard cut fail")
                return false
            }

            KeyEvent.KEYCODE_C -> {
                // 复制
                if (prefs.keyboard.hookCtrlCV.getValue()) {
                    val etr = ExtractedTextRequest()
                    etr.token = 0
                    val et = ic.getExtractedText(etr, 0)
                    if (et != null) {
                        if (et.selectionStart != et.selectionEnd) {
                            ic.performContextMenuAction(android.R.id.copy).also { result ->
                                if (result) {
                                    clearTextSelection()
                                }
                                return result
                            }
                        }
                    }
                }
                Timber.w("hookKeyboard copy fail")
                return false
            }

            KeyEvent.KEYCODE_V -> {
                // 粘贴
                if (prefs.keyboard.hookCtrlCV.getValue()) {
                    val etr = ExtractedTextRequest()
                    etr.token = 0
                    val et = ic.getExtractedText(etr, 0)
                    if (et == null) {
                        Timber.d("hookKeyboard paste, et == null, try commitText")
                        val clipboardText = clipboardManager.primaryClip?.getItemAt(0)?.coerceToText(this)
                        if (ic.commitText(clipboardText, 1)) {
                            return true
                        }
                    } else if (ic.performContextMenuAction(android.R.id.paste)) {
                        return true
                    }
                    Timber.w("hookKeyboard paste fail")
                }
                return false
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (prefs.keyboard.hookCtrlLR.getValue()) {
                    val etr = ExtractedTextRequest()
                    etr.token = 0
                    val et = ic.getExtractedText(etr, 0)
                    if (et != null) {
                        val moveTo = et.text.findSectionFrom(et.startOffset + et.selectionEnd)
                        ic.setSelection(moveTo, moveTo)
                        return true
                    }
                }
            }

            KeyEvent.KEYCODE_DPAD_LEFT ->
                if (prefs.keyboard.hookCtrlLR.getValue()) {
                    val etr = ExtractedTextRequest()
                    etr.token = 0
                    val et = ic.getExtractedText(etr, 0)
                    if (et != null) {
                        val moveTo = et.text.findSectionFrom(et.startOffset + et.selectionStart, true)
                        ic.setSelection(moveTo, moveTo)
                        return true
                    }
                }
        }
        return false
    }

    /**
     * Records what the backspace key about to be sent to the editor will delete,
     * so the toolbar undo can put it back.
     */
    private fun recordBackspace() {
        val ic = currentInputConnection ?: return
        if (composingText.isNotEmpty()) return
        if (editHistory.mayHaveSelection) {
            val selected = ic.getSelectedText(0)?.toString().orEmpty()
            if (selected.isNotEmpty()) {
                editHistory.recordDelete(selected, wasSelection = true)
                return
            }
        }
        val before = ic.getTextBeforeCursor(ImeEditHistory.BACKSPACE_CONTEXT, 0) ?: return
        // If the editor deletes something else, the cursor moves by a different
        // amount and onUpdateSelection drops the history.
        editHistory.recordDelete(ImeEditHistory.lastGrapheme(before))
    }

    /**
     * Toolbar undo/redo: reverts or re-applies one IME commit or backspace.
     *
     * Ctrl+Z is not sent when there is nothing to undo: the editor's own undo
     * merges all typed text into one step and keeps text from earlier
     * messages, which is the behavior this replaces.
     */
    private fun undoRedoImeEdit(redo: Boolean) {
        val ic = currentInputConnection ?: return
        // Inline preedit sits before the cursor and would fail the text check.
        if (composingText.isNotEmpty()) return
        val editor =
            object : ImeEditHistory.Editor {
                override fun selectedText() = ic.getSelectedText(0)

                override fun textBeforeCursor(length: Int) = ic.getTextBeforeCursor(length, 0)

                override fun replaceBeforeCursor(
                    deleteLength: Int,
                    insert: String,
                ) {
                    // Replace the span in one composing commit. A delete followed by a
                    // commit reports two selection updates and drops the history, so the
                    // step is then replayed as a plain insert and the text duplicates.
                    ic.beginBatchEdit()
                    val replaced = deleteLength > 0 && selectBeforeCursor(ic, deleteLength)
                    if (deleteLength <= 0) {
                        if (insert.isNotEmpty()) ic.commitText(insert, 1)
                    } else if (replaced) {
                        ic.setComposingText(insert, 1)
                        ic.finishComposingText()
                    } else if (insert.isEmpty()) {
                        ic.deleteSurroundingText(deleteLength, 0)
                    } else {
                        Timber.w(
                            "undo replace skipped: editor gave no selection for %d -> %d",
                            deleteLength,
                            insert.length,
                        )
                    }
                    ic.endBatchEdit()
                }
            }
        val applied = if (redo) editHistory.redo(editor) else editHistory.undo(editor)
        Timber.d("undoRedoImeEdit: redo=$redo applied=$applied")
    }

    /**
     * Selects [length] characters before the cursor so one composing commit replaces
     * them. Returns false when the editor does not report an extracted selection.
     */
    private fun selectBeforeCursor(
        ic: InputConnection,
        length: Int,
    ): Boolean {
        if (length <= 0) return false
        val extracted =
            ic.getExtractedText(ExtractedTextRequest().apply { token = 0 }, 0) ?: return false
        if (extracted.selectionStart != extracted.selectionEnd) return false
        // A partial extract only contains text around the cursor, so its selection
        // is not an absolute index and cannot be used to place the span.
        if (extracted.partialStartOffset >= 0) return false
        val cursor = extracted.startOffset + extracted.selectionStart
        if (cursor < length) return false
        val before = ic.getTextBeforeCursor(length, 0) ?: return false
        if (before.length < length) return false
        ic.setSelection(cursor - length, cursor)
        return true
    }

    fun clearTextSelection() {
        val ic = currentInputConnection ?: return
        val etr = ExtractedTextRequest().apply { token = 0 }
        val et = currentInputConnection.getExtractedText(etr, 0)
        et?.let {
            if (it.selectionStart != it.selectionEnd) {
                ic.setSelection(it.selectionEnd, it.selectionEnd)
            }
        }
    }

    /**
     * Apply inline preedit to the editor immediately. Used by explicit UI
     * actions (e.g. the segments window). The per-key path uses
     * [scheduleComposingText] so this Binder work does not stall the
     * candidate bar.
     */
    internal fun updateComposingText(text: String) {
        cancelScheduledComposing()
        applyComposingText(text)
    }

    private fun scheduleComposingText(text: String) {
        pendingComposingText = text
        hasPendingComposing = true
        val runner = flushComposingRunnable
        if (this::decorView.isInitialized) {
            decorView.removeCallbacks(runner)
            decorView.postOnAnimation(runner)
        } else {
            mainHandler.removeCallbacks(runner)
            mainHandler.post(runner)
        }
    }

    private fun flushScheduledComposing() {
        if (!hasPendingComposing) return
        val text = pendingComposingText
        cancelScheduledComposing()
        applyComposingText(text)
    }

    private fun cancelScheduledComposing() {
        hasPendingComposing = false
        pendingComposingText = ""
        if (this::decorView.isInitialized) {
            decorView.removeCallbacks(flushComposingRunnable)
        }
        mainHandler.removeCallbacks(flushComposingRunnable)
    }

    private fun applyComposingText(text: String) {
        val ic = currentInputConnection ?: return
        val started = LagDiagnostics.start()
        ic.beginBatchEdit()
        if (composingText.isNotEmpty() || text.isNotEmpty()) {
            // Only probe the editor for a selection when starting a new
            // composition. During an ongoing composition this Binder call
            // ran on every key and can take tens of milliseconds.
            if (composingText.isEmpty() && !ic.getSelectedText(0).isNullOrEmpty()) {
                ic.deleteSurroundingText(1, 0)
            }
            editHistory.expectComposingChange()
            ic.setComposingText(text, 1)
            if (text.isEmpty()) {
                ic.finishComposingText()
            }
        }
        composingText = text
        ic.endBatchEdit()
        LagDiagnostics.duration("composing_ipc", started, minMs = 8, slowMs = 30)
    }

    fun getActiveText(type: Int): String {
        val rimeComposition = rime.run { compositionCached }
        val selected = currentInputConnection?.getSelectedText(0)?.toString()
        val commitPreview = rimeComposition.commitTextPreview
        val preedit = rimeComposition.preedit ?: ""
        val beforeCursor = getTextAroundCursor(1024, before = true) ?: ""
        val afterCursor = getTextAroundCursor(before = false) ?: ""
        val lastCommitted = lastCommittedText

        return sequenceOf(
            when (type) {
                2 -> preedit
                3 -> selected
                4 -> beforeCursor
                1 -> lastCommitted
                else -> null
            },
            commitPreview,
            selected,
            lastCommitted,
            beforeCursor,
            afterCursor,
        )
            .firstOrNull { it?.isNotEmpty() == true } ?: ""
    }

    private fun getTextAroundCursor(
        initialStep: Int = 1024,
        before: Boolean,
    ): String? {
        val ic = currentInputConnection ?: return null
        var step = initialStep
        while (true) {
            val text = (if (before) ic.getTextBeforeCursor(step, 0) else ic.getTextAfterCursor(step, 0)) ?: return ""
            if (text.length < step) return text.toString()
            step *= 2
        }
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    private var showingDialog: Dialog? = null

    fun showDialog(dialog: Dialog) {
        showingDialog?.dismiss()
        dialog.window?.also {
            it.attributes.apply {
                token = decorView.windowToken
                type = WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG
            }
            it.addFlags(
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            )
            it.setDimAmount(styledFloat(android.R.attr.backgroundDimAmount))
        }
        dialog.setOnDismissListener {
            showingDialog = null
        }
        dialog.show()
        showingDialog = dialog
    }
}

/**
 * A virtual Return carrying shift, control, alt, or meta is a key chord and is
 * forwarded with the modifier keys. Caps Lock or Num Lock alone is not.
 */
internal fun KeyModifiers.isReturnChord(): Boolean = shift || ctrl || alt || meta
