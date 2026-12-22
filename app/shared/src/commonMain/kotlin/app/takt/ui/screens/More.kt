package app.takt.ui.screens

import app.takt.domain.text.tr

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import app.takt.domain.contracts.Availability
import app.takt.logic.Stats
import app.takt.ui.art.Icon

/** 11 Фото заметки: the frame with four cobalt corner marks, one picker button, «Распознать текст». */
@Composable
fun ScanScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val photo = m.photo
    val ocrAv = remember { m.services.ocr.availability() }
    ScreenColumn(
        bottom = {
            if (photo == null) PrimaryButton(if (m.services.hasCamera) tr("Снять или выбрать фото") else tr("Выбрать снимок"), m::pickPhoto, icon = TaktIcon.Camera)
            else if (ocrAv is Availability.Unavailable) PrimaryButton(tr("Ввести текст вручную"), { m.ocrFailed = true; m.nav.push(Route.PaperText, "ocr") })
            else PrimaryButton(if (m.ocrBusy) tr("Распознаю…") else tr("Распознать текст"), m::recognize, enabled = !m.ocrBusy)
        },
    ) {
        TopBar(tr("Фото списка"), m::back)
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.82f).clip(RoundedCornerShape(Radius.card)).background(c.photoBg)
                .semantics { contentDescription = if (photo == null) tr("Снимок не выбран") else tr("Выбранный снимок") },
            contentAlignment = Alignment.Center,
        ) {
            if (photo == null) PaperIllustration(Modifier.fillMaxWidth(0.62f).aspectRatio(0.78f))
            else Image(photo.bitmap, null, Modifier.fillMaxSize().padding(12.dp), contentScale = ContentScale.Fit)
            Corners(Modifier.matchParentSize().padding(16.dp))
        }
        if (photo != null) TextAction(tr("Выбрать другой снимок"), m::pickPhoto, Modifier.align(Alignment.CenterHorizontally), icon = TaktIcon.Camera)
        m.ocrProgress?.takeIf { m.ocrBusy }?.let { Note(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, align = TextAlign.Center) }
        ErrorText(m.scanError)
        if (ocrAv is Availability.Unavailable) Note(ocrAv.reason)
        if (m.services.ocr.privacyNote != (ocrAv as? Availability.Unavailable)?.reason) Note(m.services.ocr.privacyNote)
    }
}

