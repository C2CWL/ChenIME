/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.core

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.res.Resources
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.c2cwl.chenime.R
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.data.phrase.CustomPhraseDocument
import com.osfans.trime.data.phrase.CustomPhraseStore
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.data.theme.ThemePrefs
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.keyboard.InputFeedbackManager
import com.osfans.trime.util.AppUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import splitties.dimensions.dp
import splitties.views.dsl.core.withTheme
import kotlin.math.max

abstract class BaseInputView(
    val service: TrimeInputMethodService,
    val rime: RimeSession,
    val scope: ThemeScope,
) : ConstraintLayout(service) {
    /** The theme config; geometry is theme-scoped, colors go through [scope.colors]. */
    val theme: Theme
        get() = scope.theme

    protected abstract fun handleRimeMessage(it: RimeMessage<*>)

    private var messageHandlerJob: Job? = null

    protected open suspend fun onRimeMessageHandlerStarted() {}

    private fun setupRimeMessageHandler() {
        messageHandlerJob =
            service.lifecycleScope.launch {
                launch { onRimeMessageHandlerStarted() }
                rime.run { messageFlow }.collect {
                    handleRimeMessage(it)
                }
            }
    }

    var handleMessages = false
        set(value) {
            field = value
            if (field) {
                if (messageHandlerJob == null) {
                    setupRimeMessageHandler()
                }
            } else {
                messageHandlerJob?.cancel()
                messageHandlerJob = null
            }
        }

    val themedContext = context.withTheme(android.R.style.Theme_DeviceDefault_Settings)

    private var candidateActionMenu: PopupWindow? = null
    private var candidateMenuLookup: Job? = null

    fun showCandidateActionMenu(idx: Int, text: String, view: View, global: Boolean) {
        dismissCandidateActionMenu()
        InputFeedbackManager.keyPressVibrate(view, longPress = true)
        val composition = rime.peek { compositionCached }
        candidateMenuLookup = service.lifecycleScope.launch {
            val personalRows = try {
                val phrase = rime.runOnReady { getCustomPhraseCandidate(idx, global) }
                    ?.takeIf { it.displayText == text }
                if (phrase == null) emptyList() else CustomPhraseStore.findPersonalRows(phrase.text, phrase.code)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            if (!view.isAttachedToWindow || composition != rime.peek { compositionCached }) return@launch
            openCandidateActionMenu(idx, text, view, global, personalRows)
        }
    }

    private fun openCandidateActionMenu(
        idx: Int,
        text: String,
        view: View,
        global: Boolean,
        personalRows: List<CustomPhraseDocument.Row>,
    ) {
        val row = LinearLayout(themedContext).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        val popup = PopupWindow(row, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(
                GradientDrawable().apply {
                    cornerRadius = dp(20f)
                    setColor(scope.colors.candidateBackground)
                },
            )
            elevation = dp(8f)
            isOutsideTouchable = true
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            setOnDismissListener { candidateActionMenu = null }
        }
        fun button(label: Int, action: () -> Unit) {
            row.addView(
                TextView(themedContext).apply {
                    setText(label)
                    setTextColor(scope.colors.keyTextColor)
                    textSize = 14f
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    minHeight = dp(48)
                    gravity = Gravity.CENTER
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(100f)
                        setColor(scope.colors.keyBackColor)
                    }
                    setOnClickListener {
                        popup.dismiss()
                        action()
                    }
                },
                LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(3), 0, dp(3), 0) },
            )
        }
        if (personalRows.isNotEmpty()) {
            button(R.string.edit_custom_phrase) { editCandidateCustomPhrase(personalRows) }
            button(R.string.forget_custom_phrase) { confirmForgetCustomPhrase(text, personalRows) }
        } else {
            button(R.string.add_as_custom_phrase) {
                service.lifecycleScope.launch {
                    val code = rime.runOnReady { getRawInput() }
                    AppUtils.launchCustomPhraseEdit(service, text, code)
                }
            }
            button(R.string.forget_this_word) { rime.runIfReady { deleteCandidate(idx, global) } }
        }
        val frame = Rect().also(view::getWindowVisibleDisplayFrame)
        val edge = dp(8)
        val maxWidth = (minOf(width, frame.width()) - edge * 2).coerceAtLeast(1)
        row.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        val stack = row.measuredWidth > maxWidth
        if (stack) {
            row.orientation = LinearLayout.VERTICAL
            for (index in 0 until row.childCount) {
                row.getChildAt(index).layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(dp(3), if (index == 0) 0 else dp(4), dp(3), 0) }
            }
            row.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        }
        // A wrap-content popup is measured again by Android near the anchor, which
        // can collapse the last action even though the row fit when premeasured.
        popup.width = row.measuredWidth.coerceAtMost(maxWidth)
        row.measure(MeasureSpec.makeMeasureSpec(popup.width, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED)
        popup.height = row.measuredHeight

        val anchor = IntArray(2).also(view::getLocationOnScreen)
        val left = (anchor[0] + (view.width - popup.width) / 2).coerceIn(
            frame.left + edge,
            (frame.right - edge - popup.width).coerceAtLeast(frame.left + edge),
        )
        val above = anchor[1] - popup.height - edge >= frame.top
        val yOffset = if (above) -view.height - popup.height - edge else edge
        candidateActionMenu = popup
        popup.showAsDropDown(view, left - anchor[0], yOffset, Gravity.NO_GRAVITY)
    }

    private fun editCandidateCustomPhrase(rows: List<CustomPhraseDocument.Row>) {
        fun edit(row: CustomPhraseDocument.Row) {
            AppUtils.launchCustomPhraseEdit(service, row = row, fromCandidate = true)
        }
        rows.singleOrNull()?.let {
            edit(it)
            return
        }
        val choices = rows.map {
            context.getString(R.string.edit_custom_phrase_choice, it.entry.code.trim(' '), it.entry.weight, it.line + 1)
        }.toTypedArray()
        val dialog = AlertDialog.Builder(themedContext)
            .setTitle(R.string.edit_custom_phrase)
            .setItems(choices) { _, index -> edit(rows[index]) }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        service.showDialog(dialog)
    }

    private fun confirmForgetCustomPhrase(text: String, rows: List<CustomPhraseDocument.Row>) {
        val dialog = AlertDialog.Builder(themedContext)
            .setTitle(R.string.forget_custom_phrase)
            .setMessage(context.getString(R.string.forget_custom_phrase_confirm, text, rows.first().entry.code.trim(' ')))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.forget_custom_phrase) { _, _ ->
                service.lifecycleScope.launch {
                    try {
                        rime.runOnReady { CustomPhraseStore.forget(this, rows) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        Toast.makeText(context, R.string.custom_phrase_save_failed, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .create()
        service.showDialog(dialog)
    }

    private val navBarBackground by ThemeManager.prefs.navbarBackground

    private val navBarFrameHeight: Int
        get() {
            @SuppressLint("DiscouragedApi")
            val resId = resources.getIdentifier("navigation_bar_frame_height", "dimen", "android")
            return try {
                resources.getDimensionPixelSize(resId)
            } catch (_: Resources.NotFoundException) {
                dp(FALLBACK_NAVBAR_HEIGHT)
            }
        }

    private val ignoreSystemGestureInsets by AppPrefs.defaultInstance().advanced.ignoreSystemGestureInsets

    protected fun getNavBarBottomInset(windowInsets: WindowInsets): Int {
        if (navBarBackground != ThemePrefs.NavbarBackground.FULL) {
            return 0
        }
        val insets = WindowInsetsCompat.toWindowInsetsCompat(windowInsets)
        val navBars = WindowInsetsCompat.Type.navigationBars()
        val gestures = WindowInsetsCompat.Type.systemGestures() or
            WindowInsetsCompat.Type.mandatorySystemGestures()
        return if (ignoreSystemGestureInsets) {
            // check gestures insets and ignore them when it greater than zero
            val gesturesBottom = insets.getInsets(gestures).bottom
            val navBarsBottom = insets.getInsets(navBars).bottom
            if (gesturesBottom > 0) 0 else navBarsBottom
        } else {
            val insetsBottom = insets.getInsets(navBars or gestures).bottom
            // Gesture navigation already reports its required space; the legacy button-bar
            // frame can be much taller and creates an empty strip below the keyboard.
            val gestureNavigation = insets.getInsets(gestures).bottom > 0
            if (insetsBottom > 0 && !gestureNavigation) max(insetsBottom, navBarFrameHeight) else insetsBottom
        }
    }

    fun dismissCandidateActionMenu() {
        candidateMenuLookup?.cancel()
        candidateMenuLookup = null
        candidateActionMenu?.dismiss()
        candidateActionMenu = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // on API 35+, we must call requestApplyInsets() manually after replacing views,
        // otherwise View#onApplyWindowInsets won't be called. ¯\_(ツ)_/¯
        requestApplyInsets()
    }

    override fun onDetachedFromWindow() {
        handleMessages = false
        dismissCandidateActionMenu()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val FALLBACK_NAVBAR_HEIGHT = 16
    }
}
