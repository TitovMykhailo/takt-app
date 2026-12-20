package app.takt.ui.art

import app.takt.domain.text.tr

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Тик, the orange alarm clock, and the built-in stickers, transcribed from prototype/source/art.js.
 * Every shape keeps the original SVG coordinates; ellipses and circles become two arcs.
 */
private val Outline = Color(0xFF181818)
private val Glove = Color(0xFFFFFDF6)
private val Orange = Color(0xFFFF8A43)
private val Ivory = Color(0xFFFFFFF0)

private class Svg(val b: ImageVector.Builder) {
    fun path(d: String, fill: Color? = null, stroke: Color? = Outline, width: Float = 3f) {
        b.addPath(
            pathData = addPathNodes(d),
            fill = fill?.let(::SolidColor),
            stroke = stroke?.let(::SolidColor),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }

    fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float, fill: Color?, stroke: Color? = Outline, width: Float = 3f) =
        path("M${cx - rx} ${cy}a$rx $ry 0 1 0 ${2 * rx} 0a$rx $ry 0 1 0 ${-2 * rx} 0z", fill, stroke, width)

    inline fun group(rotate: Float = 0f, px: Float = 0f, py: Float = 0f, tx: Float = 0f, ty: Float = 0f, body: Svg.() -> Unit) {
        b.addGroup(rotate = rotate, pivotX = px, pivotY = py, translationX = tx, translationY = ty)
        body()
        b.clearGroup()
    }
}

private fun Svg.face(costume: String = "") = group(rotate = -11f, px = 158f, py = 121f) {
    path("M99 69Q148-3 214 69M151 32v21m-8-22h16", width = 6f)
    path("M111 70 97 51m96 14 11-18", width = 6f)
    path("M66 72Q64 27 108 30l13 6-52 42zM193 36q43-10 49 39l-4 4-53-39z", fill = Orange)
    path("M84 118a74 74 0 1 0 148 0 74 74 0 1 0-148 0", fill = Orange)
    path("M77 55q4-12 20-17m113 0q12 1 19 14M99 102q4-23 28-36", stroke = Color(0xFFFFF6DF), width = 5f)
    path("M124 87q6-10 16-8M164 79q13-5 22 7", width = 5f)
    ellipse(139f, 111f, 14f, 22f, Ivory)
    ellipse(171f, 110f, 14f, 22f, Ivory)
    ellipse(145f, 115f, 8f, 15f, Outline, stroke = null)
    ellipse(177f, 114f, 8f, 15f, Outline, stroke = null)
    path("M119 134q32 24 73-4-10 34-38 32-21 0-35-28z", fill = Color(0xFF191919))
    path("M141 157q16-15 32 0-15 10-32 0z", fill = Color(0xFFFB8A9A), width = 2f)
    path("M114 138q0-7 9-8m65-4q8 0 9 7")
    path("M103 124h2m5-4h1m88-2h2m5 4h1", stroke = Color.White, width = 4f)
    costume(costume)
}

/** Accessories in the head's own coordinates, so they turn with it and fit both the figure and the face. */
private fun Svg.costume(k: String) = when (k) {
    "cap" -> {
        // A striped party hat, tilted to the left so it stays inside the picture.
        path("M120 62 116-4 198 46Q160 72 120 62z", fill = Color(0xFF9EC4FF))
        path("M117 19Q131 20 145 14M119 39Q145 40 169 27", stroke = Color.White, width = 6f)
        ellipse(116f, -4f, 10f, 10f, Color(0xFFFFD45C))
    }
    "glasses" -> {
        path("M118 98q21-7 42 0 0 30-21 30t-21-30zM155 98q21-7 42 0 0 30-21 30t-21-30z", fill = Color(0xFF1E2340))
        path("M160 101q-3-4-5 0M118 99 103 95M197 99l14-5", width = 4f)
        path("M126 104q6-3 12-2M163 104q6-3 12-2", stroke = Color.White, width = 4f)
    }
    "bow" -> {
        path("M158 194 128 178q-6 16 0 32zM158 194 188 178q6 16 0 32z", fill = Color(0xFFFF779D))
        ellipse(158f, 194f, 9f, 10f, Color(0xFFFF9FD0))
    }
    "crown" -> {
        path("M128 52 124 14 143 32 158 4 173 32 192 14 188 52Q158 62 128 52z", fill = Color(0xFFFFD45C))
        ellipse(158f, 40f, 6f, 6f, Color(0xFFFF779D), width = 2.5f)
        ellipse(138f, 42f, 4f, 4f, Color(0xFF9EC4FF), width = 2.5f)
        ellipse(178f, 42f, 4f, 4f, Color(0xFFB8EE6A), width = 2.5f)
    }
    else -> Unit
}