/** Paper sheet with handwritten lines: only an illustration, never treated as data. */
@Composable
private fun PaperIllustration(modifier: Modifier) {
    val c = LocalTaktColors.current
    Canvas(modifier.clearAndSetSemantics { }) {
        val r = CornerRadius(18.dp.toPx())
        drawRoundRect(Color(0x1A0F172A), topLeft = Offset(0f, 8.dp.toPx()), size = size, cornerRadius = r)
        drawRoundRect(Color.White, size = size, cornerRadius = r)
        val pad = size.width * 0.14f
        listOf(0.62f, 0.48f, 0.7f, 0.4f).forEachIndexed { i, w ->
            val y = size.height * (0.22f + i * 0.16f)
            drawCircle(c.accent.copy(alpha = 0.5f), 4.dp.toPx(), Offset(pad, y))
            drawLine(Color(0xFF94A3B8), Offset(pad + 14.dp.toPx(), y), Offset(pad + 14.dp.toPx() + (size.width - 2 * pad) * w, y), 4.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
private fun Corners(modifier: Modifier) {
    val c = LocalTaktColors.current
    Canvas(modifier.clearAndSetSemantics { }) {
        val l = 28.dp.toPx(); val w = 4.dp.toPx()
        val pts = listOf(Offset(0f, 0f) to Offset(1f, 1f), Offset(size.width, 0f) to Offset(-1f, 1f), Offset(0f, size.height) to Offset(1f, -1f), Offset(size.width, size.height) to Offset(-1f, -1f))
        pts.forEach { (p, d) ->
            drawLine(c.accent, p, Offset(p.x + d.x * l, p.y), w, StrokeCap.Round)
            drawLine(c.accent, p, Offset(p.x, p.y + d.y * l), w, StrokeCap.Round)
        }
    }
}

/** 12 Текст со снимка. */
@Composable
fun PaperTextScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val parts = app.takt.logic.PaperText.parts(m.paperText, m.oneNote)
    ScreenColumn(
        bottom = {
            PrimaryButton(
                if (m.oneNote) tr("Сохранить заметку") else if (parts.isEmpty()) tr("Нет строк для дел") else tr("Сохранить ") + Ru.plural(parts.size, Ru.TASKS),
                m::savePaper, enabled = parts.isNotEmpty(),
            )
        },
    ) {
        TopBar(tr("Текст со снимка"), m::back)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            m.photo?.let { p -> Image(p.bitmap, tr("Оригинал снимка"), Modifier.size(72.dp, 88.dp).clip(RoundedCornerShape(Radius.inner)).background(c.photoBg), contentScale = ContentScale.Crop) }
            BasicText(tr("Дела на {0}", Ru.dayMonth(m.day)), style = TaktType.h3, modifier = Modifier.weight(1f).semantics { heading() })
        }
        if (m.ocrFailed) Note(tr("Текст распознать не удалось. Перепечатай его со снимка — фото осталось выше."), color = c.danger)
        SegmentedControl(listOf(tr("Строки — дела"), tr("Одна заметка")), if (m.oneNote) 1 else 0, { m.oneNote = it == 1 })
        TaktTextField(m.paperText, { m.paperText = it }, tr("Текст"), placeholder = tr("В аптеку\nЗа посылкой"), singleLine = false, minLines = 6, maxLength = 4000)
        Note(if (m.oneNote) tr("Первая строка — название, остальное — заметка.") else tr("Каждая строка — отдельное дело."))
    }
}

/** 13 Настройка плана. */
@Composable
fun PlanScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val list = m.eventsOn(m.day, data.events)
    val fixed = list.filter { it.startMinute != null }
    val flex = list.filter { it.startMinute == null && !it.done }
    val p = m.plan
    ScreenColumn(bottom = { PrimaryButton(tr("Подобрать время"), m::suggest, enabled = p.tasks.any { id -> flex.any { it.id == id } }) }) {
        TopBar(tr("План дня"), m::back)
        BasicText(Ru.weekday(m.day) + ", " + Ru.dayMonth(m.day), style = TaktType.h2, modifier = Modifier.semantics { heading() })
        // The fixed part of the day in one line; the list only on request.
        if (fixed.isNotEmpty()) Disclosure(tr("Уже стоят: {0} — их не трогаю", Ru.plural(fixed.size))) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                fixed.forEach { Tag(Ru.range(it) + " " + it.title, icon = TaktIcon.Lock) }
            }
        }
        Card {
            CardTitle(tr("Дела без времени"))
            if (flex.isEmpty()) {
                Note(tr("Пока пусто. Добавь дело с «Без времени»."), Modifier.padding(horizontal = 4.dp))
            } else flex.forEach { e ->
                MarkRow(e.id in p.tasks, { on -> m.plan = p.copy(tasks = if (on) p.tasks + e.id else p.tasks - e.id) }) {
                    BasicText(e.title, style = TaktType.bodyStrong, modifier = Modifier.weight(1f))
                    Tag(Ru.duration(e.durationMin))
                }
            }
        }
        // Sensible defaults: the conditions stay folded, their values in the title.
        Disclosure(tr("Условия: {0}–{1}, перерыв {2}", p.from.ifBlank { "09:00" }, p.to.ifBlank { "21:00" }, Ru.duration(p.gap.toIntOrNull() ?: 0))) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TaktTextField(p.from, { m.plan = m.plan.copy(from = it); m.planError = null }, tr("С"), Modifier.weight(1f), placeholder = "09:00", maxLength = 5)
                TaktTextField(p.to, { m.plan = m.plan.copy(to = it); m.planError = null }, tr("До"), Modifier.weight(1f), placeholder = "21:00", maxLength = 5)
            }
            val gap = p.gap.toIntOrNull() ?: 0
            FormGroup(rows = listOf(
                {
                    StepperRow(
                        tr("Перерыв"), Ru.duration(gap),
                        if (gap > 0) ({ m.plan = m.plan.copy(gap = (gap - 5).coerceAtLeast(0).toString()); m.planError = null }) else null,
                        if (gap < 120) ({ m.plan = m.plan.copy(gap = (gap + 5).toString()); m.planError = null }) else null,
                    )
                },
            ))
            SegmentedControl(listOf(tr("Ставить раньше"), tr("Ставить позже")), if (p.late) 1 else 0, { m.plan = m.plan.copy(late = it == 1) })
        }
        ErrorText(m.planError)
    }
}

