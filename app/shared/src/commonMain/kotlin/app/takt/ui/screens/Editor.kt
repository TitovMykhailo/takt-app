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
import app.takt.logic.Meetings
import app.takt.domain.model.*
import app.takt.domain.text.Ru
import app.takt.domain.time.Days
import app.takt.ui.art.*
import app.takt.ui.components.*
import app.takt.ui.nav.*
import app.takt.ui.theme.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawBehind
import app.takt.data.CalendarCodec
import app.takt.logic.StickerOps
import app.takt.ui.art.Icon
import app.takt.ui.art.Stickers

/** 07 Редактор события. */
@Composable
fun EditorScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val d = m.draft ?: return run { LaunchedEffect(Unit) { m.nav.reset(Route.Day) } }
    val e = d.event
    val inPlan = m.reviewEdit != null
    // Every editor opens at its top (name, date, time), not where the last one was left.
    val scroll = remember(m.reviewEdit, e.id, d.isNew) { androidx.compose.foundation.ScrollState(0) }
    ScreenColumn(scroll = scroll, bottom = {
        // A refusal is said next to the button that was pressed, not at the end of a long form.
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ErrorText(m.editorError)
            PrimaryButton(if (inPlan) tr("Готово") else tr("Сохранить"), m::saveDraft)
        }
    }) {
        TopBar(if (inPlan) tr("Изменить дело") else if (d.isNew) tr("Новое дело") else tr("Изменить дело"), m::back, kind = NavKind.Close)
        TaktTextField(d.title, { v -> m.updateDraft { it.copy(title = v) } }, tr("Название"), placeholder = tr("Например, прогулка"), maxLength = 80)
        // When: date and start side by side, then one card of rows (time or not, how long, repeat).
        if (largeText()) {
            TaktTextField(d.date, { v -> m.updateDraft { it.copy(date = v) } }, tr("Дата"), placeholder = tr("ДД.ММ.ГГГГ"), keyboardType = KeyboardType.Number, trailing = TaktIcon.Calendar, onTrailing = m::pickDate, trailingLabel = tr("Выбрать дату"), maxLength = 10)
            if (!d.flexible) TaktTextField(d.start, { v -> m.updateDraft { it.copy(start = v) } }, tr("Начало"), placeholder = tr("ЧЧ:ММ"), trailing = TaktIcon.Time, onTrailing = m::pickTime, trailingLabel = tr("Выбрать время"), maxLength = 5)
        } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TaktTextField(d.date, { v -> m.updateDraft { it.copy(date = v) } }, tr("Дата"), Modifier.weight(1.2f), placeholder = tr("ДД.ММ.ГГГГ"), keyboardType = KeyboardType.Number, trailing = TaktIcon.Calendar, onTrailing = m::pickDate, trailingLabel = tr("Выбрать дату"), maxLength = 10)
            if (!d.flexible) TaktTextField(d.start, { v -> m.updateDraft { it.copy(start = v) } }, tr("Начало"), Modifier.weight(1f), placeholder = tr("ЧЧ:ММ"), trailing = TaktIcon.Time, onTrailing = m::pickTime, trailingLabel = tr("Выбрать время"), maxLength = 5)
        }
        val minutes = d.duration.toIntOrNull() ?: 30
        FormGroup(rows = listOf(
            { SwitchRow(tr("Без времени"), d.flexible, { v -> m.updateDraft { it.copy(flexible = v) } }, flat = true) },
            {
                StepperRow(
                    tr("Длительность"), Ru.duration(minutes),
                    DurationSteps.down(minutes)?.let { v -> { m.updateDraft { it.copy(duration = v.toString()) } } },
                    DurationSteps.up(minutes)?.let { v -> { m.updateDraft { it.copy(duration = v.toString()) } } },
                )
            },
            { RepeatChooser(d) },
        ))
        // How the day may treat it when plans change («я задерживаюсь», «перенеси необязательное»).
        FormGroup(rows = listOfNotNull<@Composable () -> Unit>(
            if (!d.flexible) ({ SwitchRow(tr("Не двигать при перестройке дня"), e.fixed, { v -> m.updateDraftEvent { it.copy(fixed = v) } }, flat = true) }) else null,
            { SwitchRow(tr("Если будет время"), e.optional, { v -> m.updateDraftEvent { it.copy(optional = v) } }, flat = true) },
            { SwitchRow(tr("Срочно"), e.important, { v -> m.updateDraftEvent { it.copy(important = v) } }, flat = true, hint = tr("Сначала в плане, без спроса не переносится")) },
            { DeadlineRow(e.deadline, m.today) { dl -> m.updateDraftEvent { it.copy(deadline = dl) } } },
        ))
        ColorPicker(e.color, { col -> m.updateDraftEvent { it.copy(color = col) } })
        val people by m.data.collectAsState()
        PeopleChooser(e.people, people.people, m::toggleDraftPerson, m::addDraftPerson)
        SymbolGrid(e.symbol, { s -> m.updateDraftEvent { it.copy(symbol = s) } })
        TaktTextField(d.note, { v -> m.updateDraft { it.copy(note = v) } }, tr("Заметка"), singleLine = false, minLines = 3, maxLength = 2000)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            NavRow(
                TaktIcon.Clip, Palette.fill(EventColor.Aqua), Palette.deep(EventColor.Aqua), tr("Вложения"),
                if (e.attachments.isEmpty()) tr("Ссылки, фото и видео") else tr("Прикреплено: {0}", e.attachments.size),
                { m.filesError = null; m.nav.push(Route.Files, "files") }, Modifier.returnFocus("files"),
            )
            NavRow(
                TaktIcon.Sticker, Palette.fill(EventColor.Yellow), Palette.deep(EventColor.Yellow), tr("Стикер"),
                if (e.decals.isEmpty()) tr("Укрась плитку наклейками") else Ru.plural(e.decals.size, Ru.STICKERS),
                { m.openStickers("stickers") }, Modifier.returnFocus("stickers"),
            )
        }
    }
}

