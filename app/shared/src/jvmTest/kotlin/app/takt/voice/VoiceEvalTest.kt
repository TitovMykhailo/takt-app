package app.takt.voice

import app.takt.Fixtures.today
import app.takt.domain.contracts.DayPart
import app.takt.domain.contracts.EventDraft
import app.takt.domain.contracts.InterpretAction
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.contracts.InterpretResult
import app.takt.domain.model.RepeatKind
import app.takt.domain.text.Lang
import app.takt.logic.CommandParser
import kotlinx.datetime.daysUntil
import java.io.File
import kotlin.test.Test

/**
 * Measures voice understanding on the independent sets in resources/voice (format: FORMAT.md), field by field.
 * Files «*-a.txt» are the validation split: failures are written out to fix them. Files «*-b.txt» are the held-out
 * test split: only totals are printed, never the failing phrases, so the parser is not tuned to them.
 * The report goes to build/voice-report.txt. This is a measurement, not a pass/fail gate (see [floor]).
 */
class VoiceEvalTest {
    class Task(val titles: List<String>, val keys: Map<String, String>)
    class Case(val id: String, val ordinary: Boolean, val tags: Set<String>, val phrase: String, val tasks: List<Task>, val none: Boolean, val intent: String?)

    companion object {
        fun load(file: File): List<Case> {
            val out = mutableListOf<Case>()
            var head: List<String>? = null
            var phrase = ""
            var tasks = mutableListOf<Task>()
            var none = false
            var intent: String? = null
            fun flush() {
                val h = head ?: return
                out += Case(h[0], h.getOrNull(1) != "hard", h.drop(2).toSet(), phrase, tasks, none, intent)
                head = null; phrase = ""; tasks = mutableListOf(); none = false; intent = null
            }
            for (raw in file.readLines()) {
                val line = raw.trim()
                when {
                    line.startsWith("## ") -> { flush(); head = line.removePrefix("## ").split(Regex("\\s+")) }
                    line.startsWith("> ") -> phrase = line.removePrefix("> ").trim()
                    line.startsWith("task:") -> {
                        val body = line.removePrefix("task:").trim()
                        val titles = body.substringBefore('|').split(" / ").map { it.trim() }.filter { it.isNotEmpty() }
                        val keys = body.substringAfter('|', "").split(';').map { it.trim() }.filter { it.isNotEmpty() }
                            .associate { k -> k.substringBefore('=').trim() to k.substringAfter('=', "").trim() }
                        tasks += Task(titles, keys)
                    }
                    line == "none" -> none = true
                    line.startsWith("intent:") -> intent = line.removePrefix("intent:").trim()
                }
            }
            flush()
            return out
        }

        private val stop = setOf(
            "в", "во", "на", "с", "со", "и", "к", "ко", "по", "за", "у", "о", "об", "до", "из", "от", "для", "а", "й", "і", "та", "з", "із", "зі",
            "the", "a", "an", "to", "for", "with", "and", "of", "at", "on", "my", "in", "up",
        )

        fun stems(s: String): Set<String> = s.lowercase().replace('ё', 'е').replace('’', '\'').split(Regex("[^\\p{L}\\p{N}']+"))
            .filter { it.isNotEmpty() && it !in stop }.map { it.take(5) }.toSet()

        /** How well a heard title fits an expected one: 0 nothing in common … 1 the same words. */
        fun titleScore(exp: Task, got: String): Double = exp.titles.maxOf { t ->
            val e = stems(t); val g = stems(got)
            if (e.isEmpty() || g.isEmpty()) 0.0 else e.intersect(g).size.toDouble() / e.union(g).size
        }

        /** The title is right when every expected word is there and at most two others are added. */
        fun titleOk(exp: Task, got: String): Boolean = exp.titles.any { t ->
            val e = stems(t); val g = stems(got)
            e.isNotEmpty() && g.containsAll(e) && (g - e).size <= 2
        }

        fun hm(s: String): Int? = Regex("""(\d{1,2}):(\d{2})""").matchEntire(s)?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }

        fun partOf(s: String): DayPart? = when (s) {
            "morning" -> DayPart.Morning; "afternoon" -> DayPart.Afternoon; "evening" -> DayPart.Evening; "night" -> DayPart.Night; else -> null
        }

        private val isoDays = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")

