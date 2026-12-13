package app.fastcal.ui

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.fastcal.BuildConfig
import app.fastcal.update.Update
import app.fastcal.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException

/** What the app knows about new versions while it's open. */
class UpdateState(private val updater: Updater, private val scope: CoroutineScope) {
    var available by mutableStateOf<Update?>(null)
        private set
    var dialog by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var downloading by mutableStateOf(false)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null

    /** The quiet daily check: says nothing unless there is an update. */
    fun checkQuietly() {
        if (busy || !updater.isDue()) return
        job = scope.launch { try { available = updater.check() } catch (_: IOException) { } }
    }

    fun checkNow() {
        open()
        run { available = updater.check() }
    }

    fun open() { dialog = true; error = null }

    fun close() { job?.cancel(); dialog = false }

    fun install(context: android.content.Context) {
        val update = available ?: return
        progress = 0f
        downloading = true
        run {
            try {
                updater.install(context, updater.download(update) { progress = it })
                dialog = false
            } catch (_: ActivityNotFoundException) {
                error = "This phone didn't open the installer. Use the browser instead."
            }
        }
    }

    private fun run(action: suspend () -> Unit) {
        job?.cancel()
        busy = true
        error = null
        job = scope.launch {
            try { action() } catch (e: IOException) { error = "That didn't work: ${e.message}" } finally {
                busy = false
                downloading = false
            }
        }
    }
}

@Composable
fun rememberUpdateState(): UpdateState {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    return remember { UpdateState(Updater(context), scope) }.also { LaunchedEffect(it) { it.checkQuietly() } }
}

@Composable
fun UpdateBanner(state: UpdateState) {
    val update = state.available ?: return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("FastCal ${update.version} is available", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton({ state.open() }) { Text("Update") }
        }
    }
}

@Composable
fun UpdateDialog(state: UpdateState) {
    if (!state.dialog) return
    val context = LocalContext.current
    val links = LocalUriHandler.current
    val update = state.available
    AlertDialog(
        { if (!state.busy) state.close() },
        title = {
            Text(when {
                update != null -> "FastCal ${update.version}"
                state.busy -> "Checking for updates"
                state.error != null -> "Couldn't check for updates"
                else -> "You're up to date"
            })
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                when {
                    state.downloading -> {
                        Text("Downloading…")
                        LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth())
                    }
                    state.busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    update != null -> {
                        if (update.notes.isNotEmpty()) Text(update.notes)
                        Text(
                            "You have ${BuildConfig.VERSION_NAME}. Android will ask you to confirm, and the first time to allow " +
                                "installing from FastCal. Your sign-in and widget stay as they are.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    state.error == null -> Text("FastCal ${BuildConfig.VERSION_NAME} is the newest version.")
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (!state.busy && (update != null || state.error != null)) TextButton({
                    links.openUri(update?.page ?: "https://github.com/mmongeo/fastcal/releases/latest")
                }) { Text("Open in browser") }
            }
        },
        confirmButton = {
            if (update != null && !state.busy) TextButton({ state.install(context) }) { Text("Update") }
            else if (!state.busy) TextButton({ state.close() }) { Text("OK") }
        },
        dismissButton = {
            if (state.busy || update != null) TextButton({ state.close() }) { Text(if (state.busy) "Cancel" else "Later") }
        },
    )
}