/** 09 Ссылки, фото и видео. */
@Composable
fun FilesScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val d = m.draft ?: return
    var url by remember { mutableStateOf("") }
    ScreenColumn {
        TopBar(tr("Вложения"), m::back)
        TaktTextField(url, { url = it; m.filesError = null }, tr("Ссылка"), placeholder = "https://", keyboardType = KeyboardType.Uri, trailing = TaktIcon.Link, maxLength = 2000)
        PrimaryButton(tr("Добавить ссылку"), { if (m.addLink(url)) url = "" }, style = ButtonStyle.White, icon = TaktIcon.Plus, enabled = url.isNotBlank())
        val shape = RoundedCornerShape(Radius.card)
        Column(
            Modifier.fillMaxWidth().clip(shape).background(c.card)
                .drawBehind { drawRoundRect(c.dashed, cornerRadius = CornerRadius(24.dp.toPx()), style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))) }
                .clickable(role = Role.Button, onClickLabel = tr("Выбрать фото или видео")) { m.pickMedia() }
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SymbolSquare(TaktIcon.Upload, c.accentSoft, c.accentText)
            BasicText(tr("Выбрать фото или видео"), style = TaktType.bodyStrong)
            BasicText(tr("До 100 МБ, можно несколько"), style = TaktType.small.copy(textAlign = TextAlign.Center))
        }
        ErrorText(m.filesError)
        if (d.event.attachments.isNotEmpty()) {
            Card {
                CardTitle(tr("Прикреплено"))
                d.event.attachments.forEachIndexed { i, a -> AttachmentRow(a, onOpen = { m.openAttachment(a) }, onRemove = { m.removeAttachment(i) }) }
            }
        }
    }
}

private fun domain(url: String): String = url.substringAfter("://").substringBefore('/').removePrefix("www.")

