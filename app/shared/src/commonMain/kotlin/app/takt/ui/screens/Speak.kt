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
import app.takt.domain.model.*
import app.takt.domain.text.Ru
import app.takt.domain.time.Days
import app.takt.ui.art.*
import app.takt.ui.components.*
import app.takt.ui.nav.*
import app.takt.ui.theme.*
import androidx.compose.animation.core.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import app.takt.domain.contracts.Availability
import app.takt.ui.art.Icon
import app.takt.ui.art.Stickers
import kotlin.math.PI
import kotlin.math.sin

/** 04 Способ добавления: a sheet with three rows. */
@Composable
fun AddSheet() {
    val m = LocalModel.current
    BottomSheet(tr("Добавить"), onClose = m::back, autoFocus = m.services.keyboardFirst) {
        NavRow(TaktIcon.Mic, Palette.fill(EventColor.Sky), Palette.deep(EventColor.Sky), tr("Голосом"), tr("Скажи — Такт запишет"), m::openVoice)
        NavRow(TaktIcon.Pencil, Palette.fill(EventColor.Lime), Palette.deep(EventColor.Lime), tr("Вручную"), tr("Название, дата, время"), m::newEvent)
        NavRow(TaktIcon.Camera, Palette.fill(EventColor.Pink), Palette.deep(EventColor.Pink), tr("Фото заметки"), tr("Список дел со снимка"), m::openScan)
        if (m.services.meeting != null) NavRow(TaktIcon.Screen, Palette.fill(EventColor.Yellow), Palette.deep(EventColor.Yellow), tr("Запись встречи"), tr("Текст, итоги и задачи"), { m.openMeeting(null, "add") })
    }
}

