package app.fastcal.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.fastcal.reminders.Reminders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Whether this phone shows reminders, and a way to change it that also asks for permission. */
class ReminderSwitch(val on: Boolean, val undecided: Boolean, val toggle: (Boolean, () -> Unit) -> Unit) {
    fun toggle(on: Boolean) = toggle(on) {}
}

@Composable
fun rememberReminderSwitch(): ReminderSwitch {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var setting by remember { mutableStateOf(Reminders.enabled(context)) }
    var then by remember { mutableStateOf<() -> Unit>({}) }
    val apply by rememberUpdatedState { on: Boolean, done: () -> Unit ->
        scope.launch {
            withContext(Dispatchers.IO) { Reminders.setEnabled(context, on) }
            setting = on
            done()
        }
        Unit
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> apply(granted, then) }
    return ReminderSwitch(setting == true && Reminders.allowed(context), setting == null) { on, done ->
        if (on && !Reminders.allowed(context) && Build.VERSION.SDK_INT >= 33) {
            then = done
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            apply(on, done)
        }
    }
}

/** Minutes before the start, or for all-day events before midnight that morning. */
internal fun reminderChoices(allDay: Boolean): List<Int> =
    if (allDay) listOf(-9 * 60, 6 * 60, 15 * 60, 7 * 24 * 60 - 9 * 60) else listOf(0, 5, 10, 15, 30, 60, 120, 24 * 60, 7 * 24 * 60)

@Composable
internal fun reminderName(minutes: Int, allDay: Boolean): String {
    if (allDay) {
        val at = java.time.LocalDateTime.of(2000, 1, 31, 0, 0).minusMinutes(minutes.toLong())
        val days = 31 - (at.toLocalDate().toEpochDay() - java.time.LocalDate.of(2000, 1, 1).toEpochDay()).toInt() - 1
        val time = at.format(timeFormat())
        return when {
            days == 0 -> "On the day at $time"
            days == 1 -> "The day before at $time"
            days < 0 -> "${-days} days after at $time"
            else -> "$days days before at $time"
        }
    }
    fun n(count: Int, unit: String) = if (count == 1) "1 $unit" else "$count ${unit}s"
    val size = Math.abs(minutes)
    val length = when {
        size == 0 -> return "At the start"
        size % (7 * 24 * 60) == 0 -> n(size / (7 * 24 * 60), "week")
        size % (24 * 60) == 0 -> n(size / (24 * 60), "day")
        size % 60 == 0 -> n(size / 60, "hour")
        else -> n(size, "minute")
    }
    return if (minutes > 0) "$length before" else "$length after"
}
