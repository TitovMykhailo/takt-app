package app.takt.logic

import app.takt.Fixtures
import app.takt.Fixtures.event
import app.takt.domain.model.EventColor
import app.takt.domain.model.EventSymbol
import app.takt.domain.model.Person
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PeopleTest {
    @Test
    fun loadLevels() {
        assertEquals(listOf(0, 1, 1, 2, 3, 4), listOf(0, 30, 120, 200, 360, 480).map(Load::level))
        assertNull(Load.color(0))
        assertEquals(EventColor.Pink, Load.color(4))
        val m = Load.minutes(Fixtures.demoDay())
        assertEquals(Fixtures.demoDay().sumOf { it.durationMin }, m[Fixtures.today])
    }

    @Test
    fun friendsFoundInTitlesInAnyCase() {
        val liza = Person("1", "Лиза")
        val misha = Person("2", "Миша Петров")
        val olya = Person("3", "Оля")
        val all = listOf(liza, misha, olya)
        assertEquals(listOf(liza), People.mentioned("Обед с Лизой", all))
        assertEquals(listOf(misha, olya), People.mentioned("Кино с Мишей и Олей", all))
        assertEquals(emptyList(), People.mentioned("Лизинг машины", all))
        assertEquals("МП", misha.initials)
    }

    @Test
    fun invitationTravelsBetweenTwoTakts() {
        val e = event("Скалодром", 19 * 60, 90, EventColor.Sky, symbol = EventSymbol.Sport)
        val msg = Invite.build(e, Fixtures.clock().now(), from = "Миша", people = listOf("Лиза", "Оля, младшая"))
        assertTrue(msg.text.contains("Участники: Миша, Лиза, Оля, младшая"))
        val r = Ics.decode(msg.ics, emptyList(), "Europe/Berlin", 30, Fixtures::id, requireCalendar = true)!!
        val x = r.events.single()
        assertEquals(19 * 60, x.startMinute)
        assertEquals(90, x.durationMin)
        assertEquals(EventColor.Sky, x.color)
        assertEquals(EventSymbol.Sport, x.symbol)
        assertEquals("Миша", r.from)
        assertEquals(listOf("Миша", "Лиза", "Оля, младшая"), r.people[x.id])
        // A task without time stays without time.
        val flex = Ics.decode(Invite.build(event("Купить подарок", null, 45), Fixtures.clock().now()).ics, emptyList(), "Europe/Berlin", 30, Fixtures::id)!!.events.single()
        assertNull(flex.startMinute)
        assertEquals(45, flex.durationMin)
    }
}
