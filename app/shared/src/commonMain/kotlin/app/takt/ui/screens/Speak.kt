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
        NavRow(TaktIcon.Mic, Palette.fill(EventColor.Sky), Palette.deep(EventColor.Sky), tr("Голосом"), tr("Скажи всё сразу — Такт расставит по времени"), m::openVoice)
        NavRow(TaktIcon.Pencil, Palette.fill(EventColor.Lime), Palette.deep(EventColor.Lime), tr("Вручную"), tr("Название, дата, время"), m::newEvent)
        NavRow(TaktIcon.Camera, Palette.fill(EventColor.Pink), Palette.deep(EventColor.Pink), tr("Фото списка"), tr("Дела с бумажки или доски"), m::openScan)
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
    // «Ввести текстом» (or no speech here): the cursor is in the field at once, the keyboard opens.
    val field = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) {
        if (m.typeFirst || av is Availability.Unavailable) { kotlinx.coroutines.delay(150); runCatching { field.requestFocus() } }
    }
    // Start listening at once when the screen opens (switch in Профиль → Умный разбор).
    LaunchedEffect(Unit) {
        if (m.data.value.settings.voiceAuto && !m.typeFirst && av !is Availability.Unavailable && m.phrase.isBlank() && !m.listening) m.toggleMic()
    }
    ScreenColumn(
        Modifier.cobalt(c),
        background = Color.Transparent,
        bottom = { PrimaryButton(if (m.thinking) tr("Составляю план…") else tr("Составить план"), m::parsePhrase, enabled = m.phrase.isNotBlank() && !m.thinking, style = ButtonStyle.OnCobalt) },
    ) {
        TopBar("", m::back, kind = NavKind.Close, style = IconStyle.OnCobalt, titleColor = Color.White)
        if (m.onboarding) StepLabel(2)
        BasicText(tr("Что нужно сделать?"), style = TaktType.title.copy(color = Color.White), modifier = Modifier.semantics { heading() })
        BasicText(tr("Говори как удобно: время и порядок не обязательны."), style = TaktType.body.copy(color = Color.White.copy(alpha = 0.9f)))
        // No speech here (a computer without dictation, access denied): no dead microphone, just the field.
        if (av is Availability.Unavailable) Note(av.reason, color = Color.White)
        else Wave(listening, Modifier.fillMaxWidth().height(if (m.typeFirst) 48.dp else 96.dp))
        if (av !is Availability.Unavailable) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MicButton(listening, enabled = true, onClick = m::toggleMic)
            BasicText(
                when {
                    listening -> tr("Слушаю…")
                    else -> tr("Нажми и говори")
                },
                style = TaktType.bodyStrong.copy(color = Color.White, textAlign = TextAlign.Center),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        TaktTextField(
            m.phrase, { m.phrase = it; m.voiceError = null }, null,
            placeholder = tr("Например: завтра в 10 стоматолог, купить хлеб, позвонить маме"),
            singleLine = false, minLines = 3, surface = FieldSurface.Paint, labelColor = Color.White, maxLength = 500,
            focusRequester = field,
        )
        ErrorText(m.voiceError, onCobalt = true)
        if (m.services.speech.sendsAudioOffDevice) Note(tr("Браузер может отправлять звук в свой сервис распознавания."), color = Color.White)
        if (m.phrase.isBlank()) Examples { m.phrase = it; m.voiceError = null }
        // Other ways to add, kept off the main path.
        if (!m.onboarding) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            TextAction(tr("Вручную"), m::newEvent, color = Color.White, icon = TaktIcon.Pencil)
            TextAction(tr("Фото списка"), m::openScan, color = Color.White, icon = TaktIcon.Camera)
        }
    }
}

