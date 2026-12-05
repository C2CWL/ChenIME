/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.content.Context
import android.widget.ArrayAdapter
import com.c2cwl.chenime.R

/** Retain native single-choice semantics with a shared settings row. */
internal class SettingsChoiceAdapter(context: Context, choices: List<String>) :
    ArrayAdapter<String>(context, R.layout.settings_choice_row, android.R.id.text1, choices)
