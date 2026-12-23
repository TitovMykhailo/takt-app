package app.takt.logic

import app.takt.domain.contracts.DayPart
import app.takt.domain.contracts.InterpretAction
import app.takt.domain.contracts.InterpretResult
import app.takt.domain.contracts.ReplanIntent
import app.takt.domain.contracts.ReplanKind
import app.takt.domain.text.tr

/**
 * What a phrase wants before it is read as tasks, in Russian, Ukrainian and English:
 * a change of the whole day («я задерживаюсь на час», «перенеси необязательное на завтра»), or nothing at all
 * («отмена», «это я не тебе», «алло, проверка»). Checked first, so these never become odd tasks.
 */
object Intents {
    private val opts = setOf(RegexOption.IGNORE_CASE)
    private const val B = """(?<![\p{L}\p{N}])"""
    private const val E = """(?![\p{L}\p{N}])"""

    private val numbers = mapOf(
        "один" to 1, "одну" to 1, "одна" to 1, "одну" to 1, "a" to 1, "an" to 1, "one" to 1,
        "два" to 2, "две" to 2, "дві" to 2, "two" to 2, "пару" to 2, "couple" to 2,
        "три" to 3, "three" to 3, "четыре" to 4, "чотири" to 4, "four" to 4, "пять" to 5, "п'ять" to 5, "five" to 5,
        "десять" to 10, "ten" to 10, "пятнадцать" to 15, "п'ятнадцять" to 15, "fifteen" to 15,
        "двадцать" to 20, "двадцять" to 20, "twenty" to 20, "тридцать" to 30, "тридцять" to 30, "thirty" to 30,
        "сорок" to 40, "forty" to 40, "сорок пять" to 45, "forty five" to 45, "пятьдесят" to 50, "п'ятдесят" to 50, "fifty" to 50,
    )
    private val num = """(\d+(?:[.,]5)?|${numbers.keys.sortedByDescending { it.length }.joinToString("|")})"""

    /** Minutes named anywhere in [s]: «на час», «минут на сорок», «half an hour», «пів години», «два часа». */
    fun minutes(s: String): Int? {
        val t = s.lowercase()
        Regex(B + """(полчаса|пів\s*години|півгодини|half\s+an\s+hour|half\s+hour)""" + E).find(t)?.let { return 30 }
        Regex(B + """(полтора\s+часа|півтори\s+години|an\s+hour\s+and\s+a\s+half|hour\s+and\s+a\s+half)""" + E).find(t)?.let { return 90 }
        Regex(B + """(?:$num\s*)?(час(?:а|ов|ок|ик|ика)?|годин(?:у|и|ку|ка)?|hours?)""" + E).find(t)?.let { m ->
            val n = m.groupValues[1].let { v -> if (v.isEmpty()) 1.0 else v.replace(',', '.').toDoubleOrNull() ?: numbers[v]?.toDouble() ?: 1.0 }
            return (n * 60).toInt()
        }
        Regex(B + """$num\s*(?:мин\p{L}*|хвилин\p{L}*|minutes?|mins?)""" + E).find(t)?.let { m ->
            return m.groupValues[1].toIntOrNull() ?: numbers[m.groupValues[1]]
        }
        // «минут на сорок», «хвилин двадцять»: the number after the word.
        Regex(B + """(?:мин\p{L}*|хвилин\p{L}*|minutes?)\s+(?:на\s+)?$num""" + E).find(t)?.let { m ->
            return m.groupValues[1].toIntOrNull() ?: numbers[m.groupValues[1]]
        }
        return null
    }

    private fun part(s: String): DayPart? = when {
        Regex(B + """(утром|утра|зранку|вранці|morning)""" + E, opts).containsMatchIn(s) -> DayPart.Morning
        Regex(B + """(дн[её]м|после\s+обеда|вдень|удень|після\s+обіду|afternoon)""" + E, opts).containsMatchIn(s) -> DayPart.Afternoon
        Regex(B + """(вечером|вечера|ввечері|увечері|вечір|evening|tonight)""" + E, opts).containsMatchIn(s) -> DayPart.Evening
        else -> null
    }

