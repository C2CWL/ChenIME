/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.util.InputLatency
import com.osfans.trime.util.diagnostics.LagDiagnostics
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.math.abs
import kotlin.math.floor

open class GestureFrame(context: Context) : FrameLayout(context) {

    private var touchId = 0
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var popupTouchX = 0f
    private var popupTouchY = 0f
    private val popupDrag by lazy {
        PopupDragGesture(ViewConfiguration.get(context).scaledTouchSlop.toFloat())
    }
    private var startTime = 0L

    private var isLongPressed = false
    private var slideActivated = false
    private var swipeTriggered = false
    private var swipeWasActive = false

    private var longPressJob: Job? = null
    private var repeatJob: Job? = null
    private var doubleTapJob: Job? = null

    private var lastTapTime = 0L
    private var lastSwipeBehavior: KeyBehavior = KeyBehavior.CLICK

    private val lifecycleScope by lazy {
        findViewTreeLifecycleOwner()?.lifecycleScope!!
    }

    var onClick: (() -> Unit)? = null
    var onDoubleClick: (() -> Unit)? = null
    var onLazyDoubleClick: (() -> Unit)? = null
    var onLongClick: (() -> Unit)? = null

    var onSwipeLeft: (() -> Unit)? = null
    var onSwipeRight: (() -> Unit)? = null
    var onSwipeUp: (() -> Unit)? = null
    var onSwipeDown: (() -> Unit)? = null

    var onSlide: ((delta: Int, x: Float, y: Float) -> Unit)? = null

    var onPress: (() -> Unit)? = null
    var onRelease: ((behavior: KeyBehavior, longPress: Boolean) -> Unit)? = null
    var onCancel: (() -> Unit)? = null
    var onPopupDrag: ((x: Float, y: Float) -> Unit)? = null
    var onSwipe: ((behavior: KeyBehavior) -> Unit)? = null

    var isRepeatable = false
    var isSlideCursor = false
    var isSlideDelete = false
    var hasClearSwipe = false

    /**
     * When true, ACTION_UP only clicks if the finger is still inside this view.
     * Default is false so keyboard keys keep lift-to-type after a small slide.
     */
    var requireReleaseInside = false

    private var gestureStarted = false

    private val clearSwipeThreshold get() = minOf(24f, if (swipeTravel > 0) swipeTravel.toFloat() else 24f)

    var hasLongPress = false
    var hasDouble = false
    var hasLazyDouble = false
    var hasPopup = false

    init {
        // disable system sound effect and haptic feedback
        isSoundEffectsEnabled = false
        isHapticFeedbackEnabled = false
        // avoid gaining focus unexpectedly
        isFocusable = false
        isFocusableInTouchMode = false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isEnabled) {
                    gestureStarted = false
                    return false
                }
                gestureStarted = true
                touchId = (touchId + 1) and 0xFFFF
                val currentTouchId = touchId
                startX = x
                startY = y
                lastX = startX
                startTime = SystemClock.elapsedRealtime()
                if (InputLatency.enabled) {
                    InputLatency.log("touch_down dispatch_age_ms=%d", SystemClock.uptimeMillis() - event.eventTime)
                    LagDiagnostics.touchDown(event.eventTime)
                }

                isLongPressed = false
                slideActivated = false
                swipeTriggered = false
                swipeWasActive = false
                lastSwipeBehavior = KeyBehavior.CLICK

                drawableHotspotChanged(x, y)
                isPressed = true
                if (vibrateOnKeyPress) InputFeedbackManager.keyPressVibrate(this)
                if (hasClearSwipe) parent?.requestDisallowInterceptTouchEvent(true)
                onPress?.invoke()

