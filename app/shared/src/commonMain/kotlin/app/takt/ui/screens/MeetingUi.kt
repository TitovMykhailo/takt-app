package app.takt.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.takt.domain.model.Attachment
import app.takt.domain.model.Meeting
import app.takt.domain.model.EventColor
import app.takt.domain.text.Ru
import app.takt.domain.text.tr
import app.takt.logic.Meetings
import app.takt.ui.art.*
import app.takt.ui.components.*
import app.takt.ui.nav.*
import app.takt.ui.theme.*

/**
 * «Запись встречи»: while recording only the clock, the wave, the words as they come and three buttons
 * (pause, stop, «важно»); afterwards the summary, the main points, the tasks (each can go to the calendar),
 * handwritten notes and the full transcript.
 */
@Composable
fun MeetingScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val mt = m.meeting(data) ?: return run { LaunchedEffect(Unit) { m.back() } }
    val e = data.events.firstOrNull { it.id == mt.eventId }
    val title = e?.title?.ifBlank { null } ?: tr("Встреча")
    if (m.recording) {
        Recording(mt, title)
        return
    }
    val audio = remember(mt, data) { if (m.canTranscribe) m.meetingAudio(mt, data) else emptyList() }
    // The sound stops when the meeting closes.
    DisposableEffect(mt.id) { onDispose { m.stopPlayback() } }
    val reading = m.transcribing
    val bottom: (@Composable () -> Unit)? = when {
        reading != null || mt.pieces.isNotEmpty() -> null
        audio.isNotEmpty() -> ({ PrimaryButton(tr("Расшифровать аудио"), m::retranscribe, icon = TaktIcon.Transcribe) })
        else -> ({ PrimaryButton(tr("Начать запись"), m::startRecording, icon = TaktIcon.Mic) })
    }
    ScreenColumn(bottom = bottom) {
        TopBar(title, m::back, trailing = if (mt.pieces.isNotEmpty() && reading == null) ({ IconButton(TaktIcon.Upload, tr("Поделиться итогами"), m::shareMeeting) }) else null)
        e?.let {
            BasicText(
                Ru.weekday(it.date) + ", " + Ru.dayMonth(it.date) + (it.startMinute?.let { s -> " · " + Ru.time(s) } ?: "") +
                    (if (mt.seconds > 0) " · " + Meetings.duration(mt.seconds) else ""),
                style = TaktType.smallStrong.copy(color = c.ink2), modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        m.recError?.let { ErrorText(it) }
        reading?.let { Reading(it) }
        if (mt.pieces.isEmpty()) {
            when {
                reading != null -> {}
                audio.isNotEmpty() -> EmptyState(tr("Текста пока нет"), tr("Он прочитается из записи прямо на устройстве"))
                else -> {
                    EmptyState(tr("Запиши встречу"), tr("Текст появляется по ходу, итоги и задачи — в конце"))
                    m.services.meeting?.takeIf { it.sendsAudioOffDevice }?.let { Note(tr("Речь распознаёт Apple: звук уходит на их сервер и не хранится."), Modifier.padding(horizontal = 4.dp), align = TextAlign.Center) }
                }
            }
            return@ScreenColumn
        }
        m.meetingFocus?.let { Moment(mt, it) }
        if (reading == null) {
            Summary(mt)
            Ask(mt)
        }
        HandNotes(mt)
        Transcript(mt)
        if (mt.audio.isNotEmpty() && reading == null && m.canPlay) Player(mt)
        else if (mt.audio.isNotEmpty()) NavRow(
            TaktIcon.Play, Palette.fill(EventColor.Sky), Palette.deep(EventColor.Sky), tr("Аудио"), Meetings.duration(mt.seconds),
            { m.openAttachment(Attachment.File(mt.audio, tr("Запись встречи") + ".m4a", mt.audioMime, mt.audioSize)) },
        )
        if (reading != null) return@ScreenColumn
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickAction(TaktIcon.Mic, tr("Дописать"), Modifier.weight(1f), m::startRecording)
            // Sharing is the button in the top bar; «again» only means something when an AI writes them.
            if (m.meetingAiReady && mt.summary?.summary?.isNotBlank() == true) QuickAction(TaktIcon.Plan, tr("Итоги заново"), Modifier.weight(1f), m::summarize)
        }
        if (audio.isNotEmpty()) TextAction(tr("Расшифровать заново"), m::retranscribe, Modifier.align(Alignment.CenterHorizontally), icon = TaktIcon.Transcribe)
        TextAction(tr("Удалить запись"), m::deleteMeeting, Modifier.align(Alignment.CenterHorizontally), color = c.danger, icon = TaktIcon.Trash)
    }
}

