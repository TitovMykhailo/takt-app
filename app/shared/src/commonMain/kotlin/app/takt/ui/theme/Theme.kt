package app.takt.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.takt.domain.model.EventColor
import app.takt.resources.Res
import app.takt.resources.nunito_bold
import app.takt.resources.nunito_extrabold
import app.takt.resources.nunito_regular
import app.takt.resources.nunito_semibold
import org.jetbrains.compose.resources.Font

/** Colour tokens of Такт 2.0, copied from prototype/source/style.css and adaptive.css (CSS wins over prose). */
@Immutable
data class TaktColors(
    val dark: Boolean,
    val bg: Color,
    val card: Color,
    val sunken: Color,
    val field: Color,
    val fieldLine: Color,
    val fieldHover: Color,
    val fieldFocus: Color,
    val ink: Color,
    val ink2: Color,
    val muted: Color,
    val mutedBg: Color,
    val hint: Color,
    val line: Color,
    val hair: Color,
    val accent: Color,
    val accentEdge: Color,
    val accentSoft: Color,
    val accentText: Color,
    val ring: Color,
    val danger: Color,
    val duo: Color,
    val grayTile: Color,
    val grayDeep: Color,
    val segBg: Color,
    val segOn: Color,
    val switchOff: Color,
    val markLine: Color,
    val secondaryEdge: Color,
    val disabledFill: Color,
    val disabledEdge: Color,
    val disabledText: Color,
    val grabber: Color,
    val toast: Color,
    val chartFill: Color,
    val chartLine: Color,
    val dashed: Color,
    val photoBg: Color,
    val doneGlyphBg: Color,
    val doneGlyph: Color,
    val doneText: Color,
    val todayRing: Color,
    val cobaltTop: Color,
    val cobaltBottom: Color,
    val shadow: Color,
    /** Increase Contrast: tiles and pastel surfaces get a visible edge. */
    val contrastEdge: Color?,
    val placeholder: Color,
) {
    /**
     * Fill of an event tile. «Без цвета» is the card colour of the theme. In the dark theme the pastels are dimmed
     * so a day of bright tiles does not glare at night; dark text on them still reads at 5.6:1 or more.
     */
    fun paint(c: EventColor): Color = if (c == EventColor.Gray) grayTile else if (dark) Palette.dim(c) else Palette.fill(c)
    /** Deep tone of the pictogram. */
    fun deep(c: EventColor): Color = if (c == EventColor.Gray) grayDeep else Palette.deep(c)
}

object Palette {
    val onPaint = Color(0xFF1E293B)
    val onPaint2 = Color(0xFF334155)
    val lime = Color(0xFFB8EE6A)
    val limeText = Color(0xFF2F5E07)
    val yellow = Color(0xFFFFD45C)
    val micLime = Color(0xFFC9F27E)
    val micLimeEdge = Color(0xFF8CBF3C)
    val micPeach = Color(0xFFFFB98A)
    val micPeachEdge = Color(0xFFD9773A)
    val white = Color.White

    fun fill(c: EventColor): Color = when (c) {
        EventColor.Gray -> Color.White
        EventColor.Yellow -> Color(0xFFFFD45C)
        EventColor.Lime -> Color(0xFFB8EE6A)
        EventColor.Sky -> Color(0xFF9EC4FF)
        EventColor.Pink -> Color(0xFFFF9FD0)
        EventColor.Orange -> Color(0xFFFFA66E)
        EventColor.Aqua -> Color(0xFF8EE6DE)
    }

    /** The pastels for the dark theme: the same hue, about 15% less light. */
    fun dim(c: EventColor): Color = when (c) {
        EventColor.Gray -> Color(0xFF141B29)
        EventColor.Yellow -> Color(0xFFD9B54F)
        EventColor.Lime -> Color(0xFF9FCC5C)
        EventColor.Sky -> Color(0xFF88A8DB)
        EventColor.Pink -> Color(0xFFDB90B7)
        EventColor.Orange -> Color(0xFFD98F60)
        EventColor.Aqua -> Color(0xFF7AC6BF)
    }

