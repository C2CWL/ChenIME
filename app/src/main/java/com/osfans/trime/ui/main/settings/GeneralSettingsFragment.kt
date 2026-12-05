/*
 * SPDX-FileCopyrightText: 2015 - 2024 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import androidx.preference.PreferenceScreen
import com.c2cwl.chenime.R
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegateFragment

import com.osfans.trime.ui.common.addSettingsSection

class GeneralSettingsFragment : PreferenceDelegateFragment(AppPrefs.defaultInstance().general) {
    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        screen.addSettingsSection(
            R.string.settings_section_input_display,
            AppPrefs.General.INLINE_PREEDIT_MODE,
            AppPrefs.General.ASCII_SWITCH_TIPS,
            AppPrefs.General.INLINE_SUGGESTIONS,
        )
        screen.addSettingsSection(R.string.settings_section_voice_input, AppPrefs.General.PREFERRED_VOICE_INPUT)
    }
}
