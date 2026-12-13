package app.fastcal.data

import biweekly.Biweekly
import biweekly.ICalendar
import biweekly.component.VEvent
import biweekly.util.ICalDate
import java.text.SimpleDateFormat
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Which occurrences of a repeating event a change applies to. */
enum class Scope { THIS, FOLLOWING, ALL }

/**
 * Creates, reads and changes events in iCalendar form. An occurrence is named by its key: its original
 * start, in epoch milliseconds, or epoch days for all-day events.
 */
class IcsEditor(private val zone: ZoneId, private val now: Instant = Instant.now()) {

    fun create(draft: Draft): String {
        val cal = IcsComponent("VCALENDAR", mutableListOf("VERSION:2.0", "PRODID:-//FastCal//Android//EN"))
        val event = IcsComponent("VEVENT", mutableListOf("UID:${draft.uid}", "CREATED:${Ics.utc(now)}"))
        cal.children += event
        writeTexts(event, null, draft)
        if (draft.allDay) event.props += "TRANSP:TRANSPARENT"
        if (draft.birthday) event.props += "CATEGORIES:Birthday"
        draft.birthYear?.let { event.props += "$BIRTH_YEAR:$it" }
        writeTimes(cal, event, draft, zone)
        writeRule(event, draft)
        writeReminders(event, emptyList(), draft.reminders)
        stamp(event)
        return cal.toString()
    }

    /** The form contents for an occurrence, or for the whole series if [scope] is ALL. */
    fun read(ics: String, key: Long, scope: Scope, calendarUrl: String): Draft {
        val file = Parsed(ics)
        val i = file.find(key, scope)
        val event = file.events[i]
        val starts = event.dateStart.value
        val allDay = !starts.hasTime()
        val spanStart = if (scope == Scope.ALL || i != file.master) file.key(starts) else key
        val length = length(event)
        val start: LocalDateTime
        val end: LocalDateTime
        if (allDay) {
            start = LocalDate.ofEpochDay(spanStart).atTime(9, 0)
            end = LocalDate.ofEpochDay(spanStart + length - 1).atTime(10, 0)
        } else {
            start = Instant.ofEpochMilli(spanStart).atZone(zone).toLocalDateTime()
            end = Instant.ofEpochMilli(spanStart + length).atZone(zone).toLocalDateTime()
        }
        val rule = file.nodes[i].get("RRULE")?.let(IcsComponent::valueOf)
        return Draft(
            uid = event.uid?.value.orEmpty(), calendarUrl = calendarUrl,
            title = event.summary?.value?.trim().orEmpty(), location = event.location?.value?.trim().orEmpty(),
            notes = event.description?.value?.trim().orEmpty(), allDay = allDay, start = start, end = end,
            repeat = if (scope == Scope.ALL) Repeat.parse(rule, start.toLocalDate(), zone) else Repeat(),
            reminders = reminders(file.nodes[i]).map { it.second }.distinct().sorted(),
        )
    }

    /** Applies the differences between [old], as returned by [read], and [new]. */
    fun edit(ics: String, key: Long, scope: Scope, old: Draft, new: Draft): String {
        val file = Parsed(ics)
        val i = file.find(key, scope)
        var node = file.nodes[i]
        val eventZone = file.namedZone(i) ?: zone
        val moved = old.allDay != new.allDay || old.start.relevant(old) != new.start.relevant(new) ||
            old.end.relevant(old) != new.end.relevant(new)

        val split = scope == Scope.THIS && i == file.master && file.repeats
        if (split) {
            // Give this occurrence its own entry, leaving the series alone.
            node = node.copy()
            node.remove("RRULE", "RDATE", "EXDATE", "EXRULE")
            node.props += "RECURRENCE-ID" + file.format(i, key)
            file.cal.children += node
        }
        writeTexts(node, old, new)
        if (moved || split) writeTimes(file.cal, node, new, eventZone)
        if (old.reminders != new.reminders) writeReminders(node, old.reminders, new.reminders)

        if (scope == Scope.ALL) {
            if (moved && node.get(BIRTH_YEAR) != null) node.set(BIRTH_YEAR, "$BIRTH_YEAR:${new.start.year}")
            if (new.repeat.kind == Repeat.Kind.NONE) {
                node.remove("RRULE", "RDATE", "EXDATE", "EXRULE")
                if (file.repeats) file.nodes.filterIndexed { n, _ -> n != i }.forEach { file.cal.children -= it }
            } else if (old.repeat != new.repeat || moved) {
                writeRule(node, new)
            }
            if (moved && file.repeats && new.repeat.kind != Repeat.Kind.NONE) moveExceptions(file, i, old, new, eventZone)
        }
        stamp(node)
        return file.cal.toString()
    }

