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
import com.mochigalbi.catchpopped.pipeline.CompletionNotifier
import com.mochigalbi.catchpopped.pipeline.DailyDigestScheduler
import com.mochigalbi.catchpopped.pipeline.IdeaProcessor
import com.mochigalbi.catchpopped.settings.AppSettings
import com.mochigalbi.catchpopped.ui.navigation.AppNavHost
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    /** Incremented each time something asks to start recording; the UI navigates on change. */
    private val recordRequests = MutableStateFlow(0)

    /** Set to an idea ID when a completion notification is tapped. */
    private val openIdeaId = MutableStateFlow(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        DailyDigestScheduler.rescheduleIfNeeded(this)
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.safeDrawingPadding()) {
                        AppNavHost(
                            recordRequests = recordRequests,
                            openIdeaId = openIdeaId,
                        )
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
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val ideaId = intent.getLongExtra(CompletionNotifier.EXTRA_IDEA_ID, 0L)
        if (intent.action == ACTION_VIEW_IDEA && ideaId > 0L) {
            openIdeaId.value = ideaId
            return
        }
        if (wantsRecording(intent)) recordRequests.value++
    }

    /** Shortcut/tile action, `catchpopped://record`, or a launch by Bixby (if enabled). */
    private fun wantsRecording(intent: Intent?): Boolean {
        if (intent == null) return false
        val source = referrer?.host
        val settings = AppSettings.get(this)
        settings.lastLaunchSource.value = (source ?: "unknown") + " · " + (intent.action ?: "no action")

        if (intent.action == ACTION_RECORD) return true
        val data = intent.data
        if (data != null && data.scheme == "catchpopped" && data.host == "record") return true
        return source == BIXBY_SOURCE && intent.action == null
    }

    companion object {
        const val ACTION_RECORD = "com.mochigalbi.catchpopped.action.RECORD"
        const val ACTION_VIEW_IDEA = "com.mochigalbi.catchpopped.action.VIEW_IDEA"
        private const val BIXBY_SOURCE = "com.android.systemui"
    }
}
