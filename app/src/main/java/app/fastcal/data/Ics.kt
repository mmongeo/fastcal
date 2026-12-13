package app.fastcal.data

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** An iCalendar component as plain lines, so whatever we don't understand is written back unchanged. */
class IcsComponent(
    val name: String,
    val props: MutableList<String> = mutableListOf(),
    val children: MutableList<IcsComponent> = mutableListOf(),
) {
    fun get(prop: String): String? = props.firstOrNull { nameOf(it) == prop }
    fun remove(vararg names: String) { props.removeAll { nameOf(it) in names } }

    /** Replaces every [prop] with one [line], or just removes them if it's null. */
    fun set(prop: String, line: String?) {
        val at = props.indexOfFirst { nameOf(it) == prop }
        remove(prop)
        if (line != null) props.add(if (at >= 0) at else props.size, line)
    }

    fun copy(): IcsComponent =
        IcsComponent(name, props.toMutableList(), children.mapTo(mutableListOf()) { it.copy() })

    override fun toString(): String = buildString { write(this) }

    private fun write(out: StringBuilder) {
        out.append("BEGIN:$name\r\n")
        props.forEach { out.append(Ics.fold(it)).append("\r\n") }
        children.forEach { it.write(out) }
        out.append("END:$name\r\n")
    }

    companion object {
        fun nameOf(line: String) = line.substringBefore(':').substringBefore(';').uppercase(Locale.ROOT)
        fun valueOf(line: String): String {
            // Parameters may hold quoted colons.
            var quoted = false
            line.forEachIndexed { i, c ->
                if (c == '"') quoted = !quoted
                if (c == ':' && !quoted) return line.substring(i + 1)
            }
            return ""
        }

        fun parse(ics: String): IcsComponent {
            val lines = ics.replace("\r\n", "\n").replace("\n ", "").replace("\n\t", "").split('\n')
            val root = IcsComponent("")
            val stack = ArrayDeque(listOf(root))
            for (line in lines) when {
                line.isBlank() -> Unit
                line.startsWith("BEGIN:", ignoreCase = true) ->
                    stack.addLast(IcsComponent(line.substring(6).trim().uppercase(Locale.ROOT)).also { stack.last().children += it })
                line.startsWith("END:", ignoreCase = true) -> if (stack.size > 1) stack.removeLast()
                else -> stack.last().props += line
            }
            return root.children.first { it.name == "VCALENDAR" }
        }
    }
}

object Ics {
    val LOCAL: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ROOT)
    val DATE: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
    private const val SLASH = "\\"

    fun utc(i: Instant): String = i.atOffset(ZoneOffset.UTC).format(LOCAL) + "Z"

    fun escape(s: String): String = s.replace(SLASH, SLASH + SLASH).replace(";", "$SLASH;").replace(",", "$SLASH,")
        .replace("\r\n", "\n").replace("\r", "\n").replace("\n", SLASH + "n")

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

    /** Whether other software will recognize the zone by name. */
    fun isNamed(zone: ZoneId) = '/' in zone.id && !zone.id.startsWith("Etc/")

    /** Describes [zone] by its actual clock changes from just before [at] on. */
    fun timeZone(zone: ZoneId, at: Instant): IcsComponent {
        val result = IcsComponent("VTIMEZONE", mutableListOf("TZID:${zone.id}"))
        val rules = zone.rules
        fun observance(from: LocalDateTime, before: ZoneOffset, after: ZoneOffset, daylight: Boolean) {
            result.children += IcsComponent(
                if (daylight) "DAYLIGHT" else "STANDARD",
                mutableListOf("DTSTART:${from.format(LOCAL)}", "TZOFFSETFROM:${offset(before)}", "TZOFFSETTO:${offset(after)}"),
            )
        }
        var transition = rules.previousTransition(at.plusSeconds(1))
        if (transition == null) {
            val o = rules.getOffset(at)
            observance(LocalDateTime.of(1970, 1, 1, 0, 0), o, o, false)
            transition = rules.nextTransition(at)
        }
        // Enough for repeating events too; software that knows the zone by name ignores this anyway.
        var count = 0
        while (transition != null && count++ < 20) {
            observance(
                transition.dateTimeBefore, transition.offsetBefore, transition.offsetAfter,
                rules.isDaylightSavings(transition.instant),
            )
            transition = rules.nextTransition(transition.instant)
        }
        return result
    }

    private fun offset(o: ZoneOffset): String {
        val s = Math.abs(o.totalSeconds)
        return (if (o.totalSeconds < 0) "-" else "+") + "%02d%02d".format(Locale.ROOT, s / 3600, s / 60 % 60)
    }
}
