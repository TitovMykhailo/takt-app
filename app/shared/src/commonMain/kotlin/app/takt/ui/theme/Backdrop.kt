package app.takt.ui.theme

import app.takt.domain.text.tr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.takt.ui.components.rememberBlobImage
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Backgrounds of the main screens (day, month, statistics, profile). [key] is stored in the settings;
 * a person's own photo is stored as `img:<blobId>`. Forms keep the plain background so fields stay readable.
 */
enum class Backdrop(val key: String, private val ru: String) {

    Plain("plain", "Обычный"),
    Dawn("dawn", "Рассвет"),
    Mint("mint", "Мята"),
    Lavender("lavender", "Лаванда"),
    Sky("sky", "Небо"),
    Lemon("lemon", "Лимон"),
    Dots("dots", "Горошек"),
    Grid("grid", "Тетрадь"),
    Confetti("confetti", "Конфетти");

    val label: String get() = tr(ru)

    companion object {
        fun fromKey(key: String?): Backdrop? = entries.firstOrNull { it.key == key }

        /** Words a person may say after «фон»: stems of the labels and a few synonyms. */
        private val words = listOf(
            Plain to listOf("обычн", "прост", "бел", "без фона", "стандарт", "звичайн", "біл", "без тла"),
            Dawn to listOf("рассвет", "закат", "персик", "світан", "захід"),
            Mint to listOf("мят", "зелен", "зелён"),
            Lavender to listOf("лаванд", "сирен", "фиолет", "бузк", "фіолет"),
            Sky to listOf("неб", "голуб", "син", "блакит"),
            Lemon to listOf("лимон", "желт", "жёлт", "солн", "жовт", "сонц"),
            Dots to listOf("горош", "точк", "цятк"),
            Grid to listOf("тетрад", "клетк", "клеточ", "зошит", "клітин"),
            Confetti to listOf("конфет", "праздн"),
        )

        /** «Поставь фон мята», «фон в горошек»: the background a phrase asks for, or null if it is not such a phrase. */
        fun fromPhrase(phrase: String): Backdrop? {
            val p = phrase.lowercase().trim().replace("'", "").replace("’", "").replace("ʼ", "")
            if (!Regex("""(^|\s)(фон|обои|тло|шпалери)(\s|$)""").containsMatchIn(p)) return null
            return words.firstOrNull { (_, ws) -> ws.any { p.contains(it) } }?.first
        }
    }
}

/** Colour the dock fades into at the bottom; null for a photo, where no fade looks right. */
fun backdropEdge(key: String, c: TaktColors): Color? = when (val b = Backdrop.fromKey(key)) {
    null -> if (key.startsWith("img:")) null else c.bg
    else -> gradient(b, c.dark)?.last() ?: c.bg
}

private fun gradient(b: Backdrop, dark: Boolean): List<Color>? = when (b) {
    Backdrop.Dawn -> if (dark) listOf(Color(0xFF2A1C2E), Color(0xFF1A1724), Color(0xFF0E131D)) else listOf(Color(0xFFFFCFB5), Color(0xFFFFD9EA), Color(0xFFF1E6FF))
    Backdrop.Mint -> if (dark) listOf(Color(0xFF10302B), Color(0xFF0F1E22), Color(0xFF0E131D)) else listOf(Color(0xFFBFEFDB), Color(0xFFD9F6E4), Color(0xFFF0FAE3))
    Backdrop.Lavender -> if (dark) listOf(Color(0xFF26214D), Color(0xFF181A33), Color(0xFF0E131D)) else listOf(Color(0xFFD6D0FF), Color(0xFFE6E0FF), Color(0xFFF6EAFF))
    Backdrop.Sky -> if (dark) listOf(Color(0xFF13284A), Color(0xFF111C30), Color(0xFF0E131D)) else listOf(Color(0xFFC2DAFF), Color(0xFFDAEAFF), Color(0xFFEDF6FF))
    Backdrop.Lemon -> if (dark) listOf(Color(0xFF2C2812), Color(0xFF1B1B17), Color(0xFF0E131D)) else listOf(Color(0xFFFFE9A0), Color(0xFFFFF2C6), Color(0xFFFFFAE4))
    else -> null
}

