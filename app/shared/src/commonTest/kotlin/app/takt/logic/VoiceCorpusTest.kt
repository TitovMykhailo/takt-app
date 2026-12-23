package app.takt.logic

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The voice corpus: every phrase is checked for titles, days, times, lengths and repeats; nothing may be lost.
 * The score is printed; the bar below only goes up.
 */
class VoiceCorpusTest {
    private fun run(name: String, corpus: List<Case>, locale: String, bar: Int) {
        val fails = corpus.mapNotNull { VoiceCorpus.check(it, locale) }
        val pass = corpus.size - fails.size
        println("CORPUS $name: $pass / ${corpus.size}")
        fails.forEach { println("  ✗ $it") }
        assertTrue(pass * 100 >= bar * corpus.size, "$name: $pass of ${corpus.size}\n" + fails.joinToString("\n"))
    }

    @Test fun russian() = run("ru", russianCorpus, "ru-RU", 100)
    @Test fun ukrainian() = run("uk", ukrainianCorpus, "uk-UA", 100)
    @Test fun english() = run("en", englishCorpus, "en-US", 100)
    @Test fun heldOutEn() = run("en held-out", heldOutEnglish, "en-US", 100)
    @Test fun heldOutRu() = run("ru held-out", heldOutRussian, "ru-RU", 100)
    @Test fun heldOutUk() = run("uk held-out", heldOutUkrainian, "uk-UA", 100)
}

/** What must stay as it was around tasks taken back and dates in words. */
class TakenBackTest {
    private fun titles(phrase: String) = CommandParser.parse(app.takt.domain.contracts.InterpretRequest(phrase, locale = "ru-RU",
        today = app.takt.Fixtures.today, selectedDay = app.takt.Fixtures.today, timeZone = "Europe/Kyiv", defaultDurationMin = 30)).drafts.map { it.title }

    @Test fun nothingLeftMeansNothingAdded() = kotlin.test.assertEquals(emptyList(), titles("Купить молоко, хотя нет, молоко не надо"))
    @Test fun wholeCancellingStillWorks() = kotlin.test.assertEquals(emptyList(), titles("Отмена, ничего не надо"))
    @Test fun unrelatedRefusalKeepsTheTask() = assertTrue("Позвонить маме" in titles("Позвонить маме, хотя нет, хлеб не надо, сварить суп"))
}
