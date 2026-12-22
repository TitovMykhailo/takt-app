package app.takt.logic

import app.takt.domain.model.TaktEvent
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * How long a task probably takes, when the person did not say.
 *
 * Sources, strongest first:
 * 1. said in the phrase («на два часа») — never replaced;
 * 2. the person's own rule for this kind of task (remembered from a correction, only with «Запоминать длительность»);
 * 3. the person's history: the usual length of their past tasks with the same name (same switch, at least 2 of them);
 * 4. the kind of task («позвонить» ≈ 15 min, «стоматолог» ≈ 1 h, «тренировка» ≈ 1 h…);
 * 5. the default length from the settings.
 *
 * Everything but (1) is shown as an estimate. For tasks whose length cannot be guessed from the words («поехать на
 * объект», «на работу») the source is [Source.Unknown]: the default is used, and the review asks instead of pretending.
 */
object Durations {
    @Serializable
    enum class Source {
        @SerialName("said") Said,
        @SerialName("rule") Rule,
        @SerialName("history") History,
        @SerialName("kind") Kind,
        @SerialName("unknown") Unknown,
        @SerialName("default") Default,
    }

    data class Estimate(val minutes: Int, val source: Source, val low: Int? = null, val high: Int? = null) {
        val estimated: Boolean get() = source != Source.Said
    }

    /** A kind of task: word stems in ru/uk/en, the usual length and its range. Order matters: specific first. */
    private class Kind(val key: String, val words: Regex, val minutes: Int, val low: Int, val high: Int)

    /** Matched against the lower-cased title (case-insensitive matching of Cyrillic is not portable). */
    private fun rx(vararg stems: String) = Regex("""(?<![\p{L}])(?:${stems.joinToString("|")})""")

    private val kinds = listOf(
        Kind("pills", rx("таблетк", "лекарств", "ліки", "пігулк", "витамин", "вітамін", "pills?", "medicine", "meds", "vitamins?"), 5, 5, 5),
        Kind("standup", rx("стендап", "стенд-ап", "планёрк", "планерк", "планірк", "stand-?up", "daily\\s+sync"), 15, 15, 30),
        // «Сдать отчёт» is handing it in, not writing it.
        Kind("handin", rx("сдать", "здати", "отправить", "отослать", "надіслати", "відправити", "submit", "send", "hand\\s+in", "post\\b"), 15, 10, 20),
        Kind("call", rx("позвонить", "позвони", "перезвонить", "набрать", "подзвонити", "зателефонувати", "передзвонити", "дзвінок", "звонок", "call", "ring", "phone"), 15, 10, 15),
        Kind("bigclean", rx("генеральн\\p{L}*\\s+уборк", "генеральн\\p{L}*\\s+прибиранн", "deep\\s+clean", "spring\\s+clean"), 180, 120, 240),
        Kind("groceries", rx("продукт", "магазин", "супермаркет", "рынок", "ринок", "groceries", "grocery", "supermarket"), 45, 30, 60),
        Kind("errand", rx("купить", "купити", "забрать", "забрати", "отнести", "віднести", "buy", "pick\\s+up", "drop\\s+off"), 15, 10, 20),
        Kind("doctor", rx("стоматолог", "зубн", "врач", "терапевт", "лікар", "окулист", "окуліст", "анализ", "аналіз", "dentist", "doctor", "gp\\b", "clinic"), 60, 45, 60),
        Kind("workout", rx("тренировк", "тренуванн", "спортзал", "зал\\b", "фитнес", "фітнес", "бассейн", "басейн", "йог", "скалодром", "gym", "workout", "training", "swim", "yoga"), 60, 60, 90),
        Kind("run", rx("пробежк", "пробіжк", "бег\\b", "біг\\b", "run\\b", "jog"), 30, 20, 45),
        Kind("meeting", rx("встреч", "совещ", "нарад", "зустріч", "созвон", "собеседован", "співбесід", "meeting", "sync\\b", "interview", "1:1"), 45, 30, 60),
        Kind("cook", rx("приготовить", "приготувати", "готовить", "готувати", "cook", "bake"), 45, 30, 60),
        Kind("meal", rx("обед", "обід", "ужин", "вечеря", "завтрак", "сніданок", "lunch", "dinner", "breakfast"), 45, 30, 60),
        Kind("coffee", rx("кофе", "кава", "каву", "coffee"), 30, 20, 45),
        Kind("report", rx("отч[её]т", "звіт", "доклад", "доповід", "презентаци", "презентаці", "статью", "статтю", "report", "presentation", "essay", "write\\s+up"), 90, 60, 120),
        Kind("email", rx("почт", "письм", "листи", "email", "e-mail", "inbox", "mail"), 20, 15, 30),
        Kind("haircut", rx("парикмахер", "перукар", "стрижк", "haircut", "barber"), 60, 45, 60),
        Kind("nails", rx("маникюр", "манікюр", "педикюр", "manicure", "nails"), 75, 60, 90),
        Kind("clean", rx("уборк", "прибра", "убрать", "clean", "tidy", "hoover", "vacuum"), 60, 30, 90),
        Kind("homework", rx("домашк", "домашн\\p{L}*\\s+задани", "уроки", "homework"), 60, 45, 90),
        Kind("lecture", rx("лекци", "лекці", "пара\\b", "урок", "lecture", "class\\b"), 90, 45, 90),
        Kind("walk", rx("прогулк", "прогулянк", "погулять", "погуляти", "walk"), 45, 30, 60),
        Kind("movie", rx("кино", "кіно", "фильм", "фільм", "movie", "cinema"), 120, 90, 150),
    )

    /** Words that name a place or a stretch of work, not a task with a usual length («на объект», «на работу»). */
    private val open = rx("объект", "об['ʼ’]?єкт", "на\\s+работ", "на\\s+роботу", "в\\s+офис", "в\\s+офіс", "на\\s+смену", "на\\s+зміну", "на\\s+дачу", "поездк", "поїздк", "командировк", "відрядж", "to\\s+work", "site\\b", "shift\\b", "trip\\b")

    /** The kind key for [title], used to remember the person's own lengths. */
    fun kindOf(title: String): String? = title.lowercase().let { t -> kinds.firstOrNull { it.words.containsMatchIn(t) }?.key }

    /** A name for history: lower case, the first three words (so «Позвонить маме» and «позвонить маме вечером» meet). */
    fun nameKey(title: String): String = title.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }.take(3).joinToString(" ")

    fun estimate(
        title: String,
        said: Int?,
        default: Int,
        rules: Map<String, Int> = emptyMap(),
        history: List<TaktEvent> = emptyList(),
        learn: Boolean = false,
    ): Estimate {
        if (said != null) return Estimate(said, Source.Said)
        val low = title.lowercase()
        val kind = kinds.firstOrNull { it.words.containsMatchIn(low) }
        if (learn) {
            val name = nameKey(title)
            rules["name:$name"]?.let { return Estimate(it, Source.Rule) }
            kind?.let { k -> rules["kind:${k.key}"]?.let { return Estimate(it, Source.Rule) } }
            val same = history.filter { it.startMinute != null && nameKey(it.title) == name }.sortedByDescending { it.date }.take(5).map { it.durationMin }
            if (same.size >= 2) return Estimate(same.sorted()[same.size / 2], Source.History, same.min(), same.max())
        }
        if (open.containsMatchIn(low) && kind == null) return Estimate(default, Source.Unknown)
        kind?.let { return Estimate(it.minutes, Source.Kind, it.low, it.high) }
        return Estimate(default, Source.Default)
    }
}
