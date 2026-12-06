// SPDX-FileCopyrightText: 2026 Chen IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ui.main.settings

import android.content.Context
import android.os.Build
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.c2cwl.chenime.R

internal fun Context.promptForBackupPassword(
    title: Int,
    message: Int,
    newPassword: Boolean,
    onPassword: (CharArray) -> Unit,
) {
    val dp = resources.displayMetrics.density
    val content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((24 * dp).toInt(), (8 * dp).toInt(), (24 * dp).toInt(), 0)
    }
    content.addView(TextView(this).apply { setText(message) })
    fun field(hint: Int) = EditText(this).apply {
        setHint(hint)
        isSingleLine = true
        isSaveEnabled = false
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        if (Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        filters = arrayOf(InputFilter.LengthFilter(1024))
        content.addView(this)
    }
    val password = field(R.string.backup_enter_password)
    val repeated = if (newPassword) field(R.string.backup_repeat_password) else null
    val dialog = AlertDialog.Builder(this)
        .setTitle(title)
        .setView(content)
        .setPositiveButton(android.R.string.ok, null)
        .setNegativeButton(android.R.string.cancel, null)
        .create()
    dialog.setOnDismissListener {
        password.text.clear()
        repeated?.text?.clear()
    }
    dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    dialog.show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val entered = password.text
        if (entered.all { it.isWhitespace() } || (newPassword && entered.length < 8)) {
            password.error = getString(
                if (newPassword) R.string.backup_password_min_length else R.string.backup_password_required,
            )
        } else if (repeated != null && !TextUtils.equals(entered, repeated.text)) {
            repeated.error = getString(R.string.backup_password_mismatch)
        } else {
            val secret = CharArray(entered.length)
            TextUtils.getChars(entered, 0, entered.length, secret, 0)
            dialog.dismiss()
            onPassword(secret)
        }
    }
}
