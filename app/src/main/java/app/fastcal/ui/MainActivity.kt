package app.fastcal.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import app.fastcal.data.Repo
import app.fastcal.data.SyncWorker
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** A day to show, and whether to start adding an event on it. */
data class Request(val day: LocalDate, val create: Boolean = false)

class MainActivity : ComponentActivity() {
    /** What a tap on the widget asked for, until the screen has acted on it. */
    private val request = MutableStateFlow<Request?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) request.value = requestOf(intent)
        SyncWorker.schedule(this)
        val repo = Repo.get(this)
        setContent {
            AppTheme {
                val state by repo.state.collectAsState()
                if (state.email == null) SetupScreen(repo)
                else {
                    val request by request.collectAsState()
                    CalendarScreen(repo, state, request, onRequestDone = { this.request.value = null })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        request.value = requestOf(intent)
    }

    private fun requestOf(intent: Intent): Request? = try {
        intent.data?.let { uri -> uri.lastPathSegment?.let { Request(LocalDate.parse(it), uri.host == "new") } }
    } catch (_: DateTimeParseException) {
        null
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context),
        content = content,
    )
}
