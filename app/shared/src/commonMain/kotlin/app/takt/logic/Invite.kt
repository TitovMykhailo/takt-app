package app.takt.logic

import app.takt.domain.text.tr

import app.takt.domain.model.TaktEvent
import app.takt.domain.text.Ru
import app.takt.domain.time.Days
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * An invitation that works without any server: a message with «add to Google / Outlook» links (those services
 * open a ready event from the link alone) and an .ics file that Apple Calendar and every other calendar opens.
 * Times go out in UTC, so the other person sees them in their own time zone.
 */
object Invite {
    class Message(val text: String, val ics: String, val fileName: String)

    /** [from]: the sender's name; [people]: the other participants' names. */
    fun build(e: TaktEvent, now: Instant, from: String = "", people: List<String> = emptyList()): Message {
        val zone = runCatching { TimeZone.of(e.timeZone) }.getOrElse { TimeZone.currentSystemDefault() }
        val title = e.title.ifBlank { tr("Встреча") }
        val whenLine = Ru.weekday(e.date) + ", " + Ru.dayMonth(e.date) + (e.startMinute?.let { ", " + Ru.range(e) } ?: tr(", весь день"))
        val google = "https://calendar.google.com/calendar/render?action=TEMPLATE" +
            "&text=" + enc(title) + "&dates=" + googleDates(e, zone) +
            (if (e.note.isNotBlank()) "&details=" + enc(e.note) else "")
        val outlook = "https://outlook.live.com/calendar/0/deeplink/compose?path=%2Fcalendar%2Faction%2Fcompose&rru=addevent" +
            "&subject=" + enc(title) + outlookDates(e, zone) +
            (if (e.note.isNotBlank()) "&body=" + enc(e.note) else "")
        val text = buildString {
            appendLine("$title — $whenLine")
            if (e.note.isNotBlank()) appendLine(e.note.trim())
            if (people.isNotEmpty()) appendLine(tr("Участники: ") + (listOfNotNull(from.trim().ifEmpty { null }) + people).joinToString(", "))
            appendLine()
            appendLine(tr("Добавить в Google Календарь: {0}", google))
            appendLine(tr("Добавить в Outlook: {0}", outlook))
            append(tr("Apple Календарь и другие: открой приложенный файл .ics"))
        }
        val name = title.filter { it.isLetterOrDigit() || it == ' ' || it == '-' }.trim().ifEmpty { tr("Встреча") }.take(40) + ".ics"
        return Message(text, ics(e, title, zone, now, from.trim(), people), name)
    }

    private fun utc(d: LocalDate, minute: Int, zone: TimeZone): LocalDateTime {
        val day = Days.shift(d, minute / 1440)
        val m = minute % 1440
        return LocalDateTime(day, LocalTime(m / 60, m % 60)).toInstant(zone).toLocalDateTime(TimeZone.UTC)
    }

    private fun basic(t: LocalDateTime) = "${t.year}${Ru.pad2(t.month.ordinal + 1)}${Ru.pad2(t.day)}T${Ru.pad2(t.hour)}${Ru.pad2(t.minute)}00Z"
    private fun dateOnly(d: LocalDate) = "${d.year}${Ru.pad2(d.month.ordinal + 1)}${Ru.pad2(d.day)}"
    private fun iso(t: LocalDateTime) = "${t.year}-${Ru.pad2(t.month.ordinal + 1)}-${Ru.pad2(t.day)}T${Ru.pad2(t.hour)}:${Ru.pad2(t.minute)}:00Z"
    private fun isoDate(d: LocalDate) = "${d.year}-${Ru.pad2(d.month.ordinal + 1)}-${Ru.pad2(d.day)}"

    private fun googleDates(e: TaktEvent, zone: TimeZone): String {
        val s = e.startMinute ?: return dateOnly(e.date) + "/" + dateOnly(Days.shift(e.date, 1))
        return basic(utc(e.date, s, zone)) + "/" + basic(utc(e.date, s + e.durationMin, zone))
    }

    private fun outlookDates(e: TaktEvent, zone: TimeZone): String {
        val s = e.startMinute ?: return "&startdt=" + isoDate(e.date) + "&enddt=" + isoDate(Days.shift(e.date, 1)) + "&allday=true"
        return "&startdt=" + enc(iso(utc(e.date, s, zone))) + "&enddt=" + enc(iso(utc(e.date, s + e.durationMin, zone)))
    }

    private fun ics(e: TaktEvent, title: String, zone: TimeZone, now: Instant, from: String, people: List<String>): String {
        val stamp = basic(now.toLocalDateTime(TimeZone.UTC))
        val time = e.startMinute?.let { s ->
            listOf("DTSTART:" + basic(utc(e.date, s, zone)), "DTEND:" + basic(utc(e.date, s + e.durationMin, zone)))
        } ?: listOf("DTSTART;VALUE=DATE:" + dateOnly(e.date), "DTEND;VALUE=DATE:" + dateOnly(Days.shift(e.date, 1)))
        val lines = listOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Takt//Invite//RU", "METHOD:PUBLISH", "BEGIN:VEVENT",
            "UID:${e.id}@takt.local", "DTSTAMP:$stamp") + time +
            listOf("SUMMARY:" + esc(title)) + (if (e.note.isNotBlank()) listOf("DESCRIPTION:" + esc(e.note)) else emptyList()) +
            // Takt's own fields: other calendars ignore them, a friend's Takt keeps colour, icon and people.
            listOf("X-TAKT-COLOR:" + e.color.key, "X-TAKT-SYMBOL:" + e.symbol.key) +
            (if (e.startMinute == null) listOf("X-TAKT-FLEX:" + e.durationMin) else emptyList()) +
            (if (from.isNotEmpty()) listOf("X-TAKT-FROM:" + esc(from)) else emptyList()) +
            (if (people.isNotEmpty()) listOf("X-TAKT-PEOPLE:" + people.joinToString(",") { esc(it) }) else emptyList()) +
            listOf("END:VEVENT", "END:VCALENDAR")
        return lines.joinToString("\r\n") + "\r\n"
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\n", "\\n")

    /** Percent-encoding of UTF-8 for a query value. */
    fun enc(s: String): String = buildString {
        for (b in s.encodeToByteArray()) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (ch.isLetterOrDigit() && c < 128 || ch in "-_.~") append(ch)
            else append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
    }
}

/** The plan in plain text, for Siri, Shortcuts and AI assistants. */
object PlanText {
    fun days(events: List<TaktEvent>, from: LocalDate, count: Int, today: LocalDate): String = (0 until count).joinToString("\n\n") { i ->
        val d = Days.shift(from, i)
        val list = events.filter { it.date == d }.sortedWith(compareBy({ it.startMinute ?: 1500 }, { it.title }))
        val head = (if (d == today) tr("Сегодня") else if (d == Days.shift(today, 1)) tr("Завтра") else Ru.weekday(d)) + ", " + Ru.dayMonth(d)
        if (list.isEmpty()) tr("{0}: свободно", head)
        else head + ":\n" + list.joinToString("\n") { e ->
            "• " + (e.startMinute?.let { Ru.range(e) + " " } ?: tr("без времени · ")) + e.title + if (e.done) tr(" (готово)") else ""
        }
    }
}
