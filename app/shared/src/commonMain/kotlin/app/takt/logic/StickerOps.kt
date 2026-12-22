package app.takt.logic

import app.takt.domain.model.Decal
import app.takt.ui.art.Stickers
import kotlin.math.roundToInt

/** Sticker editing of prototype/source/editor.js: up to 8 per event, x/y in % of the free space. */
object StickerOps {
    const val MAX = 8
    // The free band of a tile: right of the symbol, left of the done circle, above the title and time.
    private val startX = listOf(62, 82, 44, 72, 54, 88, 36, 64)
    private val startY = listOf(22, 40, 34, 8, 4, 62, 10, 44)
    private val startR = listOf(-9, 8, -14, 12, -6, 15, -12, 6)

    /** Adds [k] at the next spread-out position; null when the tile already has [MAX]. */
    fun add(list: List<Decal>, k: String, id: String): List<Decal>? {
        if (list.size >= MAX) return null
        val n = list.size
        return list + Decal(id, k, startX[n].toDouble(), startY[n].toDouble(), 1.0, startR[n])
    }

    fun pct(v: Double): Double = v.coerceIn(0.0, 100.0).roundToInt().toDouble()

    fun move(list: List<Decal>, id: String, x: Double, y: Double) = list.map { if (it.id == id) it.copy(x = pct(x), y = pct(y)) else it }

    fun nudge(list: List<Decal>, id: String, dx: Double, dy: Double) = list.map { if (it.id == id) it.copy(x = pct(it.x + dx), y = pct(it.y + dy)) else it }

    /** Scale 0.6–2.0 in steps of 0.2. */
    fun resize(list: List<Decal>, id: String, dir: Int) = list.map {
        if (it.id == id) it.copy(s = ((it.s + dir * 0.2).coerceIn(0.6, 2.0) * 10).roundToInt() / 10.0) else it
    }

    /** Rotation in steps of 15°, normalised to −180..179. */
    fun rotate(list: List<Decal>, id: String, dir: Int) = list.map {
        if (it.id == id) it.copy(r = ((it.r + dir * 15 + 540) % 360) - 180) else it
    }

    /** What VoiceOver and TalkBack announce for the selected sticker. */
    fun describe(d: Decal?): String = if (d == null) "Наклейка не выбрана" else
        "${Stickers.name(d.k)}: ${pct(d.x).toInt()}% слева, ${pct(d.y).toInt()}% сверху, размер ${(d.s * 100).roundToInt()}%, поворот ${d.r}°"
}