                if (hasLongPress || isRepeatable || hasPopup) {
                    startLongPressJob(currentTouchId)
                }

                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isEnabled) return false
                drawableHotspotChanged(x, y)

                val dx = x - startX
                val dy = y - startY

                if (hasClearSwipe && DeleteSwipeDecision.vertical(dx, dy, clearSwipeThreshold)) {
                    cancelJobs()
                    isLongPressed = false
                    slideActivated = false
                    swipeTriggered = true
                    swipeWasActive = true
                    val behavior = if (dy < 0) KeyBehavior.SWIPE_UP else KeyBehavior.SWIPE_DOWN
                    if (lastSwipeBehavior != behavior) {
                        lastSwipeBehavior = behavior
                        onSwipe?.invoke(behavior)
                    }
                    return true
                }
                if (hasClearSwipe && (abs(dx) > 8f || abs(dy) > 8f)) longPressJob?.cancel()
                if (hasPopup) {
                    popupTouchX = x
                    popupTouchY = y
                    if (isLongPressed && popupDrag.move(x, y)) {
                        onPopupDrag?.invoke(x, y)
                    }
                }

                if ((isSlideCursor || isSlideDelete) && onSlide != null && !isLongPressed && swipeTravel > 0) {
                    if (!slideActivated) {
                        if (abs(dx) >= swipeTravel && (!isSlideDelete || DeleteSwipeDecision.horizontal(dx, dy, swipeTravel.toFloat()))) {
                            slideActivated = true
                            lastX = startX
                        }
                    }

                    if (slideActivated) {
                        val step = getNStep(lastX, x, slideStepSize.toFloat())
                        if (step != 0) {
                            onSlide?.invoke(step, x, y)
                            lastX = x
                        }
                    }
                }

                if (!isLongPressed) {
                    val behavior = detectSwipe(dx, dy)
                    if (behavior != lastSwipeBehavior) {
                        lastSwipeBehavior = behavior
                        onSwipe?.invoke(behavior)
                    }
                }

                return true
            }

            MotionEvent.ACTION_UP -> {
                if (InputLatency.enabled) {
                    InputLatency.log(
                        "touch_up hold_ms=%d dispatch_age_ms=%d",
                        SystemClock.elapsedRealtime() - startTime,
                        SystemClock.uptimeMillis() - event.eventTime,
                    )
                }
                LagDiagnostics.touchUp(event.eventTime)
                val started = gestureStarted
                gestureStarted = false
                val dx = x - startX
                val dy = y - startY

                isPressed = false
                cancelJobs()

                // Ignore an ACTION_UP that never had ACTION_DOWN on this view
                // (view swap or a touch that started on a neighbor).
                if (!started) return true
                if (vibrateOnKeyRelease) InputFeedbackManager.keyPressVibrate(this)

                if (requireReleaseInside &&
                    !DeliberateClick.isReleaseInside(x, y, width, height)
                ) {
                    onCancel?.invoke()
                    return true
                }

                if (hasClearSwipe && DeleteSwipeDecision.vertical(dx, dy, clearSwipeThreshold)) {
                    dispatchBehavior(if (dy < 0) KeyBehavior.SWIPE_UP else KeyBehavior.SWIPE_DOWN, false)
                    return true
                }

                if (slideActivated) {
                    onSlide?.invoke(0, x, y)
                    onCancel?.invoke()
                    return true
                }

                if (isLongPressed) {
                    dispatchBehavior(KeyBehavior.LONG_CLICK, true)
                    return true
                }

                lastSwipeBehavior = detectSwipe(dx, dy)
                if (lastSwipeBehavior == KeyBehavior.CLICK && swipeWasActive) {
                    onCancel?.invoke()
                    return true
                }
                if (swipeTriggered) {
                    dispatchBehavior(lastSwipeBehavior, false)
                    return true
                }

                if (!hasDouble && !hasLazyDouble) {
                    dispatchBehavior(KeyBehavior.CLICK, false)
                    return true
                }

                val now = SystemClock.elapsedRealtime()
                val delta = now - lastTapTime
                if (delta <= doubleTapTimeout) {
                    lastTapTime = 0
                    doubleTapJob?.cancel()
                    if (hasDouble) {
                        dispatchBehavior(KeyBehavior.DOUBLE_CLICK, false)
                    } else {
                        dispatchBehavior(KeyBehavior.LAZY_DOUBLE_CLICK, false)
                    }
                } else {
                    lastTapTime = now
                    if (hasLazyDouble && !hasDouble) {
                        doubleTapJob = lifecycleScope.launch {
                            delay(doubleTapTimeout.toLong())
                            if (lastTapTime == now) {
                                lastTapTime = 0
                                dispatchBehavior(KeyBehavior.CLICK, false)
                            }
                        }
                    } else {
                        dispatchBehavior(KeyBehavior.CLICK, false)
                    }
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelTouchGesture()
                return true
            }
        }

        return true
    }

    private fun startLongPressJob(currentTouchId: Int) {
        longPressJob = lifecycleScope.launch {
            delay(longPressTimeout.toLong())
            if (touchId != currentTouchId) return@launch
            if (swipeTriggered || slideActivated) return@launch
            isLongPressed = true
            if (hasPopup) popupDrag.start(popupTouchX, popupTouchY)

            if (vibrateOnKeyPress) InputFeedbackManager.keyPressVibrate(this@GestureFrame, true)

            if (isRepeatable) {
                startRepeatJob()
            } else {
                performLongClick()
            }
        }
    }

    private fun startRepeatJob() {
        repeatJob = lifecycleScope.launch {
            try {
                while (true) {
                    if (vibrateOnKeyRepeat) InputFeedbackManager.keyPressVibrate(this@GestureFrame)
                    dispatchBehavior(KeyBehavior.CLICK, true)
                    delay(repeatInterval.toLong())
                }
            } finally {
                // Clear-swipe transitions must not asynchronously dismiss the new capsule.
                if (!hasClearSwipe) onCancel?.invoke()
            }
        }
    }

    private fun detectSwipe(dx: Float, dy: Float): KeyBehavior {
        if (hasClearSwipe && DeleteSwipeDecision.vertical(dx, dy, clearSwipeThreshold)) {
            swipeTriggered = true
            swipeWasActive = true
            return if (dy < 0) KeyBehavior.SWIPE_UP else KeyBehavior.SWIPE_DOWN
        }
        val absDx = abs(dx)
        val absDy = abs(dy)

        val distance = if (absDx > absDy) absDx else absDy
        val elapsed = SystemClock.elapsedRealtime() - startTime

        val velocity = if (elapsed > 0) {
            (distance / elapsed) * 1000f
        } else {
            0f
        }

        val isSwipe =
            (swipeTravel > 0 && distance >= swipeTravel) ||
                (swipeVelocity > 0 && velocity >= swipeVelocity)
        swipeTriggered = isSwipe
        if (isSwipe) swipeWasActive = true

        if (!isSwipe) return KeyBehavior.CLICK
        return if (absDx > absDy) {
            if (dx > 0) KeyBehavior.SWIPE_RIGHT else KeyBehavior.SWIPE_LEFT
        } else {
            if (dy > 0) KeyBehavior.SWIPE_DOWN else KeyBehavior.SWIPE_UP
        }
    }

    private fun dispatchBehavior(
        behavior: KeyBehavior,
        longPress: Boolean,
    ) {
        LagDiagnostics.keyDispatched()
        onRelease?.invoke(behavior, longPress)
        when (behavior) {
            KeyBehavior.CLICK -> performClick()
            KeyBehavior.DOUBLE_CLICK -> onDoubleClick?.invoke()
            KeyBehavior.LAZY_DOUBLE_CLICK -> onLazyDoubleClick?.invoke()
            KeyBehavior.SWIPE_LEFT -> onSwipeLeft?.invoke()
            KeyBehavior.SWIPE_RIGHT -> onSwipeRight?.invoke()
            KeyBehavior.SWIPE_UP -> onSwipeUp?.invoke()
            KeyBehavior.SWIPE_DOWN -> onSwipeDown?.invoke()
            else -> {}
        }
    }

    protected fun cancelTouchGesture() {
        isPressed = false
        cancelJobs()
        isLongPressed = false
        slideActivated = false
        swipeTriggered = false
        gestureStarted = false
        onCancel?.invoke()
    }

    private fun cancelJobs() {
        longPressJob?.cancel()
        repeatJob?.cancel()
        doubleTapJob?.cancel()
    }

    fun getNStep(start: Float, end: Float, step: Float): Int = (if (start < end) 1 else -1) *
        floor(abs(end - start) / step).toInt()

    override fun setOnLongClickListener(l: OnLongClickListener?) {
        hasLongPress = l != null
        super.setOnLongClickListener(l)
    }

    /** True if ACTION_DOWN landed in the slop strip adjacent to the Hide button. */
    fun lastDownIsNearHideEdge(
        slopPx: Float,
        hideOnRight: Boolean = layoutDirection != LAYOUT_DIRECTION_RTL,
    ): Boolean = DeliberateClick.isNearHideEdge(startX, width, slopPx, hideOnRight)

    override fun performClick(): Boolean {
        super.performClick()
        onClick?.invoke()
        return true
    }

    override fun performLongClick(): Boolean {
        val handled = super.performLongClick()
        onLongClick?.invoke()
        return handled || onLongClick != null
    }

    companion object {
        private val swipeTravel by AppPrefs.defaultInstance().keyboard.swipeTravel
        private val swipeVelocity by AppPrefs.defaultInstance().keyboard.swipeVelocity
        private val longPressTimeout by AppPrefs.defaultInstance().keyboard.longPressTimeout
        private val repeatInterval by AppPrefs.defaultInstance().keyboard.repeatInterval
        private val doubleTapTimeout by AppPrefs.defaultInstance().keyboard.doubleTapTimeout
        private val slideStepSize by AppPrefs.defaultInstance().keyboard.slideStepSize
        private val vibrateOnKeyPress by AppPrefs.defaultInstance().keyboard.vibrateOnKeyPress
        private val vibrateOnKeyRelease by AppPrefs.defaultInstance().keyboard.vibrateOnKeyRelease
        private val vibrateOnKeyRepeat by AppPrefs.defaultInstance().keyboard.vibrateOnKeyRepeat
    }
}
