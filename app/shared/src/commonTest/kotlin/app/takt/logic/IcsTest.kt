package app.takt.logic

import app.takt.Fixtures
import app.takt.Fixtures.event
import app.takt.domain.model.TaktEvent
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** The .ics checks of prototype/source/unit.js plus time zones and export. */
class IcsTest {
    private var n = 0
    private fun decode(s: String, existing: List<TaktEvent> = emptyList(), zone: String = "Europe/Berlin", require: Boolean = false) =
        Ics.decode(s, existing, zone, 30, { "imp${++n}" }, require)

    private fun eventIcs(props: String = "", start: String = "20260228T100000") = "BEGIN:VEVENT\nDTSTART:$start\nSUMMARY:Тест\n$props\nEND:VEVENT\n"
    private val now = Instant.parse("2026-12-18T07:00:00Z")

    @Test
    fun roundTripWithEscapesAndRepeatImport() {
        val original = Fixtures.demoDay().filter { it.startMinute != null }.toMutableList()
        original[0] = original[0].copy(note = "проверка\\текста, точек; и переносов\n".repeat(6))
        val txt = Ics.encode(original + event("Без времени", null), "Europe/Berlin", now)
        assertTrue(txt.lines().all { it.encodeToByteArray().size <= 75 }, "folded at 74 bytes plus the leading space")
        assertTrue(txt.contains("X-WR-TIMEZONE:Europe/Berlin"))
        assertEquals(original.size, Regex("BEGIN:VEVENT").findAll(txt).count(), "events without time are not exported")
        assertEquals(original.size, decode(txt, original)!!.duplicates, "importing the same file again finds only duplicates")
        val back = decode(txt)!!.events
        assertEquals(original.map { listOf(it.title, it.date, it.startMinute, it.durationMin, it.note) }, back.map { listOf(it.title, it.date, it.startMinute, it.durationMin, it.note) })
    }

    @Test
    fun endAtMidnightIsNextDay() {
        val txt = Ics.encode(listOf(event("Поздно", 1380, 60)), "Europe/Berlin", now)
        assertTrue(txt.contains("DTEND:20261219T000000"))
        assertEquals(60, decode(txt)!!.events.single().durationMin)
    }

    @Test
    fun mixedCaseNestedAndFolded() {
        val mixed = "begin:vevent\r\nBegin:VAlarm\r\nSUMMARY:Будильник\r\nDESCRIPTION:Лишнее\r\nRRULE:FREQ=DAILY\r\nDURATION:PT5M\r\nEnd:VAlarm\r\n" +
            "dtstart:20260228T100000\r\nsummary;X-LABEL=\"a:b\":Встре\r\n\tча: тест\r\ndescription:до END:VEVENT и после\r\nend:vevent"
        val r = decode(mixed)!!.events
        assertEquals(listOf(listOf<Any?>("Встреча: тест", "до END:VEVENT и после", 600, 30)), r.map { listOf(it.title, it.note, it.startMinute, it.durationMin) })
    }

    @Test
    fun strictMarkers() {
        assertEquals(0, decode("X-" + eventIcs())!!.events.size)
        assertEquals(1, decode(eventIcs().replace("END:VEVENT", "END:VEVENT-extra"))!!.skipped)
        val open = decode(eventIcs().split("END:VEVENT")[0])!!
        assertEquals(Triple(0, 0, 1), Triple(open.events.size, open.duplicates, open.skipped))
        assertNull(decode(eventIcs(), require = true), "a file without VCALENDAR is not a calendar")
        assertNotNull(decode("BEGIN:VCALENDAR\n" + eventIcs() + "END:VCALENDAR", require = true))
    }

    @Test
    fun unsupportedAreSkipped() {
        for (prop in listOf("rrule:FREQ=DAILY", "RDATE:20260301T100000", "recurrence-id:20260228T100000", "dtend:20260230T113000", "STATUS:cancelled", "DTEND;TZID=Europe/Berlin:20260228T110000")) {
            val r = decode(eventIcs(prop))!!
            assertEquals(Triple(0, 0, 1), Triple(r.events.size, r.duplicates, r.skipped), prop)
        }
        for (start in listOf("20260230T100000", "20260230T100000Z", "20260228T240000", "20260228")) assertEquals(1, decode(eventIcs("", start))!!.skipped, start)
        assertEquals(1, decode(eventIcs("", "20260228T100000").replace("DTSTART:", "DTSTART;TZID=Mars/Olympus:"))!!.skipped, "unknown zones are skipped")
    }

    @Test
    fun durationsAndPrecedence() {
        for ((span, n) in listOf("PT2H" to 120, "PT1H30M" to 90, "P1D" to 1440)) assertEquals(n, decode(eventIcs("duration:$span", "20260228T000000"))!!.events.single().durationMin)
        assertEquals(60, decode(eventIcs("DURATION:PT2H\nDTEND:20260228T110000"))!!.events.single().durationMin, "DTEND wins")
        assertNull(Ics.duration("PT"))
        assertEquals(10080, Ics.duration("P1W"))
    }

    @Test
    fun clockChangeDaysKeepWallClockMinutes() {
        for (key in listOf("20260329", "20261025")) assertEquals(180, decode(eventIcs("DTEND:${key}T043000", "${key}T013000"))!!.events.single().durationMin, key)
        val utc = decode(eventIcs("DTEND:20260329T023000Z", "20260329T003000Z"))!!.events.single()
        assertEquals(180, utc.durationMin)
        assertEquals(90, utc.startMinute, "00:30Z is 01:30 in Berlin before the change")
    }

    @Test
    fun timeZonesConvertToThePersonsZone() {
        val ny = decode(eventIcs("DTEND;TZID=America/New_York:20261218T100000", "20261218T090000").replace("DTSTART:", "DTSTART;TZID=America/New_York:"))!!.events.single()
        assertEquals(LocalDate(2026, 12, 18), ny.date)
        assertEquals(15 * 60, ny.startMinute, "09:00 New York is 15:00 Berlin")
        assertEquals(60, ny.durationMin)
        val late = decode(eventIcs("", "20261218T233000Z"))!!.events.single()
        assertEquals(LocalDate(2026, 12, 19) to 30, late.date to late.startMinute, "the date changes with the zone")
        val tokyo = decode(eventIcs("", "20261218T233000Z"), zone = "Asia/Tokyo")!!.events.single()
        assertEquals(LocalDate(2026, 12, 19) to 8 * 60 + 30, tokyo.date to tokyo.startMinute)
    }

    @Test
    fun duplicatesInsideOneFile() {
        val r = decode("BEGIN:VCALENDAR\n" + eventIcs() + eventIcs().replace("Тест", " тест ") + "END:VCALENDAR")!!
        assertEquals(1, r.events.size)
        assertEquals(1, r.duplicates)
    }

    @Test
    fun brokenHugeLineIsLinear() {
        val broken = "BEGIN:VEVENT\n"
        val text = broken.repeat(Ics.MAX_BYTES / broken.length + 1).take(Ics.MAX_BYTES)
        val r = decode(text)!!
        assertEquals(Triple(0, 0, 1), Triple(r.events.size, r.duplicates, r.skipped))
        val folded = "BEGIN:VEVENT\nDTSTART:20260228T100000\nSUMMARY:" + "a\n ".repeat(200_000) + "\nEND:VEVENT"
        // 200 000 folded characters are unfolded in linear time, then cut to the editor's 80.
        assertEquals("a".repeat(80), decode(folded)!!.events.single().title)
    }
}