/** Tap-to-try phrases instead of a paragraph of instructions. */
@Composable
private fun Examples(onPick: (String) -> Unit) {
    val list = listOf(tr("Завтра стоматолог в 10, купить хлеб и позвонить маме"), tr("Сегодня дописать отчёт, вечером спортзал"), tr("Каждый вторник в 19 йога"), tr("Когда я свободен завтра?"))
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
            // The plan is ready on this screen: said times stay, the rest already sit in free windows.
            val plain = !rv.isEdit && !rv.isRecolor && n > 0
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PrimaryButton(
                    when {
                        rv.isReplan -> tr("Применить")
                        rv.isEdit -> editVerb(rv.edit!!.kind)
                        rv.isRecolor -> tr("Применить цвет")
                        m.onboarding -> tr("Сохранить мой день")
                        else -> tr("Сохранить план")
                    },
                    { m.acceptReview() },
                    enabled = if (rv.isReplan) true else if (rv.isRecolor || rv.isEdit) rv.chosen != null else n > 0,
                    icon = if (plain) TaktIcon.Tick else null,
                )
                if (plain && rv.items.any { it.proposed }) TextAction(tr("Оставить без времени"), m::keepUntimed, Modifier.align(Alignment.CenterHorizontally))
            }
        },
    ) {
        TopBar(if (rv.isReplan) tr("Перестроить день") else if (rv.isEdit) editTitle(rv.edit!!.kind) else if (rv.isRecolor) tr("Смена цвета") else if (m.onboarding) "" else tr("Проверь план"), m::back)
        // What was heard stays in sight until the result is saved.
        if (m.phrase.isNotBlank() && !m.onboarding) BasicText("«" + m.phrase.trim() + "»", style = TaktType.small.copy(color = c.muted), modifier = Modifier.padding(horizontal = 4.dp))
        if (!rv.isEdit && !rv.isRecolor && n > 0) PlanHeader(rv.items)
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
        if (rv.isReplan) {
            val p = rv.replan!!
            BasicText(replanTitle(p.intent), style = TaktType.h2, modifier = Modifier.semantics { heading() })
            if (p.changes.isNotEmpty() || p.added.isNotEmpty()) Card {
                p.added.forEach { e ->
                    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                        BasicText(e.title, style = TaktType.bodyStrong)
                        BasicText(tr("Новое: {0}", Ru.range(e)), style = TaktType.smallStrong.copy(color = c.accentText))
                    }
                }
                p.changes.forEach { ch ->
                    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                        BasicText(ch.before.title, style = TaktType.bodyStrong)
                        BasicText(app.takt.logic.Replanner.describe(ch, m.today), style = TaktType.smallStrong.copy(color = c.accentText))
                    }
                }
            }
            p.notes.forEach { Note(it) }
            Note(tr("Ничего не изменится, пока не нажмёшь «Применить». Потом можно отменить."))
        } else if (rv.isEdit) {
            val change = rv.edit!!
            BasicText(if (rv.editTargets.size > 1) tr("Нашёл несколько дел. Выбери одно.") else tr("Проверь дело"), style = TaktType.h2, modifier = Modifier.semantics { heading() })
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
                                    change.kind == app.takt.domain.contracts.EditKind.Rename -> "› " + after.title
                                    else -> "› " + Ru.dayMonth(after.date) + " · " + Ru.range(after)
                                },
                                style = TaktType.smallStrong.copy(color = if (after == null) c.danger else c.accentText),
                            )
                        }
                    }
                }
            }
        } else if (rv.isRecolor) {
            BasicText(if (rv.recolor.size > 1) tr("Нашёл несколько дел. Выбери одно.") else tr("Проверь дело"), style = TaktType.h2, modifier = Modifier.semantics { heading() })
            Card {
                rv.recolor.forEach { e ->
                    MarkRow(rv.chosen == e.id, { m.review = rv.copy(chosen = e.id); m.reviewError = null }, radio = true) {
                        Column(Modifier.weight(1f)) {
                            BasicText(e.title, style = TaktType.bodyStrong)
                            BasicText(Ru.dayMonth(e.date) + " · " + Ru.range(e), style = TaktType.small)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = tr("Цвет: {0} › {1}", e.color.label, rv.recolorTo.label) }) {
                            Swatch(e.color); Icon(TaktIcon.Right, c.muted, 16.dp); Swatch(rv.recolorTo)
                        }
                    }
                }
            }
            Note(tr("Изменится только цвет выбранного события: {0} › {1}.", rv.recolor.first().color.label.lowercase(), rv.recolorTo.label.lowercase()))
        } else {
            if (n == 0) EmptyState(tr("Дел не осталось"), tr("Вернись к фразе и скажи ещё раз"))
            // The plan as it will look: by day, then by time; tasks without a time last.
            val sorted = rv.items.withIndex().sortedWith(compareBy({ Ru.parseDate(it.value.date, m.today.year) ?: m.today }, { Ru.parseTime(it.value.start) ?: 2000 }))
            val days = sorted.map { Ru.parseDate(it.value.date, m.today.year) }.distinct()
            sorted.groupBy { Ru.parseDate(it.value.date, m.today.year) }.forEach { (d, list) ->
                if (d != null && (days.size > 1 || d != m.day)) BasicText(dayLabel(d, m.today), style = TaktType.h3, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp).semantics { heading() })
                list.forEach { (i, it) -> ReviewCard(i, it, n) }
            }
        }
        ErrorText(m.reviewError)
    }
}

