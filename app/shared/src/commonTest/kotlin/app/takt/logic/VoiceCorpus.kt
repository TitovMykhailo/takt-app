package app.takt.logic

import app.takt.Fixtures.today
import app.takt.domain.contracts.EventDraft
import app.takt.domain.contracts.InterpretRequest
import kotlinx.datetime.daysUntil

/**
 * A phrase and what a careful person would write down from it. Expectations are written as
 * «Название@день@время/минуты*»: the day is an offset from [today] (Friday, 18 December 2026), «-» for the time means
 * «no time», «*» a repeat. Parts left out are not checked. Titles compare case-insensitively.
 */
class Case(val phrase: String, val expected: List<String>, val note: String = "")

fun c(phrase: String, vararg expected: String) = Case(phrase, expected.toList())

object VoiceCorpus {
    data class Exp(val title: String, val day: Int?, val time: String?, val dur: Int?, val repeat: Boolean)

    fun parseExp(s: String): Exp {
        var rest = s
        val repeat = rest.endsWith("*").also { if (it) rest = rest.dropLast(1) }
        val dur = rest.substringAfterLast('/', "").toIntOrNull()?.also { rest = rest.substringBeforeLast('/') }
        val parts = rest.split('@')
        return Exp(parts[0], parts.getOrNull(1)?.toIntOrNull(), parts.getOrNull(2), dur, repeat)
    }

    fun describe(d: EventDraft): String =
        d.title + "@" + today.daysUntil(d.date) + "@" + (d.startMinute?.let { app.takt.domain.text.Ru.time(it) } ?: "-") + "/" + d.durationMin + (if (d.repeat != null) "*" else "")

    /** Null when the drafts match, else what went wrong. */
    fun check(case: Case, locale: String): String? {
        val r = CommandParser.parse(InterpretRequest(case.phrase, locale = locale, today = today, selectedDay = today, timeZone = "Europe/Kyiv", defaultDurationMin = 30))
        val got = r.drafts
        val exp = case.expected.map(::parseExp)
        val shown = got.joinToString(" | ", transform = ::describe)
        if (got.size != exp.size) return "«${case.phrase}»: ждали ${exp.size}, получили ${got.size}: $shown"
        for ((e, d) in exp.zip(got)) {
            val bad = mutableListOf<String>()
            if (!d.title.equals(e.title, ignoreCase = true)) bad += "название"
            if (e.day != null && today.daysUntil(d.date) != e.day) bad += "день"
            if (e.time != null && (if (e.time == "-") d.startMinute != null else d.startMinute?.let { app.takt.domain.text.Ru.time(it) } != e.time)) bad += "время"
            if (e.dur != null && d.durationMin != e.dur) bad += "длительность"
            if (e.repeat != (d.repeat != null)) bad += "повтор"
            if (bad.isNotEmpty()) return "«${case.phrase}»: ${bad.joinToString()} — ждали ${case.expected.joinToString(" | ")}, получили $shown"
        }
        return null
    }
}
