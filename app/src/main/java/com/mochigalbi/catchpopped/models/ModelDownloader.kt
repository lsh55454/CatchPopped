package com.mochigalbi.catchpopped.models

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class RemoteModel(
    val fileName: String,
    val url: String,
    val sizeMB: Int,
    val label: String,
)

object ModelDownloader {

    val whisperModels = listOf(
        RemoteModel(
            fileName = "ggml-large-v3-turbo-q5_0.bin",
            url = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo-q5_0.bin",
            sizeMB = 547,
            label = "large-v3-turbo-q5_0",
        ),
    )

    suspend fun download(
        context: Context,
        model: RemoteModel,
        onProgress: (downloadedMB: Int, totalMB: Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = ModelFiles.dir(context)
        val target = File(dir, model.fileName)
        val temp = File(dir, "${model.fileName}.part")
        try {
            val connection = openFollowingRedirects(model.url)
            try {
                val totalBytes = connection.contentLengthLong.takeIf { it > 0 }
                val totalMB = if (totalBytes != null) (totalBytes / (1 shl 20)).toInt() else model.sizeMB
                connection.inputStream.use { input ->
                    temp.outputStream().use { output ->
                        val buffer = ByteArray(1 shl 16)
                        var copied = 0L
                        while (true) {
                            ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            onProgress((copied / (1 shl 20)).toInt(), totalMB)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) throw IOException("Could not save the model file.")
            target
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun openFollowingRedirects(urlString: String): HttpURLConnection {
        var url = URL(urlString)
        var redirects = 0
        while (true) {
            val connection = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 60_000
            }
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                    ?: throw IOException("Redirect with no Location header")
                connection.disconnect()
                if (++redirects > 5) throw IOException("Too many redirects")
                url = URL(url, location)
            } else if (code == HttpURLConnection.HTTP_OK) {
                return connection
            } else {
                connection.disconnect()
                throw IOException("HTTP $code")
            }
        }
    }
}
