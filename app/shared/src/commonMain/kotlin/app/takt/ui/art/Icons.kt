package app.takt.ui.art

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.takt.domain.model.EventSymbol

/**
 * Pictograms of prototype/source/art.js: rounded 2 px outlines for controls, solid shapes for event symbols.
 * Every path is the original 24 × 24 SVG path data.
 */
enum class TaktIcon(val d: String, val solid: Boolean = false) {
    /** A tray: the inbox of tasks without a time. */
    Inbox("M3 13 6 5h12l3 8v6H3zM3 13h5l1.5 3h5L16 13h5"),
    /** Four squares: «Ещё». */
    More("M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z"),
    Home("M4 10.2 12 3.8l8 6.4V19a2 2 0 0 1-2 2h-3.5v-5.5a2.5 2.5 0 0 0-5 0V21H6a2 2 0 0 1-2-2z"),
    Plus("M5 12h14M12 5v14"),
    Palette("M12 3a9 9 0 0 0 0 18c1.5 0 2.2-1 2.2-2.1 0-1.3-1-1.7-1-2.9 0-1 .8-1.7 1.8-1.7H17a4 4 0 0 0 4-4C21 6.3 17 3 12 3zM7.5 12h.01M9.5 7.5h.01M14.5 7.5h.01"),
    Minus("M5 12h14"),
    /** Sound to text: a short wave, then lines. */
    Transcribe("M3 10v4M6 7v10M9 9.5v5M13 8h8M13 12h8M13 16h5"),
    Search("M10.5 18a7.5 7.5 0 1 0 0-15 7.5 7.5 0 0 0 0 15zM16 16l5 5"),
    RotateLeft("M4 12a8 8 0 1 0 2.6-5.9L4 8.5M4 3.5v5h5"),
    RotateRight("M20 12a8 8 0 1 1-2.6-5.9L20 8.5M20 3.5v5h-5"),
    Close("M6 6l12 12M18 6 6 18"),
    Back("m15 4.5-7.5 7.5 7.5 7.5"),
    Right("m9 6 6 6-6 6"),
    Left("m15 6-6 6 6 6"),
    Down("m6 9 6 6 6-6"),
    Chart("M4 20h16M7 16.5v-5M12 16.5V6m5 10.5v-3"),
    Plan("M8 3v4M3 10h10m-1-5H5a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h13a2 2 0 0 0 2-2v-6M7 15l2 2 4-4M18 2c.6 3.2.9 4.1 4 5-3.1.8-3.4 1.5-4 5-.7-3.4-1-4.1-4-5 3.1-.9 3.4-1.8 4-5z"),
    Tick("m5 12 5 5L20 7"),
    Mic("M9 5a3 3 0 0 1 6 0v6a3 3 0 0 1-6 0zM5 10v1a7 7 0 0 0 14 0v-1M12 18v4m-3 0h6"),
    Stop("M6 6h12v12H6z", solid = true),
    Pencil("M4 20l1-5L17 3a2.8 2.8 0 0 1 4 4L9 19zM14 6l4 4"),
    Camera("M9 4h6l2 3h3a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2h3zM16 13a4 4 0 1 1-8 0 4 4 0 0 1 8 0z"),
    Paper("M6 3h9l4 4v14H5V3zM14 3v5h5M9 12h6m-6 4h5"),
    Clip("M9 12l6-6c4-4 9 1 5 5L11 20C5 25-2 18 4 12l9-9M8 13c-2 2 0 5 3 2l6-6"),
    Sticker("M21 13a9 9 0 1 0-8 8zM13 21v-5q0-3 3-3h5M8 9h.1M14 9h.1M7 13q2 2 4 1"),
    Calendar("M3 6h18v15H3zM3 10h18M7 3v5m10-5v5M7 14h2m4 0h2m-8 3h2"),
    Swap("M3 7h17l-4-4m5 14H4l4 4"),
    Download("M12 3v12l-5-5m5 5 5-5M4 16v5h16v-5"),
    Upload("M12 15V3L7 8m5-5 5 5M4 16v5h16v-5"),
    Lock("M6 10h12v10H6zM8 10V7a4 4 0 0 1 8 0v3"),
    /** A cloud: Takt Cloud, the calendar on every device. */
    Cloud("M7 19a4 4 0 0 1-.7-7.94A6 6 0 0 1 17.7 9.5 4.75 4.75 0 0 1 17 19z"),
    Trash("M4 7h16M9 7V4h6v3M6 7l1 14h10l1-14M10 11v6m4-6v6"),
    Time("M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M12 7v5l4 2"),
    People("M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM2 21a7 7 0 0 1 14 0M16 3.3a4 4 0 0 1 0 7.4M22 21a7 7 0 0 0-4.5-6.5"),
    Link("m10 14 4-4m-3-3 3-3a4.3 4.3 0 0 1 6 6l-3 3m-4 4-3 3a4.3 4.3 0 0 1-6-6l3-3"),
    Play("M8 5.5v13l11-6.5z", solid = true),
    Pause("M6.5 5h4v14h-4zM13.5 5h4v14h-4z", solid = true),
    Book("M5 2h13a1 1 0 0 1 1 1v14H7a1.5 1.5 0 0 0 0 3h12v2H7a4 4 0 0 1-4-4V4a2 2 0 0 1 2-2", solid = true),
    Sport("M5 4h3v16H5zM1.4 7H4v10H1.4zM9 10h6v4H9zM16 4h3v16h-3zM20 7h2.6v10H20z", solid = true),
    Screen("M2 3h20v14H2zM10 18h4v2h3v2H7v-2h3zM5 6v1h6V6z", solid = true),
    Meal("M2 3h1.7v6h1.5V3H7v6h1.4V3H10v7q0 2-2.5 3v9h-3v-9Q2 12 2 10zM17.5 3q-4 2-4 11h4v8h3V3z", solid = true),
    Work("M9 3h6q2 0 2 2v2h4q1 0 1 1v4H2V8q0-1 1-1h4V5q0-2 2-2M9 7h6V5H9zM2 13h8v2h4v-2h8v7H2z", solid = true),
    Leaf("M12 20C5 20 1 15 1 9c7 1 10 4 11 11m1 0c1-7 5-10 10-11 0 6-4 11-10 11M8 9c0-2 2-5 4-7q4 4 4 7l-4 5z", solid = true),
    Bolt("M13 2 4 14h7l-1 8 10-13h-7l2-7z", solid = true),
    Bag("M4 7h16l2 15H2zM7 7a5 5 0 0 1 10 0h-2a3 3 0 0 0-6 0z", solid = true),
    Phone("M6.6 10.8a15 15 0 0 0 6.6 6.6l2.2-2.2a1 1 0 0 1 1-.25 11.4 11.4 0 0 0 3.6.6 1 1 0 0 1 1 1V20a1 1 0 0 1-1 1A17 17 0 0 1 3 4a1 1 0 0 1 1-1h3.5a1 1 0 0 1 1 1c0 1.25.2 2.45.6 3.6a1 1 0 0 1-.25 1z", solid = true),
}

