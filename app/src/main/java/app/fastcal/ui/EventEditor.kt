package app.fastcal.ui

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.fastcal.R
import app.fastcal.data.Birthday
import app.fastcal.data.Draft
import app.fastcal.data.Repeat
import app.fastcal.data.Repo
import app.fastcal.data.Scope
import app.fastcal.data.State
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID

private enum class Picking { START_DATE, START_TIME, END_DATE, END_TIME, UNTIL, BIRTHDAY }

/** 9:00 on the day itself; see [reminderChoices]. */
private const val ON_THE_DAY = -9 * 60

/** An empty form for an hour from [at]. */
internal fun newDraft(at: LocalDateTime) =
    Draft("", "", "", "", "", false, at, at.plusHours(1))

/** Form for a new event, or for changing one if [edit] is set. [onClose] gets the day saved, or null if cancelled. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventEditor(
    state: State, initial: Draft, edit: Repo.Edit?, startAsBirthday: Boolean = false,
    onSave: suspend (Draft) -> Unit, onClose: (LocalDate?) -> Unit,
) {
    // Adding to a hidden calendar would make the event seem to vanish.
    val writable = state.calendars.filter { it.writable }
    val calendars = writable.filter { it.visible }.ifEmpty { writable }

    val uid = rememberSaveable { initial.uid.ifEmpty { UUID.randomUUID().toString() } }
    var title by rememberSaveable { mutableStateOf(initial.title) }
    var location by rememberSaveable { mutableStateOf(initial.location) }
    var notes by rememberSaveable { mutableStateOf(initial.notes) }
    var allDay by rememberSaveable { mutableStateOf(initial.allDay) }
    var start by rememberSaveable { mutableStateOf(initial.start) }
    var end by rememberSaveable { mutableStateOf(initial.end) }
    var repeat by rememberSaveable { mutableStateOf(initial.repeat.kind) }
    var until by rememberSaveable { mutableStateOf(initial.repeat.until) }
    var reminders by rememberSaveable { mutableStateOf(initial.reminders) }
    val today = remember { LocalDate.now() }
    var birthday by rememberSaveable { mutableStateOf(startAsBirthday) }
    var born by rememberSaveable { mutableStateOf(initial.start.toLocalDate()) }
    var yearKnown by rememberSaveable { mutableStateOf(false) }
    // Kept apart from the event's, as the choices differ.
    var birthdayReminders by rememberSaveable { mutableStateOf(listOf(ON_THE_DAY)) }
    var calendarUrl by rememberSaveable {
        mutableStateOf((calendars.find { it.url == state.lastUsedCalendar } ?: calendars.firstOrNull())?.url)
    }
    val calendar = calendars.find { it.url == calendarUrl } ?: calendars.firstOrNull()
    var picking by remember { mutableStateOf<Picking?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val validTimes = if (allDay) end.toLocalDate() >= start.toLocalDate() else end >= start
    val repeats = repeat != Repeat.Kind.NONE
    val validUntil = !repeats || repeat == Repeat.Kind.CUSTOM || until?.let { it >= start.toLocalDate() } != false
    val remind = rememberReminderSwitch()
    var offerReminders by remember { mutableStateOf<LocalDate?>(null) }

    fun moveStart(to: LocalDateTime) {
        end = to.plus(Duration.between(start, end)) // keep the length
        start = to
    }
    fun save() {
        val target = calendar
        if (target == null && edit == null) return
        saving = true
        error = null
        scope.launch {
            try {
                val draft = if (birthday) {
                    Birthday.draft(uid, target!!.url, title.trim(), notes.trim(), born, yearKnown, birthdayReminders, today)
                } else {
                    val rule = when (repeat) {
                        Repeat.Kind.NONE -> Repeat()
                        Repeat.Kind.CUSTOM -> initial.repeat
                        else -> Repeat(repeat, until)
                    }
                    Draft(
                        uid, if (edit == null) target!!.url else initial.calendarUrl, title.trim(), location.trim(),
                        notes.trim(), allDay, start, end, rule, reminders,
                    )
                }
                onSave(draft)
                val show = if (birthday) Birthday.next(born, today) else start.toLocalDate()
                if (draft.reminders.isNotEmpty() && remind.undecided) offerReminders = show else onClose(show)
            } catch (e: IOException) {
                error = "Not saved. ${e.message}"
            } finally {
                saving = false
            }
        }
    }

    BackHandler { if (!saving) onClose(null) }
    Scaffold(topBar = {
        TopAppBar(
            title = {
                Text(when { birthday -> "New birthday"; edit == null -> "New event"; edit.scope == Scope.ALL && repeats -> "Edit series"; else -> "Edit event" })
            },
            navigationIcon = {
                IconButton({ onClose(null) }, enabled = !saving) { Icon(painterResource(R.drawable.ic_close), "Cancel") }
            },
            actions = {
                Button(::save, Modifier.padding(end = 12.dp), enabled = !saving && (if (birthday) !yearKnown || born <= today else validTimes && validUntil) && (edit != null || calendar != null && title.isNotBlank())) {
                    if (saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Save")
                }
            },
        )
    }) { padding ->
        Column(
            Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val sentences = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
            if (edit == null) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(R.string.event, R.string.birthday).forEachIndexed { i, label ->
                    SegmentedButton(birthday == (i == 1), { birthday = i == 1 }, SegmentedButtonDefaults.itemShape(i, 2)) {
                        Text(stringResource(label))
                    }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            OutlinedTextField(
                title, { title = it }, Modifier.fillMaxWidth(), label = { Text(if (birthday) "Name" else "Title") }, singleLine = true,
                keyboardOptions = sentences,
            )
            if (birthday) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Date", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    TextButton({ picking = Picking.BIRTHDAY }) { Text(if (yearKnown) mediumDate(born) else dayAndMonth(born)) }
                }
                SwitchRow("Include birth year", yearKnown) { yearKnown = it }
                if (yearKnown && born > today) Text("Choose the date of birth.", color = MaterialTheme.colorScheme.error)
            } else {
                SwitchRow("All day", allDay) {
                    allDay = it
                    reminders = emptyList() // the choices differ
                }
                WhenRow("Starts", start, allDay, true, { picking = Picking.START_DATE }, { picking = Picking.START_TIME })
                WhenRow("Ends", end, allDay, validTimes, { picking = Picking.END_DATE }, { picking = Picking.END_TIME })
                if (!validTimes) Text("The event ends before it starts.", color = MaterialTheme.colorScheme.error)
                // A single occurrence of a series can't repeat by itself.
                if (edit == null || edit.scope == Scope.ALL || !edit.ofSeries) {
                    Choice("Repeat", repeatName(repeat), buildList {
                        Repeat.Kind.entries.forEach { kind ->
                            if (kind != Repeat.Kind.CUSTOM || initial.repeat.kind == kind) add(repeatName(kind) to { repeat = kind })
                        }
                    })
                    if (repeats && repeat != Repeat.Kind.CUSTOM) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Until", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        if (until != null) TextButton({ until = null }) { Text("Never") }
                        TextButton({ picking = Picking.UNTIL }) {
                            Text(until?.let { mediumDate(it) } ?: "Forever", color = if (validUntil) Color.Unspecified else MaterialTheme.colorScheme.error)
                        }
                    }
                    if (!validUntil) Text("It stops repeating before it starts.", color = MaterialTheme.colorScheme.error)
                }
            }
            if (birthday) ReminderRows(birthdayReminders, true) { birthdayReminders = it }
            else ReminderRows(reminders, allDay) { reminders = it }
            if (edit != null && edit.hasGuests) Text(
                "This event has guests. Fastmail may email them about your changes, or refuse them if someone else organizes it.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (edit != null) {
                // Events stay in their calendar when edited.
            } else if (calendar == null) {
                Text("None of your calendars can be changed.", color = MaterialTheme.colorScheme.error)
            } else {
                var open by remember { mutableStateOf(false) }
                Box {
                    Row(
                        Modifier.fillMaxWidth().clickable(onClickLabel = "Choose calendar") { open = true }.padding(vertical = 12.dp),
                        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(16.dp).background(Color(calendar.color), CircleShape))
                        Text(calendar.name, style = MaterialTheme.typography.bodyLarge)
                    }
                    DropdownMenu(open, { open = false }) {
                        calendars.forEach { cal ->
                            DropdownMenuItem(
                                { Text(cal.name) }, { calendarUrl = cal.url; open = false },
                                leadingIcon = { Box(Modifier.size(16.dp).background(Color(cal.color), CircleShape)) },
                            )
                        }
                    }
                }
            }
            if (!birthday) OutlinedTextField(
                location, { location = it }, Modifier.fillMaxWidth(), label = { Text("Location") }, singleLine = true,
                keyboardOptions = sentences,
            )
            OutlinedTextField(
                notes, { notes = it }, Modifier.fillMaxWidth(), label = { Text("Notes") }, minLines = 3,
                keyboardOptions = sentences,
            )
        }
    }

    when (picking) {
        Picking.START_DATE -> PickDate(start.toLocalDate(), { picking = null }) { moveStart(it.atTime(start.toLocalTime())) }
        Picking.END_DATE -> PickDate(end.toLocalDate(), { picking = null }) { end = it.atTime(end.toLocalTime()) }
        Picking.START_TIME -> PickTime(start.toLocalTime(), { picking = null }) { moveStart(start.toLocalDate().atTime(it)) }
        Picking.END_TIME -> PickTime(end.toLocalTime(), { picking = null }) { end = end.toLocalDate().atTime(it) }
        Picking.UNTIL -> PickDate(until ?: start.toLocalDate().plusMonths(1), { picking = null }) { until = it }
        Picking.BIRTHDAY -> PickDate(born, { picking = null }) { born = it }
        null -> Unit
    }
    offerReminders?.let { day ->
        // The event is already saved; this only asks about notifications.
        AlertDialog(
            { onClose(day) },
            title = { Text("Show reminders on this phone?") },
            text = { Text("FastCal can notify you about event reminders. If the Fastmail app already does, you'd get both.") },
            confirmButton = { TextButton({ remind.toggle(true) { onClose(day) } }) { Text("Turn on") } },
            dismissButton = { TextButton({ remind.toggle(false) { onClose(day) } }) { Text("No thanks") } },
        )
    }
}

@Composable
private fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(on, null)
    }
}

@Composable
private fun ReminderRows(reminders: List<Int>, allDay: Boolean, onChange: (List<Int>) -> Unit) {
    reminders.sorted().forEach { minutes ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Reminder", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(reminderName(minutes, allDay))
            IconButton({ onChange(reminders - minutes) }) { Icon(painterResource(R.drawable.ic_close), "Remove reminder") }
        }
    }
    Choice(
        if (reminders.isEmpty()) "Reminder" else "Another reminder", if (reminders.isEmpty()) "None" else "Add",
        reminderChoices(allDay).filter { it !in reminders }.map { m -> reminderName(m, allDay) to { onChange(reminders + m) } },
    )
}

@Composable
private fun dayAndMonth(day: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0]
    return day.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMMd"), locale))
}

/** A row showing the current value; tapping it lists the alternatives. */
@Composable
private fun Choice(label: String, value: String, options: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Box {
            TextButton({ open = true }) { Text(value) }
            DropdownMenu(open, { open = false }) {
                options.forEach { (name, choose) -> DropdownMenuItem({ Text(name) }, { choose(); open = false }) }
            }
        }
    }
}

