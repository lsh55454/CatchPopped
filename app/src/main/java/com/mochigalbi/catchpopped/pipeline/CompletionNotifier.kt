package com.mochigalbi.catchpopped.pipeline

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.mochigalbi.catchpopped.MainActivity
import com.mochigalbi.catchpopped.data.Idea

object CompletionNotifier {

    private const val CHANNEL_ID = "completion"
    private const val BASE_NOTIFICATION_ID = 1000

    fun notify(context: Context, idea: Idea) {
        val oneLiner = extractOneLiner(idea.documentMd) ?: return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Idea ready", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(idea.title)
            .setContentText(oneLiner)
            .setStyle(NotificationCompat.BigTextStyle().bigText(oneLiner))
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    idea.id.toInt(),
                    Intent(context, MainActivity::class.java)
                        .setAction(MainActivity.ACTION_VIEW_IDEA)
                        .putExtra(EXTRA_IDEA_ID, idea.id),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .build()
        manager.notify(BASE_NOTIFICATION_ID + (idea.id % 10_000).toInt(), notification)
    }

    private fun extractOneLiner(documentMd: String?): String? {
        if (documentMd == null) return null
        val lines = documentMd.lines()
        val start = lines.indexOfFirst { it.trim().equals("## One-liner", ignoreCase = true) }
        if (start < 0) return null
        val content = lines.drop(start + 1)
            .takeWhile { !it.startsWith("## ") }
            .joinToString(" ") { it.removePrefix("- ").trim() }
            .trim()
        return content.ifEmpty { null }
    }

    const val EXTRA_IDEA_ID = "idea_id"
}
