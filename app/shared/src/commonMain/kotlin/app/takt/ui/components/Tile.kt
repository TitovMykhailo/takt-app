package app.takt.ui.components

import app.takt.domain.text.tr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.max
import app.takt.domain.model.Decal
import app.takt.domain.model.EventColor
import app.takt.domain.model.TaktEvent
import app.takt.domain.text.Ru
import app.takt.ui.art.Icon
import app.takt.ui.art.Stickers
import app.takt.ui.art.TaktIcon
import app.takt.ui.art.icon
import app.takt.ui.theme.LocalTaktColors
import app.takt.ui.theme.Palette
import app.takt.ui.theme.Radius
import app.takt.ui.theme.TaktType
import app.takt.ui.theme.largeText

/**
 * Event tile: radius 24, padding 12; pictogram 24 in the deep tone on a 44 chip (radius 12); a 28 done circle
 * on the right; title 17 ExtraBold in two lines, time 14. The card and the circle are separate targets,
 * and stickers never take touches.
 */
@Composable
fun EventTile(
    event: TaktEvent,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
    onToggle: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    selectedDecal: String? = null,
    minHeight: Dp = 148.dp,
    people: List<app.takt.domain.model.Person> = emptyList(),
    /** Long press and drag (see TileDrag); it then also answers a long press without moving. */
    drag: Modifier? = null,
    /** One line of the day's list: the symbol, the title and time beside it, the circle at the end. */
    row: Boolean = false,
) {
    val c = LocalTaktColors.current
    val gray = event.color == EventColor.Gray
    val done = event.done
    val shape = RoundedCornerShape(Radius.card)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val f by pressFraction(pressed)
    val haptics = LocalHaptics.current
    val fill = if (done) c.sunken else c.paint(event.color)
    val deep = c.deep(event.color)
    val titleInk = when {
        done -> c.doneText
        gray -> c.ink
        else -> Palette.onPaint
    }
    val timeInk = when {
        done -> c.doneText
        gray -> c.muted
        else -> Palette.onPaint2
    }
    val shadow = if (done) Modifier else if (gray) Modifier.softShadow(shape, c.shadow, c.dark)
    else Modifier.dropShadow(shape, Shadow(2.dp, color = c.shadow.copy(alpha = 0.05f), offset = DpOffset(0.dp, 1.dp)))
        .dropShadow(shape, Shadow(26.dp, spread = (-16).dp, color = deep.copy(alpha = 0.7f), offset = DpOffset(0.dp, 14.dp)))
    val edge = c.contrastEdge ?: if (done) c.line else if (gray) c.hair else Color(0x0A0F172A)
    val timeText = if (event.startMinute == null) Ru.duration(event.durationMin) else Ru.range(event)
    Box(
        modifier
            .bounceOn(done to event.color)
            .graphicsLayer { val s = 1f - 0.03f * f; scaleX = s; scaleY = s }
            .then(shadow)
            .clip(shape)
            .background(fill)
            .border(1.dp, edge, shape),
    ) {
        // Under the face: a sticker decorates the tile and never covers the title or the time.
        DecalLayer(event.decals, selectedDecal, Modifier.matchParentSize())
        // Face: one button that opens the event.
        Column(
            Modifier.fillMaxWidth().heightIn(min = if (row) 76.dp else minHeight)
                .then(
                    if (onOpen != null) Modifier.focusRing(interaction, shape)
                        .combinedClickable(
                            interaction, null, role = Role.Button, onClickLabel = tr("Открыть"),
                            onLongClickLabel = if (onLongPress != null && drag == null) tr("Быстрые действия") else null,
                            onLongClick = if (drag == null) onLongPress?.let { { haptics.success(); it() } } else null,
                        ) { haptics.light(); onOpen() }
                        // After the click, so it sees the touch first and keeps a long press from also opening the event.
                        .then(drag ?: Modifier)
                        .semantics(mergeDescendants = true) {
                            if (drag != null && onLongPress != null) onLongClick(tr("Быстрые действия")) { onLongPress(); true }
                            contentDescription = "${event.title}, $timeText" + (if (people.isNotEmpty()) tr(", с ") + people.joinToString(", ") { it.name } else "") + if (done) tr(", выполнено") else ""
                        }
                    else Modifier,
                )
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(if (largeText()) 32.dp else 16.dp),
        ) {
            if (row) {
                androidx.compose.foundation.layout.Row(
                    Modifier.fillMaxWidth().padding(end = 44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.size(44.dp).clip(RoundedCornerShape(Radius.inner))
                            .background(if (done) c.doneGlyphBg else if (gray) c.sunken else Color.White.copy(alpha = 0.82f)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(event.symbol.icon(), if (done) c.doneGlyph else deep, 24.dp) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        BasicText(
                            event.title.ifBlank { tr("Дело") },
                            style = TaktType.tileTitle.copy(color = titleInk, textDecoration = if (done) TextDecoration.LineThrough else null),
                            maxLines = if (largeText()) Int.MAX_VALUE else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        BasicText(timeText, style = TaktType.time.copy(color = timeInk))
                    }
                    AvatarStack(people, 24.dp, ring = fill)
                }
                return@Column
            }
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(Radius.inner))
                    .background(if (done) c.doneGlyphBg else if (gray) c.sunken else Color.White.copy(alpha = 0.82f)),
                contentAlignment = Alignment.Center,
            ) { Icon(event.symbol.icon(), if (done) c.doneGlyph else deep, 24.dp) }
            Box(Modifier.weight(1f, fill = false))
            Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText(
                    event.title.ifBlank { tr("Дело") },
                    style = TaktType.tileTitle.copy(color = titleInk, textDecoration = if (done) TextDecoration.LineThrough else null),
                    maxLines = if (largeText()) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                BasicText(timeText, style = TaktType.time.copy(color = timeInk))
            }
        }
        if (!row) AvatarStack(people, 24.dp, ring = fill, modifier = Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 12.dp))
        if (onToggle != null) {
            DoneCircle(done, gray, event.title, onToggle, Modifier.align(if (row) Alignment.CenterEnd else Alignment.TopEnd).padding(4.dp))
        }
    }
}