private fun repeatName(kind: Repeat.Kind) = when (kind) {
    Repeat.Kind.NONE -> "Never"
    Repeat.Kind.DAILY -> "Every day"
    Repeat.Kind.WEEKDAYS -> "Monday to Friday"
    Repeat.Kind.WEEKLY -> "Every week"
    Repeat.Kind.MONTHLY -> "Every month"
    Repeat.Kind.YEARLY -> "Every year"
    Repeat.Kind.CUSTOM -> "Custom (keep as is)"
}

@Composable
private fun mediumDate(day: LocalDate): String =
    day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(LocalConfiguration.current.locales[0]))

/** The next full hour for today, otherwise 9:00. */
internal fun defaultStart(day: LocalDate, now: LocalDateTime): LocalDateTime =
    if (day == now.toLocalDate() && now.hour < 23) day.atTime(now.hour + 1, 0) else day.atTime(9, 0)

@Composable
private fun WhenRow(label: String, at: LocalDateTime, allDay: Boolean, valid: Boolean, onDate: () -> Unit, onTime: () -> Unit) {
    val color = if (valid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        TextButton(onDate) {
            Text(mediumDate(at.toLocalDate()), color = color)
        }
        if (!allDay) TextButton(onTime) { Text(at.format(timeFormat()), color = color) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickDate(initial: LocalDate, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    // The picker works in UTC midnights.
    val picker = rememberDatePickerState(initial.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
    DatePickerDialog(
        onDismiss,
        confirmButton = {
            TextButton({
                picker.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate()) }
                onDismiss()
            }) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    ) { DatePicker(picker) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickTime(initial: LocalTime, onDismiss: () -> Unit, onPick: (LocalTime) -> Unit) {
    val picker = rememberTimePickerState(initial.hour, initial.minute, DateFormat.is24HourFormat(LocalContext.current))
    AlertDialog(
        onDismiss,
        confirmButton = {
            TextButton({ onPick(LocalTime.of(picker.hour, picker.minute)); onDismiss() }) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(android.R.string.cancel)) } },
        text = { TimePicker(picker) },
    )
}