    /** A set of word stems and phrases that mean one thing; matched at word starts. */
    private fun concept(vararg stems: String) = Regex(B + "(?:" + stems.joinToString("|") + ")", opts)

    private val lateC = concept(
        "опаздыва", "опоздаю", "опоздал", "задерживаю", "задержусь", "задержал", "запізню", "запізнюю", "запізнил", "затримую", "затримаюс", "затримал",
        "в\\s+пробке", "в\\s+заторі", "застрял", "застряг", "буду\\s+позже", "приду\\s+позже", "буду\\s+пізніше", "прийду\\s+пізніше", "не\\s+успеваю\\s+к",
        "running\\s+(?:[\\p{L}\\p{N}'-]+\\s+){0,5}late", "be\\s+(?:[\\p{L}\\p{N}'-]+\\s+){0,5}late", "i'?m\\s+(?:[\\p{L}\\p{N}'-]+\\s+){0,3}late", "late\\s+by",
        "running\\s+behind", "behind\\s+schedule", "stuck\\s+in\\s+traffic", "held\\s+up", "delayed", "gonna\\s+be\\s+late", "late$",
    )
    private val moveC = concept(
        "перенес", "перенос", "перекин", "сдвин", "отлож", "перемест", "передвин", "откин", "скин", "відклад", "посун", "перекла", "перекинь",
        "push", "move", "bump", "shift", "postpone", "defer", "punt", "reschedule", "kick", "slide", "drop",
    )
    private val minorC = concept(
        "необязат", "не\\s+обязат", "не\\s*срочн", "несрочн", "не\\s*важн", "неважн", "не\\s+горит", "второстепен", "мелоч", "не\\s+критич",
        "необов'яз", "не\\s+обов'яз", "не\\s*термін", "нетермін", "не\\s*важлив", "неважлив", "не\\s+горить", "другоряд", "дрібниц", "може\\s+почекати", "может\\s+подождать",
        "optional", "not\\s+(?:that\\s+|so\\s+)?(?:important|urgent|essential|critical)", "non-?urgent", "unimportant", "nice[-\\s]to[-\\s]have", "low[-\\s]priority",
        "less\\s+important", "can\\s+wait", "isn'?t\\s+(?:urgent|important)", "aren'?t\\s+(?:urgent|important)", "don'?t\\s+matter", "doesn'?t\\s+matter",
    )
    private val allC = concept("вс[её]", "усе", "всі", "everything", "all\\s+(?:of\\s+)?(?:it|the\\s+rest|my|today)", "the\\s+rest", "остальн", "решту", "інше")
    private val tomorrowC = concept("завтра", "tomorrow", "послезавтра", "післязавтра")
    private val freeC = concept(
        "освобод", "освобож", "разгруз", "звільн", "вивільн", "розвантаж", "clear", "free\\s+up", "block\\s+(?:off|out)", "carve\\s+out", "make\\s+room",
        "нужн\\p{L}*\\s+(?:\\p{L}+\\s+){0,2}свободн", "хочу\\s+(?:\\p{L}+\\s+){0,2}свободн", "треба\\s+(?:\\p{L}+\\s+){0,2}вільн", "хочу\\s+(?:\\p{L}+\\s+){0,2}вільн",
        "need\\s+(?:[\\p{L}\\p{N}]+\\s+){0,3}free", "want\\s+(?:[\\p{L}\\p{N}]+\\s+){0,3}free",
    )
    private val giveUpC = concept(
        "ничего\\s+не\\s+успе", "не\\s+успе\\p{L}*\\s+ничего", "ничего\\s+не\\s+сдела", "насмарку", "день\\s+(?:пропал|потерян|сорвал|коту\\s+под\\s+хвост)", "сил\\s+нет", "нет\\s+сил",
        "нічого\\s+не\\s+встиг", "не\\s+встиг\\p{L}*\\s+нічого", "нічого\\s+не\\s+зроб", "день\\s+(?:пропав|зірвав|нанівець)", "немає\\s+сил", "сил\\s+немає", "нанівець",
        "заболел", "захворі", "сдаюсь", "здаюся", "write[-\\s]?off", "not\\s+getting\\s+anything\\s+done", "can'?t\\s+(?:get\\s+|do\\s+)?anything", "give\\s+up",
        "nothing'?s\\s+(?:getting|gonna\\s+get)\\s+done", "scrap\\s+(?:today|the\\s+day)", "i'?m\\s+sick", "too\\s+sick", "wiped\\s+out", "today'?s\\s+(?:a\\s+)?(?:bust|lost|over)",
        "day\\s+is\\s+(?:a\\s+)?(?:bust|lost|ruined|shot)", "(?:перенес|перекин|скин|відклад)\\p{L}*\\s+(?:вс[её]|усе|всі)\\s+на\\s+завтра",
        "(?:push|move|bump)\\s+everything\\s+to\\s+tomorrow",
    )
    private val earlyC = concept("раньше", "пораньше", "досрочно", "раніше", "достроково", "early", "earlier", "ahead\\s+of\\s+time", "sooner")
    private val endC = concept(
        "закончил", "кончил", "завершил", "освободил", "отпустил", "разошл", "скінчил", "закінчил", "завершил", "звільнил", "відпустил", "розійшл",
        "finish", "ended", "end\\s+early", "wrapped", "got\\s+out", "let\\s+out", "over\\s+early", "done\\s+early", "out\\s+early", "cut\\s+short",
    )
    private val pauseC = concept("перерыв", "передохн", "передышк", "пауз", "перекур", "кофе-?брейк", "перерв", "перепочи", "break", "breather", "pause", "time\\s+out")
    private val breakC = concept(
        "перерыв", "передохн", "передышк", "отдохн", "пауз", "перекур", "кофе-?брейк", "перерв", "перепочи", "відпочи", "відпочин",
        "break", "breather", "rest", "pause", "time\\s+out", "breathe",
    )
    private val wantC = concept(
        "нуж", "надо", "хочу", "дай", "давай", "сделаю", "сделать", "возьму", "мне", "треба", "потрібн", "хочу", "дай", "давай", "зроблю", "візьму", "мені",
        "need", "want", "take", "let\\s+me", "gonna", "i'?ll", "i\\s+could\\s+use", "give\\s+me", "quick",
    )
    private val clock = Regex(B + """(?:(?:в|о|об|at|в\s+районе|около)\s+\d{1,2}(?::\d{2})?|\d{1,2}:\d{2})""" + E, opts)
    private val dayWord = Regex(B + """(?:понедельник|вторник|сред[уа]|четверг|пятниц|суббот|воскресень|понеділ|вівтор|серед|четвер|п'ятниц|субот|неділ|monday|tuesday|wednesday|thursday|friday|saturday|sunday)""", opts)

