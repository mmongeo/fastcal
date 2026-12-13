package app.fastcal.data

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

@Serializable
data class Cal(
    val url: String,
    val name: String,
    val color: Int,
    val visible: Boolean = true,
    /** Server change tag and sync window of the cached events; null forces a refetch. */
    val syncKey: String? = null,
    val writable: Boolean = true,
)

/** An event with its occurrences already expanded over the sync window. */
@Serializable
data class Event(
    val uid: String,
    val title: String,
    val location: String? = null,
    val description: String? = null,
    val allDay: Boolean,
    val spans: List<Span>,
    /** Address of the entry on the server. */
    val href: String = "",
    val repeats: Boolean = false,
    /** For an occurrence changed on its own: the start it had in the series. */
    val originalStart: Long? = null,
    /** Minutes before the start. */
    val reminders: List<Int> = emptyList(),
    val hasGuests: Boolean = false,
    /** Set when someone else organizes the event. */
    val organizer: String? = null,
    /** For birthdays added with the year of birth. */
    val birthYear: Int? = null,
)

/** All-day: epoch days, [end] exclusive. Timed: epoch milliseconds. */
@Serializable
data class Span(val start: Long, val end: Long)

@Serializable
data class State(
    val email: String? = null,
    val calendars: List<Cal> = emptyList(),
    val lastSync: Long = 0,
    val error: String? = null,
    val authFailed: Boolean = false,
    /** Where the last event was added; offered first next time. */
    val lastUsedCalendar: String? = null,
)

/** One occurrence, resolved to the days it covers in the device's time zone. */
data class Occurrence(
    val event: Event,
    val color: Int,
    val calendar: String,
    val writable: Boolean,
    /** Names this occurrence when changing it; see [IcsEditor]. */
    val key: Long,
    val firstDay: LocalDate,
    val lastDay: LocalDate,
    val start: ZonedDateTime?,
    val end: ZonedDateTime?,
) {
    val title get() = event.title
    val allDay get() = event.allDay

    /** The whole of [day] is taken up, so it belongs with the all-day events. */
    fun fills(day: LocalDate) = allDay || (firstDay < day && lastDay > day)

    companion object {
        val order: Comparator<Occurrence> =
            compareBy<Occurrence> { it.firstDay }
                .thenByDescending { it.lastDay.toEpochDay() - it.firstDay.toEpochDay() }
                .thenBy { !it.allDay }
                .thenBy { it.start?.toInstant() ?: Instant.MIN }
                .thenBy { it.title }

        fun of(event: Event, span: Span, cal: Cal, zone: ZoneId): Occurrence {
            val key = event.originalStart ?: span.start
            if (event.allDay) return Occurrence(
                event, cal.color, cal.name, cal.writable, key,
                LocalDate.ofEpochDay(span.start), LocalDate.ofEpochDay(maxOf(span.start, span.end - 1)), null, null,
            )
            val s = Instant.ofEpochMilli(span.start).atZone(zone)
            val e = Instant.ofEpochMilli(span.end).atZone(zone)
            // An event ending exactly at midnight doesn't occupy the next day.
            val last = if (span.end > span.start) e.minusNanos(1).toLocalDate() else s.toLocalDate()
            return Occurrence(event, cal.color, cal.name, cal.writable, key, s.toLocalDate(), last, s, e)
        }
    }
}

/** Months kept on the device; navigation is limited to the same range. */
object Window {
    private const val BACK = 12L
    private const val AHEAD = 24L
    fun months(today: LocalDate): ClosedRange<YearMonth> =
        YearMonth.from(today).let { it.minusMonths(BACK)..it.plusMonths(AHEAD) }
    /** Days synced: padded so the leading/trailing days of a month grid are covered too. */
    fun days(today: LocalDate): ClosedRange<LocalDate> =
        months(today).let { it.start.atDay(1).minusDays(7)..it.endInclusive.atEndOfMonth().plusDays(7) }
}
