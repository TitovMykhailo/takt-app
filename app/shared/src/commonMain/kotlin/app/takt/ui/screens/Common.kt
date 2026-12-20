package app.takt.ui.screens

import app.takt.domain.text.tr

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.takt.domain.model.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlinx.datetime.LocalDate
import app.takt.domain.text.Ru
import app.takt.domain.time.Days
import app.takt.ui.art.*
import app.takt.ui.components.*
import app.takt.ui.nav.*
import app.takt.ui.theme.*

/** Model of the running app for the screens. */
val LocalModel = staticCompositionLocalOf<AppModel> { error("No model") }

/** Seven colour swatches in one line on a white card; selected has a tick and a cobalt ring. */
@Composable
fun ColorPicker(selected: EventColor, onSelect: (EventColor) -> Unit, modifier: Modifier = Modifier, framed: Boolean = true) {
    val c = LocalTaktColors.current
    val body: @Composable ColumnScope.() -> Unit = {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(tr("Цвет"), style = if (framed) TaktType.h3 else TaktType.label, modifier = Modifier.weight(1f).semantics { heading() })
            BasicText(selected.label, style = TaktType.smallStrong)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val min = LocalTaktMetrics.current.minTarget
            val perRow = if (maxWidth / 7 < min) 4 else 7
            Column(Modifier.fillMaxWidth().selectableGroup().semantics { contentDescription = tr("Цвет события") }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                EventColor.entries.chunked(perRow).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { col -> Swatch(col, col == selected, min, Modifier.weight(1f)) { onSelect(col) } }
                        repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
    if (framed) Card(modifier, content = body) else Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp), content = body)
}

@Composable
private fun Swatch(col: EventColor, on: Boolean, min: Dp, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalTaktColors.current
    BoxWithConstraints(
        modifier.heightIn(min = min)
            .clip(RoundedCornerShape(Radius.inner))
            .selectable(on, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = col.label },
        contentAlignment = Alignment.Center,
    ) {
        val d = minOf(38.dp, maxWidth - 4.dp)
        Box(
            Modifier.size(d)
                .then(if (on) Modifier.border(3.dp, c.accent, CircleShape).padding(5.dp) else Modifier)
                .clip(CircleShape)
                .background(if (col == EventColor.Gray) c.sunken else Palette.fill(col))
                .border(1.dp, if (col == EventColor.Gray) c.fieldLine else Color(0x140F172A), CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (on) Icon(TaktIcon.Tick, if (col == EventColor.Gray) c.ink else Palette.onPaint, 16.dp, strokeWidth = 3f) }
    }
}

/** Two rows of four neutral cells; the selected one on a cobalt-soft plate with a cobalt outline. */
@Composable
fun SymbolGrid(selected: EventSymbol, onSelect: (EventSymbol) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalTaktColors.current
    Card(modifier) {
        BasicText(tr("Значок"), style = TaktType.h3, modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() })
        EventSymbol.editorChoices.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { s ->
                    val on = s == selected
                    val shape = RoundedCornerShape(Radius.inner)
                    Box(
                        Modifier.weight(1f).height(52.dp).clip(shape)
                            .background(if (on) c.accentSoft else c.sunken)
                            .then(if (on) Modifier.border(2.dp, c.accent, shape) else Modifier)
                            .selectable(on, role = Role.RadioButton) { onSelect(s) }
                            .semantics { contentDescription = s.label },
                        contentAlignment = Alignment.Center,
                    ) { Icon(s.icon(), if (on) c.accentText else c.ink2, 24.dp) }
                }
            }
        }
    }
}

/** Small swatch for «from → to» in recolouring. */
@Composable
fun Swatch(color: EventColor, size: Dp = 24.dp) {
    val c = LocalTaktColors.current
    Box(Modifier.size(size).clip(CircleShape).background(if (color == EventColor.Gray) c.sunken else Palette.fill(color)).border(1.dp, c.fieldLine, CircleShape))
}

