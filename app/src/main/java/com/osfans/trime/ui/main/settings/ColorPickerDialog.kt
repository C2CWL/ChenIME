// SPDX-FileCopyrightText: 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ui.main.settings

import android.app.AlertDialog
import android.content.Context
import androidx.lifecycle.LifecycleCoroutineScope
import com.c2cwl.chenime.R
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.ColorPickerOptions
import com.osfans.trime.data.theme.ThemeManager
import kotlinx.coroutines.launch

object ColorPickerDialog {
    fun build(
        scope: LifecycleCoroutineScope,
        context: Context,
        afterConfirm: (suspend () -> Unit)? = null,
    ): AlertDialog {
        val schemes = ThemeManager.activeTheme.presetColorSchemes
        val prefs = ThemeManager.prefs
        val followsSystem = prefs.followSystemDayNight.getValue()
        val selected = prefs.normalModeColor.getValue().takeIf { it in schemes }
            ?: (if ("default" in schemes) "default" else schemes.keys.firstOrNull())
        val presetSchemes = ColorPickerOptions.entries(schemes, followsSystem)
        val currentIndex = presetSchemes.indexOfFirst { selected != null && selected in it.ids }
        val isNewLayout = prefs.selectedTheme.getValue() == "iflytek.trime"
        return AlertDialog
            .Builder(context, R.style.ThemeOverlay_SettingsPlatformDialog)
            .apply {
                setTitle(R.string.normal_mode_color)
                if (presetSchemes.isEmpty()) {
                    setMessage(R.string.no_color_to_select)
                } else {
                    setSingleChoiceItems(
                        SettingsChoiceAdapter(
                            this.context,
                            presetSchemes.map { entry ->
                                val id = entry.primary
                                val nameRes = when {
                                    !followsSystem -> null
                                    isNewLayout && "default" in entry.ids -> R.string.keyboard_palette_default
                                    isNewLayout && id == "light_blue" -> R.string.keyboard_palette_blue
                                    isNewLayout && id == "light_green" -> R.string.keyboard_palette_green
                                    else -> null
                                }
                                if (nameRes != null) {
                                    context.getString(nameRes)
                                } else {
                                    schemes[id]?.get("name")?.takeIf(String::isNotBlank) ?: id
                                }
                            },
                        ),
                        currentIndex,
                    ) { dialog, which ->
                        scope.launch {
                            afterConfirm?.invoke()
                            if (which != currentIndex) {
                                ColorManager.setColorScheme(presetSchemes[which].primary)
                            }
                            dialog.dismiss()
                        }
                    }
                }
                setNegativeButton(android.R.string.cancel, null)
            }.create()
    }
}