    /** Returns what's left of the resource, or null if it should be deleted altogether. */
    fun delete(ics: String, key: Long, scope: Scope): String? {
        if (scope == Scope.ALL) return null
        val file = Parsed(ics)
        val master = file.master
        if (scope == Scope.FOLLOWING) {
            val node = file.nodes[master]
            val start = file.events[master].dateStart.value
            if (key <= file.key(start)) return null
            val rule = Repeat.parts(IcsComponent.valueOf(node.get("RRULE")!!)) - "COUNT" - "UNTIL"
            val until = if (start.hasTime()) Ics.utc(Instant.ofEpochMilli(key - 1000)) else LocalDate.ofEpochDay(key - 1).format(Ics.DATE)
            node.set("RRULE", "RRULE:" + (rule + ("UNTIL" to until)).entries.joinToString(";") { "${it.key}=${it.value}" })
            file.events.forEachIndexed { n, e ->
                if (n != master && file.key(e.recurrenceId.value) >= key) file.cal.children -= file.nodes[n]
            }
            stamp(node)
        } else {
            file.override(key)?.let { file.cal.children -= file.nodes[it] }
            if (master >= 0) {
                file.nodes[master].props += "EXDATE" + file.format(master, key)
                stamp(file.nodes[master])
            }
            if (file.cal.children.none { it.name == "VEVENT" }) return null
        }
        return file.cal.toString()
    }

    /** The same resource seen as lines to change and as parsed events to understand them; indexes match. */
    private class Parsed(ics: String) {
        val cal = IcsComponent.parse(ics)
        val nodes = cal.children.filter { it.name == "VEVENT" }
        private val parsed: ICalendar = Biweekly.parse(ics).first()
        val events: List<VEvent> = parsed.events
        val master = events.indexOfFirst { it.recurrenceId?.value == null }
        val repeats = master >= 0 && (nodes[master].get("RRULE") != null || nodes[master].get("RDATE") != null)

        init { require(nodes.size == events.size && nodes.isNotEmpty()) { "Unreadable event" } }

        fun override(key: Long): Int? =
            events.indexOfFirst { e -> e.recurrenceId?.value?.let { key(it) } == key }.takeIf { it >= 0 }

        fun find(key: Long, scope: Scope): Int {
            val i = if (scope == Scope.ALL && master >= 0) master else override(key) ?: master
            require(i >= 0) { "This occurrence no longer exists" }
            return i
        }

        fun key(d: ICalDate): Long =
            if (d.hasTime()) d.time else d.toInstant().atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

        private fun timeZone(i: Int): TimeZone =
            parsed.timezoneInfo.getTimezone(events[i].dateStart)?.timeZone ?: TimeZone.getDefault()

        /** The event's own time zone, if it has one we can also use for new times. */
        fun namedZone(i: Int): ZoneId? {
            val line = nodes[i].get("DTSTART") ?: return null
            val id = Regex(";TZID=\"?([^\":;]+)", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1) ?: return null
            return try { ZoneId.of(id).takeIf(Ics::isNamed) } catch (_: java.time.DateTimeException) { null }
        }