/** 05 Голосовой ввод: cobalt, a sound wave, the 88 lime microphone (peach while recording), the transcript field. */
@Composable
fun VoiceScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val av = remember { m.services.speech.availability() }
    val listening = m.listening
    DisposableEffect(Unit) { onDispose { m.stopListening() } }
    // Start listening at once when the screen opens (switch in Профиль → Умный разбор).
    LaunchedEffect(Unit) {
        if (m.data.value.settings.voiceAuto && av !is Availability.Unavailable && m.phrase.isBlank() && !m.listening) m.toggleMic()
    }
    ScreenColumn(
        Modifier.cobalt(c),
        background = Color.Transparent,
        bottom = { PrimaryButton(if (m.thinking) tr("Думаю…") else tr("Разобрать"), m::parsePhrase, enabled = m.phrase.isNotBlank() && !m.thinking, style = ButtonStyle.OnCobalt) },
    ) {
        TopBar("", m::back, kind = NavKind.Close, style = IconStyle.OnCobalt, titleColor = Color.White)
        BasicText(if (m.data.value.events.isEmpty()) tr("Скажи первое дело") else tr("Скажи, что в планах"), style = TaktType.title.copy(color = Color.White), modifier = Modifier.semantics { heading() })
        Wave(listening, Modifier.fillMaxWidth().height(96.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MicButton(listening, enabled = av !is Availability.Unavailable, onClick = m::toggleMic)
            BasicText(
                when {
                    listening -> tr("Слушаю…")
                    av is Availability.Unavailable -> av.reason
                    else -> tr("Нажми и говори")
                },
                style = TaktType.bodyStrong.copy(color = Color.White, textAlign = TextAlign.Center),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        TaktTextField(
            m.phrase, { m.phrase = it; m.voiceError = null }, null,
            placeholder = tr("Завтра в 19:00 скалодром на 90 минут, выдели синим. И в 17:00 забрать заказ"),
            singleLine = false, minLines = 3, surface = FieldSurface.Paint, labelColor = Color.White, maxLength = 500,
        )
        ErrorText(m.voiceError, onCobalt = true)
        if (m.services.speech.sendsAudioOffDevice) Note(tr("Браузер может отправлять звук в свой сервис распознавания."), color = Color.White)
        if (m.phrase.isBlank()) Examples { m.phrase = it; m.voiceError = null }
    }
}

/** Tap-to-try phrases instead of a paragraph of instructions. */
@Composable
private fun Examples(onPick: (String) -> Unit) {
    val list = listOf(tr("Завтра в 9 утра зарядка"), tr("В 13:00 обед, выдели жёлтым"), tr("Когда я свободен завтра?"), tr("Запомни: код домофона 4512"))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            list.forEach { t ->
                BasicText(
                    "«$t»",
                    style = TaktType.smallStrong.copy(color = Color.White),
                    modifier = Modifier.clip(RoundedCornerShape(Radius.capsule)).background(Color.White.copy(alpha = 0.16f))
                        .clickable(role = Role.Button, onClickLabel = tr("Вставить пример")) { onPick(t) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun MicButton(listening: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val face = if (listening) Palette.micPeach else Palette.micLime
    val edge = if (listening) Palette.micPeachEdge else Palette.micLimeEdge
    val interaction = remember { MutableInteractionSource() }
    val haptics = LocalHaptics.current
    val reduce = LocalTaktSettings.current.reduceMotion
    Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
    if (listening && !reduce) {
        // Two rings spread out from the microphone while it listens.
        val inf = rememberInfiniteTransition()
        val t by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)))
        Canvas(Modifier.matchParentSize().clearAndSetSemantics { }) {
            listOf(t, (t + 0.5f) % 1f).forEach { p ->
                drawCircle(Color.White.copy(alpha = 0.35f * (1f - p)), radius = 44.dp.toPx() + p * 31.dp.toPx())
            }
        }
    }
    Box(
        Modifier.size(92.dp).graphicsLayer { alpha = if (enabled) 1f else 0.55f }
            .breathe(listening)
            .focusRing(interaction, CircleShape, Color.White),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(Modifier.padding(top = 4.dp).size(88.dp).clip(CircleShape).background(edge))
        Box(
            Modifier.size(88.dp).clip(CircleShape).background(face)
                .clickable(interaction, null, enabled = enabled, role = Role.Button) { haptics.light(); onClick() }
                .semantics { contentDescription = if (listening) tr("Остановить запись") else tr("Начать запись") },
            contentAlignment = Alignment.Center,
        ) { Icon(if (listening) TaktIcon.Stop else TaktIcon.Mic, Palette.onPaint, 36.dp) }
    }
    }
}

/** Sound wave: moves while recording, still on pause (and with reduced motion). */
@Composable
private fun Wave(active: Boolean, modifier: Modifier) {
    val reduce = LocalTaktSettings.current.reduceMotion
    val t = if (active && !reduce) {
        val inf = rememberInfiniteTransition()
        inf.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing))).value
    } else 0f
    Canvas(modifier.clearAndSetSemantics { }) {
        val n = 29
        val gap = size.width / n
        val bw = gap * 0.42f
        for (i in 0 until n) {
            val base = 0.25f + 0.55f * kotlin.math.abs(sin(i * 0.55f))
            val k = if (active) 0.55f + 0.45f * sin(2 * PI * (t + i / 9.0)).toFloat() else 0.45f
            val h = (size.height * base * k).coerceAtLeast(6f)
            drawRoundRect(
                Color.White.copy(alpha = if (active) 0.95f else 0.6f),
                topLeft = Offset(i * gap + (gap - bw) / 2, (size.height - h) / 2),
                size = Size(bw, h),
                cornerRadius = CornerRadius(bw / 2),
            )
        }
    }
}