/** A sound file being read: a thin bar, the minutes and «Остановить». The text below grows as it comes. */
@Composable
private fun Reading(p: Pair<Int, Int>) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val (done, total) = p
    val target = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
    val f by animateFloatAsState(target, if (LocalTaktSettings.current.reduceMotion) snap() else tween(600, easing = FastOutSlowInEasing), label = "reading")
    Card(Modifier.appear(0, "reading")) {
        BasicText(tr("Расшифровываю аудио"), style = TaktType.bodyStrong)
        Box(
            Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(Radius.capsule)).background(c.sunken)
                .semantics { progressBarRangeInfo = ProgressBarRangeInfo(f, 0f..1f) },
        ) { Box(Modifier.fillMaxHeight().fillMaxWidth(f).clip(RoundedCornerShape(Radius.capsule)).background(c.accent)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Note(
                if (total > 0) tr("{0} из {1} · на устройстве", Meetings.clock(done), Meetings.clock(total)) else tr("Открываю файл…"),
                Modifier.weight(1f).padding(horizontal = 4.dp),
            )
            BasicText(tr("Остановить"), style = TaktType.smallStrong.copy(color = c.accentText),
                modifier = Modifier.clip(RoundedCornerShape(Radius.capsule)).tactile(RoundedCornerShape(Radius.capsule), label = tr("Остановить"), scale = 1f) { m.cancelTranscribe() }.padding(8.dp))
        }
    }
}

