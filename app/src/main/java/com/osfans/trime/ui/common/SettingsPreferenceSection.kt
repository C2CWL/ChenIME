/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.common

import androidx.annotation.StringRes
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceScreen

/** Group existing rows without changing their values, keys, or listeners. */
internal fun PreferenceScreen.addSettingsSection(
    @StringRes title: Int,
    vararg keys: String,
): PreferenceCategory {
    val rows = (0 until preferenceCount).map { getPreference(it) }.associateBy { it.key }
    val section = PreferenceCategory(context).apply {
        setTitle(title)
        isIconSpaceReserved = false
    }
    addPreference(section)
    keys.forEachIndexed { index, key ->
        val row = rows[key] ?: return@forEachIndexed
        if (removePreference(row)) {
            row.order = index
            section.addPreference(row)
        }
    }
    return section
}
