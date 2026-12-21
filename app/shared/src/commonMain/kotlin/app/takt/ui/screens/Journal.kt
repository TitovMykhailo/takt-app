package app.takt.ui.screens

import app.takt.domain.text.tr

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.takt.domain.contracts.Availability
import app.takt.domain.model.EventColor
import app.takt.domain.text.Ru
import app.takt.domain.time.Days
import app.takt.ui.art.Icon
import app.takt.ui.art.TaktIcon
import app.takt.ui.art.Tik
import app.takt.ui.components.*
import app.takt.ui.theme.*

/** Mood scale of the journal, 1..5. */
internal val MOODS: List<String> get() = listOf(tr("Тяжело"), tr("Так себе"), tr("Нормально"), tr("Хорошо"), tr("Отлично"))

/**
 * «Страница дня»: a notebook page bound to the calendar. The plans of the day are already written on it;
 * the person adds how it felt, a few lines (or says them) and photos. Dotted paper, polaroid photos.
 */
@Composable
fun PageScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val d = m.pageDay
    val page = m.page(d, data)
    val events = m.eventsOn(d, data.events)
    DisposableEffect(Unit) { onDispose { m.stopPageMic() } }
    ScreenColumn {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(TaktIcon.Back, tr("Назад"), m::back)
            BasicText(tr("Страница дня"), style = TaktType.h3, modifier = Modifier.weight(1f).semantics { heading() })
            IconButton(TaktIcon.Left, tr("Предыдущий день"), { m.stopPageMic(); m.pageDay = Days.shift(d, -1) })
            IconButton(TaktIcon.Right, tr("Следующий день"), { m.stopPageMic(); m.pageDay = Days.shift(d, 1) }, enabled = d < m.today)
        }
        Column(
            Modifier.fillMaxWidth().card().dotted(c.line.copy(alpha = 0.9f)).padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    BasicText(Ru.weekday(d) + if (d == m.today) tr(" · сегодня") else "", style = TaktType.label.copy(color = c.muted))
                    BasicText(Ru.dayMonth(d), style = TaktType.title)
                }
                Tik(Modifier.size(56.dp).bob(3f), face = true)
            }
            MoodRow(page.mood) { m.setMood(d, it) }
            DayList(events)
            PageText(m, d, page.text)
            Photos(page.photos, onAdd = m::addPagePhotos, onRemove = { m.removePagePhoto(d, it) })
            ErrorText(m.pageError)
        }
        Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(TaktIcon.Lock, c.mutedBg, 18.dp)
            Note(tr("Страницы видишь только ты: они лежат на этом устройстве."))
        }
    }
}

/** Faint dot grid, as in a bullet journal. */
private fun Modifier.dotted(dot: Color): Modifier = drawBehind {
    val step = 22.dp.toPx()
    val r = 1.1.dp.toPx()
    var y = step
    while (y < size.height) {
        var x = step
        while (x < size.width) { drawCircle(dot, r, Offset(x, y)); x += step }
        y += step
    }
}

@Composable
private fun MoodRow(mood: Int?, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BasicText(mood?.let { tr("Настроение: ") + MOODS[it - 1].lowercase() } ?: tr("Как прошёл день?"), style = TaktType.bodyStrong,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (level in 1..5) {
                val on = mood == level
                val scale by animateFloatAsState(if (on) 1.18f else 1f, if (app.takt.ui.theme.LocalTaktSettings.current.reduceMotion) snap() else spring(dampingRatio = 0.45f, stiffness = 500f), label = "mood")
                Box(
                    Modifier.size(52.dp).graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (mood == null || on) 1f else 0.42f }
                        .clip(CircleShape)
                        .selectable(on, role = Role.RadioButton) { onPick(level) }
                        .semantics { contentDescription = MOODS[level - 1] },
                    contentAlignment = Alignment.Center,
                ) { MoodFace(level, Modifier.size(44.dp)) }
            }
        }
    }
}