/** 14 Предложение расписания. */
@Composable
fun ProposalScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val p = m.plan
    val fixed = m.eventsOn(m.day, data.events).filter { it.startMinute != null }
    ScreenColumn(bottom = { PrimaryButton(tr("Применить план"), m::applyPlan, enabled = p.proposal.any { it.checked }) }) {
        TopBar(tr("Предложение"), m::back)
        if (p.explanation.isNotBlank()) Note(p.explanation)
        Card {
            val rows = fixed.map { Triple(it.startMinute!!, it, -1) } + p.proposal.mapIndexed { i, s -> Triple(s.start, s.event, i) }
            if (rows.isEmpty()) Note(tr("Нет дел на этот день."), Modifier.padding(horizontal = 4.dp))
            rows.sortedBy { it.first }.forEach { (start, e, i) ->
                if (i < 0) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BasicText(Ru.range(start, e.durationMin), style = TaktType.time.copy(color = c.muted), modifier = Modifier.width(104.dp))
                        BasicText(e.title, style = TaktType.body.copy(color = c.muted), modifier = Modifier.weight(1f))
                        Icon(TaktIcon.Lock, c.muted, 18.dp)
                    }
                } else {
                    val s = p.proposal[i]
                    MarkRow(s.checked, { on -> m.plan = m.plan.copy(proposal = m.plan.proposal.mapIndexed { j, it -> if (j == i) it.copy(checked = on) else it }) }) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                BasicText(Ru.range(start, e.durationMin), style = TaktType.time)
                                Tag(tr("Предложение"), bg = Palette.lime, ink = Palette.limeText)
                            }
                            BasicText(e.title, style = TaktType.bodyStrong)
                            if (s.reason.isNotBlank()) BasicText(s.reason, style = TaktType.small)
                        }
                    }
                }
            }
        }
        if (p.unplaced.isNotEmpty()) Card {
            CardTitle(tr("Не хватило времени"))
            p.unplaced.forEach { e ->
                Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText(e.title, style = TaktType.body, modifier = Modifier.weight(1f))
                    Tag(Ru.duration(e.durationMin))
                }
            }
            Note(tr("Сократи перерыв, расширь границы дня или перенеси дело на другой день."), Modifier.padding(horizontal = 4.dp))
        }
        ErrorText(m.planError)
    }
}

/** 15 Статистика. */
@Composable
fun StatsScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val s = Stats.summarize(data.events, m.day, m.period)
    ScreenColumn(backdrop = true) {
        TopBar(tr("Статистика"), m::back)
        Row(Modifier.fillMaxWidth().card(color = Palette.lime).padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // What got done, not a score: a percentage reads as a grade, and a low one as a failure.
                BasicText(tr("Сделано"), style = TaktType.label.copy(color = Palette.onPaint2))
                val shown = animatedCount(s.done)
                BasicText(shown.toString(), style = TaktType.metric.copy(color = Palette.onPaint))
                BasicText(
                    when {
                        s.timed == 0 -> tr("За этот период нет дел")
                        s.done == 0 -> tr("Каждое отмеченное дело появится здесь")
                        else -> Ru.plural(s.done, Ru.TASKS).substringAfter(' ') + tr(" — хороший шаг")
                    },
                    style = TaktType.bodyStrong.copy(color = Palette.onPaint2),
                )
            }
            Tik(Modifier.bob().size(88.dp, 84.dp))
        }
        SegmentedControl(listOf(tr("Неделя"), tr("Месяц")), m.period.ordinal, { m.period = Stats.Period.entries[it] })
        val review = remember(data, s.start, s.end) { app.takt.logic.Review.build(data, s.start, s.end) }
        if (!review.isEmpty) Glance(review)
        Card(padding = 16.dp) {
            CardTitle(tr("Загруженность"))
            Note(Ru.dayMonth(s.start) + " — " + Ru.dayMonth(s.end) + tr(" · дел в день"), Modifier.padding(horizontal = 4.dp))
            if (s.timed == 0) Note(tr("За этот период нет дел"), Modifier.padding(4.dp))
            else Chart(s)
            Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Legend(c.chartFill, c.chartLine, tr("Всего"))
                Legend(c.accent, c.accent, tr("Выполнено"))
            }
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Metric(tr("Запланировано"), if (s.scheduledMin == 0) tr("0 мин") else Ru.duration(s.scheduledMin), Modifier.weight(1f).fillMaxHeight())
            Metric(tr("Без времени"), Ru.plural(s.flexible, Ru.TASKS), Modifier.weight(1f).fillMaxHeight())
        }
        val active = s.bars.count { it.done > 0 }
        val best = s.bars.filter { it.done > 0 }.maxByOrNull { it.done }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Metric(tr("Дней с делами"), if (active == 0) "—" else Ru.plural(active, Ru.DAYS), Modifier.weight(1f).fillMaxHeight(), TaktIcon.Bolt, Palette.yellow)
            Metric(tr("Лучший день"), best?.let { Ru.dayMonth(it.date) } ?: "—", Modifier.weight(1f).fillMaxHeight(), TaktIcon.Tick, Palette.lime)
        }
        val colors = Stats.byColor(data.events, s.start, s.end)
        if (colors.isNotEmpty()) ColorShare(colors)
        UsageCard(data.settings.usage, data.settings.countUsage, m.today.toEpochDays().toInt())
    }
}

