package app.fastcal.ui

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.fastcal.R
import app.fastcal.data.Occurrence
import app.fastcal.data.Repo
import app.fastcal.data.Scope
import app.fastcal.data.State
import app.fastcal.data.Window
import app.fastcal.widget.EventColors
import app.fastcal.widget.Slot
import app.fastcal.widget.WeekLayout
import java.io.IOException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(repo: Repo, state: State, request: Request?, onRequestDone: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    var today by remember { mutableStateOf(LocalDate.now()) }
    val months = remember(today) { Window.months(today) }
    fun page(day: LocalDate) =
        ChronoUnit.MONTHS.between(months.start, YearMonth.from(day).coerceIn(months)).toInt()

    var selected by rememberSaveable { mutableStateOf(request?.day ?: today) }
    val pager = rememberPagerState(page(selected)) { page(months.endInclusive.atDay(1)) + 1 }
    val shown = months.start.plusMonths(pager.currentPage.toLong())
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var showCalendars by rememberSaveable { mutableStateOf(false) }
    /** The month fills the screen until a day is opened; then that day's hours take the lower part. */
    var dayOpen by rememberSaveable { mutableStateOf(request != null) }
    var adding by rememberSaveable { mutableStateOf<LocalDateTime?>(null) }
    var addBirthday by rememberSaveable { mutableStateOf(false) }
    val updates = rememberUpdateState()
    var addMenu by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<Repo.Edit?>(null) }
    var detail by remember { mutableStateOf<Occurrence?>(null) }

    fun sync() {
        if (busy) return
        busy = true
        scope.launch { try { repo.sync() } finally { busy = false } }
    }
    LifecycleResumeEffect(Unit) {
        today = LocalDate.now()
        updates.checkQuietly()
        if (System.currentTimeMillis() - repo.state.value.lastSync > 60_000) sync()
        onPauseOrDispose { }
    }
    LaunchedEffect(request) {
        request?.let {
            selected = it.day
            dayOpen = true
            edit = null
            detail = null
            addBirthday = false
            adding = if (it.create) defaultStart(it.day, LocalDateTime.now()) else null
            // Launched separately: while the form is open the pager isn't laid out, and this waits for it.
            scope.launch { pager.scrollToPage(page(it.day)) }
            onRequestDone()
        }
    }
    // Swiping to another month selects its first day (or today).
    LaunchedEffect(pager.settledPage) {
        val month = months.start.plusMonths(pager.settledPage.toLong())
        if (YearMonth.from(selected) != month && request == null) {
            selected = if (month == YearMonth.from(today)) today else month.atDay(1)
        }
    }

    fun show(day: LocalDate) {
        selected = day
        scope.launch { pager.scrollToPage(page(day)) }
    }
    adding?.let { at ->
        EventEditor(state, newDraft(at), null, startAsBirthday = addBirthday, onSave = { repo.create(it) }) { savedDay ->
            adding = null
            if (savedDay != null) show(savedDay)
        }
        return
    }
    edit?.let { e ->
        EventEditor(state, e.draft, e, onSave = { repo.save(e, it) }) { savedDay ->
            edit = null
            // Saving a whole series shouldn't jump to where it began.
            if (savedDay != null && (e.scope == Scope.THIS || !e.ofSeries)) show(savedDay)
        }
        return
    }
    BackHandler(dayOpen) { dayOpen = false }
    Scaffold(floatingActionButton = {
        fun add(birthday: Boolean) {
            addMenu = false
            addBirthday = birthday
            adding = defaultStart(selected, LocalDateTime.now())
        }
        Box {
            FloatingActionButton({ addMenu = true }) {
                Icon(painterResource(R.drawable.ic_add), stringResource(R.string.add_event_or_birthday))
            }
            DropdownMenu(addMenu, { addMenu = false }) {
                DropdownMenuItem(
                    { Text(stringResource(R.string.event)) }, { add(false) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_today), null) },
                )
                DropdownMenuItem(
                    { Text(stringResource(R.string.birthday)) }, { add(true) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_cake), null) },
                )
            }
        }
    }, topBar = {
        TopAppBar(
            title = {
                val pattern = if (shown.year == today.year) "LLLL" else "LLLL yyyy"
                Text(shown.format(DateTimeFormatter.ofPattern(pattern, locale)).replaceFirstChar { it.titlecase(locale) })
            },
            actions = {
                IconButton(onClick = { selected = today; scope.launch { pager.animateScrollToPage(page(today)) } }) {
                    Icon(painterResource(R.drawable.ic_today), "Go to today")
                }
                IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), "More options") }
                val remind = rememberReminderSwitch()
                val context = LocalContext.current
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Open in Fastmail") }, {
                        menu = false
                        Fastmail.open(context, if (dayOpen) selected else shown.atDay(1), month = !dayOpen)
                    })
                    if (Fastmail.installed(context)) {
                        var fromWidget by remember { mutableStateOf(Fastmail.fromWidget(context)) }
                        DropdownMenuItem(
                            { Text("Widget opens Fastmail") },
                            { fromWidget = !fromWidget; Fastmail.setFromWidget(context, fromWidget) },
                            trailingIcon = { Checkbox(fromWidget, null) },
                        )
                    }
                    DropdownMenuItem(
                        { Text("Reminders on this phone") }, { remind.toggle(!remind.on) },
                        trailingIcon = { Checkbox(remind.on, null) },
                    )
                    DropdownMenuItem({ Text("Sync now") }, { menu = false; sync() })
                    DropdownMenuItem({ Text("Calendars") }, { menu = false; showCalendars = true })
                    DropdownMenuItem({ Text("Check for updates") }, { menu = false; updates.checkNow() })
                    DropdownMenuItem({ Text("Sign out") }, { menu = false; scope.launch { repo.signOut() } })
                }
            },
        )
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
            UpdateBanner(updates)
            state.error?.let { ErrorBanner(it, state, onFix = { scope.launch { repo.signOut() } }) }
            HorizontalPager(
                pager, if (dayOpen) Modifier else Modifier.weight(1f),
                beyondViewportPageCount = 1, verticalAlignment = Alignment.Top,
            ) { i ->
                val month = months.start.plusMonths(i.toLong())
                val choose = { day: LocalDate ->
                    // Tapping the open day again goes back to the full month.
                    dayOpen = !(dayOpen && day == selected)
                    selected = day
                }
                if (dayOpen) MonthGrid(repo, state, month, today, selected, locale, choose)
                else FullMonth(repo, state, month, today, locale, choose)
            }
            if (dayOpen) {
                HorizontalDivider(Modifier.padding(top = 4.dp))
                val events by occurrences(repo, state, selected..selected)
                DayTimeline(selected, events.orEmpty(), { addBirthday = false; adding = it }, { detail = it }, Modifier.weight(1f))
            }
        }
    }

    UpdateDialog(updates)
    if (showCalendars) ModalBottomSheet({ showCalendars = false }) {
        CalendarList(state) { url, on -> scope.launch { repo.setVisible(url, on) } }
    }
    detail?.let {
        ModalBottomSheet({ detail = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            EventDetail(repo, it, locale, onEdit = { e -> detail = null; edit = e }, onDone = { detail = null })
        }
    }
}