/** A small drawn face: colour and smile go from grey and sad (1) to warm and happy (5). */
@Composable
fun MoodFace(level: Int, modifier: Modifier = Modifier) {
    val fill = listOf(Color(0xFFB8C4D6), Color(0xFF9ED9E0), Palette.fill(EventColor.Yellow), Palette.fill(EventColor.Lime), Color(0xFFFFB27A))[level - 1]
    val ink = Color(0xFF1E293B)
    Canvas(modifier.clearAndSetSemantics { }) {
        val w = size.width
        drawCircle(fill)
        drawCircle(ink.copy(alpha = 0.12f), style = Stroke(1.5.dp.toPx()))
        val eyeY = w * 0.40f
        drawCircle(ink, w * 0.055f, Offset(w * 0.36f, eyeY))
        drawCircle(ink, w * 0.055f, Offset(w * 0.64f, eyeY))
        // Mouth: an arc whose curve follows the mood.
        val curve = (level - 3) / 2f // −1 … 1
        val mw = w * 0.36f
        val top = w * 0.62f - curve * w * 0.06f
        val h = (kotlin.math.abs(curve) * w * 0.16f).coerceAtLeast(1f)
        val stroke = Stroke(w * 0.06f, cap = StrokeCap.Round)
        if (level == 3) drawLine(ink, Offset(w / 2 - mw / 2, w * 0.64f), Offset(w / 2 + mw / 2, w * 0.64f), w * 0.06f, StrokeCap.Round)
        else drawArc(ink, if (curve > 0) 20f else 200f, 140f, false, Offset(w / 2 - mw / 2, if (curve > 0) top - h else top), Size(mw, h * 2), style = stroke)
        if (level == 5) {
            drawCircle(Color(0xFFFF7A9A).copy(alpha = 0.45f), w * 0.07f, Offset(w * 0.24f, w * 0.58f))
            drawCircle(Color(0xFFFF7A9A).copy(alpha = 0.45f), w * 0.07f, Offset(w * 0.76f, w * 0.58f))
        }
    }
}

/** The calendar already wrote the plans of the day: colour dot, title, time, done. */
@Composable
private fun DayList(events: List<app.takt.domain.model.TaktEvent>) {
    val c = LocalTaktColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BasicText(tr("В планах было"), style = TaktType.bodyStrong)
        if (events.isEmpty()) BasicText(tr("Свободный день"), style = TaktType.body.copy(color = c.muted))
        events.forEach { e ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(if (e.color == EventColor.Gray) c.markLine else Palette.fill(e.color)))
                BasicText(
                    e.title, style = TaktType.body.copy(color = if (e.done) c.muted else c.ink, textDecoration = if (e.done) TextDecoration.LineThrough else null),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                e.startMinute?.let { BasicText(Ru.time(it), style = TaktType.time.copy(color = c.muted)) }
                if (e.done) Icon(TaktIcon.Tick, c.accentText, 18.dp)
            }
        }
    }
}

