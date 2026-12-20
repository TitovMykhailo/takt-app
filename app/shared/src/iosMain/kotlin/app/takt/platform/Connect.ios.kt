package app.takt.platform

import app.takt.data.toByteArray
import app.takt.data.toNSData

import platform.Foundation.preferredLanguages
import app.takt.data.CalendarCodec
import app.takt.data.createPlatformStorage
import app.takt.domain.model.TaktEvent
import app.takt.domain.time.Days
import app.takt.domain.time.SystemAppClock
import app.takt.logic.PlanText
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** An event from EventKit; times are seconds since 1970. */
class IosCalEvent(val title: String, val start: Double, val end: Double, val allDay: Boolean, val calendar: String, val color: Long)

/** EventKit from Swift: every calendar account of the phone. */
interface IosCalendarBridge {
    fun hasAccess(): Boolean
    fun requestAccess(done: (Boolean) -> Unit)
    fun events(from: Double, to: Double): List<IosCalEvent>
    /** Calls back with the calendar's name, or with null and an error text. */
    fun add(title: String, start: Double, end: Double, allDay: Boolean, notes: String, done: (String?, String?) -> Unit)

    /** The «Такт» calendar for the two-way sync: found by its saved id or made in the default account; null if it cannot. */
    fun taktCalendar(name: String): String?
    fun items(calendarId: String, from: Double, to: Double): List<IosSysItem>
    fun item(id: String): IosSysItem?
    /** Creates (empty [id]) or updates an item of the calendar; returns its id, or null. */
    fun saveItem(calendarId: String, id: String, title: String, start: Double, end: Double, allDay: Boolean, notes: String): String?
    fun removeItem(id: String)
}

/** An item of the «Такт» calendar; times are seconds since 1970. */
class IosSysItem(val id: String, val title: String, val start: Double, val end: Double, val allDay: Boolean, val notes: String)

/** A product as StoreKit 2 describes it. [period] is "month", "year" or "" (one-time). */
class IosProduct(val id: String, val title: String, val price: String, val period: String, val trialDays: Int)

/** StoreKit 2 from Swift. Purchase results: "bought", "cancelled", "pending" or "failed". */
interface IosStoreBridge {
    fun products(ids: List<String>, done: (List<IosProduct>) -> Unit)
    fun buy(id: String, done: (String) -> Unit)
    fun owned(done: (List<String>) -> Unit)
    fun restore(done: (List<String>) -> Unit)
    fun listen(onChange: (List<String>) -> Unit)
    fun askForReview()
}

internal class IosStore(private val b: IosStoreBridge) : Store {
    override suspend fun products(ids: List<String>): List<StoreProduct> = suspendCancellableCoroutine { c ->
        b.products(ids) { list -> if (c.isActive) c.resume(list.map { StoreProduct(it.id, it.title, it.price, it.period, it.trialDays) }) }
    }

    override suspend fun buy(id: String): BuyResult = suspendCancellableCoroutine { c ->
        b.buy(id) { r ->
            if (c.isActive) c.resume(when (r) { "bought" -> BuyResult.Bought; "cancelled" -> BuyResult.Cancelled; "pending" -> BuyResult.Pending; else -> BuyResult.Failed })
        }
    }

    override suspend fun owned(): Set<String> = suspendCancellableCoroutine { c -> b.owned { if (c.isActive) c.resume(it.toSet()) } }
    override suspend fun restore(): Set<String> = suspendCancellableCoroutine { c -> b.restore { if (c.isActive) c.resume(it.toSet()) } }
    override fun listen(onChange: (Set<String>) -> Unit) = b.listen { onChange(it.toSet()) }
    override fun askForReview() = b.askForReview()
}

/** ActivityKit from Swift (iOS 16.2+): one Live Activity of the event going on now. */
interface IosLiveBridge {
    fun isAvailable(): Boolean
    /** Starts or updates the activity; times are seconds since 1970, [color] is 0xRRGGBB, [symbol] an SF Symbol. */
    fun show(title: String, symbol: String, start: Double, end: Double, color: Long, next: String, recording: Boolean)
    fun end()
    fun showLastMeeting(title: String, date: String, line: String, tasks: String, eventId: String)
    fun clearLastMeeting()
}

/** Phrases that arrive from Siri, Shortcuts or a takt://add link; Swift keeps one until Kotlin listens. */
interface IosLinkBridge {
    fun listen(onText: (String) -> Unit)
    /** Calendar files opened with Takt (an invitation .ics from a friend). */
    fun listenFiles(onFile: (String, platform.Foundation.NSData) -> Unit)
    /** A tapped notification (or takt://open?target=…): «event:<id>», «day:<date>», «page:<date>». */
    fun listenOpen(onTarget: (String) -> Unit)
}

internal class IosCalendar(private val b: IosCalendarBridge) : SystemCalendar {
    override val sync: CalendarSync = object : CalendarSync {
        override fun prepare(): String? = b.taktCalendar("Такт")

        override fun list(calendarId: String, from: LocalDate, to: LocalDate, zone: String): List<SysEvent> {
            val tz = TimeZone.of(zone)
            return b.items(calendarId, seconds(from, 0, tz), seconds(to, 1440, tz)).map { it.toSys(tz) }
        }

        override fun get(id: String, zone: String): SysEvent? = b.item(id)?.toSys(TimeZone.of(zone))

        override fun save(calendarId: String, id: String?, e: TaktEvent, zone: String): String? {
            val tz = TimeZone.of(zone)
            val start = e.startMinute
            val s = seconds(e.date, start ?: 0, tz)
            val end = if (start == null) seconds(e.date, 1440, tz) else seconds(e.date, start + e.durationMin, tz)
            return b.saveItem(calendarId, id ?: "", e.title, s, end, start == null, e.note)
        }

        override fun remove(id: String) = b.removeItem(id)
    }