    private val cancelC = concept(
        "отмена", "отмени(?:\\s+(?:это|всё|все|запись))?$", "скасуй(?:\\s+(?:це|все|усе))?$", "скасування", "забудь", "забей", "проехали", "не\\s+надо", "не\\s+нужно", "не\\s+треба", "не\\s+потрібно", "не\\s+записывай", "не\\s+записуй",
        "ничего\\s+не", "нічого\\s+не", "не\\s+тебе", "не\\s+тобі", "не\\s+с\\s+тобой", "не\\s+з\\s+тобою", "стоп$", "stop$", "never\\s*mind", "cancel\\s+(?:that|it|this|everything)", "cancel$", "forget\\s+(?:it|that|about\\s+it)",
        "scratch\\s+that", "ignore\\s+(?:that|this|me)", "not\\s+(?:talking\\s+)?to\\s+you", "wasn'?t\\s+talking", "wrong\\s+(?:app|button)", "don'?t\\s+(?:add|write|save)\\s+(?:anything|that|it)",
        "nothing", "no\\s+thanks",
    )
    private val micC = concept(
        "алло", "проверка\\s+(?:связи|микрофона|звука)", "тестирую", "тестую", "тест\\s+тест", "раз\\s+два\\s+три", "слышишь\\s+меня", "перевірка\\s+(?:зв|мікро|звуку)",
        "чуєш\\s+мене", "testing", "test\\s+test", "mic\\s+check", "hello\\s+hello", "can\\s+you\\s+hear", "is\\s+this\\s+(?:thing\\s+)?on", "one\\s+two\\s+three",
    )
    private val taskVerb = Regex("""(?i)(?<![\p{L}])\p{L}{3,}(?:ть|ти|ться|тись)(?![\p{L}])""")
    private val question = Regex("""^(?:а\s+|і\s+|ну\s+|and\s+|so\s+|hey\s+|ok\s+)?(?:что|що|чи|какая|какой|какие|яка|який|які|сколько|скільки|когда|коли|где|де|есть\s+ли|what'?s|what\s+is|what\s+are|what\s+do|what\s+time|how'?s|how\s+(?:is|much|many|long)|when\s+(?:is|do)|where|do\s+i\s+have|is\s+there|am\s+i|who)(?:\s|$)""", opts)

