/*
 * SPDX-FileCopyrightText: 2015 - 2024 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceScreen
import com.c2cwl.chenime.R
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegateFragment
import com.osfans.trime.ime.voice.VoiceSettingsActivity
import com.osfans.trime.ui.common.addSettingsSection

class GeneralSettingsFragment : PreferenceDelegateFragment(AppPrefs.defaultInstance().general) {
    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        screen.addSettingsSection(
            R.string.settings_section_input_display,
            AppPrefs.General.INLINE_PREEDIT_MODE,
            AppPrefs.General.ASCII_SWITCH_TIPS,
            AppPrefs.General.INLINE_SUGGESTIONS,
        )
        val voice = PreferenceCategory(screen.context).apply { setTitle(R.string.settings_section_voice_input) }
        screen.addPreference(voice)
        voice.addPreference(
            Preference(screen.context).apply {
                key = "offline_voice_settings"
                setTitle(R.string.offline_voice_title)
                setSummary(R.string.offline_voice_summary)
                setOnPreferenceClickListener {
                    VoiceSettingsActivity.open(requireContext())
                    true
                }
            },
        )
    }
}
