package app.takt.logic

import app.takt.domain.contracts.EventDraft
import app.takt.domain.contracts.InterpretRequest
import app.takt.domain.model.UserSettings
import app.takt.domain.time.Days
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Iteration 4 §2: times are never moved silently. A time already behind today stays as said and the review asks
 * («уже прошло — когда?»); the evening comes along as a choice only when it is a real reading. Plus the spoken
 * forms: halves, quarters, «без пятнадцати», noon, midnight, ranges, dates without a year, month and year edges.
 */
class TimeEdgeCasesTest {
    private val friday = LocalDate(2026, 12, 18)

    private fun parse(p: String, now: Int? = 620, today: LocalDate = friday): List<EventDraft> =
        CommandParser.parse(InterpretRequest(p, locale = "ru-RU", today = today, selectedDay = today, timeZone = "Europe/Kyiv", defaultDurationMin = 30, nowMinute = now)).drafts

    private fun one(p: String, now: Int? = 620, today: LocalDate = friday) = parse(p, now, today).single()

    // ---------- a passed time is asked about, never moved ----------

    @Test fun passedMorningWordsStayAndOfferNoEvening() {
        // «standup at 9:30» said at 10:20 used to become 21:30.
        val en = one("standup at 9:30")
        assertEquals(570, en.startMinute)
        assertEquals(friday, en.date)
        assertTrue(en.timeChoices.isEmpty(), "a stand-up is not an evening event")
        assertTrue(Halves.passed(en.startMinute, en.date, friday, 620))
        val ru = one("сегодня в 9 пробежка")
        assertEquals(540, ru.startMinute)
        assertTrue(ru.timeChoices.isEmpty())
    }

    @Test fun passedPlainHourOffersTheEveningAsAChoiceOnly() {
        val d = one("сегодня в 9 позвонить в банк")
        assertEquals(540, d.startMinute, "kept as said")
        assertEquals(listOf(540, 1260), d.timeChoices)
        val uk = one("сьогодні о 9 подзвонити в банк")
        assertEquals(540, uk.startMinute)
        assertEquals(listOf(540, 1260), uk.timeChoices)
    }

    @Test fun clearTimesAreNotAskedAbout() {
        // «в семь утра», «7 pm», «в 19:00»: one reading, no «утром или вечером?».
        for (p in listOf("завтра в семь утра пробежка", "завтра в 7 вечера кино", "завтра в 19:00 кино", "tomorrow at 7 pm cinema", "tomorrow at 7am run", "завтра о сьомій ранку біг")) {
            val d = one(p)
            assertTrue(d.timeChoices.isEmpty(), "$p → ${d.timeChoices}")
            assertTrue(d.startMinute != null, p)
        }
        assertEquals(420, one("завтра в семь утра пробежка").startMinute)
        assertEquals(1140, one("tomorrow at 7 pm cinema").startMinute)
    }

    @Test fun futureTimeTodayIsLeftAlone() {
        val d = one("сегодня в 15 встреча")
        assertEquals(900, d.startMinute)
        assertTrue(d.timeChoices.isEmpty())
        assertTrue(!Halves.passed(d.startMinute, d.date, friday, 620))
    }

    @Test fun repeatsAreNotAboutTodaysHour() {
        // «по будням в 9:15 стендап» said at 10:20 became 21:15 every weekday.
        val d = one("по будням в 9:15 стендап")
        assertEquals(555, d.startMinute)
        assertTrue(d.timeChoices.isEmpty())
        assertTrue(d.repeat != null)
    }

    // ---------- spoken forms ----------

    @Test fun halvesQuartersAndQuarterTo() {
        assertEquals(510, one("завтра в половине девятого врач").startMinute)
        assertEquals(495, one("завтра в четверть девятого созвон").startMinute)
        assertEquals(465, one("завтра без пятнадцати восемь выйти из дома").startMinute)
        assertEquals(465, one("завтра без четверти восемь выйти из дома").startMinute)
        assertEquals(395, one("завтра без двадцати пяти семь будильник").startMinute)
        assertEquals(510, one("завтра о пів на дев'яту лікар").startMinute)
        assertEquals(495, one("завтра о чверть на дев'яту дзвінок").startMinute)
        assertEquals(465, one("завтра за чверть восьма вийти з дому").startMinute)
        assertEquals(465, one("завтра за п'ятнадцять восьма вийти").startMinute)
        assertEquals(465, one("tomorrow at a quarter to eight leave home").startMinute)
        assertEquals(510, one("tomorrow at half past eight doctor").startMinute)
    }

