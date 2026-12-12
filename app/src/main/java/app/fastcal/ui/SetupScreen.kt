package app.fastcal.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.fastcal.data.AuthException
import app.fastcal.data.Repo
import kotlinx.coroutines.launch
import java.io.IOException

@Composable
fun SetupScreen(repo: Repo) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val links = LocalUriHandler.current

    fun connect() {
        busy = true
        error = null
        scope.launch {
            try {
                repo.signIn(email.trim(), password.filterNot(Char::isWhitespace))
            } catch (_: AuthException) {
                error = "Fastmail didn't accept that. Use your full email address and an app password, " +
                    "not your normal login password."
            } catch (e: IOException) {
                error = "Couldn't reach Fastmail: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Connect Fastmail", style = MaterialTheme.typography.headlineMedium)
            Text(
                "FastCal signs in with an app password. In Fastmail, go to Settings → Privacy & Security → " +
                    "Manage app passwords and access → New app password, and give it access to calendars (CalDAV).",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { links.openUri("https://app.fastmail.com/settings/security") }) { Text("Open Fastmail settings") }
            OutlinedTextField(
                email, { email = it }, Modifier.fillMaxWidth(), label = { Text("Email address") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            )
            OutlinedTextField(
                password, { password = it }, Modifier.fillMaxWidth(), label = { Text("App password") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                ::connect, Modifier.fillMaxWidth(),
                enabled = !busy && email.isNotBlank() && password.isNotBlank(),
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Connect")
            }
            Text(
                "Your password is stored encrypted on this device and only ever sent to Fastmail. FastCal can add events, but never changes or deletes existing ones.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
