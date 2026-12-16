package com.mochigalbi.catchpopped.metrics

import android.content.ContentValues
import android.content.Context
import android.os.BatteryManager
import android.os.Debug
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Every transcription and document step, one CSV row each, in `files/runs.csv`.
 * Kept when ideas are deleted, so measurements from a whole session stay together.
 */
object RunLog {

    private const val FILE_NAME = "runs.csv"

    private fun file(context: Context) = File(context.filesDir, FILE_NAME)

    suspend fun append(context: Context, run: Run) = withContext(Dispatchers.IO) {
        synchronized(this@RunLog) {
            val file = file(context)
            val header = if (file.length() == 0L) RunCsv.HEADER + "\n" else ""
            file.appendText(header + RunCsv.row(run) + "\n")
        }
    }

    /** Number of logged steps. */
    suspend fun count(context: Context): Int = withContext(Dispatchers.IO) {
        synchronized(this@RunLog) {
            val file = file(context)
            if (!file.exists()) 0 else file.useLines { lines -> lines.count { it.isNotBlank() } - 1 }
                .coerceAtLeast(0)
        }
    }

    /** Copies the log to Downloads and returns the file name, or null if it could not be saved. */
    suspend fun saveToDownloads(context: Context): String? = withContext(Dispatchers.IO) {
        val name = "catchpopped-runs-" +
            SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".csv"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/csv")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: return@withContext null
        val copied = runCatching {
            synchronized(this@RunLog) {
                val out = resolver.openOutputStream(uri) ?: error("No output stream")
                out.use { stream -> file(context).inputStream().use { it.copyTo(stream) } }
            }
        }.isSuccess
        if (copied) name else {
            resolver.delete(uri, null, null)
            null
        }
    }
}

/**
 * Measures one processing step: wall time, peak memory and battery charge used.
 *
 * Memory is the process PSS, sampled once a second; GPU memory may not be counted in full.
 * The battery counter is coarse and device dependent, so short steps often read 0, and it
 * says nothing while charging (left empty then).
 */
class StepMeter(context: Context) {

    private val battery = context.getSystemService(BatteryManager::class.java)

    var totalMs = 0L
        private set
    var peakPssKb: Long? = null
        private set
    var batteryUah: Long? = null
        private set
    var charging = false
        private set

    suspend fun <T> measure(block: suspend () -> T): T = coroutineScope {
        val peak = AtomicLong(withContext(Dispatchers.IO) { Debug.getPss() })
        val chargeAtStart = charge()
        charging = battery?.isCharging == true
        val startedAt = SystemClock.elapsedRealtime()
        val sampler = launch(Dispatchers.IO) {
            while (isActive) {
                delay(SAMPLE_INTERVAL_MS)
                val pss = Debug.getPss()
                peak.accumulateAndGet(pss) { a, b -> maxOf(a, b) }
            }
        }
        try {
            block()
        } finally {
            sampler.cancel()
            totalMs = SystemClock.elapsedRealtime() - startedAt
            val last = withContext(NonCancellable + Dispatchers.IO) { Debug.getPss() }
            peakPssKb = peak.accumulateAndGet(last) { a, b -> maxOf(a, b) }.takeIf { it > 0 }
            charging = charging || battery?.isCharging == true
            val chargeAtEnd = charge()
            batteryUah = if (chargeAtStart != null && chargeAtEnd != null && !charging) {
                (chargeAtStart - chargeAtEnd).coerceAtLeast(0)
            } else {
                null
            }
        }
    }

    /** Copies the measured values into [run]. */
    fun fill(run: Run, startedAt: Long): Run = run.copy(
        startedAt = startedAt,
        totalMs = totalMs,
        peakPssKb = peakPssKb,
        batteryUah = batteryUah,
        charging = charging,
    )

    /** Remaining charge in µAh, or null where the device does not report it. */
    private fun charge(): Long? =
        battery?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.takeIf { it > 0 }

    private companion object {
        const val SAMPLE_INTERVAL_MS = 1000L
    }
}