    @Test fun noonAndMidnight() {
        assertEquals(720, one("завтра в полдень забрать посылку").startMinute)
        assertEquals(720, one("завтра опівдні забрати посилку").startMinute)
        assertEquals(720, one("tomorrow at noon pick up parcel").startMinute)
        assertEquals(720, one("до полудня сдать отчёт").deadlineMinute)
        assertEquals(720, one("до півдня здати звіт").deadlineMinute)
        // Midnight tonight is behind «now» on today's date: the review asks (tomorrow 00:00 is one tap).
        val m = one("в полночь выключить сервер")
        assertEquals(0, m.startMinute)
        assertTrue(Halves.passed(m.startMinute, m.date, friday, 620))
        assertEquals(0, one("опівночі вимкнути сервер").startMinute)
        assertEquals(0, one("at midnight turn off server").startMinute)
    }

    @Test fun rangesInWords() {
        val ru = one("завтра с двух до четырех домашка")
        assertEquals(840, ru.startMinute); assertEquals(120, ru.durationMin); assertEquals("Домашка", ru.title)
        val uk = one("завтра з другої до четвертої домашка")
        assertEquals(840, uk.startMinute); assertEquals(120, uk.durationMin)
        val en = one("tomorrow from 2 to 4 homework")
        assertEquals(840, en.startMinute); assertEquals(120, en.durationMin)
    }

    // ---------- days ----------

    @Test fun relativeDaysAndWeeks() {
        assertEquals(Days.shift(friday, 1), one("завтра в 10 врач").date)
        assertEquals(Days.shift(friday, 2), one("послезавтра в 12 обед").date)
        assertEquals(Days.shift(friday, 2), one("післязавтра о 12 обід").date)
        assertEquals(LocalDate(2026, 12, 23), one("в следующую среду в 10 стоматолог").date)
        assertEquals(LocalDate(2026, 12, 23), one("наступної середи о 10 стоматолог").date)
        assertEquals(LocalDate(2026, 12, 23), one("next wednesday at 10 dentist").date)
        assertEquals(friday, one("в эту пятницу в 18 кино").date)
    }

    @Test fun datesWithoutAYearAcrossTheNewYear() {
        // In December, «5 января» is next January; «31 декабря» this one.
        assertEquals(LocalDate(2027, 1, 5), one("5 января в 10 врач").date)
        assertEquals(LocalDate(2027, 1, 5), one("5 січня о 10 лікар").date)
        assertEquals(LocalDate(2027, 1, 5), one("on jan 5 at 10 doctor").date)
        assertEquals(LocalDate(2026, 12, 31), one("31 декабря в 23:30 салют").date)
        // «до 3 числа» at the end of the month is next month's 3rd.
        assertEquals(LocalDate(2027, 1, 3), one("до 3 числа оплатить квартиру").deadline)
    }

    @Test fun tomorrowAcrossTheMonthAndTheYear() {
        val newYearsEve = LocalDate(2026, 12, 31)
        assertEquals(LocalDate(2027, 1, 1), one("завтра в 12 обед", today = newYearsEve).date)
        val endOfFeb = LocalDate(2027, 2, 28)
        assertEquals(LocalDate(2027, 3, 1), one("завтра в 12 обед", today = endOfFeb).date)
        assertEquals(LocalDate(2027, 3, 2), one("послезавтра в 12 обед", today = endOfFeb).date)
    }

    // ---------- clocks: summer time ----------

    @Test fun remindersAroundTheSummerTimeChangeAreRealInstants() {
        // Kyiv moves 03:00 → 04:00 on the last Sunday of March 2027 (28th). A task at 04:30 with a 60-minute
        // reminder asks for 03:30, a minute that does not exist; the reminder must still come before the task.
        val zone = TimeZone.of("Europe/Kyiv")
        val day = LocalDate(2027, 3, 28)
        val e = app.takt.Fixtures.event("Ранний поезд", 270, date = day)
        val now = LocalDateTime(2027, 3, 27, 20, 0).toInstant(zone)
        val r = ReminderPlan.build(listOf(e), UserSettings(remindBefore = 60, morningDigest = false, eveningDigest = false), now, zone).single { it.id.startsWith("event-") }
        val start = LocalDateTime(day, kotlinx.datetime.LocalTime(4, 30)).toInstant(zone).epochSeconds
        assertTrue(r.atEpochSec < start, "reminder before the task")
        assertTrue(start - r.atEpochSec <= 3600, "not more than an hour before")
        // And in autumn (25 October 2026, 04:00 → 03:00) a reminder in the repeated hour is a single instant.
        val autumn = LocalDate(2026, 10, 25)
        val e2 = app.takt.Fixtures.event("Смена", 240, date = autumn)
        val r2 = ReminderPlan.build(listOf(e2), UserSettings(remindBefore = 30, morningDigest = false, eveningDigest = false), LocalDateTime(2026, 10, 24, 20, 0).toInstant(zone), zone).single { it.id.startsWith("event-") }
        val s2 = LocalDateTime(autumn, kotlinx.datetime.LocalTime(4, 0)).toInstant(zone).epochSeconds
        assertEquals(30 * 60L, s2 - r2.atEpochSec)
    }
}
