package app.takt.logic

import app.takt.domain.text.En
import app.takt.domain.text.Uk
import app.takt.domain.text.Lang
import app.takt.domain.text.Ru
import app.takt.domain.text.tr
import kotlinx.datetime.LocalDate
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EnglishTest {
    @AfterTest fun back() { Lang.current = "ru" }

    @Test
    fun everyTextOfTheInterfaceHasAnEnglishTranslation() {
        // Every platform's code, the desktop menu too; NoSpeech/NoOcr reasons and storage lines are keys as well.
        val roots = listOf("src/commonMain", "src/jvmMain", "src/wasmJsMain", "src/androidMain", "src/iosMain", "../desktopApp/src/main").map(::File)
        val key = Regex("""\b(?:tr|NoSpeech|NoOcr)\(\s*"((?:[^"\\]|\\.)*)"|"(Данные хранятся[^"]*)"""")
        val missing = roots.asSequence().filter { it.exists() }.flatMap { it.walkTopDown() }.filter { it.extension == "kt" }.flatMap { f ->
            key.findAll(f.readText()).map { (it.groupValues[1].ifEmpty { it.groupValues[2] }).replace("\\n", "\n").replace("\\\"", "\"") }
        }.filter { k -> k.any { it in 'а'..'я' || it in 'А'..'Я' } && k !in En.words }.toSet()
        assertTrue(missing.isEmpty(), "Нет перевода: " + missing.joinToString(" | "))
        val noUk = En.words.keys.filter { it !in Uk.words }
        assertTrue(noUk.isEmpty(), "Нема перекладу: " + noUk.joinToString(" | "))
        // Same templates on both sides: {0}, {1}…
        val ph = Regex("""\{\d}""")
        val broken = Uk.words.filter { (k, v) -> ph.findAll(k).map { it.value }.sorted().toList() != ph.findAll(v).map { it.value }.sorted().toList() }.keys
        assertTrue(broken.isEmpty(), "Шаблони: " + broken.joinToString(" | "))
    }

    @Test
    fun ukrainianDatesCountsAndResolve() {
        val d = LocalDate(2026, 12, 18)
        Lang.current = "uk"
        assertEquals("18 грудня", Ru.dayMonth(d))
        assertEquals("Пʼятниця", Ru.weekday(d))
        assertEquals("1 год 30 хв", Ru.duration(90))
        assertEquals("3 події", Ru.plural(3, Ru.EVENTS))
        assertEquals("5 днів", Ru.plural(5, Ru.DAYS))
        assertEquals("Привіт, Олю!", tr("Привет, {0}!", "Олю"))
        assertEquals("uk", Lang.resolve("auto", "uk-UA"))
        assertEquals("uk-UA", Lang.speechLocale)
    }

    @Test
    fun datesCountsAndTemplatesSwitchWithTheLanguage() {
        val d = LocalDate(2026, 12, 18)
        Lang.current = "en"
        assertEquals("December 18", Ru.dayMonth(d))
        assertEquals("Friday", Ru.weekday(d))
        assertEquals("1 h 30 min", Ru.duration(90))
        assertEquals("3 events", Ru.plural(3, Ru.EVENTS))
        assertEquals("1 day", Ru.plural(1, Ru.DAYS))
        assertEquals("Hi, Ann!", tr("Привет, {0}!", "Ann"))
        Lang.current = "ru"
        assertEquals("18 декабря", Ru.dayMonth(d))
        assertEquals("Привет, Аня!", tr("Привет, {0}!", "Аня"))
    }

    @Test
    fun autoFollowsTheSystem() {
        assertEquals("ru", Lang.resolve("auto", "ru-RU"))
        assertEquals("en", Lang.resolve("auto", "en-GB"))
        assertEquals("en", Lang.resolve("auto", "de"))
        assertEquals("ru", Lang.resolve("ru", "en-US"))
    }
}
