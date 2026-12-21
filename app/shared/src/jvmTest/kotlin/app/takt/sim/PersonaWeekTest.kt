package app.takt.sim

import app.takt.domain.contracts.InterpretAction
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.contracts.PlanRequest
import app.takt.domain.contracts.ReplanKind
import app.takt.domain.model.TaktEvent
import app.takt.domain.time.Days
import app.takt.logic.CommandParser
import app.takt.logic.LocalDayPlanner
import app.takt.logic.Replanner
import kotlinx.datetime.LocalDate
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Ten people live one week (Mon 21 – Sun 27 Dec 2026) with «Такт»: each morning and evening they say what they
 * have to do, sometimes they are late or give up on a day. The phrases are typical, written for this simulation
 * (synthetic, not real people's data). What is checked are the promises, not the wording:
 *  - nothing said is lost silently: every task the app understood is in the calendar or reported unplaced;
 *  - the planner never puts a task over something else or before «now»;
 *  - replanning never moves a fixed event, never duplicates, never runs past midnight;
 *  - ids stay unique.
 * The numbers per person go to build/personas.txt.
 */
class PersonaWeekTest {
    private class Persona(val name: String, val locale: String, val wakes: Int, val days: List<List<String>>)

    private val monday = LocalDate(2026, 12, 21)

    private val people = listOf(
        Persona("Студентка, ru", "ru-RU", 8 * 60, listOf(
            listOf("в 10 пара по матанализу потом библиотека", "вечером позвонить маме"),
            listOf("завтра в 9 экзамен", "купить тетради и зарядку для телефона"),
            listOf("я задерживаюсь на полчаса", "в 18 тренировка на час"),
            listOf("написать курсовую два часа", "постирать вещи если успею"),
            listOf("в 20 день рождения у Кати", "купить подарок Кате до вечера"),
            listOf("сегодня ничего не успеваю"),
            listOf("в воскресенье в 12 бранч с девочками", "подготовиться к семинару"),
        )),
        Persona("Менеджер, ru", "ru-RU", 7 * 60, listOf(
            listOf("в 10 планёрка на полчаса", "в 14 созвон с клиентом", "подготовить отчёт срочно"),
            listOf("в 11 встреча с подрядчиком", "ответить на почту", "перенеси всё необязательное на завтра"),
            listOf("в 9 стендап на 15 минут", "сделать презентацию к четвергу", "освободи мне два часа вечером"),
            listOf("в 13 обед с Сашей", "в 16 собеседование", "встреча закончилась раньше"),
            listOf("в 10 планёрка", "мне нужен перерыв"),
            listOf("забрать химчистку", "в 19 ужин с родителями"),
            listOf("спланировать неделю"),
        )),
        Persona("Мама двоих детей, ru", "ru-RU", 6 * 60 + 30, listOf(
            listOf("в 8 отвести детей в садик", "в 17 забрать детей", "купить молоко хлеб и яйца"),
            listOf("в 15 врач с младшим", "приготовить ужин"),
            listOf("в 8 садик", "записать старшего на плавание", "я задерживаюсь на 20 минут"),
            listOf("в 18 родительское собрание", "погладить вещи если будет время"),
            listOf("в 10 утренник в садике", "испечь печенье"),
            listOf("в 11 бассейн с детьми", "убраться дома"),
            listOf("в 14 обед у бабушки"),
        )),
        Persona("Дизайнер-фрилансер, uk", "uk-UA", 9 * 60, listOf(
            listOf("о 12 дзвінок з клієнтом", "зробити макети головної сторінки три години"),
            listOf("відправити рахунок клієнту терміново", "о 16 спортзал"),
            listOf("доробити логотип до четверга", "звільни мені дві години ввечері"),
            listOf("о 10 зустріч із командою", "потім правки по макету"),
            listOf("сьогодні нічого не встигаю"),
            listOf("о 13 обід із другом", "почитати книжку якщо встигну"),
            listOf("спланувати тиждень"),
        )),
        Persona("Медсестра, сменная, uk", "uk-UA", 6 * 60, listOf(
            listOf("о 7 зміна в лікарні", "купити ліки мамі"),
            listOf("виспатися", "о 15 перукар"),
            listOf("о 19 нічна зміна", "приготувати їжу на зміну"),
            listOf("подзвонити подрузі", "о 12 стоматолог"),
            listOf("о 7 зміна", "мені потрібна перерва"),
            listOf("прибрати квартиру", "о 18 кіно з чоловіком"),
            listOf("відпочити"),
        )),
        Persona("Водитель, ru", "ru-RU", 5 * 60 + 30, listOf(
            listOf("в 6 выезд на маршрут", "заправить машину", "в 19 техосмотр"),
            listOf("поменять масло", "в 12 обед"),
            listOf("в 6 рейс в Харьков", "я задерживаюсь на два часа"),
            listOf("помыть машину", "оплатить штраф срочно"),
            listOf("в 7 рейс", "позвонить диспетчеру"),
            listOf("отдохнуть", "в 16 футбол с сыном"),
            listOf("подготовить документы на понедельник"),
        )),
        Persona("Пенсионер, ru", "ru-RU", 7 * 60, listOf(
            listOf("в 10 к терапевту", "купить лекарства в аптеке"),
            listOf("полить цветы", "в 15 позвонить внучке"),
            listOf("в 9 анализы натощак", "заплатить за квартиру"),
            listOf("в 11 прогулка в парке на час", "почитать газету"),
            listOf("в 12 обед с соседом"),
            listOf("съездить на дачу"),
            listOf("в 13 приедут дети"),
        )),
        Persona("Founder, en", "en-US", 7 * 60, listOf(
            listOf("investor call at 10", "then review the pitch deck", "gym at 6 pm"),
            listOf("standup at 9:30 for 15 minutes", "write the product update it's urgent", "clear two hours this evening"),
            listOf("1:1 with Anna at 11", "hire a designer by Friday", "i'm running an hour late"),
            listOf("board meeting at 2 pm for two hours", "meeting ended early"),
            listOf("demo day prep", "dinner with Sam at 8"),
            listOf("push everything optional to tomorrow"),
            listOf("plan next week", "call mom"),
        )),
        Persona("Учитель, uk", "uk-UA", 7 * 60, listOf(
            listOf("о 8 перший урок", "перевірити зошити дві години", "о 15 нарада"),
            listOf("підготувати контрольну до середи", "о 17 репетитор"),
            listOf("о 9 урок у 7-Б", "я затримуюсь на годину"),
            listOf("заповнити журнал", "о 14 батьківські збори"),
            listOf("о 10 відкритий урок", "мені потрібна перерва"),
            listOf("купити подарунки на новий рік"),
            listOf("відпочинок"),
        )),
        Persona("Remote developer, en+ru", "en-US", 9 * 60, listOf(
            listOf("standup at 10", "fix the login bug", "code review if I have time"),
            listOf("sprint planning at 2 pm", "завтра в 9 стоматолог"),
            listOf("deploy the release by Thursday", "free up two hours this evening"),
            listOf("sync with the backend team at 11", "then write the docs"),
            listOf("i'm running 30 minutes late", "lunch with Max at 1"),
            listOf("today is a write-off"),
            listOf("groceries", "call grandma at 5 pm"),
        )),
    )

    private val agreed = Regex("(?i)(встреч|созвон|планёрк|собеседован|врач|терапевт|стоматолог|экзамен|пара\\b|рейс|техосмотр|собрани|зустріч|дзвінок|нарад|лікар|перукар|урок|зміна|збори|call|meeting|standup|1:1|sync|board|dinner|lunch)")

    @Test
    fun tenPeopleLiveAWeekAndThePromisesHold() {
        val report = StringBuilder("Синтетическая симуляция: 10 человек × 7 дней (21–27.12.2026). Фразы написаны для теста, не данные людей.\n\n")
        val problems = mutableListOf<String>()
        var n = 0
        fun newId() = "e${++n}"
        val planner = LocalDayPlanner()
        for (p in people) {
            var events = listOf<TaktEvent>()
            var phrases = 0; var tasks = 0; var placed = 0; var unplaced = 0; var replans = 0; var asked = 0; var nothing = 0
            for ((i, day) in p.days.withIndex()) {
                val today = Days.shift(monday, i)
                var now = p.wakes
                for (phrase in day) {
                    phrases++
                    val r = CommandParser.parse(InterpretRequest(phrase, p.locale, today, today, "Europe/Kyiv", 30, nowMinute = now))
                    when {
                        r.action == InterpretAction.Replan && r.replan != null -> {
                            replans++
                            val before = events
                            val prop = Replanner.propose(r.replan!!, events, today, now, newId = ::newId, zone = "Europe/Kyiv")
                            val after = prop.applyTo(events)
                            for (e in before.filter { it.fixed }) {
                                val a = after.firstOrNull { it.id == e.id }
                                val shortened = r.replan!!.kind == ReplanKind.EndedEarly && a != null && a.date == e.date && a.startMinute == e.startMinute && a.durationMin <= e.durationMin
                                if (a == null || (a != e && !shortened)) problems += "${p.name}: «$phrase» сдвинул неподвижное «${e.title}»"
                            }
                            after.filter { it.startMinute != null && it.startMinute!! + it.durationMin > 24 * 60 }.forEach { problems += "${p.name}: «$phrase» увёл «${it.title}» за полночь" }
                            events = after
                        }
                        r.drafts.isEmpty() -> nothing++
                        else -> {
                            val made = r.drafts.map { d ->
                                if (d.timeChoices.isNotEmpty()) asked++
                                // The person answers «вечером» when asked.
                                val start = d.timeChoices.maxOrNull() ?: if (d.part != null) null else d.startMinute
                                TaktEvent(newId(), d.title, d.date, start, d.durationMin, "Europe/Kyiv", fixed = start != null && agreed.containsMatchIn(d.title),
                                    optional = d.optional, important = d.important, deadline = d.deadline)
                            }
                            tasks += made.size
                            // Untimed tasks get a window from the planner, as on the review screen.
                            val result = made.toMutableList()
                            for ((date, loose) in made.filter { it.startMinute == null && it.date >= today }.groupBy { it.date }) {
                                val fixed = (events + made).filter { it.date == date && it.startMinute != null }
                                val nowHere = if (date == today) now else null
                                val prop = planner.propose(PlanRequest(date, fixed, loose, 9 * 60, 21 * 60, 10, false, nowMinute = nowHere, spread = true))
                                for (s in prop.placed) {
                                    val e = loose.first { it.id == s.eventId }.copy(startMinute = s.startMinute)
                                    placed++
                                    val clash = fixed.firstOrNull { f -> s.startMinute < f.startMinute!! + f.durationMin && f.startMinute!! < s.startMinute + e.durationMin }
                                    if (clash != null) problems += "${p.name}: «${e.title}» поставлено поверх «${clash.title}»"
                                    if (nowHere != null && s.startMinute < nowHere) problems += "${p.name}: «${e.title}» поставлено в прошлое"
                                    result[result.indexOfFirst { it.id == e.id }] = e
                                }
                                unplaced += prop.unplaced.size
                            }
                            // Placed tasks of one phrase never overlap each other either.
                            val mine = result.filter { it.startMinute != null && it.id in made.filter { m -> m.startMinute == null }.map { m -> m.id } }
                            for (a in mine) for (b in mine) if (a.id < b.id && a.date == b.date && a.startMinute!! < b.startMinute!! + b.durationMin && b.startMinute!! < a.startMinute!! + a.durationMin)
                                problems += "${p.name}: «${a.title}» и «${b.title}» пересеклись"
                            events = events + result
                        }
                    }
                    if (events.map { it.id }.toSet().size != events.size) problems += "${p.name}: дубли после «$phrase»"
                    now = minOf(now + 9 * 60, 22 * 60)
                }
            }
            report.appendLine("${p.name}: фраз $phrases, дел $tasks, расставлено планировщиком $placed, не нашлось окна $unplaced, перестроек $replans, вопросов утро/вечер $asked, фраз без дел $nothing")
        }
        report.appendLine().appendLine(if (problems.isEmpty()) "Нарушений нет." else "Нарушения:\n" + problems.joinToString("\n"))
        File("build/personas.txt").writeText(report.toString())
        println(report)
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }
}
