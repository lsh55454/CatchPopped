package com.mochigalbi.catchpopped.metrics

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Step { TRANSCRIBE, DOCUMENT, MERGE }

/**
 * One processing step, as written to one row of the run log. The step fills in what only it
 * knows (model, input, sizes); [StepMeter] fills in time, memory and battery.
 */
data class Run(
    val ideaId: Long,
    val step: Step,
    val model: String,
    val backend: String,
    /** "denoised", "original", "transcript" or "N notes". */
    val input: String,
    /** Length of the recording (sum of the notes for a merge). */
    val audioMs: Long,
    /** Speech left after silences are cut; transcription only. */
    val speechMs: Long? = null,
    /** Model load time, part of [totalMs]. */
    val loadMs: Long? = null,
    val inputChars: Int = 0,
    val outputChars: Int? = null,
    val startedAt: Long = 0,
    val totalMs: Long = 0,
    val peakPssKb: Long? = null,
    /** Battery charge used; null when unknown or while charging. */
    val batteryUah: Long? = null,
    val charging: Boolean = false,
    /** Null when the step succeeded. */
    val error: String? = null,
)

/** CSV form of [Run]: plain units (s, MB, mAh) for a spreadsheet, '.' as decimal mark. */
object RunCsv {

    val HEADER = listOf(
        "time", "idea_id", "step", "model", "backend", "input",
        "audio_s", "speech_s", "load_s", "total_s", "rtf",
        "input_chars", "output_chars", "peak_pss_mb", "battery_mah", "charging",
        "result", "error",
    ).joinToString(",")

    fun row(run: Run): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(run.startedAt))
        // Real-time factor: processing time per second of recording. Only meaningful for STT.
        val rtf = if (run.step == Step.TRANSCRIBE && run.audioMs > 0) {
            decimal(run.totalMs.toDouble() / run.audioMs)
        } else {
            ""
        }
        return listOf(
            time,
            run.ideaId.toString(),
            run.step.name.lowercase(Locale.US),
            run.model,
            run.backend,
            run.input,
            seconds(run.audioMs),
            run.speechMs?.let(::seconds).orEmpty(),
            run.loadMs?.let(::seconds).orEmpty(),
            seconds(run.totalMs),
            rtf,
            run.inputChars.toString(),
            run.outputChars?.toString().orEmpty(),
            run.peakPssKb?.let { decimal(it / 1024.0, digits = 0) }.orEmpty(),
            run.batteryUah?.let { decimal(it / 1000.0, digits = 1) }.orEmpty(),
            run.charging.toString(),
            if (run.error == null) "ok" else "failed",
            run.error.orEmpty(),
        ).joinToString(",") { field(it) }
    }

    private fun seconds(ms: Long): String = decimal(ms / 1000.0)

    private fun decimal(value: Double, digits: Int = 2): String =
        String.format(Locale.US, "%.${digits}f", value)

    /** Quotes a field that holds a comma, quote or line break. */
    private fun field(text: String): String =
        if (text.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + text.replace("\"", "\"\"") + "\""
        } else {
            text
        }
}
