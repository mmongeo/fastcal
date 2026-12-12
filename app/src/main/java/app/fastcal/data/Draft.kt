package app.fastcal.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** A new event as entered by the user. [end] is inclusive for all-day events, which ignore the times. */
data class Draft(
    /** Fixed when the form opens, so saving again after a lost reply can't create a duplicate. */
    val uid: String,
    val calendarUrl: String,
    val title: String,
    val location: String,
    val notes: String,
    val allDay: Boolean,
    val start: LocalDateTime,
    val end: LocalDateTime,
) {
    fun toIcs(zone: ZoneId, now: Instant = Instant.now()): String {
        // Plain UTC for zones without a name other software would recognize.
        val named = '/' in zone.id && !zone.id.startsWith("Etc/")
        fun time(t: LocalDateTime) =
            if (named) ";TZID=${zone.id}:${t.format(LOCAL)}" else ":${utc(t.atZone(zone).toInstant())}"
        val lines = buildList {
            add("BEGIN:VCALENDAR")
            add("VERSION:2.0")
            add("PRODID:-//FastCal//Android//EN")
            if (!allDay && named) addAll(timeZone(zone, start.atZone(zone).toInstant()))
            add("BEGIN:VEVENT")
            add("UID:$uid")
            add("DTSTAMP:${utc(now)}")
            add("CREATED:${utc(now)}")
            add("SUMMARY:${escape(title)}")
            if (allDay) {
                add("DTSTART;VALUE=DATE:${start.toLocalDate().format(DATE)}")
                add("DTEND;VALUE=DATE:${end.toLocalDate().plusDays(1).format(DATE)}")
                add("TRANSP:TRANSPARENT")
            } else {
                add("DTSTART${time(start)}")
                add("DTEND${time(end)}")
            }
            if (location.isNotBlank()) add("LOCATION:${escape(location)}")
            if (notes.isNotBlank()) add("DESCRIPTION:${escape(notes)}")
            add("END:VEVENT")
            add("END:VCALENDAR")
        }
        return lines.joinToString("") { fold(it) + "\r\n" }
    }

    /** Describes [zone] by its actual clock changes around the event. */
    private fun timeZone(zone: ZoneId, at: Instant): List<String> = buildList {
        add("BEGIN:VTIMEZONE")
        add("TZID:${zone.id}")
        val rules = zone.rules
        fun observance(from: LocalDateTime, before: ZoneOffset, after: ZoneOffset, daylight: Boolean) {
            val kind = if (daylight) "DAYLIGHT" else "STANDARD"
            add("BEGIN:$kind")
            add("DTSTART:${from.format(LOCAL)}")
            add("TZOFFSETFROM:${offset(before)}")
            add("TZOFFSETTO:${offset(after)}")
            add("END:$kind")
        }
        var transition = rules.previousTransition(at.plusSeconds(1))
        if (transition == null) {
            val o = rules.getOffset(at)
            observance(LocalDateTime.of(1970, 1, 1, 0, 0), o, o, false)
            transition = rules.nextTransition(at)
        }
        var count = 0
        while (transition != null && count++ < 5) {
            observance(
                transition.dateTimeBefore, transition.offsetBefore, transition.offsetAfter,
                rules.isDaylightSavings(transition.instant),
            )
            transition = rules.nextTransition(transition.instant)
        }
        add("END:VTIMEZONE")
    }

    private companion object {
        val LOCAL: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
        val DATE: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE

        fun utc(i: Instant) = i.atOffset(ZoneOffset.UTC).format(LOCAL) + "Z"

        fun offset(o: ZoneOffset): String {
            val s = Math.abs(o.totalSeconds)
            val sign = if (o.totalSeconds < 0) "-" else "+"
            return sign + "%02d%02d".format(java.util.Locale.ROOT, s / 3600, s / 60 % 60)
        }

        fun escape(s: String) = s.trim().replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,")
            .replace("\r\n", "\n").replace("\r", "\n").replace("\n", "\\n")

        /** Lines may be at most 75 bytes; longer ones continue after a leading space. */
        fun fold(line: String): String {
            val out = StringBuilder()
            var bytes = 0
            var i = 0
            while (i < line.length) {
                val cp = line.codePointAt(i)
                val size = when { cp < 0x80 -> 1; cp < 0x800 -> 2; cp < 0x10000 -> 3; else -> 4 }
                if (bytes + size > 75) { out.append("\r\n "); bytes = 1 }
                out.appendCodePoint(cp)
                bytes += size
                i += Character.charCount(cp)
            }
            return out.toString()
        }
    }
}
