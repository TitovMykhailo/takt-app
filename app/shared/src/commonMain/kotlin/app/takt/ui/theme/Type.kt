package app.takt.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Typography: screen title 28 ExtraBold, sections 18–24, navigation title 17, text 16–17, captions 14,
 * times with tabular figures. Sizes are in sp, so they follow the system text size.
 */
object TaktType {
    @Composable @ReadOnlyComposable
    private fun base(size: TextUnit, weight: FontWeight, line: TextUnit, tracking: TextUnit = 0.sp) = TextStyle(
        fontFamily = LocalTaktFont.current,
        fontSize = size,
        fontWeight = weight,
        lineHeight = line,
        letterSpacing = tracking,
        color = LocalTaktColors.current.ink,
    )

    val title: TextStyle @Composable @ReadOnlyComposable get() = base(28.sp, FontWeight.ExtraBold, 32.sp, (-0.02).em)
    val h2: TextStyle @Composable @ReadOnlyComposable get() = base(24.sp, FontWeight.ExtraBold, 29.sp, (-0.02).em)
    val h3: TextStyle @Composable @ReadOnlyComposable get() = base(18.sp, FontWeight.ExtraBold, 23.sp, (-0.01).em)
    val subhead: TextStyle @Composable @ReadOnlyComposable get() = base(20.sp, FontWeight.ExtraBold, 25.sp, (-0.02).em)
    val nav: TextStyle @Composable @ReadOnlyComposable get() = base(17.sp, FontWeight.ExtraBold, 21.sp, (-0.01).em)
    val button: TextStyle @Composable @ReadOnlyComposable get() = base(17.sp, FontWeight.ExtraBold, 22.sp)
    val body: TextStyle @Composable @ReadOnlyComposable get() = base(16.sp, FontWeight.Normal, 23.sp).copy(color = LocalTaktColors.current.ink2)
    val bodyStrong: TextStyle @Composable @ReadOnlyComposable get() = base(16.sp, FontWeight.Bold, 23.sp)
    val field: TextStyle @Composable @ReadOnlyComposable get() = base(16.sp, FontWeight.SemiBold, 22.sp)
    val label: TextStyle @Composable @ReadOnlyComposable get() = base(15.sp, FontWeight.ExtraBold, 20.sp).copy(color = LocalTaktColors.current.ink2)
    val tileTitle: TextStyle @Composable @ReadOnlyComposable get() = base(17.sp, FontWeight.ExtraBold, 21.sp, (-0.01).em)
    val small: TextStyle @Composable @ReadOnlyComposable get() = base(14.sp, FontWeight.Normal, 20.sp).copy(color = LocalTaktColors.current.muted)
    val smallStrong: TextStyle @Composable @ReadOnlyComposable get() = base(14.sp, FontWeight.Bold, 20.sp).copy(color = LocalTaktColors.current.muted)
    val tag: TextStyle @Composable @ReadOnlyComposable get() = base(13.sp, FontWeight.ExtraBold, 17.sp).copy(color = LocalTaktColors.current.ink2, fontFeatureSettings = "tnum")
    val caption: TextStyle @Composable @ReadOnlyComposable get() = base(12.sp, FontWeight.ExtraBold, 15.sp).copy(color = LocalTaktColors.current.muted)
    val time: TextStyle @Composable @ReadOnlyComposable get() = base(14.sp, FontWeight.Bold, 18.sp).copy(fontFeatureSettings = "tnum")
    val metric: TextStyle @Composable @ReadOnlyComposable get() = base(52.sp, FontWeight.ExtraBold, 55.sp, (-0.03).em)
}

/** True when the person chose a large text size (the prototype's `data-large`, font size above 19 px). */
@Composable @ReadOnlyComposable
fun largeText(): Boolean = LocalDensity.current.fontScale > 1.19f