/** The full figure walking with a microphone (viewBox 0 0 330 316). */
val TikFull: ImageVector by lazy { tikFull("") }

private val fullCache = mutableMapOf<String, ImageVector>()
private val faceCache = mutableMapOf<String, ImageVector>()

fun tikVector(face: Boolean, costume: String): ImageVector =
    if (face) faceCache.getOrPut(costume) { tikFace(costume) } else fullCache.getOrPut(costume) { tikFull(costume) }

private fun tikFull(costume: String): ImageVector {
    val b = ImageVector.Builder("Tik", 330.dp, 316.dp, 330f, 316f)
    Svg(b).apply {
        path("M12 287q10-27 46-32-14-25 9-24 4-13 19-6 11-24 35-5l73 12q13-22 29-7 16-19 24 0 21-12 20 13 23-5 19 16 30 9 35 27-82 20-309 6z", fill = Color(0xFFB9EB6C))
        path("M32 276q27-22 52-20m163-6q15-2 28 4")
        ellipse(166f, 275f, 79f, 7f, Outline)
        path("M128 174q13 44-35 67m80-68q-10 10-15 31l59 22M98 122q-45-7-46 46m167-39q45 30 62-20", width = 16f)
        path("M71 146q10-6 17 5l-24 21q-6 4-13-1z", fill = Glove)
        path("M61 164q2-21-10-17-7 3-7 12-24-3-25 17-2 27 32 27 26 1 29-22 9-24-4-24-8 0-15 7z", fill = Glove)
        path("M29 170q-3 9 6 12m6-15q-6 12 5 16m14-13q-7 6-2 14")
        path("M88 223q12-10 24 0l8 14q3 7-5 10 8 25-14 25l-40-9q-20-12-2-30 11-9 28 0z", fill = Glove)
        path("M51 248q6 11 60 14m-32-26 11-3m-4 10 9-4")
        path("M204 204q10-7 17 6l5 6q29-24 44-3 8 10-3 19-14 13-56 19-11 1-13-17z", fill = Glove)
        path("M203 242q43-6 69-25m-43-3 6 8m2-14 5 8m-32 5 4 11")
        path("M269 104q-5-5-8 4-2 8 25 17 7 2 9-10z", fill = Glove)
        group(rotate = 17f, px = 280f, py = 87f) {
            path("M270 64h21l-5 61h-12z", fill = Outline)
            ellipse(280f, 49f, 22f, 22f, Glove)
            path("M262 38h36m-39 9h42m-39 9h36m-26-26v36m8-38v39m9-37v36", width = 2f)
        }
        path("M268 109q-19-10-16-24 2-13 11-13 7 1 8 11 11-15 22-12 18 1 16 17-1 22-20 25z", fill = Glove)
        path("M270 83q-6 18 9 15m14-26q-18 9-12 19m21-15q-16 10-10 17")
        path("M39 66q0 15-13 19 12 2 13 17 3-14 14-17-12-3-14-19zM267 159q-1 14-14 18 12 2 14 17 3-13 15-17-14-4-15-18zM146 7q0 10-10 12 9 2 10 11 2-9 10-11-9-2-10-12z", fill = Glove)
        face(costume)
    }
    return b.build()
}

/** The head only, for avatars and the Tik sticker (viewBox 48 −2 214 214); hats get a little more room on top. */
val TikFace: ImageVector by lazy { tikFace("") }

private fun tikFace(costume: String): ImageVector {
    val top = if (costume == "cap" || costume == "crown") 24f else 0f
    val b = ImageVector.Builder("TikFace", 214.dp, (214 + top).dp, 214f, 214f + top)
    Svg(b).group(tx = -48f, ty = 2f + top) { face(costume) }
    return b.build()
}

/** Tik's costumes, won with days in a row of done events. */
object TikCostumes {
    data class Costume(val key: String, private val ru: String, val days: Int) {
        val name: String get() = tr(ru)
    }
    val all = listOf(
        Costume("cap", "Колпак", 3),
        Costume("glasses", "Очки", 7),
        Costume("bow", "Бабочка", 14),
        Costume("crown", "Корона", 30),
    )
    fun byKey(k: String): Costume? = all.firstOrNull { it.key == k }
}

