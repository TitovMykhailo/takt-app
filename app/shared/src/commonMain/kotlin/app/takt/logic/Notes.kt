package app.takt.logic

/**
 * «Запомни: код домофона 4512» — a thought to keep, with no event and no time. It goes to the day's journal page
 * with the minute it was said. Plain «запиши» is left to the calendar («запиши к врачу на завтра» is an event).
 */
object Notes {
    private val start = Regex(
        "^\\s*(?:запомни(?:ть)?|запиши (?:мысль|заметку|идею)|заметка|мысль|идея|запам['’ʼ]ятай|нотатка|запиши (?:думку|нотатку|ідею)|ідея|" +
            "remember(?: that)?|note(?: that)?|make a note(?: that)?|take a note)(?=[\\s:,—–.-])[\\s:,—–.-]*(.+)$",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    /** The note's text when the phrase asks to keep a thought, else null. */
    fun extract(phrase: String): String? {
        val m = start.find(phrase.trim()) ?: return null
        // «Запомни, что …», «запам'ятай, що …»: the «что» is not part of the note.
        val text = m.groupValues[1].trim().replace(Regex("^(?:что|що)\\s+", RegexOption.IGNORE_CASE), "").trimEnd('.').trim()
        if (text.isEmpty()) return null
        return text.replaceFirstChar { it.uppercase() }
    }

    /** The page text with the note added on its own line, after the minute it was said («14:05 …»). */
    fun append(page: String, minuteOfDay: Int, text: String): String {
        val line = (minuteOfDay / 60).toString().padStart(2, '0') + ":" + (minuteOfDay % 60).toString().padStart(2, '0') + " " + text
        return if (page.isBlank()) line else page.trimEnd() + "\n" + line
    }
}