fun EventSymbol.icon(): TaktIcon = when (this) {
    EventSymbol.Calendar -> TaktIcon.Calendar
    EventSymbol.Book -> TaktIcon.Book
    EventSymbol.Sport -> TaktIcon.Sport
    EventSymbol.Screen -> TaktIcon.Screen
    EventSymbol.Meal -> TaktIcon.Meal
    EventSymbol.Work -> TaktIcon.Work
    EventSymbol.Leaf -> TaktIcon.Leaf
    EventSymbol.Bolt -> TaktIcon.Bolt
    EventSymbol.Bag -> TaktIcon.Bag
    EventSymbol.Phone -> TaktIcon.Phone
}

/** Builds the vector with the given colours; [duo] fills an outline icon (active tab). */
fun TaktIcon.vector(tint: Color, duo: Color? = null, strokeWidth: Float = 2f): ImageVector =
    ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(
            pathData = addPathNodes(d),
            pathFillType = PathFillType.EvenOdd,
            fill = if (solid) SolidColor(tint) else duo?.let(::SolidColor),
            stroke = if (solid) null else SolidColor(tint),
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        .build()

/** Decorative icon: the button around it carries the accessible name. */
@Composable
fun Icon(icon: TaktIcon, tint: Color, size: Dp = 24.dp, modifier: Modifier = Modifier, duo: Color? = null, strokeWidth: Float = 2f) {
    val v = remember(icon, tint, duo, strokeWidth) { icon.vector(tint, duo, strokeWidth) }
    Image(v, contentDescription = null, modifier = modifier.size(size))
}
