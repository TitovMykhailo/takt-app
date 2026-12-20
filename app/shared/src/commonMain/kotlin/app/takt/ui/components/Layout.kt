package app.takt.ui.components

import app.takt.domain.text.tr

import androidx.compose.ui.layout.layout

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.takt.ui.art.Icon
import app.takt.ui.art.TaktIcon
import app.takt.ui.theme.LocalTaktColors
import app.takt.ui.theme.Radius
import app.takt.ui.theme.TaktType
import app.takt.ui.theme.largeText

/** Width of the content area; drives 16/20 margins, 1–3 tile columns and the side-by-side layout. */
val LocalScreenWidth = compositionLocalOf { 390.dp }

/** Screen margin: 20, or 16 up to 375 wide. */
@Composable
fun screenPad(): Dp = if (LocalScreenWidth.current <= 375.dp) 16.dp else 20.dp

/** Safe area paddings for the four edges. */
@Composable
fun safe(): PaddingValues = WindowInsets.safeDrawing.asPaddingValues()

/**
 * A scrolling screen: safe areas, 16/20 margins, a 540 column, 20 between blocks.
 * [bottom] is pinned (sticky CTA); [overlayBottom] reserves room for the floating dock.
 */
@Composable
fun ScreenColumn(
    modifier: Modifier = Modifier,
    background: Color? = null,
    scroll: ScrollState = rememberScrollState(),
    gap: Dp = 20.dp,
    topInset: Boolean = true,
    reserveBottom: Dp = 0.dp,
    /** Draws the chosen background (day, month, statistics, profile) instead of the plain screen colour. */
    backdrop: Boolean = false,
    bottom: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalTaktColors.current
    val pad = screenPad()
    val s = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top).asPaddingValues()
    if (backdrop) app.takt.ui.theme.BackdropLayer(app.takt.ui.theme.LocalBackdrop.current, modifier)
    Column(modifier.fillMaxSize().background(if (backdrop) Color.Transparent else background ?: c.bg).imePadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll)
                    .padding(top = if (topInset) s.calculateTopPadding() + 16.dp else 0.dp)
                    .padding(horizontal = pad)
                    .padding(start = s.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr), end = s.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr)),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.widthIn(max = 540.dp).fillMaxWidth().padding(bottom = if (bottom == null) 24.dp + reserveBottom + safe().calculateBottomPadding() else 24.dp),
                    verticalArrangement = Arrangement.spacedBy(if (largeText()) gap + 4.dp else gap),
                    content = content,
                )
            }
        }
        if (bottom != null) StickyCta(background ?: c.bg) { bottom() }
    }
}

/** The main form action pinned above the Home indicator; content fades under it. */
@Composable
fun StickyCta(bg: Color, content: @Composable () -> Unit) {
    val pad = screenPad()
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(20.dp).align(Alignment.TopCenter).padding(0.dp).background(Brush.verticalGradient(listOf(bg.copy(alpha = 0f), bg))).padding(0.dp))
        Box(
            Modifier.fillMaxWidth().background(bg)
                .padding(horizontal = pad).padding(top = 8.dp, bottom = 12.dp + safe().calculateBottomPadding()),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.widthIn(max = 540.dp).fillMaxWidth()) { content() } }
    }
}

enum class NavKind { Back, Close }

/** Child screen bar: one round back chevron or close cross, a centred 17 title, an optional action. */
@Composable
fun TopBar(
    title: String,
    onBack: () -> Unit,
    kind: NavKind = NavKind.Back,
    style: IconStyle = IconStyle.Card,
    titleColor: Color? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = LocalTaktColors.current
    // Large text: the title gets its own line under the buttons, so long words are not broken.
    if (largeText()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(if (kind == NavKind.Back) TaktIcon.Back else TaktIcon.Close, if (kind == NavKind.Back) tr("Назад") else tr("Закрыть"), onBack, style = style)
                Spacer(Modifier.weight(1f))
                trailing?.invoke()
            }
            BasicText(title, style = TaktType.nav.copy(color = titleColor ?: c.ink), modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() })
        }
        return
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconButton(if (kind == NavKind.Back) TaktIcon.Back else TaktIcon.Close, if (kind == NavKind.Back) tr("Назад") else tr("Закрыть"), onBack, style = style)
        BasicText(
            title,
            style = TaktType.nav.copy(color = titleColor ?: c.ink, textAlign = TextAlign.Center),
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        Box(Modifier.size(app.takt.ui.theme.LocalTaktMetrics.current.iconButton), contentAlignment = Alignment.Center) { trailing?.invoke() }
    }
}

/** Small rounded tag, e.g. a time with a lock. */
@Composable
fun Tag(text: String, modifier: Modifier = Modifier, icon: TaktIcon? = null, bg: Color? = null, ink: Color? = null) {
    val c = LocalTaktColors.current
    val color = ink ?: c.ink2
    Row(
        modifier.heightIn(min = 28.dp).clip(RoundedCornerShape(Radius.tag)).background(bg ?: c.sunken).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(icon, color, 16.dp)
        BasicText(text, style = TaktType.tag.copy(color = color), maxLines = 1)
    }
}

/** Pastel 48 square with a pictogram in the deep tone. */
@Composable
fun SymbolSquare(icon: TaktIcon, fill: Color, deep: Color, size: Dp = 48.dp, iconSize: Dp = 24.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(Radius.inner)).background(fill), contentAlignment = Alignment.Center) { Icon(icon, deep, iconSize) }
}

