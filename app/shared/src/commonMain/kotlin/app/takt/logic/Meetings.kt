package app.takt.logic

import app.takt.domain.model.Meeting
import app.takt.domain.model.MeetingPiece
import app.takt.domain.model.MeetingSummary
import app.takt.domain.model.TaktEvent
import app.takt.domain.text.Ru
import app.takt.domain.text.tr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Takeaways of a recorded meeting.
 *
 * * [rules] works everywhere and offline: sentences with «договорились / решили / важно» become main points,
 *   sentences with «нужно / сделать / до пятницы» become tasks, and moments marked during the recording count too.
 * * With a cloud model ([prompt] / [decode]) the text goes in parts of about ten minutes ([chunks]): each part gets
 *   short notes while the meeting goes on, and at the end the notes are joined into one summary.
 */
object Meetings {
    private val opts = setOf(RegexOption.IGNORE_CASE)

    private val decision = Regex(
        """(договорил|решил|решени|итог|главное|важно|вывод|согласовал|утверди|договор[её]нност|оставляем|оставим|выбрал|выбираем|переносим|перенесли|отменяем|отменили|запускаем|""" +
            """домовил|вирішил|рішенн|підсум|головне|важливо|висновок|погодил|залишаємо|обрал|переносимо|скасовуємо|запускаємо|""" +
            """agreed|decided|decision|key point|important|conclusion|bottom line|we keep|we'll keep|we chose|postpone|moved to|cancel)""",
        opts,
    )
    private val action = Regex(
        """(нужно|надо|необходимо|сделать|сделаю|сделает|подготов|отправ|позвон|напиш|провер|скин|созвон|дедлайн|до\s+(понедельник|вторник|среды|четверга|пятницы|субботы|воскресенья|завтра|конца)|""" +
            """треба|потрібно|зробити|зроблю|зробить|підготу|надішл|подзвон|перевір|до\s+(понеділка|вівторка|середи|четверга|пʼятниці|п'ятниці|суботи|неділі|кінця)|""" +
            """need to|needs to|will send|will prepare|will call|follow up|todo|to-do|action item|deadline|by (monday|tuesday|wednesday|thursday|friday|tomorrow|end of))""",
        opts,
    )

    /** Greetings, openers and thanks: true of every meeting, never a takeaway. */
    private val filler = Regex(
        """^(всем привет|привет|добрый (день|вечер)|доброе утро|здравствуйте|начинаем|давайте начн|ну и всё|ну все|на этом всё|спасибо|всім привіт|привіт|добрий (день|вечір)|доброго ранку|починаємо|дякую|на цьому все|""" +
            """hi everyone|hello|good (morning|afternoon)|let's (start|begin)|thanks|thank you|that's all)""",
        opts,
    )

    private fun isFiller(text: String): Boolean = filler.containsMatchIn(text.trim().trimStart('—', '-', ' ').lowercase())

    /** Sentences of the transcript with the second they start at; a piece without punctuation is one sentence. */
    fun sentences(pieces: List<MeetingPiece>): List<MeetingPiece> = pieces.flatMap { p ->
        Regex("""(?<=[.!?…])\s+""").split(p.text.trim()).map { it.trim() }.filter { it.split(' ').size >= 3 }.map { MeetingPiece(p.at, it) }
    }

    fun rules(m: Meeting): MeetingSummary {
        val all = sentences(m.pieces)
        if (all.isEmpty()) return MeetingSummary(summary = tr("В записи нет разборчивой речи."))
        val useful = all.filter { !isFiller(it.text) }
        val decisions = useful.filter { decision.containsMatchIn(it.text) }
        val actions = useful.filter { action.containsMatchIn(it.text) && it !in decisions }.map { it.text }
        // A mark is pressed just after the words that matter: the closest sentence said before it (or just after).
        val marked = m.marks.mapNotNull { mark ->
            useful.filter { it.at in (mark - 70)..(mark + 20) && it.text !in actions }
                .minByOrNull { s -> if (s.at <= mark) mark - s.at else (s.at - mark) * 3 }
        }
        val takeaways = (marked + decisions).distinct().sortedBy { it.at }.map { it.text }
        // With nothing marked or said in so many words: a few sentences spread over the meeting,
        // the ones with the most substance (numbers, names, length).
        val points = takeaways.ifEmpty {
            val pool = useful.filter { it.text !in actions }.ifEmpty { useful }
            val n = minOf(3, pool.size)
            (0 until n).mapNotNull { i -> pool.drop(i * pool.size / n).take(maxOf(1, pool.size / n)).maxByOrNull { substance(it.text) }?.text }
        }
        // No retelling without an AI: the screen offers to connect one instead of a made-up summary.
        return MeetingSummary(
            takeaways = points.take(8),
            actions = actions.take(10),
        )
    }

