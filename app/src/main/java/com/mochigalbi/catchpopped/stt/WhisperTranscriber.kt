package com.mochigalbi.catchpopped.stt

import android.os.SystemClock
import com.mochigalbi.catchpopped.audio.Chunk
import com.mochigalbi.catchpopped.audio.Chunker
import com.mochigalbi.catchpopped.audio.WavFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/** JNI bridge to whisper.cpp (app/src/main/cpp). */
internal object WhisperNative {
    /** False until the native library is part of the build (needs the NDK). */
    val loaded: Boolean by lazy {
        runCatching { System.loadLibrary("catchpopped_whisper") }.isSuccess
    }

    /** Returns a context handle, or 0 if the model could not be loaded. */
    external fun init(modelPath: String): Long

    /** Returns UTF-8 text, or null if whisper failed. [language] is "ko", "en" or "auto". */
    external fun transcribe(context: Long, samples: FloatArray, language: String, threads: Int): ByteArray?

    external fun free(context: Long)
}

/**
 * whisper.cpp on the phone. Silences are dropped ([Chunker]) because whisper invents text
 * there; the speech pieces are packed into windows that fit its 30 s input.
 */
class WhisperTranscriber(
    private val model: File,
    private val language: String = "ko",
    val threads: Int = 4,
    /** Called with the windows done and the total, before the first and after each one. */
    private val onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
) : Transcriber {

    /** Speech left after silences are cut, from the last run. For the run log. */
    var speechMs: Long? = null
        private set

    /** Model load time of the last run. For the run log. */
    var loadMs: Long? = null
        private set

    override suspend fun transcribe(wav: File): String = withContext(Dispatchers.Default) {
        if (!WhisperNative.loaded) {
            throw TranscriptionException("This build has no Whisper engine (needs the NDK build).")
        }
        if (!model.isFile) throw TranscriptionException("Whisper model file not found: ${model.name}")

        val audio = WavFile.read(wav)
        if (audio.sampleRate != SAMPLE_RATE) {
            throw TranscriptionException("Whisper needs 16 kHz audio (got ${audio.sampleRate} Hz).")
        }
        val chunks = Chunker.split(audio.samples, audio.sampleRate)
        speechMs = chunks.sumOf { it.length.toLong() } * 1000 / SAMPLE_RATE
        if (chunks.isEmpty()) return@withContext ""

        val loadStartedAt = SystemClock.elapsedRealtime()
        val handle = WhisperNative.init(model.absolutePath)
        loadMs = SystemClock.elapsedRealtime() - loadStartedAt
        if (handle == 0L) throw TranscriptionException("Could not load the Whisper model: ${model.name}")
        try {
            val pieces = mutableListOf<String>()
            val windows = windows(chunks)
            onProgress(0, windows.size)
            for ((index, window) in windows.withIndex()) {
                ensureActive()
                val bytes = WhisperNative.transcribe(handle, join(audio.samples, window), language, threads)
                    ?: throw TranscriptionException("Whisper failed while transcribing.")
                pieces += String(bytes, Charsets.UTF_8).trim()
                onProgress(index + 1, windows.size)
            }
            pieces.filter { it.isNotEmpty() }.joinToString("\n")
        } finally {
            WhisperNative.free(handle)
        }
    }

    /** Whisper computes a full 30 s window even for short input, so pieces are packed. */
    private fun windows(chunks: List<Chunk>): List<List<Chunk>> {
        val windows = mutableListOf<MutableList<Chunk>>()
        var size = 0
        for (chunk in chunks) {
            val current = windows.lastOrNull()
            if (current == null || size + GAP_SAMPLES + chunk.length > MAX_WINDOW_SAMPLES) {
                windows += mutableListOf(chunk)
                size = chunk.length
            } else {
                current += chunk
                size += GAP_SAMPLES + chunk.length
            }
        }
        return windows
    }

    /** Joins pieces with a short silence between them, as float samples in [-1, 1]. */
    private fun join(samples: ShortArray, window: List<Chunk>): FloatArray {
        val length = window.sumOf { it.length } + GAP_SAMPLES * (window.size - 1)
        // whisper skips input shorter than 1 s, so short input is padded with silence.
        val output = FloatArray(maxOf(length, MIN_SAMPLES))
        var position = 0
        for ((index, chunk) in window.withIndex()) {
            if (index > 0) position += GAP_SAMPLES
            for (i in chunk.start until chunk.end) output[position++] = samples[i] / 32768f
        }
        return output
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val MIN_SAMPLES = SAMPLE_RATE * 11 / 10
        const val GAP_SAMPLES = SAMPLE_RATE * 3 / 10
        const val MAX_WINDOW_SAMPLES = SAMPLE_RATE * 28
    }
}