/** Grid of event tiles: 2 columns on phones, 3 on wide content. */
@Composable
fun TileGrid(
    events: List<TaktEvent>,
    onOpen: (TaktEvent) -> Unit,
    onToggle: (TaktEvent) -> Unit,
    onLongPress: ((TaktEvent) -> Unit)? = null,
    appearKey: Any? = null,
    indexOffset: Int = 0,
    drag: TileDrag? = null,
    onDrop: ((TaktEvent, LocalDate) -> Unit)? = null,
) {
    val w = LocalScreenWidth.current
    val cols = when {
        largeText() && w < 560.dp -> 1
        w >= 760.dp -> 3
        else -> 2
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        events.chunked(cols).forEachIndexed { ri, row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEachIndexed { ci, e ->
                    EventTile(
                        e, Modifier.weight(1f).fillMaxHeight().appear(indexOffset + ri * cols + ci, appearKey).returnFocus("tile-${e.id}"),
                        onOpen = { onOpen(e) }, onToggle = { onToggle(e) }, onLongPress = onLongPress?.let { { it(e) } },
                        people = if (e.people.isEmpty()) emptyList() else LocalModel.current.peopleOf(e),
                        drag = if (drag != null && onDrop != null) drag.handle(e, { d -> onDrop(e, d) }, { onLongPress?.invoke(e) }) else null,
                    )
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Cobalt full-bleed background with a soft light glow, as on the start and voice screens. */
fun Modifier.cobalt(c: TaktColors): Modifier = this.background(Brush.verticalGradient(listOf(c.cobaltTop, c.cobaltBottom)))

/** Choices as capsules that wrap (a segmented row does not fit long names on a narrow phone). */
@Composable
fun <T> ChoiceCapsules(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalTaktColors.current
    FlowRow(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (key, label) ->
            val on = key == selected
            BasicText(
                label,
                style = TaktType.label.copy(color = if (on) Color.White else c.ink2),
                modifier = Modifier.clip(RoundedCornerShape(Radius.capsule)).background(if (on) c.accent else c.sunken)
                    .selectable(on, role = androidx.compose.ui.semantics.Role.RadioButton) { onPick(key) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

/**
 * Long press and drag of a tile onto a day of the [DropBar] that appears while dragging. The tile stays
 * in place, half transparent; a capsule with its title follows the finger. A long press without moving
 * opens the quick actions as before.
 */
@Stable
class TileDrag {
    var id by mutableStateOf<String?>(null)
        private set
    var title by mutableStateOf("")
        private set
    /** The finger in root coordinates. */
    var pointer by mutableStateOf(androidx.compose.ui.geometry.Offset.Zero)
        private set
    private var moved = 0f
    val targets = mutableStateMapOf<LocalDate, androidx.compose.ui.geometry.Rect>()
    val hover: LocalDate? get() = if (id == null) null else targets.entries.firstOrNull { it.value.contains(pointer) }?.key

    @Composable
    fun handle(e: TaktEvent, onDrop: (LocalDate) -> Unit, onStill: () -> Unit): Modifier {
        val haptics = LocalHaptics.current
        var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
        val drop by rememberUpdatedState(onDrop)
        val still by rememberUpdatedState(onStill)
        return Modifier
            .onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(e.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { p -> id = e.id; title = e.title; pointer = origin + p; moved = 0f; haptics.success() },
                    onDrag = { ch, d ->
                        ch.consume()
                        val before = hover
                        pointer += d
                        moved += d.getDistance()
                        if (hover != before && hover != null) haptics.light()
                    },
                    onDragEnd = {
                        val target = hover
                        val wasStill = moved < 24f
                        id = null
                        if (target != null && target != e.date) drop(target) else if (wasStill) still()
                    },
                    onDragCancel = { id = null },
                )
            }
            .graphicsLayer { alpha = if (id == e.id) 0.45f else 1f }
    }
}

/** The days to drop a dragged tile on: the next seven after [day]. */
@Composable
fun DropBar(drag: TileDrag, day: LocalDate, modifier: Modifier = Modifier) {
    val c = LocalTaktColors.current
    Column(
        modifier.fillMaxWidth().card().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BasicText(tr("Перетащи на день"), style = TaktType.smallStrong.copy(color = c.ink2), modifier = Modifier.padding(horizontal = 8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (1..7).forEach { i ->
                val d = Days.shift(day, i)
                val on = drag.hover == d
                Column(
                    Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(Radius.button))
                        .background(if (on) c.accent else c.sunken)
                        .onGloballyPositioned { drag.targets[d] = it.boundsInRoot() }
                        .semantics { contentDescription = tr("Перенести на {0}", Ru.weekday(d) + ", " + Ru.dayMonth(d)) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    BasicText(d.day.toString(), style = TaktType.h3.copy(color = if (on) Color.White else c.ink, textAlign = TextAlign.Center))
                    BasicText(Days.weekNames[d.dayOfWeek.ordinal], style = TaktType.caption.copy(color = if (on) Color.White.copy(alpha = 0.9f) else c.muted))
                }
            }
        }
    }
    DisposableEffect(Unit) { onDispose { drag.targets.clear() } }
}

/** The capsule that follows the finger; [origin] is where the hosting box starts in root coordinates. */
@Composable
fun DragGhost(drag: TileDrag, origin: androidx.compose.ui.geometry.Offset) {
    val c = LocalTaktColors.current
    if (drag.id == null) return
    val at = drag.pointer - origin
    BasicText(
        drag.title.ifBlank { tr("Событие") },
        style = TaktType.label.copy(color = Color.White),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .offset { androidx.compose.ui.unit.IntOffset(at.x.toInt() - 40, at.y.toInt() - 56) }
            .widthIn(max = 220.dp)
            .clip(RoundedCornerShape(Radius.capsule)).background(c.accent)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

/** «Как это работает»: details hidden until asked, so a screen shows one line instead of a paragraph. */
@Composable
fun Disclosure(title: String = tr("Как это работает"), content: @Composable ColumnScope.() -> Unit) {
    val c = LocalTaktColors.current
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.inner))
                .tactile(RoundedCornerShape(Radius.inner), label = title, scale = 1f) { open = !open }
                .semantics { stateDescription = if (open) tr("Развёрнуто") else tr("Свёрнуто") }
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BasicText(title, style = TaktType.smallStrong.copy(color = c.accentText), modifier = Modifier.weight(1f))
            Icon(if (open) TaktIcon.Down else TaktIcon.Right, c.accentText, 16.dp)
        }
        androidx.compose.animation.AnimatedVisibility(open) {
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

/** Rows in one card with hairlines between them, as in iOS Settings: one row — one setting. */
@Composable
fun FormGroup(modifier: Modifier = Modifier, rows: List<@Composable () -> Unit>) {
    val c = LocalTaktColors.current
    Column(modifier.fillMaxWidth().card().padding(horizontal = 16.dp, vertical = 4.dp)) {
        rows.forEachIndexed { i, row ->
            if (i > 0) Box(Modifier.padding(start = 4.dp).fillMaxWidth().height(1.dp).background(c.hair))
            row()
        }
    }
}

/**
 * Choosing one of several: a row «Повтор — Не повторять». A tap opens the choices under it, with a tick on
 * the current one; picking closes them. Replaces a wall of capsules for a single choice.
 */
@Composable
fun <T> PickerRow(label: String, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalTaktColors.current
    val haptics = LocalHaptics.current
    var open by remember { mutableStateOf(false) }
    val current = options.firstOrNull { it.first == selected }?.second ?: options.firstOrNull()?.second.orEmpty()
    val big = largeText()
    Column(modifier.fillMaxWidth()) {
        val head = Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.field))
            .tactile(RoundedCornerShape(Radius.field), label = "$label: $current", scale = 1f, haptic = false) { haptics.light(); open = !open }
            .semantics { stateDescription = if (open) tr("Развёрнуто") else tr("Свёрнуто") }
            .heightIn(min = 48.dp).padding(start = 4.dp, top = 8.dp, bottom = 8.dp)
        // Large text: the name above its value, so neither breaks into letters.
        if (big) Column(head, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText(label, style = TaktType.bodyStrong.copy(color = c.ink))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicText(current, style = TaktType.body.copy(color = c.accentText), modifier = Modifier.weight(1f, fill = false))
                Icon(if (open) TaktIcon.Down else TaktIcon.Right, c.accentText, 16.dp)
            }
        } else Row(head, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicText(label, style = TaktType.bodyStrong.copy(color = c.ink), modifier = Modifier.weight(1f))
            BasicText(current, style = TaktType.body.copy(color = c.accentText, textAlign = TextAlign.End), maxLines = 1)
            Icon(if (open) TaktIcon.Down else TaktIcon.Right, c.accentText, 16.dp)
        }
        androidx.compose.animation.AnimatedVisibility(open) {
            Column(Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(Radius.inner)).background(c.sunken).selectableGroup()) {
                options.forEach { (key, text) ->
                    val on = key == selected
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(on, role = Role.RadioButton) { haptics.light(); onPick(key); open = false }
                            .heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(text, style = (if (on) TaktType.bodyStrong else TaktType.body).copy(color = c.ink), modifier = Modifier.weight(1f))
                        if (on) Icon(TaktIcon.Tick, c.accent, 18.dp)
                    }
                }
            }
        }
    }
}

/** A number with − and + on the right: «Длительность  − 30 мин +». */
@Composable
fun StepperRow(label: String, value: String, onMinus: (() -> Unit)?, onPlus: (() -> Unit)?, modifier: Modifier = Modifier) {
    val c = LocalTaktColors.current
    val haptics = LocalHaptics.current
    val stepSize = if (largeText()) 52.dp else 36.dp
    @Composable
    fun Step(text: String, what: String, action: (() -> Unit)?) {
            Box(
                Modifier.size(stepSize).clip(CircleShape).background(c.sunken)
                    .then(if (action != null) Modifier.tactile(CircleShape, label = what, scale = 0.92f, haptic = false) { haptics.light(); action() } else Modifier)
                    .semantics { if (action == null) disabled() },
                contentAlignment = Alignment.Center,
            ) { BasicText(text, style = TaktType.h3.copy(color = if (action != null) c.accentText else c.mutedBg)) }
    }
    @Composable
    fun Controls() {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Step("−", tr("Меньше"), onMinus)
            BasicText(value, style = TaktType.bodyStrong.copy(color = c.ink, textAlign = TextAlign.Center), maxLines = 1, modifier = Modifier.widthIn(min = 64.dp)
                .semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "$label: $value" })
            Step("+", tr("Больше"), onPlus)
        }
    }
    val pad = modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp, top = 6.dp, bottom = 6.dp)
    if (largeText()) Column(pad, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(label, style = TaktType.bodyStrong.copy(color = c.ink))
        Controls()
    } else Row(pad, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BasicText(label, style = TaktType.bodyStrong.copy(color = c.ink), modifier = Modifier.weight(1f))
        Controls()
    }
}

/** Steps for durations: fine at first, coarser later. */
object DurationSteps {
    private val steps = listOf(5, 10, 15, 20, 30, 45, 60, 75, 90, 120, 150, 180, 240, 300, 360, 480, 600, 720)
    fun up(min: Int): Int? = steps.firstOrNull { it > min }
    fun down(min: Int): Int? = steps.lastOrNull { it < min }
}