@Composable
private fun ErrorBanner(message: String, state: State, onFix: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (state.authFailed) androidx.compose.material3.TextButton(onFix) { Text("Sign in again") }
        }
    }
}

@Composable
private fun occurrences(repo: Repo, state: State, days: ClosedRange<LocalDate>) =
    produceState<List<Occurrence>?>(null, state.calendars, state.lastSync, days) {
        value = withContext(Dispatchers.IO) { repo.occurrences(days) }
    }

@Composable
private fun MonthGrid(
    repo: Repo, state: State, month: YearMonth, today: LocalDate, selected: LocalDate, locale: Locale,
    onSelect: (LocalDate) -> Unit,
) {
    val weekStart = WeekFields.of(locale).firstDayOfWeek
    val weeks = WeekLayout.weeks(month, weekStart)
    val events by occurrences(repo, state, weeks.first()..weeks.last().plusDays(6))
    val colors = MaterialTheme.colorScheme
    val longDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)
    Column(Modifier.padding(horizontal = 8.dp)) {
        Row { WeekdayNames(weekStart, locale) }
        for (week in weeks) Row {
            for (i in 0L..6L) {
                val day = week.plusDays(i)
                val dots = events.orEmpty().filter { day in it.firstDay..it.lastDay }
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { onSelect(day) }
                        .semantics { contentDescription = "${day.format(longDate)}, ${dots.size} events" }
                        .padding(vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val fill = when (day) {
                        today -> colors.primary
                        selected -> colors.secondaryContainer
                        else -> Color.Transparent
                    }
                    Box(Modifier.size(32.dp).background(fill, CircleShape), Alignment.Center) {
                        Text(
                            "%d".format(locale, day.dayOfMonth), style = MaterialTheme.typography.bodyMedium,
                            color = when {
                                day == today -> colors.onPrimary
                                day == selected -> colors.onSecondaryContainer
                                YearMonth.from(day) != month -> colors.outline
                                else -> colors.onSurface
                            },
                        )
                    }
                    Row(Modifier.height(6.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                        dots.map { it.color }.distinct().take(4).forEach {
                            Box(Modifier.size(5.dp).background(Color(it), CircleShape))
                        }
                    }
                }
            }
        }
    }
}