@Composable
fun AttachmentRow(a: Attachment, onOpen: () -> Unit, onRemove: (() -> Unit)?) {
    val c = LocalTaktColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(Radius.inner)).clickable(role = Role.Button, onClickLabel = tr("Открыть")) { onOpen() }.padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (a) {
                is Attachment.Link -> SymbolSquare(TaktIcon.Link, c.accentSoft, c.accentText)
                is Attachment.File -> {
                    val bmp = if (a.mime.startsWith("image/")) rememberBlobImage(a.blobId) else null
                    Box(Modifier.size(48.dp).clip(RoundedCornerShape(Radius.inner)).background(c.photoBg), contentAlignment = Alignment.Center) {
                        if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        else if (a.mime.startsWith("video/")) Box(Modifier.size(32.dp).clip(CircleShape).background(Color(0xCC0F172A)), contentAlignment = Alignment.Center) { Icon(TaktIcon.Play, Color.White, 16.dp) }
                        else Icon(TaktIcon.Paper, c.muted, 22.dp)
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                BasicText(
                    when (a) { is Attachment.Link -> domain(a.url); is Attachment.File -> a.name },
                    style = TaktType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                BasicText(
                    when (a) {
                        is Attachment.Link -> tr("Ссылка")
                        is Attachment.File -> (if (a.mime.startsWith("video/")) tr("Видео") else tr("Фото")) + " · " + (a.size / 1024 / 1024).let { if (it > 0) tr("{0} МБ", it) else tr("{0} КБ", a.size / 1024 + 1) }
                    },
                    style = TaktType.small,
                )
            }
        }
        if (onRemove != null) IconButton(TaktIcon.Trash, tr("Удалить вложение"), onRemove, style = IconStyle.Plain, tint = c.muted)
    }
}

