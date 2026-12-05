// SPDX-FileCopyrightText: 2026 Rime community
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.keyboard

/**
 * Start choosing alternate keys only after an intentional drag from the point
 * where the popup appeared. A stationary hold keeps the initial selection,
 * even if the finger landed off-center or moves slightly before release.
 */
internal class PopupDragGesture(private val touchSlop: Float) {
    private var anchorX = 0f
    private var anchorY = 0f
    private var dragging = false

    fun start(x: Float, y: Float) {
        anchorX = x
        anchorY = y
        dragging = false
    }

    fun move(x: Float, y: Float): Boolean {
        if (!dragging) {
            val dx = x - anchorX
            val dy = y - anchorY
            dragging = dx * dx + dy * dy > touchSlop * touchSlop
        }
        return dragging
    }
}