/** The private usage numbers, all of them, with the switch that stops counting and clears them. */
@Composable
private fun UsageCard(u: app.takt.domain.model.Usage, on: Boolean, today: Int) {
    val m = LocalModel.current
    Card(padding = 16.dp) {
        CardTitle(tr("Как ты пользуешься Тактом"))
        if (on && u.days.isNotEmpty()) {
            fun ret(n: Int) = when (app.takt.logic.UsageLog.returned(u, n, today)) { true -> tr("да"); false -> tr("нет"); null -> "—" }
            val rows = listOfNotNull(
                tr("Дней с Тактом") to u.days.size.toString(),
                u.firstPlanSeconds?.let { tr("Первый план — через") to Ru.duration(maxOf(1, ((it + 59) / 60).toInt())) },
                tr("Фраз разобрано") to u.phrases.toString(),
                tr("Планов сохранено") to u.plansSaved.toString(),
                tr("Исправлений перед сохранением") to u.corrections.toString(),
                tr("Вопросов «утром или вечером?»") to u.timeQuestions.toString(),
                tr("Перестроек дня") to "${u.replansApplied} / ${u.replansShown}",
                tr("Отмен") to u.undos.toString(),
                tr("Ошибок микрофона") to u.voiceErrors.toString(),
                tr("Вернулся на 1-й / 7-й / 30-й день") to "${ret(1)} / ${ret(7)} / ${ret(30)}",
            )
            rows.forEach { (k, v) ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    BasicText(k, Modifier.weight(1f), style = TaktType.body)
                    BasicText(v, style = TaktType.bodyStrong)
                }
            }
        }
        SwitchRow(tr("Считать на этом устройстве"), on, { m.setCountUsage(it) }, flat = true,
            hint = tr("Только числа, без слов и дел. Никуда не отправляется: ни в iCloud, ни в копию, ни нам. Выключишь — числа сотрутся."))
    }
}