/** 10 Стикеры: placement tile, chips of placed stickers, the selected panel, the library. */
@Composable
fun StickersScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val d = m.draft ?: return
    val e = d.event.copy(title = d.title.ifBlank { tr("Дело") })
    val sel = e.decals.firstOrNull { it.id == m.decalSel }
    val focus = remember { FocusRequester() }
    ScreenColumn {
        TopBar(tr("Стикеры"), m::back)
        BoxWithConstraints(Modifier.fillMaxWidth().widthIn(max = 360.dp).align(Alignment.CenterHorizontally)) {
            val w = maxWidth
            val density = LocalDensity.current
            val base = decalBase(w)
            Box(
                Modifier.fillMaxWidth()
                    .focusRequester(focus)
                    .onPreviewKeyEvent { k ->
                        if (k.type != KeyEventType.KeyDown || sel == null) return@onPreviewKeyEvent false
                        when (k.key) {
                            Key.DirectionLeft -> m.nudgeDecal(-4.0, 0.0)
                            Key.DirectionRight -> m.nudgeDecal(4.0, 0.0)
                            Key.DirectionUp -> m.nudgeDecal(0.0, -4.0)
                            Key.DirectionDown -> m.nudgeDecal(0.0, 4.0)
                            Key.Plus, Key.Equals, Key.NumPadAdd -> m.resizeDecal(1)
                            Key.Minus, Key.NumPadSubtract -> m.resizeDecal(-1)
                            Key.LeftBracket -> m.rotateDecal(-1)
                            Key.RightBracket -> m.rotateDecal(1)
                            Key.Delete, Key.Backspace -> m.removeDecal()
                            else -> return@onPreviewKeyEvent false
                        }
                        true
                    }
                    .focusable()
                    .semantics { contentDescription = tr("Поле размещения. ") + StickerOps.describe(sel) },
            ) {
                EventTile(e, Modifier.fillMaxWidth(), selectedDecal = m.decalSel, minHeight = 220.dp)
                // Touch layer: tap a sticker to select it, tap empty space to move the selected one there, drag to move.
                Box(
                    Modifier.matchParentSize().pointerInput(e.decals.size, w) {
                        fun hit(x: Float, y: Float): Decal? {
                            val tw = size.width.toFloat(); val th = size.height.toFloat()
                            val pad = with(density) { 4.dp.toPx() }
                            return e.decals.lastOrNull { dc ->
                                val s = with(density) { (base * dc.s.toFloat()).toPx() }
                                val l = pad + (tw - s - 2 * pad) * (dc.x / 100.0).toFloat()
                                val t = pad + (th - s - 2 * pad) * (dc.y / 100.0).toFloat()
                                x in l..(l + s) && y in t..(t + s)
                            }
                        }
                        fun toPct(x: Float, y: Float): Pair<Double, Double> {
                            val dc = m.draft?.event?.decals?.firstOrNull { it.id == m.decalSel } ?: return 0.0 to 0.0
                            val s = with(density) { (base * dc.s.toFloat()).toPx() }
                            val pad = with(density) { 4.dp.toPx() }
                            val fx = (x - s / 2 - pad) / (size.width - s - 2 * pad)
                            val fy = (y - s / 2 - pad) / (size.height - s - 2 * pad)
                            return fx * 100.0 to fy * 100.0
                        }
                        detectTapGestures { p ->
                            val h = hit(p.x, p.y)
                            if (h != null) m.selectDecal(h.id) else if (m.decalSel != null) toPct(p.x, p.y).let { (x, y) -> m.moveDecal(x, y) }
                        }
                    }.pointerInput(e.decals.size, w) {
                        detectDragGestures(
                            onDragStart = { },
                        ) { change, _ ->
                            val dc = m.draft?.event?.decals?.firstOrNull { it.id == m.decalSel } ?: return@detectDragGestures
                            val s = with(density) { (base * dc.s.toFloat()).toPx() }
                            val pad = with(density) { 4.dp.toPx() }
                            val p = change.position
                            m.moveDecal(((p.x - s / 2 - pad) / (size.width - s - 2 * pad)) * 100.0, ((p.y - s / 2 - pad) / (size.height - s - 2 * pad)) * 100.0)
                        }
                    }.clearAndSetSemantics { },
                )
            }
        }
        Note(tr("{0} / {1} · коснись и тяни", e.decals.size, StickerOps.MAX), align = TextAlign.Center)
        if (e.decals.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                e.decals.forEachIndexed { i, dc ->
                    val on = dc.id == m.decalSel
                    val shape = RoundedCornerShape(Radius.inner)
                    Box(
                        Modifier.size(52.dp).clip(shape).background(if (on) c.accentSoft else c.card)
                            .border(if (on) 2.dp else 1.dp, if (on) c.accent else c.line, shape)
                            .selectable(on, role = Role.RadioButton) { m.selectDecal(dc.id); runCatching { focus.requestFocus() } }
                            .semantics { contentDescription = "${Stickers.name(dc.k)} ${i + 1}" }
                            .padding(8.dp),
                    ) { StickerImage(dc.k, Modifier.fillMaxSize()) }
                }
            }
            Card {
                Row(
                    Modifier.fillMaxWidth().semantics { stateDescription = StickerOps.describe(sel); liveRegion = LiveRegionMode.Polite },
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val on = sel != null
                    IconButton(TaktIcon.Minus, tr("Меньше"), { m.resizeDecal(-1) }, enabled = on)
                    IconButton(TaktIcon.Plus, tr("Больше"), { m.resizeDecal(1) }, enabled = on)
                    IconButton(TaktIcon.RotateLeft, tr("Повернуть влево"), { m.rotateDecal(-1) }, enabled = on)
                    IconButton(TaktIcon.RotateRight, tr("Повернуть вправо"), { m.rotateDecal(1) }, enabled = on)
                    IconButton(TaktIcon.Trash, tr("Удалить наклейку"), m::removeDecal, enabled = on, tint = c.danger)
                }
            }
        }
        Card {
            CardTitle(tr("Добавить"))
            val keys = Stickers.names.keys.toList() + data.stickers.map { "img:" + it.blobId }
            (keys.map<String, String?> { it } + listOf(null)).chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { k ->
                        val shape = RoundedCornerShape(Radius.inner)
                        Box(
                            Modifier.weight(1f).aspectRatio(1f).clip(shape).background(c.sunken)
                                .clickable(role = Role.Button) { if (k == null) m.uploadSticker() else m.addDecal(k) }
                                .semantics { contentDescription = if (k == null) tr("Загрузить свою наклейку") else tr("Добавить: ") + Stickers.name(k) }
                                .padding(if (k == null) 4.dp else 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            // «Своя» fits the tile in every language (the cut «Загрузит» did not).
                            if (k == null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(TaktIcon.Upload, c.accentText, 22.dp)
                                BasicText(tr("Своя"), style = TaktType.caption.copy(color = c.accentText, textAlign = TextAlign.Center), maxLines = 1)
                            } else StickerImage(k, Modifier.fillMaxSize())
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        ErrorText(m.stickerError)
        if (e.decals.isNotEmpty()) TextAction(tr("Убрать все наклейки"), m::clearDecals, Modifier.align(Alignment.CenterHorizontally), color = c.danger)
    }
}

/** 08 Просмотр события: coloured head with a 32 bottom radius, tags, note, attachments, «Удалить событие». */
@Composable
fun DetailScreen(id: String, modifier: Modifier = Modifier, embedded: Boolean = false) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val e = data.events.firstOrNull { it.id == id }
    if (e == null) {
        ScreenColumn(modifier) {
            if (!embedded) TopBar(tr("Дело"), m::back)
            EmptyState(tr("Дело не найдено"), tr("Возможно, его уже удалили"))
        }
        return
    }
    val s = safe()
    val gray = e.color == EventColor.Gray
    val headInk = if (gray) c.ink else Palette.onPaint
    Column(modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState())) {
        val shape = RoundedCornerShape(bottomStart = Radius.banner, bottomEnd = Radius.banner)
        Box(Modifier.fillMaxWidth().clip(shape).background(c.paint(e.color)).then(if (gray) Modifier.border(1.dp, c.line, shape) else Modifier)) {
            Column(
                Modifier.fillMaxWidth().padding(top = s.calculateTopPadding() + 16.dp, bottom = 24.dp).padding(horizontal = screenPad()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (!embedded) IconButton(TaktIcon.Back, tr("Назад"), m::back, style = if (gray) IconStyle.Card else IconStyle.OnPaint)
                    Spacer(Modifier.weight(1f))
                    IconButton(TaktIcon.Pencil, tr("Изменить"), { m.editEvent(e.id, "edit") }, Modifier.returnFocus("edit"), style = if (gray) IconStyle.Card else IconStyle.OnPaint)
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    Box(Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(if (gray) c.sunken else Color.White.copy(alpha = 0.82f)).border(1.dp, if (gray) c.line else Color.Transparent, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                        // On a pastel tile the tile's deep tone; on «без цвета» the theme's own tone (a light icon on white was invisible in the dark).
                        Icon(e.symbol.icon(), if (gray) c.ink2 else Palette.deep(e.color), 34.dp)
                    }
                    Spacer(Modifier.weight(1f))
                    // Up to three stickers fanned out.
                    Box(Modifier.height(64.dp).width(120.dp).clearAndSetSemantics { }) {
                        e.decals.takeLast(3).forEachIndexed { i, dc ->
                            StickerImage(dc.k, Modifier.align(Alignment.CenterEnd).offset(x = (-i * 34).dp).size(52.dp).rotate(-14f + i * 14f))
                        }
                    }
                }
                BasicText(e.title, style = TaktType.title.copy(color = headInk), modifier = Modifier.semantics { heading() })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val tagBg = if (gray) c.sunken else Color.White.copy(alpha = 0.72f)
                    val tagInk = if (gray) c.ink2 else Palette.onPaint
                    Tag(Ru.dayMonth(e.date) + ", " + Ru.weekdayOf(e.date.dayOfWeek), icon = TaktIcon.Calendar, bg = tagBg, ink = tagInk)
                    // Time and length in one tag: «15:00–16:30 · 1 ч 30 мин».
                    Tag((if (e.startMinute == null) tr("Без времени") else Ru.range(e)) + " · " + Ru.duration(e.durationMin), icon = TaktIcon.Time, bg = tagBg, ink = tagInk)
                    if (e.done) Tag(tr("Выполнено"), icon = TaktIcon.Tick, bg = tagBg, ink = tagInk)
                    e.deadline?.let { Tag(tr("Срок — до {0}", Ru.dayMonth(it)), icon = TaktIcon.Calendar, bg = tagBg, ink = tagInk) }
                    if (e.important) Tag(tr("Срочно"), bg = tagBg, ink = tagInk)
                    m.seriesOf(e)?.let { sr -> Tag(app.takt.logic.Recurrence.describe(sr.repeat, sr.start), icon = TaktIcon.Swap, bg = tagBg, ink = tagInk) }
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = screenPad()).padding(top = 20.dp, bottom = 24.dp + s.calculateBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // The main actions right under the header, as in Apple's contact card.
            @Suppress("DEPRECATION") val clip = androidx.compose.ui.platform.LocalClipboardManager.current
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickAction(TaktIcon.Tick, if (e.done) tr("Вернуть") else tr("Готово"), Modifier.weight(1f)) { m.toggleDone(e.id) }
                QuickAction(TaktIcon.Right, tr("На завтра"), Modifier.weight(1f)) { m.shiftDay(e.id, 1) }
                QuickAction(TaktIcon.Upload, tr("Пригласить"), Modifier.weight(1f)) {
                    m.invite(e.id) { clip.setText(androidx.compose.ui.text.AnnotatedString(it)) }
                }
                // The fourth action helps the schedule: a time for a task without one, focus on today's task.
                when {
                    e.startMinute == null && !e.done && e.date >= m.today -> QuickAction(TaktIcon.Plan, tr("Найти время"), Modifier.weight(1f)) { m.findTime(listOf(e.id)) }
                    e.startMinute != null && !e.done && e.date == m.today -> QuickAction(TaktIcon.Time, tr("Фокус"), Modifier.weight(1f)) { m.openFocus(e.id, "focus") }
                    else -> QuickAction(TaktIcon.Sticker, tr("Стикеры"), Modifier.weight(1f)) { m.quickEdit(e.id, stickers = true) }
                }
            }
            m.services.systemCalendar?.takeUnless { m.data.value.settings.syncSystemCalendar && it.sync != null }?.let { sys ->
                NavRow(TaktIcon.Calendar, Palette.fill(EventColor.Sky), Palette.deep(EventColor.Sky), tr("Добавить в {0}", sys.label), tr("В основной календарь телефона"), { m.addToSystemCalendar(e.id) })
            }
            val with = m.peopleOf(e, data.people)
            if (with.isNotEmpty()) Row(
                Modifier.fillMaxWidth().card().padding(16.dp).semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AvatarStack(with, 36.dp)
                BasicText(tr("С ") + with.joinToString(", ") { it.name }, style = TaktType.bodyStrong, modifier = Modifier.weight(1f))
            }
            if (e.note.isBlank() && e.attachments.isEmpty()) NavRow(
                TaktIcon.Clip, c.accentSoft, c.accentText, tr("Заметка и материалы"), tr("Текст, ссылки, фото"), { m.editEvent(e.id, "edit") },
            )
            if (e.note.isNotBlank()) Card(padding = 16.dp) {
                CardTitle(tr("Заметка"))
                BasicText(e.note, style = TaktType.body, modifier = Modifier.padding(horizontal = 4.dp))
            }
            if (e.attachments.isNotEmpty()) Card {
                CardTitle(tr("Материалы"))
                e.attachments.forEach { a -> AttachmentRow(a, onOpen = { m.openAttachment(a) }, onRemove = null) }
            }
            if (m.services.meeting != null || m.meetingFor(e.id, data) != null) {
                val mt = m.meetingFor(e.id, data)
                NavRow(
                    TaktIcon.Mic, Palette.fill(EventColor.Yellow), Palette.deep(EventColor.Yellow),
                    if (mt == null || mt.pieces.isEmpty()) tr("Записать встречу") else tr("Итоги встречи"),
                    if (mt == null || mt.pieces.isEmpty()) tr("Текст, итоги и задачи") else (mt.summary?.takeaways?.size?.let { tr("Главного: {0}", it) } ?: Meetings.duration(mt.seconds)),
                    { m.openMeeting(e.id, "meeting") }, Modifier.returnFocus("meeting"),
                )
            }
            if (m.services.pencil?.available() == true) NavRow(TaktIcon.Pencil, Palette.fill(EventColor.Lime), Palette.deep(EventColor.Lime), tr("Написать от руки"), tr("Apple Pencil, текст распознается"), { m.writeByHand(e.id) })
            TextAction(tr("Удалить дело"), { m.delete(e.id) }, Modifier.align(Alignment.CenterHorizontally), color = c.danger, icon = TaktIcon.Trash)
        }
    }
}

/** «Повтор»: capsules for an event that is not repeating yet; the rule and «stop» for an occurrence of a series. */
@Composable
private fun RepeatChooser(d: EditorDraft) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val day = Ru.parseDate(d.date, m.today.year) ?: d.event.date
    val series = m.seriesOf(d.event)
    if (series == null) {
        PickerRow(
            tr("Повтор"),
            app.takt.logic.Recurrence.choices(day).map { it to app.takt.logic.Recurrence.label(it, day) },
            d.repeat?.let { r -> if (r.kind == app.takt.domain.model.RepeatKind.Weekly && r.days.isEmpty()) r.copy(days = listOf(app.takt.logic.Recurrence.iso(day))) else r },
            { r -> m.updateDraft { it.copy(repeat = r) } },
        )
    } else Column(Modifier.padding(start = 4.dp, top = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicText(tr("Повтор"), style = TaktType.bodyStrong.copy(color = c.ink), modifier = Modifier.weight(1f))
            BasicText(app.takt.logic.Recurrence.describe(series.repeat, series.start), style = TaktType.body.copy(color = c.ink2))
        }
        if (!d.isNew && (series.repeat.until == null || series.repeat.until > d.event.date)) {
            TextAction(tr("Больше не повторять после этого дня"), { m.stopRepeat(d.event.id) }, color = c.danger)
        }
    }
}