/** «Встречи»: every recording, newest first, with its first main point; a new one from the top. */
@Composable
fun MeetingsScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val list = remember(data) {
        data.meetings.filter { it.pieces.isNotEmpty() }.map { it to data.events.firstOrNull { e -> e.id == it.eventId } }
            .sortedWith(compareByDescending<Pair<Meeting, app.takt.domain.model.TaktEvent?>> { it.second?.date }.thenByDescending { it.second?.startMinute ?: 0 })
    }
    ScreenColumn(bottom = if (m.services.meeting != null) ({ PrimaryButton(tr("Новая запись"), { m.openMeeting(null, "meetings") }, icon = TaktIcon.Mic) }) else null) {
        TopBar(tr("Встречи"), m::back)
        if (list.isEmpty()) {
            EmptyState(tr("Записей пока нет"), tr("Текст появляется по ходу, итоги и задачи — в конце"))
            if (m.canTranscribe) TextAction(tr("Расшифровать аудиофайл"), m::importAudio, Modifier.align(Alignment.CenterHorizontally), icon = TaktIcon.Transcribe)
            return@ScreenColumn
        }
        val open = list.flatMap { (mt, e) -> mt.openActions.map { Triple(mt, e, it) } }
        // Tasks from every meeting that are not done yet: ticked here, they leave the list with a moment's delay.
        var shownOpen by remember { mutableStateOf(open) }
        LaunchedEffect(open) { if (open.size < shownOpen.size) kotlinx.coroutines.delay(700); shownOpen = open }
        if (shownOpen.isNotEmpty()) Card(Modifier.smoothSize(), padding = 16.dp, gap = 4.dp) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                CardTitle(tr("Открытые задачи"), Modifier.weight(1f))
                Tag(shownOpen.size.toString())
            }
            shownOpen.forEachIndexed { i, (mt, e, a) ->
                val now = data.meetings.firstOrNull { it.id == mt.id } ?: mt
                ActionRow(now, a, Modifier.appear(i, "open-actions"), under = e?.title?.ifBlank { null } ?: tr("Встреча")) { m.openMeeting(mt.eventId, "meetings") }
            }
        }
        Card {
            list.forEachIndexed { i, (mt, e) ->
                Column(
                    Modifier.fillMaxWidth().appear(i, "meetings").clip(RoundedCornerShape(Radius.inner))
                        .tactile(RoundedCornerShape(Radius.inner)) { m.openMeeting(mt.eventId, "meetings") }
                        .semantics(mergeDescendants = true) {}
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    BasicText(e?.title?.ifBlank { null } ?: tr("Встреча"), style = TaktType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicText(
                        listOfNotNull(e?.let { Ru.dayMonth(it.date) + (if (it.date.year != m.today.year) " " + it.date.year else "") }, Meetings.duration(mt.seconds).takeIf { mt.seconds > 0 },
                            mt.openActions.size.takeIf { it > 0 }?.let { Ru.plural(it, Ru.ACTIONS) }).joinToString(" · "),
                        style = TaktType.small.copy(color = c.muted),
                    )
                    val line = mt.summary?.takeaways?.firstOrNull() ?: mt.summary?.summary?.ifBlank { null } ?: mt.text
                    BasicText(line, style = TaktType.small.copy(color = c.ink2), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (m.canTranscribe) TextAction(tr("Расшифровать аудиофайл"), m::importAudio, Modifier.align(Alignment.CenterHorizontally), icon = TaktIcon.Transcribe)
    }
}

@Composable
private fun Recording(mt: Meeting, title: String) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    ScreenColumn(
        Modifier.cobalt(c),
        background = Color.Transparent,
        bottom = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundControl(if (m.recPaused) TaktIcon.Mic else TaktIcon.Stop, if (m.recPaused) tr("Продолжить") else tr("Пауза"), Modifier.weight(1f), m::pauseRecording, pause = !m.recPaused)
                PrimaryButton(tr("Готово"), m::stopRecording, Modifier.weight(1.4f), style = ButtonStyle.OnCobalt, icon = TaktIcon.Tick)
                RoundControl(TaktIcon.Bolt, tr("Важно"), Modifier.weight(1f), m::markMoment)
            }
        },
    ) {
        TopBar(title, m::back, style = IconStyle.OnCobalt, titleColor = Color.White)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RecDot(!m.recPaused)
            BasicText(
                Meetings.clock(m.recSeconds),
                style = TaktType.title.copy(color = Color.White, fontSize = 56.sp, lineHeight = 60.sp, textAlign = TextAlign.Center),
                modifier = Modifier.semantics { contentDescription = tr("Идёт запись, {0}", Meetings.duration(m.recSeconds)) },
            )
            Bars(m.recLevel, !m.recPaused, Modifier.fillMaxWidth().height(56.dp))
        }
        val recent = mt.pieces.takeLast(4)
        if (recent.isNotEmpty() || m.recPartial.isNotBlank()) Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.card)).background(Color.White.copy(alpha = 0.12f)).padding(16.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            recent.forEach { p ->
                Row(Modifier.appear(0, p.at), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BasicText(Meetings.clock(p.at), style = TaktType.small.copy(color = Color.White.copy(alpha = 0.6f)), modifier = Modifier.widthIn(min = 40.dp))
                    BasicText(p.text, style = TaktType.body.copy(color = Color.White), modifier = Modifier.weight(1f))
                }
            }
            if (m.recPartial.isNotBlank()) BasicText(m.recPartial, style = TaktType.body.copy(color = Color.White.copy(alpha = 0.7f)))
        } else BasicText(tr("Говорите — текст появится здесь"), style = TaktType.body.copy(color = Color.White.copy(alpha = 0.75f), textAlign = TextAlign.Center), modifier = Modifier.fillMaxWidth())
        if (m.liveNotes.isNotEmpty()) Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.card)).background(Color.White).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CardTitle(tr("Пока главное"))
            m.liveNotes.flatMap { it.takeaways }.takeLast(5).forEach { Bullet(it) }
        }
        if (mt.marks.isNotEmpty()) BasicText(
            tr("Важных моментов: {0}", mt.marks.size), style = TaktType.smallStrong.copy(color = Color.White.copy(alpha = 0.85f)),
            modifier = Modifier.fillMaxWidth(), )
        m.recError?.let { BasicText(it, style = TaktType.smallStrong.copy(color = Palette.lime)) }
    }
}