    fun deep(c: EventColor): Color = when (c) {
        EventColor.Gray -> Color(0xFF475569)
        EventColor.Yellow -> Color(0xFFA86F00)
        EventColor.Lime -> Color(0xFF3F7F08)
        EventColor.Sky -> Color(0xFF1F57C9)
        EventColor.Pink -> Color(0xFFC02A77)
        EventColor.Orange -> Color(0xFFC44C0A)
        EventColor.Aqua -> Color(0xFF0B7A70)
    }
}

fun lightColors(highContrast: Boolean = false) = TaktColors(
    dark = false,
    bg = Color(0xFFF7F8FA), card = Color.White, sunken = Color(0xFFF1F4F8),
    field = Color(0xFFEEF2F7), fieldLine = Color(0xFF8291A6), fieldHover = Color(0xFF64748B), fieldFocus = Color.White,
    ink = Color(0xFF1E293B), ink2 = Color(0xFF334155),
    muted = if (highContrast) Color(0xFF3F4D63) else Color(0xFF64748B),
    mutedBg = if (highContrast) Color(0xFF3F4D63) else Color(0xFF586A80),
    hint = Color(0xFF94A3B8),
    line = if (highContrast) Color(0xFF94A3B8) else Color(0xFFE2E8F0),
    hair = if (highContrast) Color(0xFF94A3B8) else Color(0x99E2E8F0),
    accent = Color(0xFF4F55DF), accentEdge = Color(0xFF3B40BE), accentSoft = Color(0xFFECEDFD), accentText = Color(0xFF3F45C9),
    ring = Color(0x2E4F55DF), danger = Color(0xFFD0304F), duo = Color(0xFFC9CCFA),
    grayTile = Color.White, grayDeep = Color(0xFF475569),
    segBg = Color(0xFFE9EDF3), segOn = Color.White, switchOff = Color(0xFF8291A6), markLine = Color(0xFF8291A6),
    secondaryEdge = Color(0xFFD5DCE6),
    disabledFill = Color(0xFFB9BDEB), disabledEdge = Color(0xFFC9CCE6), disabledText = Color(0xFFF5F6FF),
    grabber = Color(0xFFCBD5E1), toast = Color(0xFF1E293B),
    chartFill = Color(0xFFE4E6FC), chartLine = Color(0xFF7F85EC), dashed = Color(0xFFC3CAD8), photoBg = Color(0xFFE9ECF8),
    doneGlyphBg = Color(0xFFE6EBF2), doneGlyph = Color(0xFF7A8AA0), doneText = Color(0xFF556377),
    todayRing = Color(0xFFECEDFD),
    cobaltTop = Color(0xFF5C62EA), cobaltBottom = Color(0xFF4F55DF),
    shadow = Color(0xFF0F172A),
    contrastEdge = if (highContrast) Color(0x730F172A) else null,
    placeholder = Color(0xFF586A80),
)

