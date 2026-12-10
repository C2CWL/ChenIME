/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.c2cwl.chenime.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class VoiceSettingsActivity : AppCompatActivity() {
    private val models by lazy { VoiceModels(this) }
    private lateinit var content: LinearLayout
    private lateinit var body: LinearLayout
    private lateinit var status: TextView
    private var operation: Job? = null
    private var importing: VoiceModel? = null

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val model = importing
        importing = null
        if (model != null && uri != null) runOperation { progress -> models.import(model, uri, progress) }
    }

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        status.setText(if (granted) R.string.offline_voice_permission_ready else R.string.offline_voice_permission)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        importing = VoiceModel.entries.firstOrNull { it.chunkMs == savedInstanceState?.getInt("import_chunk") }
        title = getString(R.string.offline_voice_title)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        setContentView(ScrollView(this).apply { addView(content) })
        val heading = TextView(this).apply {
            setText(R.string.offline_voice_title)
            textSize = 24f
        }
        content.addView(heading)
        content.addView(
            TextView(this).apply {
                setText(if (models.hasRuntime()) R.string.offline_voice_info else R.string.offline_voice_runtime_needed)
            },
        )
        content.addView(
            button(R.string.offline_voice_permission_button) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    status.setText(R.string.offline_voice_permission_ready)
                } else {
                    askMic.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
        )
        status = TextView(this)
        content.addView(status)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(body)
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        importing?.let { outState.putInt("import_chunk", it.chunkMs) }
        super.onSaveInstanceState(outState)
    }

    private fun refresh() {
        body.removeAllViews()
        for (model in VoiceModel.entries) {
            val available = models.installed(model)
            val row = LinearLayout(this)
            val name = getString(
                when (model) {
                    VoiceModel.Fast -> R.string.offline_voice_fast
                    VoiceModel.Balanced -> R.string.offline_voice_balanced
                    VoiceModel.Accurate -> R.string.offline_voice_accurate
                },
            )
            body.addView(
                TextView(this).apply {
                    text = if (models.selected == model) getString(R.string.offline_voice_selected, name) else name
                    textSize = 17f
                },
            )
            fun add(id: Int, action: () -> Unit) {
                row.addView(button(id, action), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            if (available) {
                add(R.string.offline_voice_select) {
                    models.selected = model
                    refresh()
                }
                add(R.string.offline_voice_delete) {
                    AlertDialog.Builder(this)
                        .setMessage(R.string.offline_voice_delete_confirm)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(android.R.string.ok) { _, _ -> runOperation { models.delete(model) } }
                        .show()
                }
            } else {
                add(R.string.offline_voice_download) {
                    runOperation { progress -> models.download(model, progress) }
                }
                add(R.string.offline_voice_import) {
                    importing = model
                    picker.launch(arrayOf("*/*"))
                }
            }
            body.addView(row)
        }
        val silence = TextView(this)
        fun showSilence(value: Int) {
            silence.text = getString(R.string.offline_voice_silence, value)
        }
        showSilence(models.silenceMs)
        body.addView(silence)
        body.addView(
            SeekBar(this).apply {
                max = 45
                progress = (models.silenceMs - 500) / 100
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) = showSilence(500 + value * 100)
                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) {
                        models.silenceMs = 500 + bar.progress * 100
                    }
                })
            },
        )
        body.addView(
            button(R.string.offline_voice_hotwords) {
                val input = AppCompatEditText(this).apply {
                    setText(models.hotwords)
                    hint = getString(R.string.offline_voice_hotwords_hint)
                    minLines = 4
                }
                AlertDialog.Builder(this)
                    .setTitle(R.string.offline_voice_hotwords)
                    .setView(input)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        models.hotwords = input.text?.toString().orEmpty()
                    }
                    .show()
            },
        )
    }

    private fun runOperation(action: suspend ((Int) -> Unit) -> Unit) {
        if (operation?.isActive == true) return
        operation = lifecycleScope.launch {
            status.setText(R.string.offline_voice_working)
            try {
                withContext(Dispatchers.IO) {
                    action { progress ->
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) status.text = getString(R.string.offline_voice_progress, progress)
                        }
                    }
                }
                status.setText(R.string.offline_voice_done)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status.setText(R.string.offline_voice_model_error)
            } finally {
                if (!isFinishing && !isDestroyed) refresh()
            }
        }
    }

    private fun button(label: Int, action: () -> Unit) = AppCompatButton(this).apply {
        setText(label)
        setOnClickListener { if (operation?.isActive != true) action() }
    }

    companion object {
        fun open(context: Context) {
            context.startActivity(
                Intent(context, VoiceSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
