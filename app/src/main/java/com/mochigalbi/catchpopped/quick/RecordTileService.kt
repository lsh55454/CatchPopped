package com.mochigalbi.catchpopped.quick

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import com.mochigalbi.catchpopped.MainActivity

/** Quick settings tile: one tap opens the record screen. */
class RecordTileService : TileService() {

    override fun onClick() {
        // On the lock screen, ask to unlock first; the idea list must not show while locked.
        if (isLocked) unlockAndRun { openRecorder() } else openRecorder()
    }

    private fun openRecorder() {
        val intent = Intent(this, MainActivity::class.java)
            .setAction(MainActivity.ACTION_RECORD)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
