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

class MainActivity : ComponentActivity() {
    /** Day requested by a tap on the widget, until the screen has jumped to it. */
    private val requestedDay = MutableStateFlow<LocalDate?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) requestedDay.value = dayOf(intent)
        SyncWorker.schedule(this)
        val repo = Repo.get(this)
        setContent {
            AppTheme {
                val state by repo.state.collectAsState()
                if (state.email == null) SetupScreen(repo)
                else {
                    val day by requestedDay.collectAsState()
                    CalendarScreen(repo, state, day, onDayShown = { requestedDay.value = null })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        requestedDay.value = dayOf(intent)
    }

    private fun dayOf(intent: Intent): LocalDate? = try {
        intent.data?.lastPathSegment?.let(LocalDate::parse)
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