/** «Неделя одним взглядом»: the meetings and their decisions, open tasks, the biggest things done, the journal. */
@Composable
private fun Glance(p: app.takt.logic.Review.Period) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    Card(Modifier.smoothSize(), padding = 16.dp) {
        CardTitle(if (m.period == Stats.Period.Week) tr("Неделя одним взглядом") else tr("Месяц одним взглядом"))
        val facts = listOfNotNull(
            p.meetings.takeIf { it > 0 }?.let { Ru.plural(it, Ru.MEETINGS) + (if (p.meetingSeconds >= 60) " · " + app.takt.logic.Meetings.duration(p.meetingSeconds) else "") },
            p.done.size.takeIf { it > 0 }?.let { tr("сделано: {0}", Ru.plural(it, Ru.TASKS)) },
            p.notes.takeIf { it > 0 }?.let { Ru.plural(it, Ru.NOTES) + tr(" в дневнике") },
        )
        BasicText(facts.joinToString(" · "), style = TaktType.smallStrong.copy(color = c.ink2), modifier = Modifier.padding(horizontal = 4.dp))
        m.reviewStory?.takeIf { it.first == p.start }?.let { (_, text) ->
            BasicText(text, style = TaktType.bodyStrong, modifier = Modifier.padding(horizontal = 4.dp).appear(0, text))
        }
        if (p.decisions.isNotEmpty()) Section(tr("Решили")) {
            p.decisions.take(5).forEach { d -> Point(d.text, d.meeting) { m.openMeeting(d.eventId, "stats") } }
        }
        if (p.openTasks.isNotEmpty()) Section(tr("Ещё открыто")) {
            p.openTasks.take(4).forEach { d -> Point(d.text, d.meeting) { m.openMeeting(d.eventId, "stats") } }
            if (p.openTasks.size > 4) TextAction(tr("Все задачи · {0}", p.openTasks.size.toString()), { m.nav.push(Route.Meetings, "stats") })
        }
        if (p.done.isNotEmpty()) Section(tr("Главное из сделанного")) {
            p.done.take(4).forEach { e -> Point(e.title.ifBlank { tr("Без названия") }, Ru.dayMonth(e.date), null) }
        }
        if (m.meetingAiReady && m.reviewStory?.first != p.start) PrimaryButton(
            if (m.reviewWriting) tr("Пишу…") else tr("Пересказать коротко"), { m.writeReview(p) },
            style = ButtonStyle.White, icon = TaktIcon.Plan, enabled = !m.reviewWriting,
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        BasicText(title, style = TaktType.label.copy(color = LocalTaktColors.current.muted), modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        content()
    }
}

/** One line of the glance: a dot, the text and where it came from; with [onOpen], a tap opens it. */
@Composable
private fun Point(text: String, from: String, onOpen: (() -> Unit)?) {
    val c = LocalTaktColors.current
    val shape = RoundedCornerShape(Radius.inner)
    Row(
        Modifier.fillMaxWidth().clip(shape).then(if (onOpen != null) Modifier.tactile(shape, label = text, scale = 1f, onClick = onOpen) else Modifier)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.padding(top = 8.dp).size(6.dp).clip(CircleShape).background(c.accent))
        Column(Modifier.weight(1f)) {
            BasicText(text, style = TaktType.body)
            BasicText(from, style = TaktType.small.copy(color = c.muted), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        if (onOpen != null) Icon(TaktIcon.Right, c.muted, 18.dp, Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun Metric(label: String, value: String, modifier: Modifier, icon: TaktIcon? = null, tint: Color? = null) {
    Column(modifier.card().padding(16.dp).semantics(mergeDescendants = true) { }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null && tint != null) Box(Modifier.size(24.dp).clip(CircleShape).background(tint), contentAlignment = Alignment.Center) { Icon(icon, Palette.onPaint, 14.dp) }
            BasicText(label, style = TaktType.smallStrong)
        }
        BasicText(value, style = TaktType.h3)
    }
}

/** Where the time goes: one bar split by event colour, with the hours under it. */
@Composable
private fun ColorShare(parts: List<Pair<EventColor, Int>>) {
    val c = LocalTaktColors.current
    val total = parts.sumOf { it.second }.coerceAtLeast(1)
    val g = growIn(parts)
    Card(padding = 16.dp) {
        CardTitle(tr("Цвета недели").takeIf { m().period == Stats.Period.Week } ?: tr("Цвета месяца"))
        Row(
            Modifier.fillMaxWidth().height(18.dp).clip(CircleShape).background(c.sunken)
                .semantics { contentDescription = parts.joinToString { "${it.first.label}: ${Ru.duration(it.second)}" } },
        ) {
            parts.forEach { (col, min) ->
                Box(Modifier.weight((min.toFloat() / total * g).coerceAtLeast(0.001f)).fillMaxHeight().background(c.paint(col)).border(0.5.dp, c.hair))
            }
            if (g < 1f) Spacer(Modifier.weight(1f - g + 0.001f))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
            parts.forEach { (col, min) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Swatch(col, 14.dp)
                    BasicText(col.label + " · " + Ru.duration(min), style = TaktType.small)
                }
            }
        }
    }
}

@Composable
private fun m(): AppModel = LocalModel.current

@Composable
private fun Legend(fill: Color, line: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(fill).border(1.5.dp, line, RoundedCornerShape(4.dp)))
        BasicText(text, style = TaktType.small)
    }
}

