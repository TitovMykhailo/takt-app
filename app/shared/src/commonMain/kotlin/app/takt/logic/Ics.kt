package app.takt.logic

import app.takt.domain.model.EventColor
import app.takt.domain.model.EventSymbol
import app.takt.domain.model.TaktEvent
import app.takt.domain.text.Ru
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * One-off `.ics` transfer (prototype/source/planner.js, revision 6140ada), not a sync.
 *
 * Import: one linear pass over unfolded lines; strict `BEGIN`/`END` lines; nested components are skipped; recurring
 * events (`RRULE`, `RDATE`, `RECURRENCE-ID`), cancelled, all-day and impossible dates are skipped; `DURATION` is
 * supported; durations are wall-clock minutes, so clock-change days keep their slot. Times may be floating (local),
 * UTC (`Z`) or carry an IANA `TZID`; they are converted to the person's zone.
 */
object Ics {
    const val MAX_BYTES = 5 * 1024 * 1024

    /** [people]: names per event id (the sender and the participants, from a Takt invitation). [from]: the sender. */
    class ImportResult(
        val events: List<TaktEvent>,
        val duplicates: Int,
        val skipped: Int,
        val people: Map<String, List<String>> = emptyMap(),
        val from: String? = null,
    )

    // ---------- export ----------

    private fun esc(s: String) = s.replace("\\", "\\\\").replace(Regex("\r?\n|\r")) { "\\n" }.replace(Regex("[,;]")) { "\\" + it.value }

    private fun stamp(d: LocalDate, minute: Int): String {
        val day = if (minute >= 1440) d.plus(DatePeriod(days = 1)) else d
        val m = minute % 1440
        return "${day.year}${Ru.pad2(day.month.ordinal + 1)}${Ru.pad2(day.day)}T${Ru.pad2(m / 60)}${Ru.pad2(m % 60)}00"
    }

    /** Timed events only; local times with the zone named in `X-WR-TIMEZONE`. Lines fold at 74 UTF-8 bytes. */
    fun encode(events: List<TaktEvent>, zone: String, now: Instant): String {
        val utc = now.toLocalDateTime(TimeZone.UTC)
        val dtStamp = "${utc.year}${Ru.pad2(utc.month.ordinal + 1)}${Ru.pad2(utc.day)}T${Ru.pad2(utc.hour)}${Ru.pad2(utc.minute)}${Ru.pad2(utc.second)}Z"
        val lines = mutableListOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Takt//Calendar//RU", "CALSCALE:GREGORIAN", "X-WR-TIMEZONE:$zone")
        for (x in events) {
            val s = x.startMinute ?: continue
            lines += listOf(
                "BEGIN:VEVENT", "UID:${x.id}@takt.local", "DTSTAMP:$dtStamp",
                "DTSTART:${stamp(x.date, s)}", "DTEND:${stamp(x.date, s + x.durationMin)}",
                "SUMMARY:${esc(x.title)}", "DESCRIPTION:${esc(x.note)}", "END:VEVENT",
            )
        }
        lines += "END:VCALENDAR"
        return lines.joinToString("\r\n") { fold(it) } + "\r\n"
    }

    private fun fold(line: String): String {
        val out = StringBuilder()
        var part = StringBuilder()
        var bytes = 0
        var i = 0
        while (i < line.length) {
            val cp = line[i]
            val len = if (cp.isHighSurrogate() && i + 1 < line.length) 2 else 1
            val chunk = line.substring(i, i + len)
            val size = chunk.encodeToByteArray().size
            if (bytes + size > 74) {
                out.append(part).append("\r\n ")
                part = StringBuilder()
                bytes = 0
            }
            part.append(chunk)
            bytes += size
            i += len
        }
        return out.append(part).toString()
    }

    // ---------- import ----------

    /** Unfolds lines once, even when a value spans thousands of fragments. */
    internal fun lines(s: String): Sequence<String> = sequence {
        var i = if (s.isNotEmpty() && s[0] == '\uFEFF') 1 else 0
        while (i < s.length) {
            val sb = StringBuilder()
            while (true) {
                val start = i
                while (i < s.length && s[i] != '\r' && s[i] != '\n') i++
                sb.append(s, start, i)
                if (i < s.length && s[i] == '\r') i++
                if (i < s.length && s[i] == '\n') i++
                if (i >= s.length || (s[i] != ' ' && s[i] != '\t')) break
                i++
            }
            yield(sb.toString())
        }
    }