fun darkColors(highContrast: Boolean = false) = TaktColors(
    dark = true,
    // Near black for OLED screens (true black makes scrolling smear); cards lift by lightness, not shadow.
    bg = Color(0xFF05070C), card = Color(0xFF141B29), sunken = Color(0xFF0C111B),
    field = Color(0xFF0A0F18), fieldLine = Color(0xFF64748B), fieldHover = Color(0xFF94A3B8), fieldFocus = Color(0xFF121A28),
    ink = Color(0xFFF1F5F9), ink2 = Color(0xFFCBD5E1),
    muted = if (highContrast) Color(0xFFCBD5E1) else Color(0xFF94A3B8),
    mutedBg = if (highContrast) Color(0xFFCBD5E1) else Color(0xFF9AA9BD),
    hint = Color(0xFF64748B),
    line = if (highContrast) Color(0xFF64748B) else Color(0xFF283447),
    hair = if (highContrast) Color(0xFF64748B) else Color(0x2494A3B8),
    accent = Color(0xFF5B60E6), accentEdge = Color(0xFF3A3EB4), accentSoft = Color(0xFF252A55), accentText = Color(0xFFAEB2FF),
    ring = Color(0x527A7FFF), danger = Color(0xFFFF8FA3), duo = Color(0xFF3E4499),
    grayTile = Color(0xFF141B29), grayDeep = Color(0xFFCBD5E1),
    segBg = Color(0xFF1B2537), segOn = Color(0xFF2A3650), switchOff = Color(0xFF64748B), markLine = Color(0xFF8291A6),
    secondaryEdge = Color(0xFF0A0F18),
    disabledFill = Color(0xFF33386B), disabledEdge = Color(0xFF23264A), disabledText = Color(0xFF8F94C8),
    grabber = Color(0xFF3A4659), toast = Color(0xFF26324A),
    chartFill = Color(0xFF252A55), chartLine = Color(0xFF7C81F0), dashed = Color(0xFF3A4659), photoBg = Color(0xFF1B2537),
    doneGlyphBg = Color(0xFF1B2537), doneGlyph = Color(0xFF64748B), doneText = Color(0xFF94A3B8),
    todayRing = Color(0xFF343A75),
    cobaltTop = Color(0xFF4E54D9), cobaltBottom = Color(0xFF3D42C4),
    shadow = Color.Black,
    contrastEdge = if (highContrast) Color(0xFF64748B) else null,
    placeholder = Color(0xFF8A98AD),
)

/** Geometry on the 4 px grid. */
object Space {
    val s4 = 4.dp
    val s8 = 8.dp
    val s12 = 12.dp
    val s16 = 16.dp
    val s20 = 20.dp
    val s24 = 24.dp
    val s28 = 28.dp
    val s32 = 32.dp
}

object Radius {
    val card = 24.dp
    val button = 16.dp
    val field = 16.dp
    val inner = 12.dp
    val tag = 10.dp
    val sheet = 28.dp
    val alert = 28.dp
    val capsule = 32.dp
    val banner = 32.dp
}

/** Platform facts that change sizes: Android wants 48 dp targets, everything else 44. */
@Immutable
data class TaktMetrics(val minTarget: Dp = 44.dp, val iconButton: Dp = 44.dp)

@Immutable
data class TaktSettings(
    val highContrast: Boolean = false,
    val reduceMotion: Boolean = false,
)

val LocalTaktColors = staticCompositionLocalOf { lightColors() }
val LocalTaktMetrics = staticCompositionLocalOf { TaktMetrics() }
val LocalTaktSettings = staticCompositionLocalOf { TaktSettings() }
val LocalTaktFont = staticCompositionLocalOf<FontFamily> { FontFamily.Default }

object TaktTheme {
    val colors: TaktColors @Composable get() = LocalTaktColors.current
    val metrics: TaktMetrics @Composable get() = LocalTaktMetrics.current
    val settings: TaktSettings @Composable get() = LocalTaktSettings.current
    val font: FontFamily @Composable get() = LocalTaktFont.current
}

@Composable
fun nunito(): FontFamily = FontFamily(
    Font(Res.font.nunito_regular, FontWeight.Normal),
    Font(Res.font.nunito_semibold, FontWeight.SemiBold),
    Font(Res.font.nunito_bold, FontWeight.Bold),
    Font(Res.font.nunito_extrabold, FontWeight.ExtraBold),
)

@Composable
fun TaktTheme(
    dark: Boolean = isSystemInDarkTheme(),
    settings: TaktSettings = TaktSettings(),
    metrics: TaktMetrics = platformMetrics(),
    content: @Composable () -> Unit,
) {
    val colors = if (dark) darkColors(settings.highContrast) else lightColors(settings.highContrast)
    CompositionLocalProvider(
        LocalTaktColors provides colors,
        LocalTaktSettings provides settings,
        LocalTaktMetrics provides metrics,
        LocalTaktFont provides nunito(),
        LocalTextSelectionColors provides TextSelectionColors(colors.accent, colors.ring),
        content = content,
    )
}

/** Android: 48 dp targets; the other platforms 44 pt / px. */
expect fun platformMetrics(): TaktMetrics