        /** Null when the field is right, else its name. */
        fun fieldWrong(key: String, v: String, d: EventDraft): Boolean = when (key) {
            "day" -> {
                val off = today.daysUntil(d.date)
                if ('-' in v) off !in v.substringBefore('-').toInt()..v.substringAfter('-').toInt() else off != v.toInt()
            }
            "time" -> when {
                v == "-" -> d.startMinute != null && d.part == null && d.timeChoices.isEmpty()
                v.startsWith("ask:") -> {
                    val want = v.removePrefix("ask:").split('/').mapNotNull(::hm).toSet()
                    d.timeChoices.toSet() != want
                }
                partOf(v) != null -> d.part != partOf(v)
                else -> d.startMinute != hm(v) || d.part != null || d.timeChoices.isNotEmpty()
            }
            "dur" -> !d.durationNamed || d.durationMin != v.toInt()
            "by" -> d.deadline?.let { today.daysUntil(it) } != v.toInt()
            "by_time" -> d.deadlineMinute != hm(v)
            "repeat" -> {
                val r = d.repeat
                if (r == null) true else when {
                    v == "daily" -> r.kind != RepeatKind.Daily
                    v == "weekdays" -> r.kind != RepeatKind.Weekdays
                    v == "monthly" -> r.kind != RepeatKind.Monthly
                    v.startsWith("weekly") -> {
                        val want = v.substringAfter(':', "").split(',').filter { it.isNotBlank() }.map { isoDays.indexOf(it.trim()) + 1 }.toSet()
                        val got = r.days.toSet().ifEmpty { setOf(d.date.dayOfWeek.ordinal + 1) }
                        r.kind != RepeatKind.Weekly || (want.isNotEmpty() && got != want)
                    }
                    else -> true
                }
            }
            "important" -> !d.important
            "optional" -> !d.optional
            "after" -> !d.after
            else -> false
        }

        val fields = listOf("day", "time", "dur", "by", "by_time", "repeat", "important", "optional", "after")

