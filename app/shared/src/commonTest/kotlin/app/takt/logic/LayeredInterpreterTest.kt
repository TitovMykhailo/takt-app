package app.takt.logic

import app.takt.Fixtures.today
import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.EventSummary
import app.takt.domain.contracts.InterpretAction
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.contracts.LanguageModel
import app.takt.domain.model.EventColor
import app.takt.domain.time.Days
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LayeredInterpreterTest {
    private class FakeModel(var reply: String?, var available: Boolean = true, val onDeviceModel: Boolean = true) : LanguageModel {
        var calls = 0
        var lastInstructions = ""
        override val name = "Тест"
        override val onDevice = onDeviceModel
        override fun availability() = if (available) Availability.Available else Availability.Unavailable("нет")
        override suspend fun answer(instructions: String, prompt: String): String {
            calls++
            lastInstructions = instructions
            return reply ?: throw IllegalStateException("fail")
        }
    }

    private val existing = listOf(EventSummary("y1", "Йога", today, 1110, 60, EventColor.Gray))
    private fun req(p: String) = InterpretRequest(p, today = today, selectedDay = today, timeZone = "Europe/Berlin", defaultDurationMin = 30, existing = existing)
    private fun layered(m: FakeModel, on: Boolean = true) = LayeredInterpreter(LocalCommandInterpreter(), { listOf(m) }, { on })

    @Test
    fun anOnDeviceModelIsAskedEveryPhraseButAnEmptyAnswerKeepsTheRules() = runTest {
        val m = FakeModel("""{"action":"none"}""")
        val r = layered(m).interpret(req("Завтра в 9 зарядка"))
        assertEquals(1, m.calls)
        assertNull(r.source)
        assertEquals("Зарядка", r.drafts.single().title)
    }

    @Test
    fun aCloudModelGetsOnlyHardPhrasesUnlessAllowed() = runTest {
        val m = FakeModel("""{"action":"none"}""", onDeviceModel = false)
        LayeredInterpreter(LocalCommandInterpreter(), { listOf(m) }, { true }).interpret(req("Завтра в 9 зарядка"))
        assertEquals(0, m.calls)
        LayeredInterpreter(LocalCommandInterpreter(), { listOf(m) }, { true }, always = { true }).interpret(req("Завтра в 9 зарядка"))
        assertEquals(1, m.calls)
    }

    @Test
    fun aModelCannotInventATask() = runTest {
        val m = FakeModel("""{"action":"create","events":[{"title":"Купить слона","date":"$today","start":"","minutes":0,"color":"gray"}]}""")
        val r = layered(m).interpret(req("Завтра в 9 зарядка"))
        assertNull(r.source)
        assertEquals("Зарядка", r.drafts.single().title)
    }

    @Test
    fun unsurePhraseGoesToModel() = runTest {
        val monday = Days.shift(today, 3)
        val m = FakeModel("""{"action":"create","events":[{"title":"Бассейн","date":"$monday","start":"19:00","minutes":0,"color":"sky"}],"recolorId":"","recolorColor":"gray","question":""}""")
        val r = layered(m).interpret(req("Через месяц вечером бассейн, выдели синим"))
        assertEquals(1, m.calls)
        assertEquals("Тест", r.source)
        val d = r.drafts.single()
        assertEquals(monday, d.date)
        assertEquals(19 * 60, d.startMinute)
        assertEquals(30, d.durationMin)
        assertEquals(false, d.durationNamed)
        assertEquals(EventColor.Sky, d.color)
        assertTrue("2026-12-21 Monday" in m.lastInstructions)
        assertTrue("y1 | 2026-12-18 | 18:30 | Йога" in m.lastInstructions)
    }

    @Test
    fun badAnswersFallBackToRules() = runTest {
        val phrase = "На выходных бассейн"
        for (bad in listOf(
            null, // the model failed
            "not json",
            """{"action":"create","events":[{"title":"Бассейн","date":"2031-01-01"}]}""", // far away
            """{"action":"create","events":[{"title":"Бассейн","date":"2026-12-21","start":"25:99"}]}""",
            """{"action":"create","events":[{"title":" ","date":"2026-12-21"}]}""",
            """{"action":"recolor","recolorId":"nope","recolorColor":"pink"}""", // unknown id
            """{"action":"dance"}""",
        )) {
            val r = layered(FakeModel(bad)).interpret(req(phrase))
            assertNull(r.source, "fallback for $bad")
            assertEquals(InterpretAction.Create, r.action)
        }
    }

    @Test
    fun recolorOnlyExistingIds() = runTest {
        val m = FakeModel("""{"action":"recolor","events":[],"recolorId":"y1","recolorColor":"pink","question":""}""")
        val r = layered(m).interpret(req("Сделай вечернюю тренировку розовой"))
        assertEquals(InterpretAction.Recolor, r.action)
        assertEquals(listOf("y1"), assertNotNull(r.recolor).candidateIds)
        assertEquals(EventColor.Pink, r.recolor!!.color)
    }

    @Test
    fun switchedOffOrUnavailableModelIsNotAsked() = runTest {
        val m = FakeModel("""{"action":"none","question":"?"}""")
        layered(m, on = false).interpret(req("На выходных бассейн"))
        m.available = false
        layered(m).interpret(req("На выходных бассейн"))
        assertEquals(0, m.calls)
    }

    @Test
    fun confidenceRules() {
        val ok = CommandParser.parse(req("Завтра в 19:00 скалодром на 90 минут"))
        assertNull(Confidence.unsure("Завтра в 19:00 скалодром на 90 минут", ok))
        assertNotNull(Confidence.unsure("Через месяц к врачу", CommandParser.parse(req("Через месяц к врачу"))))
        assertNotNull(Confidence.unsure("Двадцатого числа кино", CommandParser.parse(req("Двадцатого числа кино"))))
    }
}