    private fun IosSysItem.toSys(tz: TimeZone): SysEvent {
        val st = kotlin.time.Instant.fromEpochSeconds(start.toLong()).toLocalDateTime(tz)
        val minutes = ((end - start) / 60).toInt().coerceAtLeast(1)
        return SysEvent(
            id = id,
            title = title,
            date = st.date,
            startMinute = if (allDay) null else st.hour * 60 + st.minute,
            durationMin = if (allDay) 1440 else minutes,
            note = notes,
        )
    }

    override val label: String get() = app.takt.domain.text.tr("Календарь iPhone")
    override fun allowed(): Boolean = b.hasAccess()
    override suspend fun allow(): Boolean = suspendCancellableCoroutine { c -> b.requestAccess { if (c.isActive) c.resume(it) } }

    private fun seconds(d: LocalDate, minute: Int, zone: TimeZone): Double {
        val day = Days.shift(d, minute / 1440)
        val m = minute % 1440
        return LocalDateTime(day, LocalTime(m / 60, m % 60)).toInstant(zone).epochSeconds.toDouble()
    }

    override fun events(day: LocalDate, zone: String): List<ForeignEvent> {
        val tz = TimeZone.of(zone)
        val from = seconds(day, 0, tz)
        val to = seconds(day, 1440, tz)
        return b.events(from, to).map { e ->
            val startMin = ((maxOf(e.start, from) - from) / 60).toInt()
            ForeignEvent(
                title = e.title,
                startMinute = if (e.allDay || (e.start <= from && e.end >= to)) null else startMin,
                durationMin = ((minOf(e.end, to) - maxOf(e.start, from)) / 60).toInt().coerceAtLeast(1),
                calendar = e.calendar,
                color = e.color,
            )
        }.sortedWith(compareBy({ it.startMinute ?: -1 }, { it.title }))
    }

    override suspend fun add(e: TaktEvent): String = suspendCancellableCoroutine { c ->
        val tz = runCatching { TimeZone.of(e.timeZone) }.getOrElse { TimeZone.currentSystemDefault() }
        val start = e.startMinute
        val s = seconds(e.date, start ?: 0, tz)
        val end = if (start == null) seconds(e.date, 1440, tz) else seconds(e.date, start + e.durationMin, tz)
        b.add(e.title.ifBlank { "Событие" }, s, end, start == null, e.note) { name, error ->
            if (!c.isActive) return@add
            if (name != null) c.resume(name) else c.resumeWithException(IllegalStateException(app.takt.domain.text.tr(error ?: "Не получилось добавить в календарь.")))
        }
    }
}

/**
 * For the Shortcuts action «План дня в Такте»: today and tomorrow as text, read straight from the calendar file.
 * Called from Swift: `IosKt.planText()`.
 */
@Suppress("unused")
fun planText(): String = runCatching {
    val system = (platform.Foundation.NSLocale.preferredLanguages.firstOrNull() as? String) ?: "ru"
    val text = runBlocking { createPlatformStorage().document.read() }
        ?: return if (app.takt.domain.text.Lang.resolve("auto", system) == "en") "Takt is empty so far." else "В Такте пока пусто."
    val data = CalendarCodec.decode(text) { "x" }.data
    // Siri may start the app just for this: use the person's language before the screens set it.
    app.takt.domain.text.Lang.current = app.takt.domain.text.Lang.resolve(data.settings.language, system)
    val today = SystemAppClock.today()
    PlanText.days(data.events, today, 2, today)
}.getOrElse { app.takt.domain.text.tr("Не получилось прочитать календарь Такта.") }

/** The app's iCloud folder (CloudBridge.swift). status: 0 ready, 1 not signed in to iCloud, 2 a build without iCloud. */
interface IosCloudBridge {
    fun status(): Int
    fun readFile(name: String, onRead: (platform.Foundation.NSData?) -> Unit)
    fun writeFile(name: String, data: platform.Foundation.NSData, onWritten: (Boolean) -> Unit)
    fun listNames(onNames: (List<String>?) -> Unit)
    fun listenChanges(onCloudChange: () -> Unit)
}

internal class IosCloud(private val bridge: IosCloudBridge) : app.takt.domain.contracts.CloudDrive {
    override fun unavailableReason(): String? = when (bridge.status()) {
        0 -> null
        1 -> app.takt.domain.text.tr("Войди в iCloud в Настройках, чтобы Такт был на всех устройствах.")
        else -> app.takt.domain.text.tr("iCloud появится в версии из App Store и TestFlight.")
    }

    override suspend fun read(name: String): ByteArray? = kotlinx.coroutines.suspendCancellableCoroutine { c ->
        bridge.readFile(name) { data -> if (c.isActive) c.resumeWith(Result.success(data?.toByteArray())) }
    }

    override suspend fun write(name: String, bytes: ByteArray): Boolean = kotlinx.coroutines.suspendCancellableCoroutine { c ->
        bridge.writeFile(name, bytes.toNSData()) { ok -> if (c.isActive) c.resumeWith(Result.success(ok)) }
    }

    override suspend fun names(): Set<String>? = kotlinx.coroutines.suspendCancellableCoroutine { c ->
        bridge.listNames { list -> if (c.isActive) c.resumeWith(Result.success(list?.toSet())) }
    }

    override fun listenChanges(onCloudChange: () -> Unit) = bridge.listenChanges(onCloudChange)
}