/** 72 card row: pastel square, title, hint, chevron. The whole row is one target. */
@Composable
fun NavRow(icon: TaktIcon, fill: Color, deep: Color, title: String, subtitle: String?, onClick: () -> Unit, modifier: Modifier = Modifier, grouped: Boolean = false) {
    val c = LocalTaktColors.current
    val big = largeText()
    Row(
        modifier.fillMaxWidth().then(if (grouped) Modifier else Modifier.card())
            .tactile(RoundedCornerShape(if (grouped) Radius.inner else Radius.card), onClick = onClick, scale = if (grouped) 0.985f else 0.97f)
            .heightIn(min = if (grouped) 64.dp else 72.dp).padding(horizontal = 12.dp, vertical = if (grouped) 8.dp else 12.dp),
        verticalAlignment = if (big) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (big) 8.dp else 12.dp),
    ) {
        SymbolSquare(icon, fill, deep, if (big || grouped) 40.dp else 48.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText(title, style = TaktType.tileTitle.copy(color = c.ink))
            if (subtitle != null) BasicText(subtitle, style = TaktType.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
        }
        Icon(TaktIcon.Right, c.hint, 19.dp)
    }
}

/** White 24 card with 12 padding; children use radius 12. */
@Composable
fun Card(modifier: Modifier = Modifier, padding: Dp = 12.dp, gap: Dp = 12.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().card().padding(padding), verticalArrangement = Arrangement.spacedBy(gap), content = content)
}

/** Card heading with 4 px extra inset, as in the prototype. */
@Composable
fun CardTitle(text: String, modifier: Modifier = Modifier) {
    BasicText(text, style = TaktType.h3, modifier = modifier.padding(horizontal = 4.dp).semantics { heading() })
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    BasicText(text, style = TaktType.label, modifier = modifier.semantics { heading() })
}

/** Segmented control: #E9EDF3 tray, radius 16, padding 4, white selected segment 12. */
@Composable
fun SegmentedControl(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalTaktColors.current
    val haptics = LocalHaptics.current
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.segBg).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            val shape = RoundedCornerShape(12.dp)
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp)
                    .then(if (on) Modifier.dropShadow(shape, Shadow(10.dp, spread = (-4).dp, color = c.shadow.copy(alpha = 0.18f), offset = DpOffset(0.dp, 4.dp))) else Modifier)
                    .clip(shape).background(if (on) c.segOn else Color.Transparent)
                    .selectable(on, role = Role.Tab) { haptics.light(); onSelect(i) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) { BasicText(label, style = TaktType.label.copy(color = if (on) c.ink else c.mutedBg, textAlign = TextAlign.Center)) }
        }
    }
}

/** Error line next to its source (role alert is set by the caller via liveRegion). */
@Composable
fun ErrorText(text: String?, modifier: Modifier = Modifier, onCobalt: Boolean = false) {
    if (text.isNullOrEmpty()) return
    val c = LocalTaktColors.current
    BasicText(
        text,
        style = TaktType.smallStrong.copy(color = if (onCobalt) Color.White else c.danger),
        modifier = modifier.fillMaxWidth()
            .then(if (onCobalt) Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0x470F172A)).padding(horizontal = 12.dp, vertical = 8.dp) else Modifier)
            .semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Assertive },
    )
}

/** Muted note on the screen background (#586A80 keeps 4.5:1 on #F7F8FA). */
@Composable
fun Note(text: String, modifier: Modifier = Modifier, color: Color? = null, align: TextAlign = TextAlign.Start) {
    BasicText(text, style = TaktType.small.copy(color = color ?: LocalTaktColors.current.mutedBg, textAlign = align), modifier = modifier.fillMaxWidth())
}

/** Empty state card with a small Tik and the hint where the existing button is. */
@Composable
fun EmptyState(title: String, text: String, modifier: Modifier = Modifier) {
    val c = LocalTaktColors.current
    Column(
        modifier.fillMaxWidth().card().padding(horizontal = 20.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        app.takt.ui.art.Tik(Modifier.bob().size(132.dp, 126.dp))
        BasicText(title, style = TaktType.h2.copy(textAlign = TextAlign.Center))
        BasicText(text, style = TaktType.body.copy(color = c.muted, textAlign = TextAlign.Center), modifier = Modifier.widthIn(max = 260.dp))
    }
}

/** Spacer helper. */
@Composable
fun Gap(h: Dp) = Spacer(Modifier.height(h))

/** Measures the available width once for the whole app. */
@Composable
fun MeasureWidth(content: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalScreenWidth provides maxWidth) { content() }
    }
}

/**
 * Lets a 7-column strip use [extra] more width on each side, so its cells stay 44 wide on 320-point screens
 * (the screen margin there becomes 16 − [extra]).
 */
fun Modifier.bleed(extra: Dp): Modifier = if (extra <= 0.dp) this else this.layout { m, c ->
    val e = extra.roundToPx()
    val p = m.measure(c.copy(minWidth = (c.minWidth + 2 * e).coerceAtMost(c.maxWidth + 2 * e), maxWidth = c.maxWidth + 2 * e))
    layout(c.maxWidth, p.height) { p.place(-e, 0) }
}

/** True on screens narrower than 375, where 7-column grids need the full width. */
@Composable
fun narrow(): Boolean = LocalScreenWidth.current < 375.dp

/**
 * iOS «inset grouped» list: one card, rows separated by hairlines that start after the icon,
 * so related rows read as one block instead of a stack of separate cards.
 */
@Composable
fun ListGroup(modifier: Modifier = Modifier, inset: Dp = 64.dp, rows: List<@Composable () -> Unit>) {
    val c = LocalTaktColors.current
    Column(modifier.fillMaxWidth().card().padding(vertical = 4.dp)) {
        rows.forEachIndexed { i, row ->
            if (i > 0) Box(Modifier.padding(start = inset).fillMaxWidth().height(1.dp).background(c.hair))
            row()
        }
    }
}
