package com.mochigalbi.catchpopped.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Converts outside audio files (wav, m4a, mp3, … whatever Android can decode) into the
 * app's own format: 16 kHz mono 16-bit WAV, like [com.mochigalbi.catchpopped.recording.WavRecorder].
 */
object AudioImporter {

    private const val SAMPLE_RATE = 16_000
    private const val TIMEOUT_US = 10_000L

    /** Folder for files dropped in from outside the app (e.g. Android Studio's Device Explorer). */
    fun inbox(context: Context): File = File(context.filesDir, "inbox").apply { mkdirs() }

    /** Returns the duration of the written WAV in milliseconds. */
    fun convert(context: Context, uri: Uri, target: File): Long =
        decode(MediaExtractor().apply { setDataSource(context, uri, null) }, target)

    fun convert(source: File, target: File): Long =
        decode(MediaExtractor().apply { setDataSource(source.absolutePath) }, target)

    private fun decode(extractor: MediaExtractor, target: File): Long {
        try {
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("No audio track in this file.")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            val mono = ShortBuilder()
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                while (!outputDone) {
                    if (!inputDone) {
                        val index = codec.dequeueInputBuffer(TIMEOUT_US)
                        if (index >= 0) {
                            val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val out = codec.outputFormat
                        sampleRate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = out.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            out.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    } else if (index >= 0) {
                        val buffer = codec.getOutputBuffer(index)!!.order(ByteOrder.LITTLE_ENDIAN)
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        // Down-mix to mono by averaging the channels of each frame.
                        if (floatPcm) {
                            val samples = buffer.asFloatBuffer()
                            repeat(samples.remaining() / channels) {
                                var sum = 0f
                                repeat(channels) { sum += samples.get() }
                                mono.add((sum / channels * Short.MAX_VALUE).roundToInt())
                            }
                        } else {
                            val samples = buffer.asShortBuffer()
                            repeat(samples.remaining() / channels) {
                                var sum = 0
                                repeat(channels) { sum += samples.get() }
                                mono.add(sum / channels)
                            }
                        }
                        codec.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
            val samples = resample(mono.toArray(), sampleRate, SAMPLE_RATE)
            if (samples.isEmpty()) throw IOException("The audio file is empty.")
            WavFile.write(target, SAMPLE_RATE, samples)
            return samples.size * 1000L / SAMPLE_RATE
        } finally {
            extractor.release()
        }
    }

    /**
     * Linear interpolation. There is no anti-aliasing filter: speech energy is mostly below
     * the 8 kHz that 16 kHz audio keeps, which is what speech recognition needs.
     */
    private fun resample(input: ShortArray, from: Int, to: Int): ShortArray {
        if (from == to || input.isEmpty()) return input
        val last = input.size - 1
        val length = (input.size.toLong() * to / from).toInt()
        return ShortArray(length) { i ->
            val position = i.toDouble() * from / to
            val i0 = position.toInt().coerceAtMost(last)
            val i1 = (i0 + 1).coerceAtMost(last)
            val fraction = position - i0
            (input[i0] + (input[i1] - input[i0]) * fraction).roundToInt().toShort()
        }
    }

    /** Growable ShortArray, so a long file is not boxed sample by sample. */
    private class ShortBuilder {
        private var data = ShortArray(1 shl 16)
        private var size = 0

        fun add(value: Int) {
            if (size == data.size) data = data.copyOf(data.size * 2)
            data[size++] = value.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }

        fun toArray(): ShortArray = data.copyOf(size)
    }
}
