package app.takt.logic

import app.takt.domain.model.Attachment
import app.takt.domain.model.CalendarData
import app.takt.domain.model.UserSettings
import app.takt.data.CalendarCodec
import app.takt.domain.model.DayPage
import app.takt.domain.model.Meeting
import app.takt.domain.model.Person
import app.takt.domain.model.Series
import app.takt.domain.model.TaktEvent
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Joins this device's calendar with the copy in iCloud. [base] is what both looked like after the last sync:
 * whatever changed on one side only is taken from that side (an edit, a new item, a deletion); when both changed
 * the same item, this device wins, and an edit wins over a deletion. Without a base (the first sync) nothing
 * is deleted: both sides are joined.
 *
 * When both devices edited the same item, the item is merged field by field: one phone ticked a task done while the
 * other moved it to 15:00, so the result is done at 15:00. Only a field both changed differently is a conflict;
 * there this device wins (it is the change the person just made in front of them).
 *
 * Settings stay per device (Face ID, the phone's calendar, notifications), except the name and Тик's costumes.
 */
object CloudMerge {
    fun merge(base: CalendarData?, local: CalendarData, remote: CalendarData): CalendarData {
        val b = base ?: CalendarData()
        val known = base != null
        fun <T, K> join(bl: List<T>, ll: List<T>, rl: List<T>, ser: KSerializer<T>? = null, key: (T) -> K): List<T> {
            val bm = bl.associateBy(key)
            val lm = ll.associateBy(key)
            val rm = rl.associateBy(key)
            val keys = LinkedHashSet<K>().apply { ll.forEach { add(key(it)) }; rl.forEach { add(key(it)) } }
            return keys.mapNotNull { k ->
                val bv = bm[k]; val lv = lm[k]; val rv = rm[k]
                when {
                    lv == rv -> lv
                    !known -> lv ?: rv
                    lv == bv -> rv
                    rv == bv -> lv
                    lv != null && rv != null && bv != null && ser != null -> fields(ser, bv, lv, rv)
                    else -> lv ?: rv
                }
            }
        }
        val s = local.settings
        val rs = remote.settings
        val bs = b.settings
        fun <V> pick(l: V, r: V, base: V) = if (known && l == base) r else l
        return local.copy(
            events = join(b.events, local.events, remote.events, TaktEvent.serializer()) { it.id },
            pages = join(b.pages, local.pages, remote.pages, DayPage.serializer()) { it.date },
            people = join(b.people, local.people, remote.people, Person.serializer()) { it.id },
            series = join(b.series, local.series, remote.series, Series.serializer()) { it.id },
            stickers = join(b.stickers, local.stickers, remote.stickers) { it.blobId },
            meetings = join(b.meetings, local.meetings, remote.meetings, Meeting.serializer()) { it.id },
            settings = s.copy(
                name = pick(s.name, rs.name, bs.name),
                tikCostume = pick(s.tikCostume, rs.tikCostume, bs.tikCostume),
                tikUnlocked = (s.tikUnlocked + rs.tikUnlocked).distinct().sorted(),
            ),
        )
    }

    /**
     * Three-way merge of one item's fields: a field changed on one side only is taken from that side; a field both
     * changed differently keeps [local]. A result that no longer decodes (should not happen) falls back to [local].
     */
    fun <T> fields(ser: KSerializer<T>, base: T, local: T, remote: T): T = runCatching {
        val json = CalendarCodec.json
        val b = json.encodeToJsonElement(ser, base).jsonObject
        val l = json.encodeToJsonElement(ser, local).jsonObject
        val r = json.encodeToJsonElement(ser, remote).jsonObject
        val out = buildMap {
            for (k in l.keys + r.keys) {
                val bv = b[k]; val lv = l[k]; val rv = r[k]
                val v = if (lv == bv) rv else lv
                if (v != null) put(k, v)
            }
        }
        json.decodeFromJsonElement(ser, JsonObject(out))
    }.getOrDefault(local)

    /** What goes to iCloud: the phone's own calendar links and the device's settings stay on the device. */
    // Lists in one fixed order, so two devices that agree write nothing (no ping-pong over the order).
    fun shared(data: CalendarData): CalendarData = data.copy(
        events = data.events.sortedBy { it.id }, pages = data.pages.sortedBy { it.date }, people = data.people.sortedBy { it.id },
        series = data.series.sortedBy { it.id }, stickers = data.stickers.sortedBy { it.blobId }, meetings = data.meetings.sortedBy { it.id },
        syncCalendar = "", syncLinks = emptyList(),
        settings = UserSettings(name = data.settings.name, tikCostume = data.settings.tikCostume, tikUnlocked = data.settings.tikUnlocked.distinct().sorted()),
    )

    /** Files the calendar refers to: attachments, photos, stickers, the background, meeting audio. */
    fun blobs(data: CalendarData): Set<String> = buildSet {
        data.events.forEach { e ->
            e.attachments.forEach { if (it is Attachment.File) add(it.blobId) }
            e.decals.forEach { if (it.k.startsWith("img:")) add(it.k.removePrefix("img:")) }
        }
        data.stickers.forEach { add(it.blobId) }
        data.pages.forEach { p -> addAll(p.photos) }
        data.meetings.forEach { if (it.audio.isNotEmpty()) add(it.audio) }
        data.settings.background.takeIf { it.startsWith("img:") }?.let { add(it.removePrefix("img:")) }
    }
}