/** 06 Проверка голосовой команды. */
@Composable
fun ReviewScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val rv = m.review
    val n = rv.items.size
    ScreenColumn(
        bottom = {
            // A brain dump in one go: tasks without a time land in free windows of their day.
            val plain = !rv.isEdit && !rv.isRecolor && n > 0
            val allLoose = plain && rv.items.all { it.start.isBlank() }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PrimaryButton(
                    when {
                        rv.isEdit -> editVerb(rv.edit!!.kind)
                        rv.isRecolor -> tr("Применить цвет")
                        allLoose -> tr("Расставить по времени")
                        n == 1 -> tr("Добавить событие")
                        else -> tr("Добавить ") + Ru.plural(n)
                    },
                    { m.acceptReview(arrange = allLoose) },
                    enabled = if (rv.isRecolor || rv.isEdit) rv.chosen != null else n > 0,
                    icon = if (allLoose) TaktIcon.Plan else null,
                )
                when {
                    allLoose -> TextAction(tr("Добавить без времени"), { m.acceptReview() }, Modifier.align(Alignment.CenterHorizontally))
                    plain && rv.items.any { it.start.isBlank() } ->
                        TextAction(tr("Добавить и расставить по времени"), { m.acceptReview(arrange = true) }, Modifier.align(Alignment.CenterHorizontally), icon = TaktIcon.Plan)
                }
            }
        },
    ) {
        TopBar(if (rv.isEdit) editTitle(rv.edit!!.kind) else if (rv.isRecolor) tr("Смена цвета") else tr("Проверь события"), m::back)
        m.reviewSource?.let { Tag(tr("Помогла модель {0} на устройстве", it), icon = TaktIcon.Plan, bg = Palette.lime, ink = Palette.limeText) }
        rv.from?.let { from ->
            Row(
                Modifier.fillMaxWidth().card(color = Palette.fill(EventColor.Sky)).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(TaktIcon.People, Palette.deep(EventColor.Sky), 28.dp)
                Column(Modifier.weight(1f)) {
                    BasicText(tr("Приглашение от {0}", from), style = TaktType.h3.copy(color = Palette.onPaint))
                    BasicText(tr("Проверь и добавь к себе"), style = TaktType.small.copy(color = Palette.onPaint2))
                }
            }
        }
        if (rv.isEdit) {
            val change = rv.edit!!
            BasicText(if (rv.editTargets.size > 1) tr("Нашёл несколько событий. Выбери одно.") else tr("Проверь событие"), style = TaktType.h2, modifier = Modifier.semantics { heading() })
            Card {
                rv.editTargets.forEach { e ->
                    val after = app.takt.logic.EditApply.apply(e, change)
                    MarkRow(rv.chosen == e.id, { m.review = rv.copy(chosen = e.id); m.reviewError = null }, radio = true) {
                        Column(Modifier.weight(1f)) {
                            BasicText(e.title, style = TaktType.bodyStrong)
                            BasicText(Ru.dayMonth(e.date) + " · " + Ru.range(e), style = TaktType.small)
                            BasicText(
                                when {
                                    after == null -> tr("Будет удалено")
                                    change.kind == app.takt.domain.contracts.EditKind.Done -> tr("Станет сделанным")
                                    change.kind == app.takt.domain.contracts.EditKind.Rename -> "→ " + after.title
                                    else -> "→ " + Ru.dayMonth(after.date) + " · " + Ru.range(after)
                                },
                                style = TaktType.smallStrong.copy(color = if (after == null) c.danger else c.accentText),
                            )
                        }
                    }
                }
            }
        } else if (rv.isRecolor) {
            BasicText(if (rv.recolor.size > 1) tr("Нашёл несколько событий. Выбери одно.") else tr("Проверь событие"), style = TaktType.h2, modifier = Modifier.semantics { heading() })
            Card {
                rv.recolor.forEach { e ->
                    MarkRow(rv.chosen == e.id, { m.review = rv.copy(chosen = e.id); m.reviewError = null }, radio = true) {
                        Column(Modifier.weight(1f)) {
                            BasicText(e.title, style = TaktType.bodyStrong)
                            BasicText(Ru.dayMonth(e.date) + " · " + Ru.range(e), style = TaktType.small)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = tr("Цвет: {0} → {1}", e.color.label, rv.recolorTo.label) }) {
                            Swatch(e.color); Icon(TaktIcon.Right, c.muted, 16.dp); Swatch(rv.recolorTo)
                        }
                    }
                }
            }
            Note(tr("Изменится только цвет выбранного события: {0} → {1}.", rv.recolor.first().color.label.lowercase(), rv.recolorTo.label.lowercase()))
        } else {
            if (n == 0) EmptyState(tr("Записей не осталось"), tr("Вернись к фразе, чтобы разобрать её снова"))
            rv.items.forEachIndexed { i, it -> ReviewCard(i, it, n) }
        }
        ErrorText(m.reviewError)
    }
}

