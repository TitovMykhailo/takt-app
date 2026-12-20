package app.takt.logic

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NotesTest {
    @Test
    fun aThoughtToKeepIsFoundInEveryLanguage() {
        assertEquals("Код домофона 4512", Notes.extract("Запомни: код домофона 4512"))
        assertEquals("Лиза любит пионы", Notes.extract("запомнить, что Лиза любит пионы"))
        assertEquals("Сделать тёмную тему для виджета", Notes.extract("Идея — сделать тёмную тему для виджета."))
        assertEquals("Паркінг на третьому поверсі", Notes.extract("Запам'ятай паркінг на третьому поверсі"))
        assertEquals("The wifi password is on the fridge", Notes.extract("Remember that the wifi password is on the fridge"))
        assertEquals("Buy a gift for Anna", Notes.extract("note: buy a gift for Anna"))
    }

    @Test
    fun eventsAndRemindersAreLeftToTheCalendar() {
        assertNull(Notes.extract("Запиши к врачу на завтра в 10"))
        assertNull(Notes.extract("Напомни завтра позвонить маме"))
        assertNull(Notes.extract("Запомни"))
        assertNull(Notes.extract("Идеальный день в субботу в 12"))
        assertNull(Notes.extract("Notebook shopping tomorrow at 5"))
    }

    @Test
    fun notesGoUnderEachOtherWithTheirMinute() {
        val one = Notes.append("", 9 * 60 + 5, "Код домофона 4512")
        assertEquals("09:05 Код домофона 4512", one)
        assertEquals("09:05 Код домофона 4512\n14:30 Лиза любит пионы", Notes.append(one + "\n", 14 * 60 + 30, "Лиза любит пионы"))
    }
}