@Composable
private fun ReviewCard(i: Int, it: ReviewItem, total: Int) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    // What will be added, in one glance; the pencil opens the same editor as any event.
    val day = Ru.parseDate(it.date, m.today.year)
    val start = Ru.parseTime(it.start)
    val minutes = it.duration.toIntOrNull() ?: it.event.durationMin
    val known = m.data.collectAsState().value.people + m.review.newPeople
    val with = it.event.people.mapNotNull { id -> known.firstOrNull { p -> p.id == id } }
    Card(padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(Radius.inner))
                    .tactile(RoundedCornerShape(Radius.inner), label = tr("Изменить дело {0}", i + 1), scale = 1f) { m.editReviewItem(i) }
                    .semantics(mergeDescendants = true) { heading() },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(if (it.event.color == EventColor.Gray) c.accent else c.deep(it.event.color)))
                    BasicText(if (it.passed) tr("{0} — уже прошло", Ru.time(start ?: 0)) else if (it.choices.isNotEmpty()) tr("{0} или {1}", Ru.time(it.choices[0]), Ru.time(it.choices[1])) else if (start == null) tr("Без времени") else Ru.range(start, minutes), style = TaktType.time.copy(color = c.ink2))
                }
                BasicText(it.title.ifBlank { tr("Без названия") }, style = TaktType.h3)
                // Where the time came from: said, found by Takt, or none yet.
                BasicText(
                    when {
                        it.passed -> tr("{0} сегодня уже прошло. Когда запланировать?", Ru.time(start ?: 0))
                        it.movedToTomorrow -> tr("Сегодня окон уже нет — предлагаю завтра")
                        it.choices.isNotEmpty() -> tr("Утром или вечером?")
                        it.proposed && it.part != null -> tr("{0} — свободное окно", partLabel(it.part))
                        it.proposed && it.after -> tr("Сразу после предыдущего")
                        it.proposed -> tr("Предложенное время")
                        start != null -> tr("Время указано тобой")
                        it.repeat != null -> tr("Повторяется")
                        else -> tr("Свободного окна нет — подождёт во входящих")
                    },
                    style = TaktType.caption.copy(color = if (it.proposed || it.passed || it.choices.isNotEmpty()) c.accentText else c.muted),
                )
                val extra = listOfNotNull(
                    it.repeat?.let { r -> app.takt.logic.Recurrence.describe(r, day ?: it.event.date) },
                    with.takeIf { w -> w.isNotEmpty() }?.let { w -> tr("С ") + w.joinToString(", ") { p -> p.name } },
                    if (day == null) it.date else null,
                    // «Срок — до 12:00», «Срочно», «Если будет время»: what was said besides the time stays in sight.
                    it.event.note.takeIf { n -> n.isNotBlank() && it.event.note.length < 80 },
                    // A length that was not said is an estimate and says so.
                    durationLabel(it),
                )
                if (extra.isNotEmpty()) BasicText(extra.joinToString(" · "), style = TaktType.small.copy(color = c.accentText))
                // «В половине седьмого»: one tap says which.
                if (it.durationSource == app.takt.logic.Durations.Source.Unknown && !it.passed) {
                    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(60, 120, 240, 480).forEach { mins -> ChoicePill(Ru.duration(mins)) { m.setReviewDuration(i, mins) } }
                    }
                }
                if (it.passed && start != null) {
                    // Nothing is moved by itself: today as said, tomorrow, the evening when it is a real reading, or another time.
                    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoicePill(tr("Сегодня в {0}", Ru.time(start))) { m.pickTime(i, start) }
                        ChoicePill(tr("Завтра в {0}", Ru.time(start))) { m.pickTomorrow(i) }
                        it.choices.filter { x -> x != start }.forEach { x -> ChoicePill(tr("Сегодня в {0}", Ru.time(x))) { m.pickTime(i, x) } }
                        ChoicePill(tr("Другое время")) { m.editReviewItem(i) }
                    }
                } else if (it.choices.isNotEmpty()) {
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        it.choices.forEach { minute -> ChoicePill(if (minute < 12 * 60) tr("Утром") else tr("Вечером")) { m.pickTime(i, minute) } }
                    }
                }
            }
            // The arrow looks tappable, so it is: it opens the same editor as the card.
            IconButton(TaktIcon.Right, tr("Изменить дело {0}", i + 1), { m.editReviewItem(i) }, style = IconStyle.Plain, tint = c.muted)
            IconButton(TaktIcon.Trash, tr("Убрать дело {0}", i + 1), { m.removeReviewItem(i) }, style = IconStyle.Plain, tint = c.muted)
        }
    }
}

