package app.takt.logic

import app.takt.domain.model.Attachment
import app.takt.domain.model.CalendarData
import app.takt.domain.model.UserSettings

/**
 * Joins this device's calendar with the copy in iCloud. [base] is what both looked like after the last sync:
 * whatever changed on one side only is taken from that side (an edit, a new item, a deletion); when both changed
 * the same item, this device wins, and an edit wins over a deletion. Without a base (the first sync) nothing
 * is deleted: both sides are joined.
 *
 * Settings stay per device (Face ID, the phone's calendar, notifications), except the name and Тик's costumes.
 */
object CloudMerge {
    fun merge(base: CalendarData?, local: CalendarData, remote: CalendarData): CalendarData {
        val b = base ?: CalendarData()
        val known = base != null
        fun <T, K> join(bl: List<T>, ll: List<T>, rl: List<T>, key: (T) -> K): List<T> {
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
                    else -> lv ?: rv
                }
            }
        }
        val s = local.settings
        val rs = remote.settings
        val bs = b.settings
        fun <V> pick(l: V, r: V, base: V) = if (known && l == base) r else l
        return local.copy(
            events = join(b.events, local.events, remote.events) { it.id },
            pages = join(b.pages, local.pages, remote.pages) { it.date },
            people = join(b.people, local.people, remote.people) { it.id },
            series = join(b.series, local.series, remote.series) { it.id },
            stickers = join(b.stickers, local.stickers, remote.stickers) { it.blobId },
            meetings = join(b.meetings, local.meetings, remote.meetings) { it.id },
            settings = s.copy(
                name = pick(s.name, rs.name, bs.name),
                tikCostume = pick(s.tikCostume, rs.tikCostume, bs.tikCostume),
                tikUnlocked = (s.tikUnlocked + rs.tikUnlocked).distinct().sorted(),
            ),
        )
    }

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