val LocalBackdrop = compositionLocalOf { Backdrop.Plain.key }

/** Draws the background for [key]; a photo gets a scrim in the screen colour so the date stays readable. */
@Composable
fun BackdropLayer(key: String, modifier: Modifier = Modifier) {
    val c = LocalTaktColors.current
    val b = Backdrop.fromKey(key)
    Box(modifier.fillMaxSize().background(c.bg).clearAndSetSemantics { }) {
        if (b == null && key.startsWith("img:")) {
            val bmp = rememberBlobImage(key.removePrefix("img:"))
            if (bmp != null) {
                Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(c.bg.copy(alpha = 0.78f), c.bg.copy(alpha = 0.35f), c.bg.copy(alpha = 0.55f)))))
            }
            return@Box
        }
        gradient(b ?: Backdrop.Plain, c.dark)?.let { g ->
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(g)))
            // Two soft glows give the gradients some depth.
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = if (c.dark) 0.05f else 0.55f), Color.Transparent), Offset(size.width * 0.9f, size.height * 0.08f), size.width * 0.7f), size.width * 0.7f, Offset(size.width * 0.9f, size.height * 0.08f))
                drawCircle(Brush.radialGradient(listOf(g.first().copy(alpha = 0.8f), Color.Transparent), Offset(0f, size.height * 0.55f), size.width * 0.8f), size.width * 0.8f, Offset(0f, size.height * 0.55f))
            }
        }
        when (b) {
            Backdrop.Dots -> Canvas(Modifier.fillMaxSize()) {
                val step = 22.dp.toPx()
                val r = 2.2.dp.toPx()
                val col = c.accent.copy(alpha = if (c.dark) 0.22f else 0.16f)
                var y = step / 2; var row = 0
                while (y < size.height) {
                    var x = if (row % 2 == 0) step / 2 else step
                    while (x < size.width) { drawCircle(col, r, Offset(x, y)); x += step }
                    y += step; row++
                }
            }
            Backdrop.Grid -> Canvas(Modifier.fillMaxSize()) {
                val step = 24.dp.toPx()
                val col = c.accent.copy(alpha = if (c.dark) 0.16f else 0.10f)
                var x = 0f
                while (x < size.width) { drawLine(col, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx()); x += step }
                var y = 0f
                while (y < size.height) { drawLine(col, Offset(0f, y), Offset(size.width, y), 1.dp.toPx()); y += step }
                drawLine(Color(0xFFFF9FA8).copy(alpha = 0.5f), Offset(step * 1.5f, 0f), Offset(step * 1.5f, size.height), 1.5.dp.toPx())
            }
            Backdrop.Confetti -> Canvas(Modifier.fillMaxSize()) {
                val colors = listOf(Palette.yellow, Palette.lime, Color(0xFF9EC4FF), Color(0xFFFF9FD0), Color(0xFFFFA66E), Color(0xFF8EE6DE))
                var seed = 7
                fun rnd(): Float { seed = (seed * 1103515245 + 12345) and 0x7fffffff; return (seed % 10000) / 10000f }
                val n = (size.width * size.height / (70.dp.toPx() * 70.dp.toPx())).toInt().coerceIn(20, 400)
                repeat(n) { i ->
                    val p = Offset(rnd() * size.width, rnd() * size.height)
                    val col = colors[i % colors.size].copy(alpha = if (c.dark) 0.55f else 0.8f)
                    val s = (5 + rnd() * 6).dp.toPx()
                    when (i % 3) {
                        0 -> drawCircle(col, s / 2, p)
                        1 -> rotate(rnd() * 180f, p) { drawRoundRect(col, Offset(p.x - s, p.y - s / 4), Size(2 * s, s / 2), CornerRadius(s / 4)) }
                        else -> {
                            val a = rnd() * 2 * PI.toFloat()
                            drawLine(col, Offset(p.x - cos(a) * s, p.y - sin(a) * s), Offset(p.x + cos(a) * s, p.y + sin(a) * s), 2.5.dp.toPx())
                        }
                    }
                }
            }
            else -> {}
        }
    }
}
