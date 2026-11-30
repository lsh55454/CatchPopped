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

    /** Quick launch while the app is already running (delivered here because of singleTask). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (wantsRecording(intent)) recordRequests.value++
    }

    /** Shortcut/tile action, `catchpopped://record`, or a launch by Bixby (if enabled). */
    private fun wantsRecording(intent: Intent?): Boolean {
        if (intent == null) return false
        if (intent.action == ACTION_RECORD) return true
        val data = intent.data
        if (data != null && data.scheme == "catchpopped" && data.host == "record") return true
        if (intent.action != Intent.ACTION_MAIN || !intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            return false
        }
        // The package that opened the app, e.g. the home screen launcher or Bixby.
        val source = referrer?.host
        val settings = AppSettings.get(this)
        settings.lastLaunchSource.value = source ?: "알 수 없음"
        return settings.bixbyRecord.value && source != null && source.startsWith(BIXBY_PACKAGE_PREFIX)
    }

    companion object {
        const val ACTION_RECORD = "com.mochigalbi.catchpopped.action.RECORD"

        /** Unverified guess; check "마지막 실행 경로" in the settings after opening via Bixby. */
        private const val BIXBY_PACKAGE_PREFIX = "com.samsung.android.bixby"
    }
}