        /** [key] written the way the event writes its start, as exceptions must be. */
        fun format(i: Int, key: Long): String {
            val line = nodes[i].get("DTSTART")!!
            val params = line.substring("DTSTART".length, line.length - IcsComponent.valueOf(line).length)
            val value = when {
                !events[i].dateStart.value.hasTime() -> LocalDate.ofEpochDay(key).format(Ics.DATE)
                line.endsWith("Z") -> Ics.utc(Instant.ofEpochMilli(key))
                else -> SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.ROOT).run { timeZone = timeZone(i); format(Date(key)) }
            }
            return params + value
        }
    }

    /** Moves deleted and individually changed occurrences along with the series, so they still match it. */
    private fun moveExceptions(file: Parsed, master: Int, old: Draft, new: Draft, eventZone: ZoneId) {
        val days = ChronoUnit.DAYS.between(old.start.toLocalDate(), new.start.toLocalDate())
        val shift = Duration.between(old.start, new.start)
        fun moved(key: Long): String {
            val at = if (old.allDay) LocalDate.ofEpochDay(key).atStartOfDay()
            else Instant.ofEpochMilli(key).atZone(zone).toLocalDateTime()
            return when {
                new.allDay -> ";VALUE=DATE:" + at.toLocalDate().plusDays(days).format(Ics.DATE)
                old.allDay -> time(at.toLocalDate().plusDays(days).atTime(new.start.toLocalTime()), eventZone)
                else -> time(at.plus(shift), eventZone)
            }
        }
        val node = file.nodes[master]
        val removed = file.events[master].exceptionDates.flatMap { it.values }.map { file.key(it) }
        node.remove("EXDATE")
        removed.forEach { node.props += "EXDATE" + moved(it) }
        file.events.forEachIndexed { n, e ->
            if (n != master) file.nodes[n].set("RECURRENCE-ID", "RECURRENCE-ID" + moved(file.key(e.recurrenceId.value)))
        }
    }

    private fun writeTexts(node: IcsComponent, old: Draft?, new: Draft) {
        fun text(prop: String, before: String?, after: String) {
            if (before != after) node.set(prop, if (after.isEmpty()) null else "$prop:${Ics.escape(after)}")
        }
        text("SUMMARY", old?.title, new.title)
        text("LOCATION", old?.location, new.location)
        text("DESCRIPTION", old?.notes, new.notes)
        // Formatted copies of the notes would otherwise keep showing the old text.
        if (old != null && old.notes != new.notes) node.remove("X-ALT-DESC", "STYLED-DESCRIPTION")
    }

    private fun writeTimes(cal: IcsComponent, node: IcsComponent, d: Draft, eventZone: ZoneId) {
        node.remove("DURATION")
        if (d.allDay) {
            node.set("DTSTART", "DTSTART;VALUE=DATE:${d.start.toLocalDate().format(Ics.DATE)}")
            node.set("DTEND", "DTEND;VALUE=DATE:${d.end.toLocalDate().plusDays(1).format(Ics.DATE)}")
            return
        }
        node.set("DTSTART", "DTSTART" + time(d.start, eventZone))
        node.set("DTEND", "DTEND" + time(d.end, eventZone))
        val known = cal.children.any { c -> c.name == "VTIMEZONE" && c.get("TZID")?.let(IcsComponent::valueOf) == eventZone.id }
        if (Ics.isNamed(eventZone) && !known) cal.children.add(0, Ics.timeZone(eventZone, d.start.atZone(zone).toInstant()))
    }

    /** [t], a time on this device, written in [eventZone]. */
    private fun time(t: LocalDateTime, eventZone: ZoneId): String {
        val at = t.atZone(zone)
        return if (Ics.isNamed(eventZone)) ";TZID=${eventZone.id}:${at.withZoneSameInstant(eventZone).format(Ics.LOCAL)}"
        else ":" + Ics.utc(at.toInstant())
    }

    private fun writeRule(node: IcsComponent, d: Draft) =
        node.set("RRULE", d.repeat.toRule(d.allDay, zone)?.let { "RRULE:$it" })

    private fun writeReminders(node: IcsComponent, old: List<Int>, new: List<Int>) {
        // Only touch the ones that changed, and never alarms the form doesn't show (such as emails).
        reminders(node).filter { it.second in old - new.toSet() }.forEach { node.children -= it.first }
        (new - old.toSet()).forEach { minutes ->
            val sign = if (minutes > 0) "-" else ""
            node.children += IcsComponent(
                "VALARM",
                mutableListOf("ACTION:DISPLAY", "DESCRIPTION:Reminder", "TRIGGER:${sign}PT${Math.abs(minutes)}M"),
            )
        }
    }

    private fun reminders(node: IcsComponent): List<Pair<IcsComponent, Int>> =
        node.children.filter { it.name == "VALARM" }.mapNotNull { a -> minutesBefore(a)?.let { a to it } }

    private fun stamp(node: IcsComponent) {
        node.set("DTSTAMP", "DTSTAMP:${Ics.utc(now)}")
        node.set("LAST-MODIFIED", "LAST-MODIFIED:${Ics.utc(now)}")
        node.get("SEQUENCE")?.let { IcsComponent.valueOf(it).trim().toIntOrNull() }.let { n ->
            if (n != null) node.set("SEQUENCE", "SEQUENCE:${n + 1}")
        }
    }

    private fun LocalDateTime.relevant(d: Draft): Any = if (d.allDay) toLocalDate() else this

    private fun length(e: VEvent): Long {
        val s = e.dateStart.value
        val days = !s.hasTime()
        fun day(d: Date) = d.toInstant().atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
        val end = e.dateEnd?.value
        val given = e.duration?.value?.toMillis()
        return if (days) (end?.let { day(it) - day(s) } ?: given?.div(86_400_000L) ?: 1L).coerceAtLeast(1)
        else (end?.let { it.time - s.time } ?: given ?: 0L).coerceAtLeast(0)
    }

    companion object {
        /** Our own property, so the age can be shown. Other software ignores it. */
        const val BIRTH_YEAR = "X-FASTCAL-BIRTH-YEAR"
        private val TRIGGER = Regex("([+-]?)P(?:(\\d+)W)?(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?")

        /** Minutes before the start for an on-screen reminder set relative to it, otherwise null. */
        fun minutesBefore(alarm: IcsComponent): Int? {
            val action = alarm.get("ACTION")?.let(IcsComponent::valueOf)?.trim()?.uppercase(Locale.ROOT)
            if (action != "DISPLAY" && action != "AUDIO") return null
            val line = alarm.get("TRIGGER") ?: return null
            if (line.contains("RELATED=END", ignoreCase = true)) return null
            val m = TRIGGER.matchEntire(IcsComponent.valueOf(line).trim().uppercase(Locale.ROOT)) ?: return null
            val (sign, w, d, h, min, s) = m.destructured
            fun n(v: String) = v.toIntOrNull() ?: 0
            val minutes = ((n(w) * 7 + n(d)) * 24 + n(h)) * 60 + n(min) + n(s) / 60
            return if (sign == "-") minutes else -minutes
        }
    }
}