    /** An answer to a question about a meeting: [text] from an AI (empty without one) and the sentences it rests on. */
    data class Answer(val question: String, val text: String, val quotes: List<MeetingPiece>, val source: String = "")

    /** Question words that say nothing about the subject. */
    private val askStop = setOf(
        "что", "как", "про", "когда", "где", "кто", "какой", "какая", "какие", "каким", "чем", "зачем", "почему", "сколько", "было", "были", "был", "это", "этом", "там", "все", "всё", "мы", "вы", "они", "ли", "по", "на", "за", "для",
        "що", "як", "коли", "хто", "який", "яка", "які", "чому", "скільки", "було", "були", "був", "це", "цьому", "там", "все", "ми", "ви", "вони", "чи",
        "what", "how", "about", "when", "where", "who", "which", "why", "did", "does", "was", "were", "the", "and", "for", "with", "that", "this", "we", "they",
    )

    /** Word beginnings of the question, so «бюджет» finds «бюджета» and «бюджетом». */
    fun stems(question: String): List<String> = Search.words(question).filter { it.length >= 3 && it !in askStop }
        .map { w -> if (w.length <= 4 || w.any(Char::isDigit)) w else w.take(maxOf(4, minOf(5, w.length - 3))) }.distinct()

    /** Sentences of the meeting that answer [question] best (most of its words), in the order they were said. */
    fun find(m: Meeting, question: String, max: Int = 3): List<MeetingPiece> {
        val st = stems(question)
        if (st.isEmpty()) return emptyList()
        fun low(t: String) = t.lowercase().replace('ё', 'е')
        val all = sentences(m.pieces).ifEmpty { m.pieces }
        return all.map { it to st.count { s -> s in low(it.text) } }.filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<MeetingPiece, Int>> { it.second }.thenBy { it.first.at })
            .take(max).map { it.first }.sortedBy { it.at }
    }

    /** Instructions for answering a question from the parts of the meeting that were found. */
    fun askPrompt(lang: String): String =
        "You answer a question about a meeting using only the lines of its transcript given below (they may contain recognition mistakes). " +
            "Write in ${language(lang)}, 1-3 short sentences. If the lines do not contain the answer, say so plainly. " +
            "Do not invent anything. Reply with one JSON object only: {\"answer\":\"...\"} " + native(lang)

    fun askText(m: Meeting, question: String, lines: List<MeetingPiece>): String = buildString {
        m.summary?.takeaways?.takeIf { it.isNotEmpty() }?.let { appendLine("Main points: " + it.joinToString("; ")); appendLine() }
        appendLine("Transcript lines:")
        lines.forEach { appendLine("[" + clock(it.at) + "] " + it.text.trim()) }
        appendLine()
        append("Question: " + question.trim())
    }

    fun decodeAnswer(text: String): String? = runCatching {
        json.parseToJsonElement(CloudModel.extractJson(text) ?: text).jsonObject["answer"]?.jsonPrimitive?.content?.trim()?.take(800)?.ifBlank { null }
    }.getOrNull()

    private fun substance(text: String): Int =
        text.length + 15 * text.count { it.isDigit() } + 10 * text.split(' ').drop(1).count { w -> w.firstOrNull()?.isUpperCase() == true }

    fun duration(seconds: Int): String = if (seconds < 60) tr("{0} с", seconds) else Ru.duration((seconds + 30) / 60)

    /** «12:05» from the start of the recording. */
    fun clock(seconds: Int): String = "${seconds / 60}:${Ru.pad2(seconds % 60)}"

    /** Parts of the transcript of about [minutes] minutes, for the notes made while recording. */
    fun chunks(pieces: List<MeetingPiece>, minutes: Int = 10): List<List<MeetingPiece>> =
        pieces.groupBy { it.at / (minutes * 60) }.entries.sortedBy { it.key }.map { it.value }

    private const val FORMAT = """Reply with one JSON object only: {"summary":"...","takeaways":["..."],"actions":["..."]}"""

    /** Instructions for notes on one part of the talk ([index] counts from 1). */
    fun partPrompt(lang: String): String =
        "You take notes of a meeting from an automatic transcript that may contain recognition mistakes. " +
            "Write in ${language(lang)}, the language of the transcript. summary: 1-2 sentences about this part. " +
            "takeaways: decisions and important facts (at most 5, short). actions: tasks as «who — what — when» when said (at most 5). " +
            "Do not invent anything that is not in the text. $FORMAT " + native(lang)

    /** Instructions for joining the notes of all parts into the summary of the meeting. */
    fun finalPrompt(lang: String): String =
        "You get notes of the parts of one meeting in order, and the moments the person marked as important. " +
            "Write in ${language(lang)}. summary: 3-5 sentences retelling the meeting. takeaways: the main points and decisions " +
            "(at most 8, no repeats). actions: all tasks as «who — what — when» (at most 10). Do not invent anything. $FORMAT " + native(lang)

    /** The same request said in the language itself: small on-phone models follow it far better. */
    internal fun native(lang: String) = when (lang) { "uk" -> "Відповідай лише українською."; "en" -> "Answer in English only."; else -> "Отвечай только по-русски." }

    private fun language(lang: String) = when (lang) { "uk" -> "Ukrainian"; "en" -> "English"; else -> "Russian" }

    fun partText(part: List<MeetingPiece>, marks: List<Int>): String = part.joinToString("\n") { p ->
        "[" + clock(p.at) + (if (marks.any { it in (p.at - 20)..(p.at + 70) }) " ★" else "") + "] " + p.text.trim()
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** The model's answer checked: strings only, trimmed, limited; null when it is not the required object. */
    fun decode(text: String, source: String): MeetingSummary? = runCatching {
        val o = json.parseToJsonElement(CloudModel.extractJson(text) ?: text).jsonObject
        fun list(k: String, max: Int) = o[k]?.jsonArray?.mapNotNull { runCatching { it.jsonPrimitive.content.trim() }.getOrNull() }
            ?.filter { it.isNotEmpty() }?.map { it.take(300) }?.distinct()?.take(max) ?: emptyList()
        val summary = o["summary"]?.jsonPrimitive?.content?.trim()?.take(1500) ?: ""
        if (summary.isEmpty() && list("takeaways", 1).isEmpty()) null
        else MeetingSummary(summary, list("takeaways", 8), list("actions", 10), source)
    }.getOrNull()

    /** Under shared notes of the free version: how others can get the same. */
    fun footer(): String = tr("Записано в Такте — расшифровка встреч на телефоне, без интернета.")

    /** A ready meeting to look at before recording one's own («Посмотреть пример»). */
    fun example(): List<MeetingPiece> = listOf(
        0 to "Всем привет, начинаем планёрку по запуску приложения. Сегодня три вопроса: сроки, дизайн и реклама.",
        45 to "По срокам договорились, что первая версия выходит в марте, без оплаты внутри.",
        95 to "Дизайн экранов оставляем как есть, только упрощаем первый экран.",
        150 to "Решили, что реклама — это короткие ролики, бюджет на старт не тратим.",
        210 to "Мише нужно подготовить макеты нового первого экрана до пятницы.",
        260 to "Лиза отправит отчёт по тестам клиенту завтра утром.",
        320 to "Аня запишет три ролика для соцсетей на следующей неделе.",
        380 to "Следующая встреча в понедельник в десять, проверяем макеты.",
    ).map { (at, text) -> MeetingPiece(at, tr(text)) }

    /** The notes as plain text (Markdown) to share or save. */
    fun markdown(m: Meeting, e: TaktEvent?): String = buildString {
        appendLine("# " + (e?.title?.ifBlank { null } ?: tr("Встреча")))
        e?.let { appendLine(Ru.weekday(it.date) + ", " + Ru.dayMonth(it.date) + (it.startMinute?.let { s -> " · " + Ru.time(s) } ?: "") + " · " + duration(m.seconds)) }
        val s = m.summary
        if (s != null) {
            if (s.summary.isNotBlank()) { appendLine(); appendLine(s.summary) }
            if (s.takeaways.isNotEmpty()) { appendLine(); appendLine("## " + tr("Главное")); s.takeaways.forEach { appendLine("- $it") } }
            if (s.actions.isNotEmpty()) { appendLine(); appendLine("## " + tr("Задачи")); s.actions.forEach { appendLine((if (it in m.doneActions) "- [x] " else "- [ ] ") + it) } }
        }
        if (m.handNotes.isNotBlank()) { appendLine(); appendLine("## " + tr("Заметки от руки")); appendLine(m.handNotes.trim()) }
        if (m.pieces.isNotEmpty()) {
            appendLine(); appendLine("## " + tr("Расшифровка"))
            m.pieces.forEach { appendLine("[" + clock(it.at) + "] " + it.text.trim()) }
        }
    }
}
