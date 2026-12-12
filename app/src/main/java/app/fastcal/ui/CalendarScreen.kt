package app.fastcal.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.fastcal.R
import app.fastcal.data.Occurrence
import app.fastcal.data.Repo
import app.fastcal.data.State
import app.fastcal.data.Window
import app.fastcal.widget.EventColors
import app.fastcal.widget.WeekLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale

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
    var editing by rememberSaveable { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Occurrence?>(null) }

    fun sync() {
        if (busy) return
        busy = true
        scope.launch { try { repo.sync() } finally { busy = false } }
    }
    LifecycleResumeEffect(Unit) {
        today = LocalDate.now()
        if (System.currentTimeMillis() - repo.state.value.lastSync > 60_000) sync()
        onPauseOrDispose { }
    }
    LaunchedEffect(request) {
        request?.let {
            selected = it.day
            editing = it.create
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

    if (editing) {
        EventEditor(state, selected, onSave = { repo.create(it) }) { savedDay ->
            editing = false
            if (savedDay != null) { selected = savedDay; scope.launch { pager.scrollToPage(page(savedDay)) } }
        }
        return
    }
    Scaffold(floatingActionButton = {
        FloatingActionButton({ editing = true }) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.add_event)) }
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
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Sync now") }, { menu = false; sync() })
                    DropdownMenuItem({ Text("Calendars") }, { menu = false; showCalendars = true })
                    DropdownMenuItem({ Text("Sign out") }, { menu = false; scope.launch { repo.signOut() } })
                }
            },
        )
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
            state.error?.let { ErrorBanner(it, state, onFix = { scope.launch { repo.signOut() } }) }
            HorizontalPager(pager, beyondViewportPageCount = 1, verticalAlignment = Alignment.Top) { i ->
                MonthGrid(repo, state, months.start.plusMonths(i.toLong()), today, selected, locale) { selected = it }
            }
            HorizontalDivider(Modifier.padding(top = 8.dp))
            DayEvents(repo, state, selected, locale) { detail = it }
        }
    }

    if (showCalendars) ModalBottomSheet({ showCalendars = false }) {
        CalendarList(state) { url, on -> scope.launch { repo.setVisible(url, on) } }
    }
    detail?.let { ModalBottomSheet({ detail = null }) { EventDetail(it, locale) } }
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
        Row {
            for (i in 0L..6L) Text(
                weekStart.plus(i).getDisplayName(TextStyle.NARROW_STANDALONE, locale), Modifier.weight(1f),
                textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
            )
        }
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

@Composable
private fun DayEvents(repo: Repo, state: State, day: LocalDate, locale: Locale, onOpen: (Occurrence) -> Unit) {
    val loaded by occurrences(repo, state, day..day)
    val events = loaded ?: return
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 88.dp), // clear of the + button verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Text(
                day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)),
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (events.isEmpty()) item { Text("Nothing planned", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(events.sortedWith(compareBy({ !it.allDay }, { it.start }))) { EventCard(it, day, onOpen) }
    }
}

@Composable
private fun EventCard(event: Occurrence, day: LocalDate, onOpen: (Occurrence) -> Unit) {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val fill = if (dark) EventColors.night(event.color) else event.color
    val time = timeFormat()
    Surface(
        onClick = { onOpen(event) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
        color = Color(fill), contentColor = Color(EventColors.textOn(fill)),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(
                event.title.ifEmpty { stringResource(R.string.no_title) },
                fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyLarge,
            )
            val start = event.start
            val end = event.end
            val parts = listOfNotNull(
                when {
                    start == null || end == null -> null
                    event.firstDay == event.lastDay -> range(start, end, time)
                    day == event.firstDay -> "From ${start.format(time)}"
                    day == event.lastDay -> "Until ${end.format(time)}"
                    else -> "All day"
                },
                event.event.location?.lines()?.first(),
            )
            if (parts.isNotEmpty()) Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun EventDetail(event: Occurrence, locale: Locale) {
    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)
    val time = timeFormat()
    SelectionContainer {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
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
            event.event.location?.let { Text(it) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(12.dp).background(Color(event.color), CircleShape))
                Text(event.calendar, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            event.event.description?.let { HorizontalDivider(); Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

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

private fun range(start: ZonedDateTime, end: ZonedDateTime, time: DateTimeFormatter) =
    if (start == end) start.format(time) else "${start.format(time)} – ${end.format(time)}"