    private val fields = setOf(
        "DTSTART", "DTEND", "SUMMARY", "DESCRIPTION", "DURATION", "RRULE", "RDATE", "RECURRENCE-ID", "STATUS",
        // Written by Takt's invitations, so a friend's Takt keeps the colour, the icon and who is in it.
        "X-TAKT-COLOR", "X-TAKT-SYMBOL", "X-TAKT-FLEX", "X-TAKT-FROM", "X-TAKT-PEOPLE",
    )

    private class Prop(val key: String, val value: String, val tzid: String?)

    private fun property(line: String): Prop? {
        var quoted = false
        var key: String? = null
        var tzid: String? = null
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (ch == '"') quoted = !quoted
            if (!quoted && (ch == ';' || ch == ':')) {
                if (key == null) {
                    key = line.substring(0, i).uppercase()
                    if (key !in fields) return null
                }
                if (ch == ':') return Prop(key, line.substring(i + 1), tzid)
                if (line.regionMatches(i + 1, "TZID=", 0, 5, ignoreCase = true)) {
                    var j = i + 6
                    val q = j < line.length && line[j] == '"'
                    if (q) j++
                    val st = j
                    while (j < line.length && (if (q) line[j] != '"' else line[j] != ';' && line[j] != ':')) j++
                    tzid = line.substring(st, j)
                }
            }
            i++
        }
        return null
    }

    private val dateRx = Regex("""^(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2})?(Z?)$""", RegexOption.IGNORE_CASE)

    private enum class Kind { Floating, Utc, Zoned }

    private class Stamp(val local: LocalDateTime, val kind: Kind)

    /** Parses a date-time into the person's [zone]; null for impossible dates, all-day values and unknown zones. */
    private fun parseDate(v: String, tzid: String?, zone: TimeZone): Stamp? {
        val m = dateRx.find(v.trim()) ?: return null
        val (y, mo, d, h, mi, sec, z) = m.destructured
        val ldt = runCatching { LocalDateTime(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt(), sec.ifEmpty { "0" }.toInt()) }.getOrNull() ?: return null
        return when {
            z.isNotEmpty() -> Stamp(ldt.toInstant(UtcOffset.ZERO).toLocalDateTime(zone), Kind.Utc)
            tzid != null -> {
                val src = runCatching { TimeZone.of(tzid) }.getOrNull() ?: return null
                Stamp(ldt.toInstant(src).toLocalDateTime(zone), Kind.Zoned)
            }
            else -> Stamp(ldt, Kind.Floating)
        }
    }

    internal fun duration(t: String): Int? {
        val m = Regex("""^\+?P(?:(\d+)W|(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?)$""", RegexOption.IGNORE_CASE).find(t.trim()) ?: return null
        if (t.trim().endsWith("T", ignoreCase = true)) return null
        val g = m.groupValues.drop(1).map { it.ifEmpty { "0" }.toInt() }
        return (g[0] * 7 + g[1]) * 1440 + g[2] * 60 + g[3] + kotlin.math.round(g[4] / 60.0).toInt()
    }

    private fun unescape(s: String) = Regex("""\\([nN,;\\])""").replace(s) { if (it.groupValues[1] in setOf("n", "N")) "\n" else it.groupValues[1] }

    private fun minutesBetween(a: LocalDateTime, b: LocalDateTime): Long {
        // Wall-clock difference: both read as if in UTC, so a clock change does not stretch the slot.
        val ia = a.toInstant(UtcOffset.ZERO)
        val ib = b.toInstant(UtcOffset.ZERO)
        return (ib - ia).inWholeSeconds.let { kotlin.math.round(it / 60.0).toLong() }
    }

    private val dayOnly = Regex("""^(\d{4})(\d{2})(\d{2})$""")

    private fun toEvent(p: Map<String, Prop>, zone: TimeZone, zoneId: String, defaultDuration: Int, newId: () -> String): TaktEvent? {
        val summary = p["SUMMARY"]?.value ?: return null
        if (summary.isEmpty() || "RRULE" in p || "RDATE" in p || "RECURRENCE-ID" in p) return null
        if (p["STATUS"]?.value?.uppercase() == "CANCELLED") return null
        val color = EventColor.entries.firstOrNull { it.key == p["X-TAKT-COLOR"]?.value?.trim() } ?: EventColor.Gray
        val symbol = EventSymbol.entries.firstOrNull { it.key == p["X-TAKT-SYMBOL"]?.value?.trim() } ?: EventSymbol.Calendar
        // A Takt task without time travels as an all-day date; other calendars' all-day events stay skipped.
        p["X-TAKT-FLEX"]?.value?.trim()?.toIntOrNull()?.let { flexDur ->
            val m = dayOnly.find(p["DTSTART"]?.value?.trim().orEmpty()) ?: return null
            val d = runCatching { kotlinx.datetime.LocalDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull() ?: return null
            val x = TaktEvent(newId(), unescape(summary).trim().take(80), d, null, flexDur.coerceIn(1, 1440), zoneId,
                color = color, symbol = symbol, note = unescape(p["DESCRIPTION"]?.value ?: "").take(2000))
            return if (Conflicts.invalid(x) == null) x else null
        }
        val startProp = p["DTSTART"] ?: return null
        val start = parseDate(startProp.value, startProp.tzid, zone) ?: return null
        var dur = defaultDuration
        val endProp = p["DTEND"]
        if (endProp != null) {
            val end = parseDate(endProp.value, endProp.tzid, zone) ?: return null
            if (end.kind != start.kind) return null
            dur = minutesBetween(start.local, end.local).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
        } else if ("DURATION" in p) {
            dur = duration(p["DURATION"]!!.value) ?: return null
        }
        val x = TaktEvent(
            id = newId(),
            // The editor limits: 80 characters of title, 2000 of note.
            title = unescape(summary).trim().take(80),
            date = start.local.date,
            startMinute = start.local.hour * 60 + start.local.minute,
            durationMin = dur,
            timeZone = zoneId,
            color = color,
            symbol = symbol,
            note = unescape(p["DESCRIPTION"]?.value ?: "").take(2000),
        )
        return if (Conflicts.invalid(x) == null) x else null
    }

    /** A comma list where «\,» is a comma inside a name. */
    private fun splitList(v: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < v.length) {
            val ch = v[i]
            if (ch == '\\' && i + 1 < v.length) { cur.append(v[i]).append(v[i + 1]); i += 2; continue }
            if (ch == ',') { out += unescape(cur.toString()); cur.clear() } else cur.append(ch)
            i++
        }
        out += unescape(cur.toString())
        return out
    }

    private fun signature(x: TaktEvent) = Triple(x.date, x.startMinute, x.title.trim().lowercase())

    /**
     * Decodes [text]. Returns null when [requireCalendar] and there is no `BEGIN:VCALENDAR`.
     * Events equal to [existing] (date, start, title) or repeated in the file count as duplicates.
     */
    fun decode(
        text: String,
        existing: List<TaktEvent>,
        zoneId: String,
        defaultDuration: Int,
        newId: () -> String,
        requireCalendar: Boolean = false,
    ): ImportResult? {
        val zone = runCatching { TimeZone.of(zoneId) }.getOrElse { TimeZone.currentSystemDefault() }
        val out = mutableListOf<TaktEvent>()
        val names = mutableMapOf<String, List<String>>()
        var from: String? = null
        val seen = existing.map(::signature).toMutableSet()
        var dupes = 0
        var skip = 0
        var calendar = false
        var event: MutableMap<String, Prop>? = null
        val nested = ArrayDeque<String>()
        val marker = Regex("""^(BEGIN|END):([A-Z0-9-]+)$""", RegexOption.IGNORE_CASE)
        for (line in lines(text)) {
            val mk = marker.find(line)
            if (mk == null) {
                val ev = event ?: continue
                if (nested.isNotEmpty()) continue
                val prop = property(line) ?: continue
                if (prop.key !in ev) ev[prop.key] = prop
                continue
            }
            val name = mk.groupValues[2].uppercase()
            if (mk.groupValues[1].uppercase() == "BEGIN") {
                when {
                    event != null -> nested.addLast(name)
                    name == "VCALENDAR" -> calendar = true
                    name == "VEVENT" -> event = mutableMapOf()
                }
                continue
            }
            if (nested.isNotEmpty()) { if (nested.last() == name) nested.removeLast(); continue }
            val ev = event
            if (ev == null || name != "VEVENT") continue
            event = null
            val x = toEvent(ev, zone, zoneId, defaultDuration, newId)
            if (x == null) { skip++; continue }
            val sender = ev["X-TAKT-FROM"]?.value?.let(::unescape)?.trim()?.take(40)?.takeIf { it.isNotEmpty() }
            if (sender != null) from = sender
            val who = (listOfNotNull(sender) + (ev["X-TAKT-PEOPLE"]?.value?.let { splitList(it) } ?: emptyList()))
                .map { it.trim().take(40) }.filter { it.isNotEmpty() }.distinct().take(20)
            if (who.isNotEmpty()) names[x.id] = who
            val key = signature(x)
            if (key in seen) { dupes++; continue }
            seen += key
            out += x
        }
        if (event != null) skip++
        return if (requireCalendar && !calendar) null else ImportResult(out, dupes, skip, names.filterKeys { k -> out.any { it.id == k } }, from)
    }
}
