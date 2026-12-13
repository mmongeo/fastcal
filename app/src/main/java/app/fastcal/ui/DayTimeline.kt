package app.fastcal.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fastcal.R
import app.fastcal.data.Occurrence
import app.fastcal.widget.EventColors
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val HOUR = 56.dp
private val HOURS_WIDTH = 60.dp

/** The whole of [day], hour by hour. Tapping an empty hour offers to add an event there. */
@Composable
fun DayTimeline(day: LocalDate, events: List<Occurrence>, onAdd: (LocalDateTime) -> Unit, onOpen: (Occurrence) -> Unit, modifier: Modifier = Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    val colors = MaterialTheme.colorScheme
    val filling = events.filter { it.fills(day) }
    val blocks = remember(events, day) { DayLayout.place(events, day) }
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = LocalDateTime.now() } }

    Column(modifier.fillMaxSize()) {
        Text(
            day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)),
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant,
        )
        if (filling.isNotEmpty()) Column(
            // Scrolls on its own if there are many, leaving room for the hours.
            Modifier.padding(start = HOURS_WIDTH, end = 8.dp, bottom = 6.dp)
                .then(if (filling.size > 3) Modifier.height(96.dp).verticalScroll(rememberScrollState()) else Modifier),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            filling.forEach { e ->
                EventBox(e, Modifier.fillMaxWidth().height(28.dp), onOpen) { Title(e, 1) }
            }
        }
        HorizontalDivider()

        val scroll = rememberScrollState()
        val density = LocalDensity.current
        // Start at the first event, or around now, or in the morning.
        LaunchedEffect(day, blocks.isEmpty()) {
            val minute = blocks.firstOrNull()?.start ?: if (day == now.toLocalDate()) now.hour * 60 else 8 * 60
            scroll.scrollTo(with(density) { (HOUR * ((minute - 30).coerceAtLeast(0) / 60f)).roundToPx() })
        }
        Box(Modifier.verticalScroll(scroll).testTag("timeline")) {
            Column {
                val hourFormat = timeFormat()
                for (hour in 0..23) Box(Modifier.fillMaxWidth().height(HOUR)) {
                    Text(
                        LocalTime.of(hour, 0).format(hourFormat), Modifier.width(HOURS_WIDTH - 8.dp).padding(top = 2.dp),
                        textAlign = TextAlign.End, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                        maxLines = 1, softWrap = false,
                    )
                    HorizontalDivider(Modifier.padding(start = HOURS_WIDTH), color = colors.outlineVariant)
                    Box(
                        Modifier.padding(start = HOURS_WIDTH).fillMaxSize()
                            .clickable(onClickLabel = stringResource(R.string.add_event)) { onAdd(day.atTime(hour, 0)) },
                    )
                }
                Spacer(Modifier.height(80.dp)) // clear of the + button
            }
            BoxWithConstraints(Modifier.padding(start = HOURS_WIDTH, end = 8.dp).fillMaxWidth().height(HOUR * 24)) {
                blocks.forEach { b ->
                    val width = maxWidth / b.columns
                    val height = HOUR * ((b.end - b.start) / 60f)
                    EventBox(
                        b.event,
                        Modifier.offset(width * b.column, HOUR * (b.start / 60f)).size(width - 2.dp, height - 1.dp), onOpen,
                    ) {
                        Title(b.event, if (height >= HOUR) 2 else 1)
                        if (height >= HOUR * 0.75f) Text(
                            listOfNotNull(timesOn(b.event, day), b.event.event.location?.lines()?.first()).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (day == now.toLocalDate()) Row(Modifier.offset(y = HOUR * ((now.hour * 60 + now.minute) / 60f) - 5.dp)) {
                    Box(Modifier.offset(x = (-5).dp).size(10.dp).background(colors.error, CircleShape))
                    Box(Modifier.offset(x = (-5).dp, y = 4.dp).fillMaxWidth().height(2.dp).background(colors.error))
                }
            }
        }
    }
}

@Composable
private fun EventBox(event: Occurrence, modifier: Modifier, onOpen: (Occurrence) -> Unit, content: @Composable () -> Unit) {
    val fill = if (isSystemInDarkTheme()) EventColors.night(event.color) else event.color
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.material3.LocalContentColor provides Color(EventColors.textOn(fill)),
    ) {
        Column(
            modifier.clip(RoundedCornerShape(6.dp)).background(Color(fill)).clickable { onOpen(event) }
                .padding(horizontal = 6.dp, vertical = 3.dp),
        ) { content() }
    }
}

@Composable
private fun Title(event: Occurrence, lines: Int) = Text(
    event.title.ifEmpty { stringResource(R.string.no_title) }, maxLines = lines, overflow = TextOverflow.Ellipsis,
    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium,
)

@Composable
private fun timesOn(event: Occurrence, day: LocalDate): String {
    val time = timeFormat()
    val start = event.start!!
    val end = event.end!!
    return when {
        event.firstDay == event.lastDay -> range(start, end, time)
        day == event.firstDay -> "From ${start.format(time)}"
        else -> "Until ${end.format(time)}"
    }
}