/** The costume the person chose; screens draw Tik with it. */
val LocalTikCostume = androidx.compose.runtime.staticCompositionLocalOf { "" }

/** Built-in stickers; `tik` is the face. Each has a black outline and a small smile. */
object Stickers {
    val names: Map<String, String> get() = linkedMapOf(
        "tik" to tr("Тик"), "star" to tr("Звезда"), "heart" to tr("Сердце"), "flower" to tr("Цветок"), "bolt" to tr("Молния"),
        "sun" to tr("Солнце"), "moon" to tr("Луна"), "cloud" to tr("Облако"), "fire" to tr("Огонь"), "cup" to tr("Кофе"),
    )
    fun name(k: String): String = names[k] ?: tr("Моя наклейка")

    private fun badge(name: String, shapes: Svg.() -> Unit): ImageVector {
        val b = ImageVector.Builder(name, 100.dp, 100.dp, 100f, 100f)
        Svg(b).apply {
            shapes()
            path("M42 44v7m14-7v7M42 58q7 7 14-1", width = 4f)
        }
        return b.build()
    }

    private val star by lazy { badge("star") { path("M48 8Q52 3 56 12L67 33 91 36Q100 38 91 46L74 63 78 86Q79 94 70 90L50 79 27 91Q19 94 21 84L25 62 7 44Q1 35 13 35L36 32Z", Color(0xFFFFCE44), width = 4f) } }
    private val heart by lazy { badge("heart") { path("M49 91C-38 38 28-11 50 25 78-12 137 40 49 91Z", Color(0xFFFF779D), width = 4f) } }
    private val flower by lazy {
        badge("flower") {
            path("M49 20C69-12 91 10 80 31 110 31 101 64 83 61 97 84 66 101 51 79 35 104 6 85 20 65-7 68-3 32 18 32 4 7 37-7 49 20Z", Color(0xFFB9EB6C), width = 4f)
            ellipse(50f, 50f, 26f, 26f, Color(0xFFFAD064), width = 4f)
        }
    }
    private val bolt by lazy { badge("bolt") { path("M54 4 14 57Q10 64 19 64H44L34 94Q34 101 41 92L86 38Q91 32 84 32H60L69 9Q72 3 54 4Z", Color(0xFFFF9947), width = 4f) } }

    private val sun by lazy {
        badge("sun") {
            path("M81.4 65.0L91.6 69.2M63.0 83.4L67.2 93.6M37.0 83.4L32.8 93.6M18.6 65.0L8.4 69.2M18.6 39.0L8.4 34.8M37.0 20.6L32.8 10.4M63.0 20.6L67.2 10.4M81.4 39.0L91.6 34.8", null, width = 5f)
            ellipse(50f, 52f, 27f, 27f, Color(0xFFFFD45C), width = 4f)
        }
    }
    private val moon by lazy { badge("moon") { path("M60 8A42 42 0 1 0 93 70 34 34 0 1 1 60 8Z", Color(0xFFFFE38A), width = 4f) } }
    private val cloud by lazy { badge("cloud") { path("M26 80H76Q95 80 95 62 95 45 78 45 75 23 52 23 32 23 27 42 6 44 6 62 6 80 26 80Z", Color(0xFFE3EEFF), width = 4f) } }
    private val fire by lazy { badge("fire") { path("M50 5Q74 30 78 54 81 90 50 95 19 90 22 60 24 40 37 29 40 45 47 46 41 25 50 5Z", Color(0xFFFF8A43), width = 4f) } }
    private val cup by lazy {
        badge("cup") {
            path("M76 42Q93 42 91 58 89 71 75 69", null, width = 5f)
            path("M37 24Q31 16 38 8M56 24Q50 16 57 8", null, width = 4f)
            path("M16 34H78V64Q78 90 52 90H42Q16 90 16 64Z", Color(0xFFFF9FD0), width = 4f)
        }
    }

    fun vector(k: String): ImageVector? = when (k) {
        "sun" -> sun
        "moon" -> moon
        "cloud" -> cloud
        "fire" -> fire
        "cup" -> cup
        "tik" -> TikFace
        "star" -> star
        "heart" -> heart
        "flower" -> flower
        "bolt" -> bolt
        else -> null
    }
}

@Composable
fun Tik(modifier: Modifier = Modifier, face: Boolean = false, costume: String = LocalTikCostume.current) {
    Image(tikVector(face, costume), contentDescription = null, modifier = modifier)
}
