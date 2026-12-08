package com.mochigalbi.catchpopped.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.widget.Toast
import androidx.core.content.FileProvider
import com.mochigalbi.catchpopped.data.Idea
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PdfExporter {

    private const val PAGE_WIDTH = 595   // A4
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 48f
    private val CONTENT_WIDTH = PAGE_WIDTH - MARGIN * 2

    fun saveToDownloads(context: Context, idea: Idea) {
        val file = generate(context, idea)
        val fileName = file.name
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            Toast.makeText(context, "Saved to Downloads/$fileName", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "Could not save PDF", Toast.LENGTH_SHORT).show()
        }
    }

    fun shareAsPdf(context: Context, idea: Idea) {
        val file = generate(context, idea)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share PDF"))
    }

    private fun generate(context: Context, idea: Idea): File {
        val dir = File(context.cacheDir, "pdf").apply { mkdirs() }
        val file = File(dir, "${idea.title.take(40).replace(Regex("[^A-Za-z0-9 _-]"), "_")}.pdf")

        val doc = PdfDocument()
        val lines = parse(idea)
        val formatter = SimpleDateFormat("MMM d, yyyy HH:mm", Locale.ENGLISH)

        var pageNum = 0
        var page: PdfDocument.Page? = null
        var canvas: Canvas? = null
        var y = 0f

        fun ensurePage() {
            if (page == null || y > PAGE_HEIGHT - MARGIN) {
                page?.let { doc.finishPage(it) }
                pageNum++
                val info = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNum).create()
                page = doc.startPage(info)
                canvas = page!!.canvas
                y = MARGIN
            }
        }

        ensurePage()

        // Title
        val titlePaint = textPaint(18f, bold = true)
        y = drawWrapped(canvas!!, idea.title, titlePaint, MARGIN, y, CONTENT_WIDTH)
        y += 4f

        // Date
        val datePaint = textPaint(10f, color = 0xFF888888.toInt())
        canvas!!.drawText(formatter.format(Date(idea.createdAt)), MARGIN, y + 10f, datePaint)
        y += 20f

        // Document body
        val bodyPaint = textPaint(11f)
        val headingPaint = textPaint(13f, bold = true, color = 0xFF1a1a1a.toInt())
        val bulletPaint = textPaint(11f)

        for (line in lines) {
            ensurePage()
            when (line) {
                is PdfLine.Heading -> {
                    y += 14f
                    y = drawWrapped(canvas!!, line.text, headingPaint, MARGIN, y, CONTENT_WIDTH)
                    y += 4f
                }
                is PdfLine.Bullet -> {
                    val bulletIndent = 16f
                    canvas!!.drawText("•", MARGIN, y + 12f, bulletPaint)
                    y = drawWrapped(canvas!!, line.text, bodyPaint, MARGIN + bulletIndent, y, CONTENT_WIDTH - bulletIndent)
                    y += 2f
                }
                is PdfLine.Body -> {
                    y = drawWrapped(canvas!!, line.text, bodyPaint, MARGIN, y, CONTENT_WIDTH)
                    y += 2f
                }
                is PdfLine.Blank -> {
                    y += 8f
                }
            }

            if (y > PAGE_HEIGHT - MARGIN) {
                page?.let { doc.finishPage(it) }
                page = null
                canvas = null
                ensurePage()
            }
        }

        page?.let { doc.finishPage(it) }
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return file
    }

    private fun drawWrapped(canvas: Canvas, text: String, paint: TextPaint, x: Float, startY: Float, width: Float): Float {
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt())
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(2f, 1f)
            .build()
        canvas.save()
        canvas.translate(x, startY)
        layout.draw(canvas)
        canvas.restore()
        return startY + layout.height
    }

    private fun textPaint(size: Float, bold: Boolean = false, color: Int = 0xFF000000.toInt()): TextPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

    private sealed class PdfLine {
        data class Heading(val text: String) : PdfLine()
        data class Bullet(val text: String) : PdfLine()
        data class Body(val text: String) : PdfLine()
        data object Blank : PdfLine()
    }

    private fun parse(idea: Idea): List<PdfLine> {
        val md = idea.documentMd ?: return listOf(PdfLine.Body(idea.transcript))
        return md.lines().mapNotNull { line ->
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> PdfLine.Blank
                trimmed.startsWith("# ") -> null // title already drawn separately
                trimmed.startsWith("## ") -> PdfLine.Heading(trimmed.removePrefix("## ").trim())
                trimmed.startsWith("- ") -> PdfLine.Bullet(trimmed.removePrefix("- ").trim())
                trimmed.startsWith("* ") -> PdfLine.Bullet(trimmed.removePrefix("* ").trim())
                else -> PdfLine.Body(trimmed)
            }
        }
    }
}