@Composable
private fun Summary(mt: Meeting) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val s = mt.summary
    if (m.summarizing || s == null) {
        Card(padding = 16.dp) {
            CardTitle(tr("Итоги"))
            Note(if (m.summarizing) tr("Подвожу итоги…") else tr("Итогов пока нет."), Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
            if (!m.summarizing) PrimaryButton(tr("Подвести итоги"), m::summarize, style = ButtonStyle.White)
        }
        return
    }
    if (s.summary.isNotBlank()) Card(Modifier.appear(0, s), padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardTitle(tr("Пересказ"), Modifier.weight(1f))
            if (s.source.isNotBlank()) Tag(s.source, bg = c.accentSoft, ink = c.accentText)
        }
        BasicText(s.summary, style = TaktType.body, modifier = Modifier.padding(horizontal = 4.dp))
    } else if (m.meetingAiReady) {
        // The AI is there (on the phone or in the cloud): one tap writes the retelling.
        NavRow(TaktIcon.Bolt, Palette.fill(EventColor.Lime), Palette.deep(EventColor.Lime), tr("Написать пересказ"), tr("ИИ перечитает всю встречу"), m::summarize)
    } else {
        NavRow(TaktIcon.Bolt, Palette.fill(EventColor.Lime), Palette.deep(EventColor.Lime), tr("Пересказ от ИИ"), tr("Скачай ИИ на телефон — без интернета"), { m.nav.push(Route.Ai, "ai") })
    }
    if (s.takeaways.isNotEmpty()) Card(Modifier.appear(1, s), padding = 16.dp) {
        CardTitle(tr("Главное"))
        s.takeaways.forEach { Bullet(it, dark = true) }
    }
    if (s.actions.isNotEmpty()) Card(Modifier.appear(2, s), padding = 16.dp, gap = 4.dp) {
        CardTitle(tr("Задачи"), Modifier.padding(bottom = 8.dp))
        s.actions.forEach { a -> ActionRow(mt, a) }
    }
}

/** A task of a meeting: a circle to tick it off, its text (struck through when done), and «в календарь». */
@Composable
private fun ActionRow(mt: Meeting, a: String, modifier: Modifier = Modifier, under: String? = null, onOpen: (() -> Unit)? = null) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val done = a in mt.doneActions
    val ink by animateColorAsState(if (done) c.muted else c.ink, if (LocalTaktSettings.current.reduceMotion) snap() else tween(300), label = "action")
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DoneCircle(done, gray = false, title = a, onToggle = { m.toggleAction(mt.id, a) })
        Column(
            Modifier.weight(1f).then(if (onOpen != null) Modifier.clip(RoundedCornerShape(Radius.inner)).tactile(RoundedCornerShape(Radius.inner), label = tr("Открыть встречу"), scale = 1f, onClick = onOpen) else Modifier)
                .padding(vertical = 4.dp, horizontal = 4.dp),
        ) {
            BasicText(a, style = TaktType.body.copy(color = ink, textDecoration = if (done) androidx.compose.ui.text.style.TextDecoration.LineThrough else null))
            under?.let { BasicText(it, style = TaktType.small.copy(color = c.muted), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        if (!done) IconButton(TaktIcon.Calendar, tr("В календарь: {0}", a), { m.actionToCalendar(a) }, style = IconStyle.Plain, tint = c.accentText)
    }
}

/** The place a search result points to: the sentence and its neighbours, with the time. */
@Composable
private fun Moment(mt: Meeting, at: Int) {
    val m = LocalModel.current
    val i = mt.pieces.indexOfFirst { it.at >= at }.let { if (it < 0) mt.pieces.lastIndex else it }
    if (i < 0) return
    Card(Modifier.appear(0, at), padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardTitle(tr("Момент {0}", Meetings.clock(mt.pieces[i].at)), Modifier.weight(1f))
            IconButton(TaktIcon.Close, tr("Закрыть"), { m.meetingFocus = null }, style = IconStyle.Plain)
        }
        mt.pieces.subList((i - 1).coerceAtLeast(0), (i + 2).coerceAtMost(mt.pieces.size)).forEach { Line(it, it.at == mt.pieces[i].at) }
    }
}

/** «Спросить о встрече»: the sentences with the answer at once, and a short answer when an AI is there. */
@Composable
private fun Ask(mt: Meeting) {
    val m = LocalModel.current
    var q by remember(mt.id) { mutableStateOf(m.meetingAnswer?.question ?: "") }
    val a = m.meetingAnswer
    Card(Modifier.smoothSize(), padding = 16.dp) {
        CardTitle(tr("Спросить о встрече"))
        TaktTextField(
            q, { q = it }, null, surface = FieldSurface.Card, placeholder = tr("Что решили про сроки?"), accessibleLabel = tr("Вопрос о встрече"),
            keyboardActions = KeyboardActions(onDone = { m.askMeeting(q) }, onSearch = { m.askMeeting(q) }), maxLength = 200,
        )
        if (q.isNotBlank() && a?.question != q.trim()) PrimaryButton(tr("Найти ответ"), { m.askMeeting(q) }, style = ButtonStyle.White, icon = TaktIcon.Search)
        if (a != null && a.question == q.trim()) Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                m.asking -> Note(tr("Думаю…"), Modifier.padding(horizontal = 4.dp))
                a.text.isNotBlank() -> BasicText(a.text, style = TaktType.bodyStrong, modifier = Modifier.padding(horizontal = 4.dp).appear(0, a.text))
                a.quotes.isEmpty() -> Note(tr("Об этом в записи ничего нет."), Modifier.padding(horizontal = 4.dp))
            }
            a.quotes.forEachIndexed { i, p -> Line(p, false, Modifier.appear(i + 1, a.question + a.text)) }
        }
    }
}

