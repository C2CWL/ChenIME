/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import android.annotation.SuppressLint
import android.icu.text.Transliterator
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import androidx.annotation.RequiresApi
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.osfans.trime.data.opencc.OpenCCDictManager
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** All native calls and microphone access are serialized on the voice worker. */
internal class VoiceRecognizer {
    private var cached: OnlineRecognizer? = null
    private var cacheKey: Triple<File, Int, Boolean>? = null
    private val textConverter by lazy { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) IcuConverter() else null }

    @RequiresApi(Build.VERSION_CODES.Q)
    private class IcuConverter {
        private val icu = Transliterator.getInstance("Traditional-Simplified")

        fun convert(text: String): String = icu.transliterate(text)
    }

    private fun simplified(text: String): String {
        if (text.isEmpty()) return text
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            textConverter?.convert(text) ?: text
        } else {
            OpenCCDictManager.convertLine(text, "t2s.json")
        }
    }

    fun warm(model: File, silenceMs: Int, withHotwords: Boolean): OnlineRecognizer {
        val key = Triple(model, silenceMs, withHotwords)
        cached?.let { if (cacheKey == key && File(model, "verified").isFile) return it }
        clear()
        check(File(model, "verified").isFile)
        val recognizer = OnlineRecognizer(
            config = OnlineRecognizerConfig(
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = File(model, "encoder.int8.onnx").path,
                        decoder = File(model, "decoder.onnx").path,
                        joiner = File(model, "joiner.int8.onnx").path,
                    ),
                    modelType = "zipformer2",
                    tokens = File(model, "tokens.txt").path,
                    modelingUnit = "bpe",
                    bpeVocab = File(model, "bpe.vocab").path,
                    numThreads = 2,
                ),
                endpointConfig = EndpointConfig(
                    rule1 = EndpointRule(false, 8f, 0f),
                    rule2 = EndpointRule(true, silenceMs / 1000f, 0f),
                    rule3 = EndpointRule(false, 0f, 120f),
                ),
                decodingMethod = if (withHotwords) "modified_beam_search" else "greedy_search",
            ),
        )
        cacheKey = key
        cached = recognizer
        return recognizer
    }

    fun clear() {
        cached?.release()
        cached = null
        cacheKey = null
    }

    @SuppressLint("MissingPermission") // IME checks runtime microphone permission before starting.
    fun record(
        model: File,
        chunkMs: Int,
        silenceMs: Int,
        words: String,
        cancelled: AtomicBoolean,
        stop: AtomicBoolean,
        ready: () -> Unit,
        partial: (String) -> Unit,
    ): String {
        val phrases = VoiceText.hotwords(words)
        val recognizer = warm(model, silenceMs, phrases.isNotEmpty())
        if (cancelled.get() || stop.get()) return ""
        val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0)
        val mic = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minimum, SAMPLE_RATE / 5 * 2),
        )
        val pcm = ShortArray(SAMPLE_RATE / 20)
        val samples = FloatArray(pcm.size)
        try {
            check(mic.state == AudioRecord.STATE_INITIALIZED)
            if (cancelled.get() || stop.get()) return ""
            val stream = recognizer.createStream(phrases)
            try {
                mic.startRecording()
                check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                ready()
                var last = ""
                var accepted = 0
                while (!cancelled.get() && !stop.get() && accepted < SAMPLE_RATE * 120) {
                    val read = mic.read(pcm, 0, pcm.size)
                    check(read > 0)
                    accepted += read
                    for (i in 0 until read) samples[i] = pcm[i] / 32768f
                    stream.acceptWaveform(if (read == samples.size) samples else samples.copyOf(read), SAMPLE_RATE)
                    var decoded = false
                    while (!cancelled.get() && recognizer.isReady(stream)) {
                        recognizer.decode(stream)
                        decoded = true
                    }
                    if (cancelled.get()) return ""
                    if (!decoded) continue
                    val result = recognizer.getResult(stream).text
                    if (result != last) {
                        last = result
                        partial(VoiceText.normalize(simplified(result)))
                    }
                    if (recognizer.isEndpoint(stream)) break
                }
                mic.stop()
                if (cancelled.get() || accepted == 0) return ""
                // A short tail gives the transducer enough context to decode the last syllable.
                stream.acceptWaveform(FloatArray(SAMPLE_RATE * (chunkMs + 200) / 1000), SAMPLE_RATE)
                stream.inputFinished()
                while (!cancelled.get() && recognizer.isReady(stream)) recognizer.decode(stream)
                if (cancelled.get()) return ""
                return VoiceText.normalize(simplified(recognizer.getResult(stream).text), final = true)
            } finally {
                stream.release()
            }
        } finally {
            pcm.fill(0)
            samples.fill(0f)
            mic.release()
        }
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
    }
}