/** The month filling all available space, with as many event names as fit in each day. */
@Composable
private fun FullMonth(
    repo: Repo, state: State, month: YearMonth, today: LocalDate, locale: Locale, onSelect: (LocalDate) -> Unit,
) {
    val weekStart = WeekFields.of(locale).firstDayOfWeek
    val weeks = WeekLayout.weeks(month, weekStart)
    val events by occurrences(repo, state, weeks.first()..weeks.last().plusDays(6))
    val colors = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val longDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)
    val lane = with(LocalDensity.current) { 18.sp.toDp() }
    val number = with(LocalDensity.current) { 26.sp.toDp() }
    Column(Modifier.fillMaxSize().padding(horizontal = 4.dp)) {
        Row(Modifier.padding(bottom = 4.dp)) { WeekdayNames(weekStart, locale) }
        for (week in weeks) BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val column = maxWidth / 7
            val fits = ((maxHeight - number) / (lane + 2.dp)).toInt().coerceAtLeast(0)
            HorizontalDivider(color = colors.outlineVariant)
            Row {
                for (i in 0L..6L) {
                    val day = week.plusDays(i)
                    val count = events.orEmpty().count { day in it.firstDay..it.lastDay }
                    Box(
                        Modifier.weight(1f).fillMaxHeight().clickable { onSelect(day) }
                            .semantics { contentDescription = "${day.format(longDate)}, $count events" },
                        Alignment.TopCenter,
                    ) {
                        Box(
                            Modifier.padding(top = 2.dp).size(number - 4.dp)
                                .background(if (day == today) colors.primary else Color.Transparent, CircleShape),
                            Alignment.Center,
                        ) {
                            Text(
                                "%d".format(locale, day.dayOfMonth), style = MaterialTheme.typography.labelMedium,
                                color = when {
                                    day == today -> colors.onPrimary
                                    YearMonth.from(day) != month -> colors.outline
                                    else -> colors.onSurface
                                },
                            )
                        }
                    }
                }
            }
            // Not clickable, so taps reach the day underneath.
            WeekLayout.lanes(week, events.orEmpty(), fits).forEachIndexed { row, slots ->
                slots.forEach { slot ->
                    val place = Modifier.offset(column * slot.col, number + (lane + 2.dp) * row)
                        .size(column * slot.span, lane).padding(horizontal = 1.dp)
                    when (slot) {
                        is Slot.More -> Text(
                            "+%d".format(locale, slot.count), place, textAlign = TextAlign.Center, maxLines = 1,
                            style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                        )
                        is Slot.Chip -> {
                            val fill = if (dark) EventColors.night(slot.event.color) else slot.event.color
                            val from = if (slot.startsHere) 4.dp else 0.dp
                            val to = if (slot.endsHere) 4.dp else 0.dp
                            Box(
                                place.background(Color(fill), RoundedCornerShape(from, to, to, from)).padding(horizontal = 3.dp),
                                Alignment.CenterStart,
                            ) {
                                Text(
                                    slot.event.title.ifEmpty { stringResource(R.string.no_title) },
                                    color = Color(EventColors.textOn(fill)), style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.WeekdayNames(weekStart: DayOfWeek, locale: Locale) {
    for (i in 0L..6L) Text(
        weekStart.plus(i).getDisplayName(TextStyle.NARROW_STANDALONE, locale), Modifier.weight(1f),
        textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun EventDetail(repo: Repo, event: Occurrence, locale: Locale, onEdit: (Repo.Edit) -> Unit, onDone: () -> Unit) {
    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)
    val time = timeFormat()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<Ask?>(null) }

    fun run(action: suspend () -> Unit) {
        busy = true
        error = null
        scope.launch {
            try { action() } catch (e: IOException) { error = e.message } finally { busy = false }
        }
    }
    fun startEdit(which: Scope) = run { onEdit(repo.open(event, which)) }
    fun delete(which: Scope) = run { repo.delete(event, which); onDone() }

    Column(
        Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(event.title.ifEmpty { stringResource(R.string.no_title) }, style = MaterialTheme.typography.headlineSmall)
                val start = event.start
                val end = event.end
                Text(
                    when {
                        start == null || end == null ->
                            if (event.firstDay == event.lastDay) event.firstDay.format(date)
                            else "${event.firstDay.format(date)} – ${event.lastDay.format(date)}"
                        event.firstDay == event.lastDay -> "${event.firstDay.format(date)}\n${range(start, end, time)}"
                        else -> "${start.format(date)}, ${start.format(time)} –\n${end.format(date)}, ${end.format(time)}"
                    },
                )
                event.event.birthYear?.let { event.firstDay.year - it }?.takeIf { it > 0 }?.let {
                    Text("Turns $it", style = MaterialTheme.typography.titleMedium)
                }
                if (event.event.repeats) Text("Repeats", color = MaterialTheme.colorScheme.onSurfaceVariant)
                event.event.reminders.sorted().takeIf { it.isNotEmpty() }?.let { list ->
                    Text(
                        "Reminder: " + list.map { reminderName(it, event.allDay) }.joinToString(", "),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                event.event.location?.let { Text(it) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(12.dp).background(Color(event.color), CircleShape))
                    Text(event.calendar, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                event.event.organizer?.let { Text("Organized by $it", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                event.event.description?.let { HorizontalDivider(); Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (event.writable && event.event.href.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(
                    { if (event.event.repeats) asking = Ask.EDIT else startEdit(Scope.THIS) }, enabled = !busy,
                ) { Text("Edit") }
                OutlinedButton({ asking = Ask.DELETE }, enabled = !busy) { Text("Delete") }
                if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            }
        }
    }

    asking?.let { ask ->
        val repeats = event.event.repeats
        val choices = buildList {
            add(Scope.THIS to if (repeats) "Only this one" else "Delete")
            if (repeats && ask == Ask.DELETE) add(Scope.FOLLOWING to "This and all later ones")
            if (repeats) add(Scope.ALL to "The whole series")
        }
        AlertDialog(
            { asking = null },
            title = { Text(if (ask == Ask.EDIT) "Edit repeating event" else if (repeats) "Delete repeating event" else "Delete this event?") },
            text = {
                Column {
                    if (ask == Ask.DELETE && event.event.hasGuests) Text(
                        "This event has guests. Fastmail may email them, or tell the organizer you declined.",
                        Modifier.padding(bottom = 8.dp),
                    )
                    if (repeats) choices.forEach { (which, label) ->
                        TextButton({ asking = null; if (ask == Ask.EDIT) startEdit(which) else delete(which) }) { Text(label) }
                    }
                }
            },
            confirmButton = {
                // A lone occurrence of a series we were invited to is still removed on its own.
                if (!repeats) TextButton({
                    asking = null
                    delete(if (event.event.originalStart == null) Scope.ALL else Scope.THIS)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ asking = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

private enum class Ask { EDIT, DELETE }

@Composable
private fun CalendarList(state: State, onToggle: (String, Boolean) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
        Text("Calendars", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge)
        Text(
            state.email.orEmpty(), Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        state.calendars.forEach { cal ->
            Row(
                Modifier.fillMaxWidth().clickable { onToggle(cal.url, !cal.visible) }.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    cal.visible, { onToggle(cal.url, it) },
                    colors = CheckboxDefaults.colors(checkedColor = Color(cal.color), uncheckedColor = Color(cal.color)),
                )
                Text(cal.name)
            }
        }
    }
}

@Composable
internal fun timeFormat(): DateTimeFormatter {
    val locale = LocalConfiguration.current.locales[0]
    val skeleton = if (DateFormat.is24HourFormat(LocalContext.current)) "Hm" else "hm"
    return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
}

internal fun range(start: ZonedDateTime, end: ZonedDateTime, time: DateTimeFormatter) =
    if (start == end) start.format(time) else "${start.format(time)} – ${end.format(time)}"
