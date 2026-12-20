package app.takt.logic

import app.takt.domain.model.CalendarData
import app.takt.domain.model.SyncLink
import app.takt.domain.model.TaktEvent
import app.takt.domain.time.Days
import app.takt.platform.CalendarSync
import app.takt.platform.SysEvent
import kotlinx.datetime.LocalDate

/**
 * Two-way sync between Takt and the «Такт» calendar on the phone.
 *
 * Every pair remembers a fingerprint of each side as of the last sync, so a side «changed» when its fingerprint moved:
 * - only Takt changed → the phone's item is updated; only the phone changed → the Takt event is updated;
 *   both changed → Takt wins.
 * - a new Takt event (from a week ago to two months ahead) → a new item on the phone;
 *   a new item in the «Такт» calendar → a new Takt event.
 * - the Takt event deleted → the item goes too; the item deleted on the phone → the Takt event goes.
 *   If most pairs vanish at once (the calendar was emptied elsewhere), they are only unpaired: nothing is deleted.
 * - another calendar id than last time (the calendar was removed and made again) → the pairs start afresh.
 *
 * The phone side is behind [CalendarSync]; the result is applied to the stored data in one transaction.
 */
object CalSync {
    const val BACK_DAYS = 7
    const val AHEAD_DAYS = 60

    /** What to change in Takt: events to put (new or updated), ids to delete, and the new pairs. */
    data class Result(
        val calendarId: String,
        val links: List<SyncLink>,
        val upserts: List<TaktEvent> = emptyList(),
        val deletes: Set<String> = emptySet(),
        val pushed: Int = 0,
        val pulled: Int = 0,
    ) {
        val changesTakt: Boolean get() = upserts.isNotEmpty() || deletes.isNotEmpty()

        fun applyTo(d: CalendarData): CalendarData {
            val put = upserts.associateBy { it.id }
            val kept = d.events.filter { it.id !in deletes }.map { put[it.id] ?: it }
            val added = upserts.filter { u -> kept.none { it.id == u.id } }
            return d.copy(events = kept + added, syncCalendar = calendarId, syncLinks = links)
        }
    }

    /** What both sides must agree on; duration only matters for timed events, the done mark stays in Takt. */
    fun fingerprint(title: String, date: LocalDate, start: Int?, duration: Int, note: String): String =
        listOf(title.trim(), date.toString(), start?.toString() ?: "-", if (start == null) "0" else duration.toString(), note.trim())
            .joinToString("\u001F")

    fun fingerprint(e: TaktEvent): String = fingerprint(e.title, e.date, e.startMinute, e.durationMin, e.note)
    fun fingerprint(s: SysEvent): String = fingerprint(s.title, s.date, s.startMinute, s.durationMin, s.note)

    fun run(
        data: CalendarData,
        sys: CalendarSync,
        calendarId: String,
        today: LocalDate,
        zone: String,
        newId: () -> String,
    ): Result {
        val from = Days.shift(today, -BACK_DAYS)
        val to = Days.shift(today, AHEAD_DAYS)
        val fresh = data.syncCalendar.isNotEmpty() && data.syncCalendar != calendarId
        val oldLinks = if (fresh) emptyList() else data.syncLinks
        val events = data.events.associateBy { it.id }
        val items = sys.list(calendarId, from, to, zone).associateBy { it.id }

        val links = mutableListOf<SyncLink>()
        val upserts = mutableListOf<TaktEvent>()
        val deletes = mutableSetOf<String>()
        var pushed = 0
        var pulled = 0

        // Pairs whose phone item is gone: delete in Takt, unless almost all of them vanished at once.
        val lookup = oldLinks.filter { events.containsKey(it.taktId) }.associate { l -> l.systemId to (items[l.systemId] ?: sys.get(l.systemId, zone)) }
        val missing = lookup.count { it.value == null }
        val massLoss = missing > 3 && missing * 2 > lookup.size

        for (l in oldLinks) {
            val t = events[l.taktId]
            if (t == null) { sys.remove(l.systemId); continue }
            val s = lookup[l.systemId]
            if (s == null) {
                if (!massLoss) deletes += t.id
                continue
            }
            val tChanged = fingerprint(t) != l.taktHash
            val sChanged = fingerprint(s) != l.systemHash
            when {
                tChanged -> {
                    val id = sys.save(calendarId, l.systemId, t, zone) ?: l.systemId
                    val back = sys.get(id, zone) ?: s
                    links += SyncLink(t.id, id, fingerprint(t), fingerprint(back))
                    pushed++
                }
                sChanged -> {
                    val u = t.copy(
                        title = s.title.trim().ifEmpty { t.title },
                        date = s.date,
                        startMinute = s.startMinute,
                        durationMin = if (s.startMinute == null) t.durationMin else s.durationMin,
                        note = s.note.trim(),
                    )
                    upserts += u
                    links += SyncLink(u.id, s.id, fingerprint(u), fingerprint(s))
                    pulled++
                }
                else -> links += l
            }
        }

        // New Takt events in the window → the phone.
        val pairedTakt = links.map { it.taktId }.toSet() + deletes
        for (t in data.events.sortedWith(compareBy({ it.date }, { it.startMinute ?: -1 }))) {
            if (t.id in pairedTakt || t.date < from || t.date > to) continue
            val id = sys.save(calendarId, null, t, zone) ?: continue
            val back = sys.get(id, zone) ?: continue
            links += SyncLink(t.id, id, fingerprint(t), fingerprint(back))
            pushed++
        }

        // New items of the «Такт» calendar → Takt.
        val pairedSys = links.map { it.systemId }.toSet() + oldLinks.map { it.systemId }
        for (s in items.values.sortedWith(compareBy({ it.date }, { it.startMinute ?: -1 }))) {
            if (s.id in pairedSys) continue
            val e = TaktEvent(
                id = newId(),
                title = s.title.trim(),
                date = s.date,
                startMinute = s.startMinute,
                durationMin = if (s.startMinute == null) data.settings.defaultDurationMin else s.durationMin.coerceAtLeast(5),
                timeZone = zone,
                symbol = CommandParser.guessSymbol(s.title),
                note = s.note.trim(),
            )
            upserts += e
            links += SyncLink(e.id, s.id, fingerprint(e), fingerprint(s))
            pulled++
        }

        return Result(calendarId, links, upserts, deletes, pushed, pulled)
    }
}
