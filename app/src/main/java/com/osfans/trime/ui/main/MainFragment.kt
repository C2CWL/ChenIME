/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.fragment.app.activityViewModels
import androidx.navigation.fragment.findNavController
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import com.c2cwl.chenime.R
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.util.addCategory
import com.osfans.trime.util.navigateWithAnim
import com.osfans.trime.util.setup
import splitties.dimensions.dp
import splitties.resources.drawable

class MainFragment : PaddingPreferenceFragment() {
    private val viewModel: MainViewModel by activityViewModels()

    override fun onStart() {
        super.onStart()
        viewModel.enableTopOptionsMenu()
    }

    override fun onStop() {
        viewModel.disableTopOptionsMenu()
        super.onStop()
    }

    private fun PreferenceGroup.addDestinationPreference(
        @StringRes title: Int,
        @DrawableRes icon: Int,
        @ColorRes badge: Int,
        route: NavigationRoute,
    ) {
        val preference = Preference(context)
        preference.setup(context.getString(title)) {
            findNavController().navigateWithAnim(route)
        }
        val size = context.dp(28)
        val background = GradientDrawable().apply {
            setSize(size, size)
            cornerRadius = context.dp(8).toFloat()
            setColor(ContextCompat.getColor(context, badge))
        }
        val glyph = requireNotNull(context.drawable(icon)).mutate().apply { setTint(Color.WHITE) }
        val inset = context.dp(2)
        preference.icon = LayerDrawable(arrayOf(background, glyph)).apply {
            setLayerInset(1, inset, inset, inset, inset)
        }
        preference.isIconSpaceReserved = true
        addPreference(preference)
    }

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            addCategory(R.string.settings_section_rime) {
                isIconSpaceReserved = false
                addDestinationPreference(
                    R.string.schemata,
                    R.drawable.ic_round_view_list_24,
                    R.color.settings_badge_blue,
                    NavigationRoute.SchemaList,
                )
                addDestinationPreference(
                    R.string.user_dictionary,
                    R.drawable.ic_baseline_book_24,
                    R.color.settings_badge_green,
                    NavigationRoute.UserDict,
                )
                addDestinationPreference(
                    R.string.settings_rime_profile,
                    R.drawable.ic_baseline_snippet_folder_24,
                    R.color.settings_badge_orange,
                    NavigationRoute.Profile,
                )
            }
            addCategory(R.string.settings_section_keyboard_app) {
                isIconSpaceReserved = false
                addDestinationPreference(
                    R.string.general,
                    R.drawable.ic_baseline_tune_24,
                    R.color.settings_badge_teal,
                    NavigationRoute.General,
                )
                addDestinationPreference(
                    R.string.virtual_keyboard,
                    R.drawable.ic_baseline_keyboard_24,
                    R.color.settings_badge_blue,
                    NavigationRoute.VirtualKeyboard,
                )
                addDestinationPreference(
                    R.string.candidates_window,
                    R.drawable.ic_baseline_list_alt_24,
                    R.color.settings_badge_violet,
                    NavigationRoute.CandidatesWindow,
                )
                addDestinationPreference(
                    R.string.theme,
                    R.drawable.ic_baseline_color_lens_24,
                    R.color.settings_badge_pink,
                    NavigationRoute.Theme,
                )
                addDestinationPreference(
                    R.string.clipboard,
                    R.drawable.ic_clipboard_24,
                    R.color.settings_badge_orange,
                    NavigationRoute.Clipboard,
                )
                addDestinationPreference(
                    R.string.advanced,
                    R.drawable.ic_baseline_more_horiz_24,
                    R.color.settings_badge_slate,
                    NavigationRoute.Advanced,
                )
            }
        }
    }
}