/** Bars: total is a light fill with an outline, done is solid cobalt with diagonal hatching. */
@Composable
private fun Chart(s: Stats.Summary) {
    val c = LocalTaktColors.current
    val desc = s.bars.filter { it.total > 0 }.joinToString { tr("{0}: {1} из {2}", it.date.day, it.done, it.total) }
    val g = growIn(s.start to s.bars.size)
    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = tr("Диаграмма. {0}", desc) }) {
        Canvas(Modifier.fillMaxWidth().height(140.dp).padding(horizontal = 4.dp)) {
            val n = s.bars.size
            val slot = size.width / n
            val bw = (slot * 0.6f).coerceAtMost(28.dp.toPx())
            val r = CornerRadius(minOf(bw / 2, 8.dp.toPx()))
            s.bars.forEachIndexed { i, b ->
                val x = i * slot + (slot - bw) / 2
                val h = size.height * b.total / s.maxPerDay * g
                val dh = size.height * b.done / s.maxPerDay * g
                if (b.total > 0) {
                    drawRoundRect(c.chartFill, Offset(x, size.height - h), Size(bw, h), r)
                    drawRoundRect(c.chartLine, Offset(x, size.height - h), Size(bw, h), r, style = Stroke(1.5.dp.toPx()))
                } else drawRoundRect(c.line, Offset(x, size.height - 3.dp.toPx()), Size(bw, 3.dp.toPx()), CornerRadius(2f))
                if (dh > 0) {
                    drawRoundRect(c.accent, Offset(x, size.height - dh), Size(bw, dh), r)
                    clipRect(x, size.height - dh, x + bw, size.height) {
                        var k = -dh
                        while (k < bw) {
                            drawLine(Color.White.copy(alpha = 0.35f), Offset(x + k, size.height), Offset(x + k + dh, size.height - dh), 2.dp.toPx())
                            k += 7.dp.toPx()
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
            s.bars.forEachIndexed { i, b ->
                val show = s.bars.size <= 7 || i % 5 == 0 || i == s.bars.size - 1
                BasicText(
                    if (!show) "" else if (s.bars.size <= 7) Days.weekNames[i] else b.date.day.toString(),
                    style = TaktType.caption.copy(textAlign = TextAlign.Center), modifier = Modifier.weight(1f), maxLines = 1,
                )
            }
        }
    }
}

/** 16 Профиль. */
@Composable
fun ProfileScreen(modifier: Modifier = Modifier) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    var name by remember { mutableStateOf(data.settings.name) }
    ScreenColumn(modifier, reserveBottom = DockHeight, backdrop = true) {
        BasicText(tr("Ещё"), style = TaktType.title, modifier = Modifier.semantics { heading() })
        // Extras first, settings next, the subscription last: nothing here competes with the day.
        SectionTitle(tr("Инструменты"))
        val bg = data.settings.background
        ListGroup(rows = listOfNotNull(
            if (m.services.meeting != null || data.meetings.any { it.pieces.isNotEmpty() }) {
                {
                    val n = data.meetings.count { it.pieces.isNotEmpty() }
                    NavRow(
                        TaktIcon.Screen, Palette.fill(EventColor.Sky), Palette.deep(EventColor.Sky), tr("Встречи"),
                        if (n == 0) tr("Запись разговора → текст и задачи") else Ru.plural(n, Ru.RECORDINGS),
                        { m.nav.push(Route.Meetings, "meetings") }, Modifier.returnFocus("meetings"), grouped = true,
                    )
                }
            } else null,
            {
                NavRow(
                    TaktIcon.Book, Palette.fill(EventColor.Yellow), Palette.deep(EventColor.Yellow), tr("Дневник"),
                    tr("Как прошёл день — пара строк и настроение"), { m.openPage(m.today, "page") }, Modifier.returnFocus("page"), grouped = true,
                )
            },
            {
                NavRow(
                    TaktIcon.Chart, Palette.fill(EventColor.Lime), Palette.deep(EventColor.Lime), tr("Статистика"),
                    tr("Неделя и месяц"), { m.nav.push(Route.Stats, "stats") }, Modifier.returnFocus("stats"), grouped = true,
                )
            },
            {
                NavRow(
                    TaktIcon.Upload, Palette.fill(EventColor.Aqua), Palette.deep(EventColor.Aqua), tr("Поделиться днём"),
                    tr("Картинка с планом для друзей"), { m.nav.push(Route.Story, "story") }, Modifier.returnFocus("story"), grouped = true,
                )
            },
            {
                val days = m.tikDays(data)
                NavRow(
                    TaktIcon.Bolt, Palette.fill(EventColor.Orange), Palette.deep(EventColor.Orange), tr("Тик и награды"),
                    if (days > 0) Ru.plural(days, Ru.DAYS) + tr(" с делами") else tr("Костюмы за дни с делами"),
                    { m.nav.push(Route.Tik, "tik") }, Modifier.returnFocus("tik"), grouped = true,
                )
            },
        ))
        SectionTitle(tr("Настройки"))
        ListGroup(rows = listOfNotNull(
            if (m.server != null) {
                {
                    NavRow(
                        TaktIcon.Cloud, Palette.fill(EventColor.Sky), Palette.deep(EventColor.Sky), tr("Синхронизация"),
                        m.serverSummary(), { m.nav.push(Route.Cloud, "cloud") }, Modifier.returnFocus("cloud"), grouped = true,
                    )
                }
            } else null,
            if (m.services.systemCalendar != null || m.services.hasShortcuts || m.services.mcpCommand != null) {
                {
                    NavRow(
                        TaktIcon.Link, Palette.fill(EventColor.Aqua), Palette.deep(EventColor.Aqua), tr("Календари и подключения"),
                        tr("Чтобы дела не пересекались со встречами"), { m.nav.push(Route.Connect, "connect") }, Modifier.returnFocus("connect"), grouped = true,
                    )
                }
            } else null,
            if (m.services.sound != null || m.services.reminders != null) {
                {
                    NavRow(
                        TaktIcon.Time, Palette.fill(EventColor.Yellow), Palette.deep(EventColor.Yellow), tr("Напоминания и звуки"),
                        m.alertsSummary(data.settings), { m.nav.push(Route.Alerts, "alerts") }, Modifier.returnFocus("alerts"), grouped = true,
                    )
                }
            } else null,
            {
                NavRow(
                    TaktIcon.Palette, Palette.fill(EventColor.Pink), Palette.deep(EventColor.Pink), tr("Оформление"),
                    Backdrop.fromKey(bg)?.label ?: tr("Своё фото"), { m.openTheme("theme") }, Modifier.returnFocus("theme"), grouped = true,
                )
            },
            {
                NavRow(
                    TaktIcon.Plan, Palette.fill(EventColor.Lime), Palette.deep(EventColor.Lime), tr("ИИ и распознавание"),
                    m.smartSummary(data.settings), { m.nav.push(Route.Ai, "ai") }, Modifier.returnFocus("ai"), grouped = true,
                )
            },
            {
                NavRow(
                    TaktIcon.People, Palette.fill(EventColor.Orange), Palette.deep(EventColor.Orange), tr("Люди"),
                    if (data.people.isEmpty()) tr("Друзья и общие встречи") else Ru.plural(data.people.size, listOf("человек", "человека", "человек")),
                    { m.nav.push(Route.People, "people") }, Modifier.returnFocus("people"), grouped = true,
                )
            },
            {
                NavRow(TaktIcon.Swap, Palette.fill(EventColor.Sky), Palette.deep(EventColor.Sky), tr("Импорт и экспорт"), tr("Резервная копия и файл .ics"), { m.openTransfer("transfer") }, Modifier.returnFocus("transfer"), grouped = true)
            },
        ))
        val minutes = data.settings.defaultDurationMin
        // Text size and language first: the two settings someone who reads poorly or another language looks for.
        FormGroup(rows = listOfNotNull(
            {
                PickerRow(
                    tr("Размер текста"),
                    listOf("1.0" to tr("Как в системе"), "1.15" to tr("Крупнее"), "1.3" to tr("Самый крупный")),
                    when { data.settings.textScale >= 1.29f -> "1.3"; data.settings.textScale >= 1.14f -> "1.15"; else -> "1.0" },
                    { m.setTextScale(it.toFloat()) },
                )
            },
            {
                // Also named in English, so it can be found whichever language is on.
                PickerRow(
                    if (app.takt.domain.text.Lang.en) "Language" else tr("Язык") + " · Language",
                    listOf("auto" to tr("Как в системе"), "ru" to "Русский", "uk" to "Українська", "en" to "English"),
                    data.settings.language.takeIf { it in setOf("ru", "uk", "en") } ?: "auto",
                    { m.setLanguage(it) },
                )
            },
            {
                // Read in one language, speak in another (a Ukrainian interface, Russian dictation — or the other way).
                PickerRow(
                    tr("Язык диктовки"),
                    listOf("auto" to tr("Как интерфейс"), "ru" to "Русский", "uk" to "Українська", "en" to "English"),
                    data.settings.speechLanguage.takeIf { it in setOf("ru", "uk", "en") } ?: "auto",
                    { m.setSpeechLanguage(it) },
                )
            },
            {
                TaktTextField(name, { name = it; m.setName(it) }, tr("Имя"), Modifier.padding(vertical = 8.dp), surface = FieldSurface.Card, placeholder = tr("Как к тебе обращаться"), maxLength = 30)
            },
            {
                StepperRow(
                    tr("Длительность дела"), Ru.duration(minutes),
                    DurationSteps.down(minutes)?.let { v -> { m.setDefaultDuration(v.toString()) } },
                    DurationSteps.up(minutes)?.let { v -> { m.setDefaultDuration(v.toString()) } },
                )
            },
            m.lockLabel()?.let { label -> { SwitchRow(tr("Вход по {0}", label), data.settings.lockApp, { m.setLockApp(it) }, flat = true) } },
            if (m.services.cloud != null && !m.serverOn) {
                { SwitchRow("iCloud", data.settings.icloud, { m.setIcloud(it) }, flat = true, hint = m.cloudSummary()) }
            } else null,
        ))
        ListGroup(rows = listOf({
            NavRow(
                TaktIcon.Sticker, Palette.fill(EventColor.Pink), Palette.deep(EventColor.Pink), tr("Такт Плюс"),
                if (app.takt.logic.Plus.owns(m.plusOwned)) tr("Включён — спасибо!") else tr("Основное — бесплатно. Что даёт Плюс и сколько стоит"),
                { m.nav.push(Route.Plus, "plus") }, Modifier.returnFocus("plus"), grouped = true,
            )
        }))
        Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(TaktIcon.Lock, c.mutedBg, 18.dp)
            val inCloud = m.services.cloud != null && data.settings.icloud && m.cloudState is app.takt.logic.CloudSync.Outcome.Done
            Note(when {
                m.serverOn -> tr("Хранится на твоих устройствах и на сервере Такта — видно только тебе.")
                inCloud -> tr("Хранится на твоих устройствах и в твоём iCloud — больше нигде.")
                else -> tr("Всё хранится только на этом устройстве.")
            })
        }
    }
}

/** A small heading over a group of rows. */
@Composable
private fun SectionTitle(text: String) {
    BasicText(text, style = TaktType.h3, modifier = Modifier.padding(start = 4.dp, top = 4.dp).semantics { heading() })
}

/** 17 Перенос календаря. */
@Composable
fun TransferScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val (items, label) = remember(data, m.exportFrom, m.exportTo) { m.exportRange() }
    ScreenColumn {
        TopBar(tr("Импорт и экспорт"), m::back)
        Card(padding = 16.dp) {
            CardTitle(tr("Экспорт"))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TaktTextField(m.exportFrom, { m.exportFrom = it }, tr("С"), Modifier.weight(1f), surface = FieldSurface.Card, placeholder = tr("ДД.ММ.ГГГГ"), keyboardType = KeyboardType.Number, maxLength = 10)
                TaktTextField(m.exportTo, { m.exportTo = it }, tr("По"), Modifier.weight(1f), surface = FieldSurface.Card, placeholder = tr("ДД.ММ.ГГГГ"), keyboardType = KeyboardType.Number, maxLength = 10)
            }
            if (items == null) ErrorText(label) else Note(label, Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
            PrimaryButton(tr("Скачать .ics"), m::export, enabled = !items.isNullOrEmpty(), icon = TaktIcon.Download)
            Note(tr("Для Apple, Google и Outlook. Фото, наклейки и дела без времени остаются в Такте."), Modifier.padding(horizontal = 4.dp))
        }
        Card(padding = 16.dp) {
            CardTitle(tr("Импорт"))
            PrimaryButton(tr("Выбрать файл .ics"), m::pickIcs, style = ButtonStyle.White, icon = TaktIcon.Upload)
            ErrorText(m.transferError)
            m.importPreview?.let { p ->
                Note(m.importNote, Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
                p.events.take(6).forEach { e ->
                    Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BasicText(Ru.numeric(e.date) + " " + (e.startMinute?.let(Ru::time) ?: ""), style = TaktType.time.copy(color = c.muted))
                        BasicText(e.title, style = TaktType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (p.events.size > 6) Note(tr("И ещё {0}", p.events.size - 6), Modifier.padding(horizontal = 4.dp))
                if (p.events.isEmpty()) Note(tr("Новых событий нет — всё уже есть в календаре."), Modifier.padding(horizontal = 4.dp))
                else PrimaryButton(tr("Добавить ") + Ru.plural(p.events.size, Ru.EVENTS), m::acceptImport)
            }
            Note(tr("Разовый перенос, не синхронизация."), Modifier.padding(horizontal = 4.dp))
        }
        Card(padding = 16.dp) {
            CardTitle(tr("Резервная копия"))
            Note(tr("Все дела, дневник, люди, встречи и файлы в одном файле. Открывается в Такте на любом устройстве."), Modifier.padding(horizontal = 4.dp))
            PrimaryButton(tr("Сохранить копию"), m::saveBackup, enabled = !m.backupBusy, icon = TaktIcon.Download)
            PrimaryButton(tr("Восстановить из копии"), m::pickBackup, enabled = !m.backupBusy, style = ButtonStyle.White, icon = TaktIcon.Upload)
            ErrorText(m.backupError)
            m.backupPreview?.let { p ->
                Note(p.summary, Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
                Note(tr("Текущие данные заменятся копией. Отменить можно сразу после."), Modifier.padding(horizontal = 4.dp))
                PrimaryButton(tr("Заменить данные копией"), m::acceptBackup)
            }
            Note(tr("Файл не зашифрован — храни его там, где хранишь личное."), Modifier.padding(horizontal = 4.dp))
        }
    }
}
