package app.takt.perf

import app.takt.Fixtures
import app.takt.data.CalendarCodec
import app.takt.domain.model.CalendarData
import app.takt.domain.model.Meeting
import app.takt.domain.model.MeetingPiece
import app.takt.domain.time.Days
import app.takt.logic.Search
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A big calendar (3000 events, 40 hour-long meetings, ~1.8 MB): a typed letter must search in a moment, and
 * saving and opening must stay short. Limits are generous (CI machines are slow); a phone is ~3× slower than here.
 */
class SpeedTest {
    private fun ms(block: () -> Unit): Double { val t = System.nanoTime(); block(); return (System.nanoTime() - t) / 1e6 }

    @Test
    fun bigCalendarStaysQuick() {
        val events = (0 until 3000).map {
            Fixtures.event("Событие $it с длинным названием", (it % 20) * 30 + 480, date = Days.shift(Fixtures.today, it / 6 - 250), id = "e$it").copy(note = "Заметка ".repeat(10))
        }
        val meetings = (0 until 40).map { m ->
            Meeting("m$m", "e$m", 3600, pieces = (0 until 70).map { MeetingPiece(it * 50, "Это фраза номер $it, сказанная на встрече, про бюджет и сроки. ".repeat(3)) })
        }
        val d = CalendarData(events = events, meetings = meetings)
        repeat(3) { CalendarCodec.decode(CalendarCodec.encode(d)) { "x" }; Search.run(d, "бюджет", Fixtures.today) }
        val text = CalendarCodec.encode(d)
        val encode = ms { CalendarCodec.encode(d) }
        val decode = ms { CalendarCodec.decode(text) { "x" } }
        val index = Search.Index(d)
        val query = ms { Search.run(index, "бюджет сроки", Fixtures.today) }
        println("SPEED size=${text.length / 1024}KB encode=${encode}ms decode=${decode}ms query=${query}ms")
        assertTrue(query < 40, "search per letter took $query ms")
        assertTrue(encode < 250 && decode < 500, "save $encode ms, open $decode ms")
    }

    @Test
    fun voicePhrasesAreParsedAtOnce() {
        val phrases = (app.takt.logic.russianCorpus + app.takt.logic.ukrainianCorpus + app.takt.logic.englishCorpus).map { it.phrase }
        val long = "Так, завтра с утра зарядка, потом в 10 стоматолог, после него зайти в аптеку, ещё купить продукты, " +
            "хотя нет, лучше в пятницу, в 15 созвон с Олей на час, срочно позвонить в банк, до обеда отправить договор, " +
            "в половине седьмого йога, если будет время погулять, по вторникам английский и вечером позвонить маме"
        fun parse(p: String) = app.takt.logic.CommandParser.parse(
            app.takt.domain.contracts.InterpretRequest(p, today = Fixtures.today, selectedDay = Fixtures.today, timeZone = "Europe/Kyiv", defaultDurationMin = 30),
        )
        repeat(3) { phrases.forEach(::parse); parse(long) }
        val all = ms { phrases.forEach(::parse) }
        val worst = phrases.maxOf { p -> ms { parse(p) } }
        val longMs = ms { parse(long) }
        println("VOICE ${phrases.size} phrases ${all}ms, slowest ${worst}ms, long brain dump ${longMs}ms (${parse(long).drafts.size} tasks)")
        assertTrue(worst < 50 && longMs < 100, "slowest $worst ms, long $longMs ms")
    }
}
