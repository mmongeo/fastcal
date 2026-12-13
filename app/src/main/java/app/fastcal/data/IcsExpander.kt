package app.fastcal.data

import biweekly.Biweekly
import biweekly.ICalendar
import biweekly.component.VAlarm
import biweekly.component.VEvent
import biweekly.parameter.ParticipationStatus
import biweekly.parameter.Related
import biweekly.property.DateOrDateTimeProperty
import biweekly.util.ICalDate
import biweekly.util.Recurrence
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.TimeZone

/** Turns iCalendar resources into events with concrete occurrences inside [days]. */
class IcsExpander(
    private val days: ClosedRange<LocalDate>,
    private val email: String,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val fromMs = days.start.atStartOfDay(zone).toInstant().toEpochMilli()
    private val toMs = days.endInclusive.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    private val fromDay = days.start.toEpochDay()
    private val toDay = days.endInclusive.toEpochDay() + 1

    fun expand(ics: String, href: String = ""): List<Event> = Biweekly.parse(ics).all().flatMap { cal ->
        cal.events.filter { it.dateStart?.value != null }
            .groupBy { it.uid?.value.orEmpty() }
            .flatMap { (uid, components) -> expandOne(cal, uid, components) }
    }.map { it.copy(href = href) }

    private fun expandOne(cal: ICalendar, uid: String, components: List<VEvent>): List<Event> {
        val (overrides, masters) = components.partition { it.recurrenceId?.value != null }
        val replaced = overrides.map { key(it.recurrenceId.value) }.toSet()
        val repeats = masters.any { it.recurrenceRule != null || it.recurrenceDates.isNotEmpty() }
        return masters.mapNotNull { m -> toEvent(uid, m, occurrences(cal, m, replaced), repeats, null) } +
            overrides.mapNotNull { o ->
                toEvent(uid, o, listOf(spanAt(o, o.dateStart.value)), repeats, key(o.recurrenceId.value))
            }
    }

    private fun toEvent(uid: String, e: VEvent, spans: List<Span>, repeats: Boolean, originalStart: Long?): Event? {
        val organizer = e.organizer?.let { it.email ?: it.uri?.removePrefix("mailto:") }
        if (e.status?.isCancelled == true || declined(e)) return null
        val allDay = !e.dateStart.value.hasTime()
        val inWindow = spans.filter {
            if (allDay) it.start < toDay && it.end > fromDay
            else it.start < toMs && maxOf(it.end, it.start + 1) > fromMs
        }
        if (inWindow.isEmpty()) return null
        return Event(
            uid = uid,
            title = e.summary?.value?.trim().orEmpty(),
            location = e.location?.value?.trim()?.ifEmpty { null },
            description = e.description?.value?.trim()?.take(4000)?.ifEmpty { null },
            allDay = allDay,
            spans = inWindow,
            repeats = repeats,
            originalStart = originalStart,
            reminders = e.alarms.mapNotNull(::minutesBefore).distinct(),
            hasGuests = e.attendees.isNotEmpty(),
            birthYear = e.getExperimentalProperty(IcsEditor.BIRTH_YEAR)?.value?.trim()?.toIntOrNull(),
            organizer = organizer?.takeIf { e.attendees.isNotEmpty() && !it.equals(email, ignoreCase = true) },
        )
    }

    private fun occurrences(cal: ICalendar, e: VEvent, replaced: Set<Long>): List<Span> {
        val start = e.dateStart.value
        // Biweekly represents dates and floating times as instants in the JVM default zone.
        val tz = if (!start.hasTime()) TimeZone.getDefault()
        else cal.timezoneInfo.getTimezone(e.dateStart)?.timeZone ?: TimeZone.getDefault()
        val limit = if (start.hasTime()) toMs else minOf(toDay, lastAllDay(e) + 1)
        val result = ArrayList<Span>()
        val it = e.getDateIterator(tz)
        var guard = 0
        while (it.hasNext() && guard++ < MAX_ITERATIONS) {
            val span = spanAt(e, it.next())
            if (span.start >= limit) break
            if (span.start !in replaced) result += span
        }
        return result
    }

    /**
     * The last day an all-day event may repeat on. Biweekly compares that day in UTC and drops the final
     * occurrence west of it, so it's given a later end and the real one is applied by the caller.
     */
    private fun lastAllDay(e: VEvent): Long {
        val rule = e.recurrenceRule?.value ?: return Long.MAX_VALUE - 1
        val until = rule.until ?: return Long.MAX_VALUE - 1
        e.setRecurrenceRule(Recurrence.Builder(rule).until(ICalDate(Date(until.time + 2 * DAY_MS), true)).build())
        return if (until.hasTime()) Math.floorDiv(until.time, DAY_MS) else epochDay(until)
    }

    private fun spanAt(e: VEvent, date: Date): Span {
        val start = e.dateStart.value
        return if (start.hasTime()) {
            Span(date.time, date.time + durationMs(e))
        } else {
            val day = epochDay(date)
            Span(day, day + durationDays(e))
        }
    }

    private fun durationMs(e: VEvent): Long =
        (e.dateEnd.orNull()?.let { it.time - e.dateStart.value.time }
            ?: e.duration?.value?.toMillis() ?: 0L).coerceAtLeast(0)

    private fun durationDays(e: VEvent): Long =
        (e.dateEnd.orNull()?.let { epochDay(it) - epochDay(e.dateStart.value) }
            ?: e.duration?.value?.let { it.toMillis() / DAY_MS } ?: 1L).coerceAtLeast(1)

    private fun DateOrDateTimeProperty?.orNull(): ICalDate? = this?.value

    private fun key(d: ICalDate): Long = if (d.hasTime()) d.time else epochDay(d)

    private fun epochDay(d: Date): Long =
        d.toInstant().atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

    private fun minutesBefore(alarm: VAlarm): Int? {
        val trigger = alarm.trigger ?: return null
        val before = trigger.duration ?: return null
        if (alarm.action?.isEmail == true || trigger.related == Related.END) return null
        return (-before.toMillis() / 60_000).toInt()
    }

    private fun declined(e: VEvent) = e.attendees.any {
        it.participationStatus == ParticipationStatus.DECLINED &&
            (it.email ?: it.uri?.removePrefix("mailto:")).equals(email, ignoreCase = true)
    }

    private companion object {
        const val DAY_MS = 86_400_000L
        const val MAX_ITERATIONS = 100_000
    }
}