/**
 * One piece of the transcript. Where the sound can play, a tap plays it from this second; the piece being heard
 * is tinted with the accent (a marked one keeps its yellow).
 */
@Composable
private fun Line(p: app.takt.domain.model.MeetingPiece, marked: Boolean, modifier: Modifier = Modifier, now: Boolean = false) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val canPlay = m.canPlay && m.meeting()?.audio?.isNotEmpty() == true
    val tint by animateColorAsState(
        when { now -> c.accent.copy(alpha = 0.12f); marked -> Palette.fill(EventColor.Yellow).copy(alpha = 0.45f); else -> Color.Transparent },
        if (LocalTaktSettings.current.reduceMotion) snap() else tween(350), label = "line",
    )
    val shape = RoundedCornerShape(Radius.inner)
    Row(
        modifier.fillMaxWidth().clip(shape).background(tint)
            .then(if (canPlay) Modifier.tactile(shape, label = tr("Слушать с {0}", Meetings.clock(p.at)), scale = 1f) { m.playMeeting(p.at.toDouble()) } else Modifier)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BasicText(Meetings.clock(p.at), style = TaktType.small.copy(color = if (now) c.accentText else c.muted), modifier = Modifier.widthIn(min = 40.dp))
        BasicText(p.text, style = TaktType.body, modifier = Modifier.weight(1f))
    }
}

/** The piece heard now: the last one that started before the player's second. */
@Composable
private fun heard(mt: Meeting): Int? {
    val m = LocalModel.current
    if (!m.playing && m.playAt <= 0.0) return null
    val at = m.playAt
    return mt.pieces.indexOfLast { it.at <= at + 0.5 }.takeIf { it >= 0 }?.let { mt.pieces[it].at }
}