/** 28 circle in a 44 target; filled cobalt with a white tick when done. */
@Composable
fun DoneCircle(done: Boolean, gray: Boolean, title: String, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalTaktColors.current
    val haptics = LocalHaptics.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val f by pressFraction(pressed)
    Box(
        modifier.size(app.takt.ui.theme.LocalTaktMetrics.current.minTarget)
            .focusRing(interaction, CircleShape)
            .clip(CircleShape)
            .toggleable(done, interaction, null, role = Role.Checkbox) { if (!done) haptics.success() else haptics.light(); onToggle() }
            .clearAndSetSemantics {
                contentDescription = tr("Отметить выполнение дела {0}", title)
                role = Role.Checkbox
                stateDescription = if (done) tr("Выполнено") else tr("Не выполнено")
            },
        contentAlignment = Alignment.Center,
    ) {
        val ring = when {
            done -> c.accent
            c.contrastEdge != null -> Color(0xFF1E293B)
            gray && c.dark -> Color(0x9ECBD5E1)
            else -> Color(0x941E293B)
        }
        Box(
            Modifier.size(28.dp).bounceOn(done, peak = 1.3f).graphicsLayer { val s = 1f - 0.14f * f; scaleX = s; scaleY = s }
                .then(if (done) Modifier.dropShadow(CircleShape, Shadow(6.dp, spread = (-1).dp, color = c.accent.copy(alpha = 0.45f), offset = DpOffset(0.dp, 2.dp))) else Modifier)
                .clip(CircleShape)
                .background(if (done) c.accent else if (gray && c.dark) Color.Transparent else Color.White.copy(alpha = 0.6f))
                .border(2.dp, ring, CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (done) Icon(TaktIcon.Tick, Color.White, 16.dp, strokeWidth = 2.6f) }
    }
}

/** Painter for a sticker key: built-in vector or a person's own image from the blob store. */
@Composable
fun stickerPainter(k: String): Painter? {
    Stickers.vector(k)?.let { return rememberVectorPainter(it) }
    if (k.startsWith("img:")) {
        val bmp: ImageBitmap = rememberBlobImage(k.removePrefix("img:")) ?: return null
        return remember(bmp) { BitmapPainter(bmp) }
    }
    return null
}

/** A sticker with the white die-cut (four white offsets) and a soft shadow. */
@Composable
fun StickerImage(k: String, modifier: Modifier = Modifier, cut: Dp = 2.dp) {
    val p = stickerPainter(k) ?: return
    Box(modifier) {
        listOf(DpOffset(0.dp, cut), DpOffset(cut, 0.dp), DpOffset(-cut, 0.dp), DpOffset(0.dp, -cut)).forEach { o ->
            Image(p, null, Modifier.matchParentSize().offset(o.x, o.y), contentScale = ContentScale.Fit, colorFilter = ColorFilter.tint(Color.White))
        }
        Image(p, null, Modifier.matchParentSize(), contentScale = ContentScale.Fit)
    }
}

/** Base size of a decal on a tile of [tileWidth]: clamp(28, 22 %, 48). */
fun decalBase(tileWidth: Dp): Dp = max(28.dp, min(48.dp, tileWidth * 0.22f))

/** Sticker layer: positions are % of the free space, so a sticker never leaves the tile; it ignores touches. */
@Composable
fun DecalLayer(decals: List<Decal>, selected: String?, modifier: Modifier = Modifier) {
    if (decals.isEmpty()) return
    BoxWithConstraints(modifier.clearAndSetSemantics { }) {
        val base = decalBase(maxWidth)
        decals.forEach { d ->
            val w = base * d.s.toFloat()
            val left = 4.dp + (maxWidth - w - 8.dp) * (d.x / 100.0).coerceIn(0.0, 1.0).toFloat()
            val top = 4.dp + (maxHeight - w - 8.dp) * (d.y / 100.0).coerceIn(0.0, 1.0).toFloat()
            Box(Modifier.offset(left, top).size(w).rotate(d.r.toFloat())) {
                StickerImage(d.k, Modifier.fillMaxSize())
                if (d.id == selected) {
                    val accent = LocalTaktColors.current.accent
                    Canvas(Modifier.matchParentSize()) {
                        val o = 3.dp.toPx()
                        drawRoundRect(
                            accent, topLeft = androidx.compose.ui.geometry.Offset(-o, -o),
                            size = androidx.compose.ui.geometry.Size(size.width + 2 * o, size.height + 2 * o),
                            cornerRadius = CornerRadius(8.dp.toPx()), style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))),
                        )
                    }
                }
            }
        }
    }
}