@Composable
private fun PageText(m: AppModel, d: kotlinx.datetime.LocalDate, saved: String) {
    val c = LocalTaktColors.current
    // Local text while typing; dictation (which writes to storage) re-seeds it.
    var text by remember(d, m.pageDictations) { mutableStateOf(saved) }
    val av = remember { m.services.speech.availability() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(tr("Запомнилось"), style = TaktType.bodyStrong, modifier = Modifier.weight(1f))
            if (av !is Availability.Unavailable) IconButton(
                if (m.pageListening) TaktIcon.Stop else TaktIcon.Mic, if (m.pageListening) tr("Остановить") else tr("Сказать голосом"), m::togglePageMic,
                style = if (m.pageListening) IconStyle.Accent else IconStyle.Card, selected = m.pageListening,
            )
        }
        TaktTextField(
            text, { text = it; m.setPageText(d, it) }, null,
            placeholder = tr("Что было хорошего? Можно сказать голосом"), singleLine = false, minLines = 4,
            surface = FieldSurface.Card, accessibleLabel = tr("Запомнилось"), maxLength = 4000,
        )
        if (m.pageListening) BasicText(m.pageHeard.ifBlank { tr("Слушаю…") }, style = TaktType.body.copy(color = c.accentText),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

/** Photos as slightly turned polaroids; the last cell adds more. */
@Composable
private fun Photos(ids: List<String>, onAdd: () -> Unit, onRemove: (String) -> Unit) {
    val c = LocalTaktColors.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BasicText(tr("Фото дня"), style = TaktType.bodyStrong)
        val cells = ids.map { it as String? } + if (ids.size < 6) listOf(null) else emptyList()
        cells.chunked(3).forEachIndexed { row, chunk ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                chunk.forEachIndexed { i, id ->
                    val tilt = listOf(-3f, 2f, -1.5f, 2.5f, -2f, 1f)[(row * 3 + i) % 6]
                    if (id == null) {
                        Box(
                            Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(Radius.inner))
                                .border(1.5.dp, c.markLine, RoundedCornerShape(Radius.inner)).background(c.sunken.copy(alpha = 0.6f))
                                .tactile(RoundedCornerShape(Radius.inner), onClick = onAdd).semantics { contentDescription = tr("Добавить фото") },
                            contentAlignment = Alignment.Center,
                        ) { Icon(TaktIcon.Plus, c.muted, 26.dp) }
                    } else {
                        val img = rememberBlobImage(id)
                        Box(
                            Modifier.weight(1f).aspectRatio(0.86f).rotate(tilt).card(8.dp, Color.White).padding(5.dp).padding(bottom = 12.dp)
                                .tactile(RoundedCornerShape(8.dp), onClick = { onRemove(id) }).semantics { contentDescription = tr("Фото дня. Нажми, чтобы убрать") },
                        ) {
                            if (img != null) Image(img, null, Modifier.fillMaxSize().clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop)
                            else Box(Modifier.fillMaxSize().clip(RoundedCornerShape(4.dp)).background(c.sunken))
                        }
                    }
                }
                repeat(3 - chunk.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** On the day screen in the evening: «Как прошёл день?» with five faces right there. */
@Composable
fun PageNudge(onOpen: () -> Unit, onMood: (Int) -> Unit) {
    val c = LocalTaktColors.current
    Column(
        Modifier.fillMaxWidth().card().tactile(RoundedCornerShape(Radius.card), onClick = onOpen).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(TaktIcon.Book, c.accentText, 20.dp)
            BasicText(tr("Как прошёл день?"), style = TaktType.bodyStrong, modifier = Modifier.weight(1f))
            Icon(TaktIcon.Right, c.hint, 18.dp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (level in 1..5) Box(
                Modifier.size(48.dp).clip(CircleShape).tactile(CircleShape, onClick = { onMood(level) }).semantics { contentDescription = MOODS[level - 1] },
                contentAlignment = Alignment.Center,
            ) { MoodFace(level, Modifier.size(40.dp)) }
        }
    }
}

/** A filled page on the day screen: the mood face and the first line. */
@Composable
fun PageSummary(page: app.takt.domain.model.DayPage, onOpen: () -> Unit) {
    val c = LocalTaktColors.current
    Row(
        Modifier.fillMaxWidth().card().tactile(RoundedCornerShape(Radius.card), onClick = onOpen).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (page.mood != null) MoodFace(page.mood, Modifier.size(40.dp)) else Icon(TaktIcon.Book, c.accentText, 24.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(tr("Страница дня"), style = TaktType.bodyStrong)
            val line = page.text.lineSequence().firstOrNull { it.isNotBlank() }
            BasicText(
                line ?: listOfNotNull(page.mood?.let { MOODS[it - 1] }, if (page.photos.isNotEmpty()) Ru.plural(page.photos.size, listOf("фото", "фото", "фото")) else null).joinToString(" · "),
                style = TaktType.small.copy(color = c.muted), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(TaktIcon.Right, c.hint, 18.dp)
    }
}