@Composable
internal fun ChoicePill(text: String, selected: Boolean = false, onClick: () -> Unit) {
    val c = LocalTaktColors.current
    val shape = RoundedCornerShape(50)
    Box(
        // Unless one is chosen, all look the same and none looks pressed.
        Modifier.heightIn(min = 44.dp).clip(shape).background(if (selected) c.accent else c.accentSoft)
            .semantics { this.selected = selected }
            .tactile(shape, label = text) { onClick() }.padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { BasicText(text, style = TaktType.bodyStrong.copy(color = if (selected) Color.White else c.accentText)) }
}

/** «≈ 15 мин, оценка», «Сколько займёт?»; nothing for a length the person said. */
private fun durationLabel(it: app.takt.ui.screens.ReviewItem): String? = when (it.durationSource) {
    app.takt.logic.Durations.Source.Said -> null
    app.takt.logic.Durations.Source.Unknown -> tr("Сколько займёт? Сейчас {0} — выбери", Ru.duration(it.duration.toIntOrNull() ?: 30))
    app.takt.logic.Durations.Source.History -> tr("≈ {0} — как обычно у тебя", Ru.duration(it.duration.toIntOrNull() ?: 30))
    app.takt.logic.Durations.Source.Rule -> tr("≈ {0} — как ты ставил раньше", Ru.duration(it.duration.toIntOrNull() ?: 30))
    app.takt.logic.Durations.Source.Kind -> if (it.durationLow != null && it.durationHigh != null && it.durationLow != it.durationHigh)
        tr("≈ {0}, оценка (обычно {1}–{2} мин)", Ru.duration(it.duration.toIntOrNull() ?: 30), it.durationLow, it.durationHigh)
        else tr("≈ {0}, оценка", Ru.duration(it.duration.toIntOrNull() ?: 30))
    app.takt.logic.Durations.Source.Default -> tr("≈ {0}, по умолчанию", Ru.duration(it.duration.toIntOrNull() ?: 30))
}

private fun partLabel(p: app.takt.domain.contracts.DayPart): String = when (p) {
    app.takt.domain.contracts.DayPart.Morning -> tr("Утром")
    app.takt.domain.contracts.DayPart.Afternoon -> tr("Днём")
    app.takt.domain.contracts.DayPart.Evening -> tr("Вечером")
    app.takt.domain.contracts.DayPart.Night -> tr("Поздно вечером")
}

private fun replanTitle(i: app.takt.domain.contracts.ReplanIntent): String = when (i.kind) {
    app.takt.domain.contracts.ReplanKind.Late -> tr("Сдвинуть на {0} мин", i.minutes)
    app.takt.domain.contracts.ReplanKind.Break -> tr("Перерыв {0} мин", i.minutes)
    app.takt.domain.contracts.ReplanKind.PostponeOptional -> tr("Необязательное — на потом")
    app.takt.domain.contracts.ReplanKind.GiveUpToday -> tr("Остаток дня — на завтра")
    app.takt.domain.contracts.ReplanKind.EndedEarly -> tr("Закончилось раньше")
    app.takt.domain.contracts.ReplanKind.Free -> tr("Освободить {0} мин", i.minutes)
}

/** «Завтра, суббота 19 декабря», «Сегодня», or the weekday and date. */
fun dayLabel(d: kotlinx.datetime.LocalDate, today: kotlinx.datetime.LocalDate): String = when (d) {
    today -> tr("Сегодня") + ", " + Ru.dayMonth(d)
    Days.shift(today, 1) -> tr("Завтра") + ", " + Ru.dayMonth(d)
    else -> Ru.capitalize(Ru.weekday(d)) + ", " + Ru.dayMonth(d)
}

/** «Твой день готов» (first run) or «Нашёл время для 3 дел», with the step on the first run. */
@Composable
private fun PlanHeader(items: List<ReviewItem>) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val found = items.count { it.proposed }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
        if (m.onboarding) {
            BasicText(tr("{0} из 3", 3), style = TaktType.smallStrong.copy(color = c.muted))
            BasicText(tr("Твой день готов"), style = TaktType.title, modifier = Modifier.semantics { heading() })
        }
        val waiting = items.count { !it.proposed && it.start.isBlank() && it.repeat == null }
        val tomorrow = items.count { it.movedToTomorrow }
        BasicText(
            when {
                tomorrow > 0 && tomorrow == found -> tr("На сегодня времени уже нет — поставил на завтра: {0}. Всё можно изменить.", Ru.plural(tomorrow, Ru.TASKS))
                found > 0 && waiting > 0 -> tr("Поместилось {0} из {1}. Остальное подождёт во входящих.", found, found + waiting)
                // Count every card, so the sentence matches what is on screen («3 дела», not «2» next to three cards).
                found > 0 && found < items.size -> tr("{0}: время для {1} нашёл сам. Всё можно изменить.", Ru.plural(items.size, Ru.TASKS), found)
                found > 0 -> tr("Нашёл время для всех: {0}. Всё можно изменить.", Ru.plural(found, Ru.TASKS))
                else -> tr("Проверь и сохрани. Всё можно изменить.")
            },
            style = TaktType.body.copy(color = c.ink2),
        )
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
    app.takt.domain.contracts.EditKind.Delete -> tr("Удалить дело")
    app.takt.domain.contracts.EditKind.Done -> tr("Отметить сделанным")
}
