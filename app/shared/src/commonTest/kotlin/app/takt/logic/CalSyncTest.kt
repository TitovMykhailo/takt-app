package app.takt.logic

import app.takt.domain.model.CalendarData
import app.takt.domain.model.TaktEvent
import app.takt.platform.CalendarSync
import app.takt.platform.SysEvent
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CalSyncTest {
    private val today = LocalDate(2026, 12, 19)
    private val zone = "Europe/Kyiv"

    /** The phone's «Такт» calendar in memory. */
    private class FakePhone(var calendarId: String = "cal-1") : CalendarSync {
        val items = linkedMapOf<String, SysEvent>()
        private var next = 0
        var saves = 0

        override fun prepare(): String = calendarId
        override fun list(calendarId: String, from: LocalDate, to: LocalDate, zone: String) =
            items.values.filter { it.date in from..to }
        override fun get(id: String, zone: String) = items[id]
        override fun save(calendarId: String, id: String?, e: TaktEvent, zone: String): String {
            saves++
            val key = id ?: "sys-${++next}"
            // The phone keeps all-day items a whole day long.
            items[key] = SysEvent(key, e.title, e.date, e.startMinute, if (e.startMinute == null) 1440 else e.durationMin, e.note)
            return key
        }
        override fun remove(id: String) { items.remove(id) }
    }

    private var ids = 0
    private fun newId() = "new-${++ids}"
    private fun ev(id: String, title: String, date: LocalDate = today, start: Int? = 600, dur: Int = 60) =
        TaktEvent(id = id, title = title, date = date, startMinute = start, durationMin = dur, timeZone = zone)

    private fun sync(d: CalendarData, phone: FakePhone): CalendarData =
        CalSync.run(d, phone, phone.calendarId, today, zone, ::newId).applyTo(d)

    @Test
    fun newTaktEventsGoToThePhoneAndStayQuiet() {
        val phone = FakePhone()
        var d = CalendarData(events = listOf(ev("a", "Зал"), ev("b", "Отчёт", start = null), ev("old", "Давно", date = LocalDate(2026, 1, 1))))
        d = sync(d, phone)
        assertEquals(setOf("Зал", "Отчёт"), phone.items.values.map { it.title }.toSet())
        assertEquals(2, d.syncLinks.size)
        val saves = phone.saves
        val again = CalSync.run(d, phone, "cal-1", today, zone, ::newId)
        assertEquals(saves, phone.saves, "nothing changed — nothing is written")
        assertTrue(!again.changesTakt)
    }

    @Test
    fun changesTravelBothWaysAndTaktWinsAConflict() {
        val phone = FakePhone()
        var d = sync(CalendarData(events = listOf(ev("a", "Зал"), ev("b", "Врач"))), phone)
        val sa = d.syncLinks.first { it.taktId == "a" }.systemId
        val sb = d.syncLinks.first { it.taktId == "b" }.systemId

        // The phone moves «Зал»; Takt renames «Врач».
        phone.items[sa] = phone.items[sa]!!.copy(startMinute = 18 * 60)
        d = d.copy(events = d.events.map { if (it.id == "b") it.copy(title = "Стоматолог") else it })
        d = sync(d, phone)
        assertEquals(18 * 60, d.events.first { it.id == "a" }.startMinute)
        assertEquals("Стоматолог", phone.items[sb]!!.title)

        // Both change «Зал»: Takt wins.
        phone.items[sa] = phone.items[sa]!!.copy(title = "Бассейн")
        d = d.copy(events = d.events.map { if (it.id == "a") it.copy(title = "Тренировка") else it })
        d = sync(d, phone)
        assertEquals("Тренировка", phone.items[sa]!!.title)
        assertEquals("Тренировка", d.events.first { it.id == "a" }.title)
    }

    @Test
    fun itemsAddedOnThePhoneComeToTakt() {
        val phone = FakePhone()
        var d = sync(CalendarData(), phone)
        phone.items["x"] = SysEvent("x", "Кофе с Аней", LocalDate(2026, 12, 21), 9 * 60, 30, "у окна")
        phone.items["y"] = SysEvent("y", "Отпуск", LocalDate(2026, 12, 28), null, 1440)
        d = sync(d, phone)
        val coffee = d.events.first { it.title == "Кофе с Аней" }
        assertEquals(9 * 60, coffee.startMinute)
        assertEquals(30, coffee.durationMin)
        assertEquals("у окна", coffee.note)
        assertNull(d.events.first { it.title == "Отпуск" }.startMinute)
        assertEquals(2, phone.items.size, "imported items are not pushed back as copies")
        assertEquals(2, d.syncLinks.size)
    }

    @Test
    fun deletionsTravelBothWays() {
        val phone = FakePhone()
        var d = sync(CalendarData(events = listOf(ev("a", "Зал"), ev("b", "Врач"))), phone)
        val sa = d.syncLinks.first { it.taktId == "a" }.systemId
        // Deleted on the phone → gone in Takt; deleted in Takt → gone on the phone.
        phone.items.remove(sa)
        d = d.copy(events = d.events.filter { it.id != "b" })
        d = sync(d, phone)
        assertTrue(d.events.isEmpty())
        assertTrue(phone.items.isEmpty())
        assertTrue(d.syncLinks.isEmpty())
    }

    @Test
    fun anEmptiedOrNewCalendarDeletesNothing() {
        val phone = FakePhone()
        val events = (1..6).map { ev("e$it", "Дело $it", start = 8 * 60 + it * 60) }
        var d = sync(CalendarData(events = events), phone)
        // Everything vanished at once: Takt keeps its events and fills the calendar again.
        phone.items.clear()
        d = sync(d, phone)
        assertEquals(6, d.events.size)
        assertEquals(6, phone.items.size)

        // The calendar was made anew (another id): pairs start afresh, still nothing deleted.
        phone.calendarId = "cal-2"
        phone.items.clear()
        d = sync(d, phone)
        assertEquals(6, d.events.size)
        assertEquals(6, phone.items.size)
        assertEquals("cal-2", d.syncCalendar)
    }

    @Test
    fun anAllDayEventDoesNotBounce() {
        val phone = FakePhone()
        var d = sync(CalendarData(events = listOf(ev("a", "Отчёт", start = null, dur = 30))), phone)
        val saves = phone.saves
        d = sync(d, phone)
        d = sync(d, phone)
        assertEquals(saves, phone.saves)
        assertEquals(30, d.events.single().durationMin)
    }
}
