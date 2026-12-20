package app.takt.domain.time

import app.takt.domain.text.tr

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

/** The only source of «now» in the app; tests pass a fixed clock and zone. */
interface AppClock {
    fun now(): Instant
    fun timeZone(): TimeZone

    fun localNow(): LocalDateTime = now().toLocalDateTime(timeZone())
    fun today(): LocalDate = localNow().date
    fun minuteOfDay(): Int = localNow().let { it.hour * 60 + it.minute }
}

object SystemAppClock : AppClock {
    override fun now(): Instant = Clock.System.now()
    override fun timeZone(): TimeZone = TimeZone.currentSystemDefault()
}

/** A clock that stands still unless [advanceMinutes] is called. */
class FixedAppClock(private var instant: Instant, private val zone: TimeZone) : AppClock {
    constructor(dateTime: LocalDateTime, zone: TimeZone) : this(dateTime.toInstant(zone), zone)

    override fun now(): Instant = instant
    override fun timeZone(): TimeZone = zone
    fun advanceMinutes(minutes: Int) {
        instant = instant.plus(minutes, DateTimeUnit.MINUTE, zone)
    }
}

/** Calendar helpers: Monday starts the week, as in the prototype. */
object Days {
    fun shift(date: LocalDate, days: Int): LocalDate = date.plus(DatePeriod(days = days))
    fun weekStart(date: LocalDate): LocalDate = date.minus(DatePeriod(days = date.dayOfWeek.ordinal))
    fun monthStart(date: LocalDate): LocalDate = LocalDate(date.year, date.month, 1)
    fun shiftMonth(monthStart: LocalDate, months: Int): LocalDate = monthStart.plus(DatePeriod(months = months))
    fun daysInMonth(monthStart: LocalDate): Int = monthStart.daysUntil(shiftMonth(monthStart, 1))
    /** Empty cells before the 1st in a Monday-first grid. */
    fun leadingBlanks(monthStart: LocalDate): Int = monthStart.dayOfWeek.ordinal
    val weekNames: List<String> get() = listOf(tr("Пн"), tr("Вт"), tr("Ср"), tr("Чт"), tr("Пт"), tr("Сб"), tr("Вс"))
    fun isWeekend(d: DayOfWeek) = d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY
}