/**
 * «Срок»: the last day it may be done. Replanning never moves the task past it. Quick choices for the usual
 * answers, and a date field for the rest — no calendar wheel to fight with.
 */
@Composable
private fun DeadlineRow(deadline: kotlinx.datetime.LocalDate?, today: kotlinx.datetime.LocalDate, set: (kotlinx.datetime.LocalDate?) -> Unit) {
    val c = LocalTaktColors.current
    val friday = app.takt.domain.time.Days.shift(today, ((5 - today.dayOfWeek.ordinal - 1) + 7) % 7)
    var typed by remember(deadline) { mutableStateOf(deadline?.let(Ru::numeric) ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BasicText(
            tr("Срок") + ": " + (deadline?.let { Ru.dayMonth(it) + ", " + Ru.weekdayOf(it.dayOfWeek) } ?: tr("нет")),
            style = TaktType.body.copy(color = c.ink),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoicePill(tr("Без срока"), deadline == null) { set(null) }
            ChoicePill(tr("До конца дня"), deadline == today) { set(today) }
            ChoicePill(tr("До завтра"), deadline == app.takt.domain.time.Days.shift(today, 1)) { set(app.takt.domain.time.Days.shift(today, 1)) }
            if (friday != today && friday != app.takt.domain.time.Days.shift(today, 1)) ChoicePill(tr("До пятницы"), deadline == friday) { set(friday) }
        }
        TaktTextField(
            typed,
            { v ->
                typed = v
                val d = Ru.parseDate(v, today.year)
                error = if (v.isNotBlank() && d == null && v.length >= 8) tr("Дата в формате ДД.ММ.ГГГГ") else null
                if (d != null) set(d)
            },
            tr("Другая дата"), placeholder = tr("ДД.ММ.ГГГГ"), surface = FieldSurface.Card,
        )
        error?.let { ErrorText(it) }
    }
}