        fun intentOf(r: InterpretResult): String? = r.replan?.let { p ->
            when (p.kind.name) {
                "Late" -> "late ${p.minutes}"
                "PostponeOptional" -> "postpone_optional ${p.dayOffset}"
                "Free" -> "free ${p.minutes} ${p.part?.name?.lowercase() ?: "-"}"
                "GiveUpToday" -> "give_up_today"
                "EndedEarly" -> "ended_early"
                "Break" -> "break ${p.minutes}"
                else -> p.kind.name
            }
        }
    }

    /** Counts of one run. */
    class Score {
        var cases = 0; var full = 0
        var ordCases = 0; var ordFull = 0
        var hardCases = 0; var hardFull = 0
        var expTasks = 0; var lost = 0; var invented = 0; var titles = 0
        val fieldAll = mutableMapOf<String, Int>(); val fieldOk = mutableMapOf<String, Int>()
        var askExpected = 0; var askRight = 0; var askedNotNeeded = 0; var asked = 0
        var intents = 0; var intentOk = 0; var nones = 0; var noneOk = 0
        val tagAll = mutableMapOf<String, Int>(); val tagOk = mutableMapOf<String, Int>()
        /** Escalation to a model: wrong parses it flags, right parses it flags needlessly. */
        var wrongFlagged = 0; var rightFlagged = 0
        val failures = mutableListOf<String>()
    }

    private fun locale(lang: String) = when (lang) { "uk" -> "uk-UA"; "en" -> "en-US"; else -> "ru-RU" }

    fun run(cases: List<Case>, lang: String, s: Score) {
        val before = Lang.current
        Lang.current = lang
        try {
            for (c in cases) run(c, lang, s)
        } finally {
            Lang.current = before
        }
    }

    private fun run(c: Case, lang: String, s: Score) {
        val r = CommandParser.parse(
            InterpretRequest(c.phrase, locale = locale(lang), today = today, selectedDay = today, timeZone = "Europe/Kyiv", defaultDurationMin = 30, nowMinute = 600),
        )
        val got = if (r.action == InterpretAction.Create) r.drafts else emptyList()
        val problems = mutableListOf<String>()
        val askedHere = got.any { it.timeChoices.isNotEmpty() }
        if (askedHere) s.asked++
        when {
            c.intent != null -> {
                s.intents++
                val g = intentOf(r)
                if (g == c.intent) s.intentOk++ else problems += "намерение: ждали «${c.intent}», получили «${g ?: r.action.name}»"
            }
            c.none -> {
                s.nones++
                if (got.isEmpty()) s.noneOk++ else problems += "лишние дела: ${got.joinToString { it.title }}"
            }
            else -> {
                // Align in order: each expected task takes the best unused draft.
                val used = BooleanArray(got.size)
                s.expTasks += c.tasks.size
                for (t in c.tasks) {
                    val best = got.indices.filter { !used[it] }.maxByOrNull { titleScore(t, got[it].title) }
                    if (best == null || titleScore(t, got[best].title) < 0.2) {
                        s.lost++; problems += "потеряно: ${t.titles.first()}"; continue
                    }
                    used[best] = true
                    val d = got[best]
                    if (titleOk(t, d.title)) s.titles++ else problems += "название: ждали «${t.titles.joinToString(" / ")}», получили «${d.title}»"
                    for ((k, v) in t.keys) {
                        if (k !in fields) continue
                        val key = if (k == "time" && v.startsWith("ask:")) "ask" else k
                        s.fieldAll.merge(key, 1, Int::plus)
                        if (key == "ask") s.askExpected++
                        if (fieldWrong(k, v, d)) problems += "$k: ждали $v, получили ${show(d)}"
                        else { s.fieldOk.merge(key, 1, Int::plus); if (key == "ask") s.askRight++ }
                    }
                    if (d.timeChoices.isNotEmpty() && t.keys["time"]?.startsWith("ask:") != true) s.askedNotNeeded++
                }
                val extra = used.count { !it }
                if (extra > 0) { s.invented += extra; problems += "лишнее: " + got.indices.filter { !used[it] }.joinToString { got[it].title } }
            }
        }
        val ok = problems.isEmpty()
        val flagged = app.takt.logic.Confidence.unsure(c.phrase, r) != null
        if (flagged) { if (ok) s.rightFlagged++ else s.wrongFlagged++ }
        s.cases++; if (ok) s.full++
        if (c.ordinary) { s.ordCases++; if (ok) s.ordFull++ } else { s.hardCases++; if (ok) s.hardFull++ }
        for (t in c.tags) { s.tagAll.merge(t, 1, Int::plus); if (ok) s.tagOk.merge(t, 1, Int::plus) }
        if (!ok) s.failures += "${c.id} «${c.phrase}»\n    получили: ${got.joinToString(" | ", transform = ::show).ifEmpty { r.action.name + " " + r.clarifications.joinToString() }}\n    " + problems.joinToString("\n    ")
    }

    private fun show(d: EventDraft): String = buildString {
        append(d.title).append(" @").append(today.daysUntil(d.date))
        append(" ").append(d.part?.name?.lowercase() ?: d.startMinute?.let { "%02d:%02d".format(it / 60, it % 60) } ?: "-")
        if (d.timeChoices.isNotEmpty()) append(" ask:" + d.timeChoices.joinToString("/") { "%02d:%02d".format(it / 60, it % 60) })
        if (d.durationNamed) append(" /").append(d.durationMin)
        d.deadline?.let { append(" by=").append(today.daysUntil(it)) }
        d.deadlineMinute?.let { append(" by_time=%02d:%02d".format(it / 60, it % 60)) }
        d.repeat?.let { append(" *").append(it.kind.name.lowercase()).append(it.days) }
        if (d.important) append(" !"); if (d.optional) append(" ?"); if (d.after) append(" after")
    }

    private fun pct(a: Int, b: Int) = if (b == 0) "—" else "%.1f%% (%d/%d)".format(100.0 * a / b, a, b)

    fun report(name: String, s: Score): String = buildString {
        appendLine("== $name")
        appendLine("  полностью верно: ${pct(s.full, s.cases)}; обычные: ${pct(s.ordFull, s.ordCases)}; сложные: ${pct(s.hardFull, s.hardCases)}")
        appendLine("  дела: потеряно ${pct(s.lost, s.expTasks)}, выдумано ${s.invented}, названия верны ${pct(s.titles, s.expTasks - s.lost)}")
        for (f in fields + "ask") if ((s.fieldAll[f] ?: 0) > 0) appendLine("  $f: ${pct(s.fieldOk[f] ?: 0, s.fieldAll[f] ?: 0)}")
        appendLine("  уточнения: нужно ${s.askExpected}, верно ${s.askRight}; спросили без нужды ${s.askedNotNeeded}; фраз с вопросом ${pct(s.asked, s.cases)}")
        appendLine("  намерения: ${pct(s.intentOk, s.intents)}; «ничего не надо»: ${pct(s.noneOk, s.nones)}")
        appendLine("  эскалация к модели: ловит ошибок ${pct(s.wrongFlagged, s.cases - s.full)}, лишних обращений ${pct(s.rightFlagged, s.full)}; потолок с идеальной моделью ${pct(s.full + s.wrongFlagged, s.cases)}")
        appendLine("  по тегам: " + s.tagAll.keys.sorted().joinToString { "$it ${s.tagOk[it] ?: 0}/${s.tagAll[it]}" })
    }

    /** Fails only when a split drops below what it already reached, so regressions show up in CI. */
    private val floor = mapOf<String, Double>()

    @Test
    fun independentSets() {
        val dir = listOf(File("src/jvmTest/resources/voice"), File("shared/src/jvmTest/resources/voice")).first { it.isDirectory }
        val out = StringBuilder()
        val details = StringBuilder()
        for (split in listOf("a", "b", "c")) {
            val total = Score()
            for (lang in listOf("ru", "uk", "en", "mx")) {
                val f = File(dir, "$lang-$split.txt")
                if (!f.exists()) continue
                val s = Score()
                val cases = load(f)
                run(cases, if (lang == "mx") "ru" else lang, s)
                run(cases, if (lang == "mx") "ru" else lang, total)
                out.append(report("$lang-$split", s))
                // Held-out splits («b», «c») never show which phrases failed.
                if (split == "a") details.appendLine("== $lang-$split").appendLine(s.failures.joinToString("\n"))
            }
            if (total.cases > 0) out.append(report("всё-$split", total))
        }
        File("build").mkdirs()
        File("build/voice-report.txt").writeText(out.toString())
        File("build/voice-failures-a.txt").writeText(details.toString())
        println(out)
    }
}