/** «Аудио»: play and pause, a line to move along, the time, and the speed in one button. */
@Composable
private fun Player(mt: Meeting) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val total = if (m.playTotal > 0) m.playTotal else mt.seconds.toDouble()
    val f = if (total > 0) (m.playAt / total).toFloat().coerceIn(0f, 1f) else 0f
    Card(padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconButton(if (m.playing) TaktIcon.Pause else TaktIcon.Play, if (m.playing) tr("Пауза") else tr("Слушать"), m::togglePlayback, style = IconStyle.Accent)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                var width by remember { mutableStateOf(1) }
                Box(
                    Modifier.fillMaxWidth().height(28.dp).onSizeChanged { width = it.width.coerceAtLeast(1) }
                        .pointerInput(total) { detectTapGestures { o -> if (total > 0) m.playMeeting(total * (o.x / width).coerceIn(0f, 1f)) } }
                        .semantics {
                            progressBarRangeInfo = ProgressBarRangeInfo(f, 0f..1f)
                            contentDescription = tr("Аудио")
                        },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(Radius.capsule)).background(c.sunken)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(f).background(c.accent))
                    }
                    Box(Modifier.fillMaxWidth(f).padding(end = 0.dp), contentAlignment = Alignment.CenterEnd) {
                        Box(Modifier.size(12.dp).clip(CircleShape).background(c.accent))
                    }
                }
                Row {
                    BasicText(Meetings.clock(m.playAt.toInt()), style = TaktType.small.copy(color = c.muted), modifier = Modifier.weight(1f))
                    BasicText(Meetings.clock(total.toInt()), style = TaktType.small.copy(color = c.muted))
                }
            }
            val rate = when (m.playRate) { 1.5f -> "1,5×"; 2f -> "2×"; else -> "1×" }.let { if (app.takt.domain.text.Lang.en) it.replace(',', '.') else it }
            BasicText(
                rate, style = TaktType.smallStrong.copy(color = c.accentText),
                modifier = Modifier.clip(RoundedCornerShape(Radius.capsule)).background(c.sunken)
                    .tactile(RoundedCornerShape(Radius.capsule), label = tr("Скорость {0}", rate)) { m.cyclePlayRate() }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun HandNotes(mt: Meeting) {
    val m = LocalModel.current
    val pencil = m.services.pencil?.takeIf { it.available() }
    if (mt.handNotes.isBlank() && pencil == null) return
    Card(padding = 16.dp) {
        CardTitle(tr("Заметки от руки"))
        if (mt.handNotes.isNotBlank()) {
            var text by remember(mt.id) { mutableStateOf(mt.handNotes) }
            TaktTextField(text, { text = it; m.setHandNotes(it) }, tr("Текст"), surface = FieldSurface.Card, singleLine = false, minLines = 3, maxLength = 20_000)
        }
        if (pencil != null) PrimaryButton(tr("Написать Apple Pencil"), { m.writeByHand(mt.eventId) }, style = ButtonStyle.White, icon = TaktIcon.Pencil)
    }
}

@Composable
private fun Transcript(mt: Meeting) {
    val c = LocalTaktColors.current
    var open by remember(mt.id) { mutableStateOf(false) }
    Card(Modifier.smoothSize(), padding = 16.dp) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.inner)).tactile(RoundedCornerShape(Radius.inner), label = if (open) tr("Свернуть") else tr("Развернуть")) { open = !open }
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CardTitle(tr("Расшифровка"), Modifier.weight(1f))
            Tag(Ru.plural(mt.pieces.size, Ru.PIECES))
            Icon(if (open) TaktIcon.Down else TaktIcon.Right, c.muted, 20.dp)
        }
        val now = heard(mt)
        // While listening, the closed transcript shows the piece being heard and the next one.
        val shown = when {
            open -> mt.pieces
            now != null -> mt.pieces.indexOfFirst { it.at == now }.let { i -> mt.pieces.subList(i, (i + 2).coerceAtMost(mt.pieces.size)) }
            else -> mt.pieces.take(2)
        }
        shown.forEach { p -> Line(p, mt.marks.any { it in (p.at - 20)..(p.at + 70) }, now = p.at == now) }
        if (!open && mt.pieces.size > shown.size) Note(tr("…ещё {0}", mt.pieces.size - shown.size), Modifier.padding(horizontal = 4.dp))
    }
}

@Composable
private fun Bullet(text: String, dark: Boolean = true) {
    val c = LocalTaktColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
        Box(Modifier.padding(top = 9.dp).size(6.dp).clip(CircleShape).background(c.accent))
        BasicText(text, style = TaktType.body.copy(color = if (dark) c.ink else Color.White), modifier = Modifier.weight(1f))
    }
}

@Composable
private fun RecDot(on: Boolean) {
    val reduce = LocalTaktSettings.current.reduceMotion
    val a = if (on && !reduce) rememberInfiniteTransition().animateFloat(1f, 0.25f, infiniteRepeatable(tween(900), RepeatMode.Reverse)).value else 1f
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(10.dp).alpha(if (on) a else 0.5f).clip(CircleShape).background(if (on) Color(0xFFFF6B6B) else Color.White))
        BasicText(if (on) tr("Запись") else tr("Пауза"), style = TaktType.smallStrong.copy(color = Color.White))
    }
}

/** The last few seconds of loudness as bars, newest on the right. */
@Composable
private fun Bars(level: Float, on: Boolean, modifier: Modifier) {
    val history = remember { mutableStateListOf<Float>().apply { repeat(32) { add(0.05f) } } }
    LaunchedEffect(level, on) { history.removeAt(0); history.add(if (on) level.coerceIn(0.05f, 1f) else 0.05f) }
    Row(modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        history.forEach { v ->
            Box(Modifier.weight(1f).fillMaxHeight(v).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.35f + 0.6f * v)))
        }
    }
}

@Composable
private fun RoundControl(icon: TaktIcon, label: String, modifier: Modifier, onClick: () -> Unit, pause: Boolean = false) {
    Column(
        modifier.clip(RoundedCornerShape(Radius.card)).tactile(RoundedCornerShape(Radius.card), label = label, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = label }.padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            if (pause) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { repeat(2) { Box(Modifier.size(5.dp, 18.dp).clip(RoundedCornerShape(2.dp)).background(Color.White)) } }
            else Icon(icon, Color.White, 22.dp)
        }
        BasicText(label, style = TaktType.caption.copy(color = Color.White, textAlign = TextAlign.Center), maxLines = 1)
    }
}
