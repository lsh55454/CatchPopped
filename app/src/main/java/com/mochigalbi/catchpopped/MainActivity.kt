package com.mochigalbi.catchpopped

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.mochigalbi.catchpopped.pipeline.IdeaProcessor
import com.mochigalbi.catchpopped.settings.AppSettings
import com.mochigalbi.catchpopped.ui.navigation.AppNavHost
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    /** Incremented each time something asks to start recording; the UI navigates on change. */
    private val recordRequests = MutableStateFlow(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Only on a fresh start: after rotation the restored screen is kept.
        if (savedInstanceState == null && wantsRecording(intent)) {
            recordRequests.value++
        }
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    // Keeps content clear of the status bar, navigation bar and keyboard.
                    Box(modifier = Modifier.safeDrawingPadding()) {
                        AppNavHost(recordRequests = recordRequests)
                    }
                }
            }
        }
    }

    /** Picks up audio files dropped into `files/inbox` while the app was away. */
    override fun onResume() {
        super.onResume()
        IdeaProcessor.get(this).importInbox()
    }

    /** Quick launch while the app is already running (delivered here because of singleTask). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (wantsRecording(intent)) recordRequests.value++
    }

    /** Shortcut/tile action, `catchpopped://record`, or a launch by Bixby (if enabled). */
    private fun wantsRecording(intent: Intent?): Boolean {
        if (intent == null) return false
        // The package that opened the app (home screen launcher, Bixby, ...), recorded for
        // every launch so the settings screen can show what Bixby really sends.
        val source = referrer?.host
        val settings = AppSettings.get(this)
        settings.lastLaunchSource.value = (source ?: "unknown") + " · " + (intent.action ?: "no action")

        if (intent.action == ACTION_RECORD) return true
        val data = intent.data
        if (data != null && data.scheme == "catchpopped" && data.host == "record") return true
        // Measured on the S21: Bixby opens the app as systemui with no action (so does the
        // recents screen, which is accepted); the app icon is the launcher with ACTION_MAIN.
        return source == BIXBY_SOURCE && intent.action == null
    }

    companion object {
        const val ACTION_RECORD = "com.mochigalbi.catchpopped.action.RECORD"

        /** What a Bixby launch reports as its referrer ("Last opened by" in the settings). */
        private const val BIXBY_SOURCE = "com.android.systemui"
    }
}