    /** A replanning or «nothing» result, or null when the phrase should be read as tasks. */
    fun detect(phrase: String): InterpretResult? {
        val s = phrase.trim().lowercase().replace('’', '\'').replace(Regex("""[,.!?]+"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (s.isEmpty()) return null
        replan(s)?.let { return InterpretResult(InterpretAction.Replan, replan = it) }
        val words = s.split(' ').size
        val timed = clock.containsMatchIn(s) || dayWord.containsMatchIn(s) || tomorrowC.containsMatchIn(s)
        // «Отмена, ничего не надо», «это я не тебе», «алло, проверка»: short, no day or time, and a word of cancelling.
        // «Купить молоко, хотя нет, молоко не надо, купить хлеб» takes back one task and names another: not a cancelling.
        val another = Regex("""(?:хотя\s+нет|хоча\s+ні)""").containsMatchIn(s) && taskVerb.findAll(s).count() >= 2
        if (!timed && !another && words <= 10 && (cancelC.containsMatchIn(s) || micC.containsMatchIn(s))) {
            return InterpretResult(InterpretAction.None, clarifications = listOf(tr("Хорошо, ничего не записал.")))
        }
        if (question.containsMatchIn(s) && !clock.containsMatchIn(s)) {
            return InterpretResult(InterpretAction.None, clarifications = listOf(tr("Я записываю дела, а план дня — на экране «Сегодня».")))
        }
        return null
    }

    private fun replan(s: String): ReplanIntent? {
        val words = s.split(' ').size
        if (words > 16) return null
        val hasClock = clock.containsMatchIn(s)
        if (lateC.containsMatchIn(s) && !hasClock) return ReplanIntent(ReplanKind.Late, minutes(s) ?: 15)
        if (giveUpC.containsMatchIn(s)) return ReplanIntent(ReplanKind.GiveUpToday)
        if (moveC.containsMatchIn(s) && minorC.containsMatchIn(s)) {
            val off = if (Regex(B + "(?:послезавтра|післязавтра|day\\s+after\\s+tomorrow)", opts).containsMatchIn(s)) 2 else 1
            return ReplanIntent(ReplanKind.PostponeOptional, dayOffset = off)
        }
        if (moveC.containsMatchIn(s) && allC.containsMatchIn(s) && tomorrowC.containsMatchIn(s) && words <= 8) return ReplanIntent(ReplanKind.GiveUpToday)
        if (endC.containsMatchIn(s) && earlyC.containsMatchIn(s) && !hasClock) return ReplanIntent(ReplanKind.EndedEarly)
        if (freeC.containsMatchIn(s) && minutes(s) != null) return ReplanIntent(ReplanKind.Free, minutes(s) ?: 60, part = part(s))
        // «Перерыв», «пауза» alone are a request for a break now; «отдохнуть», «відпочити», «rest» alone are more often a
        // task for the day, so they need «мне нужно…» or a length to mean a break now.
        val bareOk = words <= 3 && (pauseC.containsMatchIn(s) || minutes(s) != null)
        if (breakC.containsMatchIn(s) && (wantC.containsMatchIn(s) || bareOk) && !hasClock && !dayWord.containsMatchIn(s) && words <= 10) {
            return ReplanIntent(ReplanKind.Break, minutes(s) ?: 15)
        }
        return null
    }
}
