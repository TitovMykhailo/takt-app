package app.takt.logic

import app.takt.Fixtures.today
import app.takt.domain.contracts.EventDraft
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.text.Ru
import kotlinx.datetime.daysUntil
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Measures the on-device parser on phrases it was not tuned on, one number per skill. It reports and has no quality
 * bar on purpose: a bar on a blind set would push someone to tune on it. Only «nothing crashed» is asserted.
 */
class BlindMetricsTest {
    private class Score { var ok = 0; var all = 0; fun add(good: Boolean) { all++; if (good) ok++ }; override fun toString() = "$ok/$all" }

    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 }.toSet()

    /** Pairs drafts with expected tasks by shared title words, so one missed task does not spoil the ones after it. */
    private fun match(exp: List<VoiceCorpus.Exp>, got: List<EventDraft>): List<Pair<VoiceCorpus.Exp, EventDraft?>> {
        val left = got.toMutableList()
        return exp.map { e ->
            val best = left.maxByOrNull { (words(it.title) intersect words(e.title)).size }?.takeIf { (words(it.title) intersect words(e.title)).isNotEmpty() }
            if (best != null) left.remove(best)
            e to best
        }
    }

    private fun measure(name: String, corpus: List<Case>, locale: String) {
        val whole = Score(); val title = Score(); val day = Score(); val time = Score(); val dur = Score(); val repeat = Score()
        var missed = 0; var extra = 0; var expected = 0
        val wrong = mutableListOf<String>()
        for (case in corpus) {
            val r = CommandParser.parse(InterpretRequest(case.phrase, locale = locale, today = today, selectedDay = today, timeZone = "Europe/Kyiv", defaultDurationMin = 30))
            val pairs = match(case.expected.map(VoiceCorpus::parseExp), r.drafts)
            expected += pairs.size; missed += pairs.count { it.second == null }; extra += r.drafts.size - pairs.count { it.second != null }
            for ((e, d) in pairs) {
                if (d == null) continue
                title.add(d.title.equals(e.title, ignoreCase = true))
                e.day?.let { day.add(today.daysUntil(d.date) == it) }
                e.time?.let { t -> time.add(if (t == "-") d.startMinute == null else d.startMinute?.let { Ru.time(it) } == t) }
                e.dur?.let { dur.add(d.durationMin == it) }
                if (e.repeat || d.repeat != null) repeat.add(e.repeat == (d.repeat != null))
            }
            val bad = VoiceCorpus.check(case, locale)
            whole.add(bad == null); if (bad != null) wrong += bad
        }
        println("BLIND $name: phrases $whole; tasks found ${expected - missed}/$expected, missed $missed, false $extra; title $title; date $day; time $time; length $dur; repeat $repeat")
        wrong.forEach { println("  ✗ $it") }
        assertTrue(whole.all == corpus.size)
    }

    @Test fun russian1() = measure("ru-1", blindRussian1, "ru-RU")
    @Test fun ukrainian1() = measure("uk-1", blindUkrainian1, "uk-UA")
    @Test fun english1() = measure("en-1", blindEnglish1, "en-US")
}