@Composable
private fun ReviewCard(i: Int, it: ReviewItem, total: Int) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    // Compact first: what will be added, in one glance. The fields open only when something needs fixing.
    var open by remember(i, total) { mutableStateOf(false) }
    val day = Ru.parseDate(it.date, m.today.year)
    val start = Ru.parseTime(it.start)
    val minutes = it.duration.toIntOrNull() ?: it.event.durationMin
    val known = m.data.collectAsState().value.people + m.review.newPeople
    val with = it.event.people.mapNotNull { id -> known.firstOrNull { p -> p.id == id } }
    Card(padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SymbolSquare(it.event.symbol.icon(), if (it.event.color == EventColor.Gray) c.sunken else c.paint(it.event.color), c.deep(it.event.color), 44.dp)
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(Radius.inner))
                    .tactile(RoundedCornerShape(Radius.inner), label = if (open) tr("Свернуть") else tr("Изменить"), scale = 1f) { open = !open }
                    .semantics(mergeDescendants = true) { heading() },
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                BasicText(it.title.ifBlank { tr("Без названия") }, style = TaktType.h3)
                BasicText(
                    listOfNotNull(
                        day?.let { d -> Ru.dayMonth(d) } ?: it.date,
                        if (start == null) tr("Без времени") else Ru.range(start, minutes),
                    ).joinToString(" · "),
                    style = TaktType.small.copy(color = c.ink2),
                )
                val extra = listOfNotNull(
                    it.repeat?.let { r -> app.takt.logic.Recurrence.describe(r, day ?: it.event.date) },
                    with.takeIf { w -> w.isNotEmpty() }?.let { w -> tr("С ") + w.joinToString(", ") { p -> p.name } },
                )
                if (extra.isNotEmpty()) BasicText(extra.joinToString(" · "), style = TaktType.small.copy(color = c.accentText))
            }
            IconButton(TaktIcon.Trash, tr("Исключить событие {0}", i + 1), { m.removeReviewItem(i) }, style = IconStyle.Plain, tint = c.muted)
        }
        if (!open && m.reviewError == null) {
            TextAction(tr("Изменить"), { open = true }, icon = TaktIcon.Pencil)
            return@Card
        }
        TaktTextField(it.title, { v -> m.updateReviewItem(i) { r -> r.copy(title = v) } }, tr("Название"), surface = FieldSurface.Card, maxLength = 80)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TaktTextField(it.date, { v -> m.updateReviewItem(i) { r -> r.copy(date = v) } }, tr("Дата"), Modifier.weight(1.2f), surface = FieldSurface.Card, placeholder = tr("ДД.ММ.ГГГГ"), keyboardType = KeyboardType.Number, maxLength = 10)
            TaktTextField(it.start, { v -> m.updateReviewItem(i) { r -> r.copy(start = v) } }, tr("Начало"), Modifier.weight(1f), surface = FieldSurface.Card, placeholder = tr("ЧЧ:ММ"), maxLength = 5)
        }
        StepperRow(
            tr("Длительность"), Ru.duration(minutes),
            DurationSteps.down(minutes)?.let { v -> { m.updateReviewItem(i) { r -> r.copy(duration = v.toString()) } } },
            DurationSteps.up(minutes)?.let { v -> { m.updateReviewItem(i) { r -> r.copy(duration = v.toString()) } } },
        )
        it.repeat?.let { r ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tag(app.takt.logic.Recurrence.describe(r, day ?: it.event.date), icon = TaktIcon.Swap)
                TextAction(tr("Не повторять"), { m.updateReviewItem(i) { x -> x.copy(repeat = null) } })
            }
        }
        ColorPicker(it.event.color, { col -> m.updateReviewItem(i) { r -> r.copy(event = r.event.copy(color = col)) } }, framed = false)
    }
}

private fun editTitle(k: app.takt.domain.contracts.EditKind): String = when (k) {
    app.takt.domain.contracts.EditKind.Move -> tr("Перенос")
    app.takt.domain.contracts.EditKind.Shift -> tr("Сдвиг")
    app.takt.domain.contracts.EditKind.Rename -> tr("Новое название")
    app.takt.domain.contracts.EditKind.Delete -> tr("Удаление")
    app.takt.domain.contracts.EditKind.Done -> tr("Отметка")
}

private fun editVerb(k: app.takt.domain.contracts.EditKind): String = when (k) {
    app.takt.domain.contracts.EditKind.Move -> tr("Перенести")
    app.takt.domain.contracts.EditKind.Shift -> tr("Сдвинуть")
    app.takt.domain.contracts.EditKind.Rename -> tr("Переименовать")
    app.takt.domain.contracts.EditKind.Delete -> tr("Удалить событие")
    app.takt.domain.contracts.EditKind.Done -> tr("Отметить сделанным")
}
