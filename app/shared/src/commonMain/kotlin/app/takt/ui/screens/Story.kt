package app.takt.ui.screens

import app.takt.domain.text.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.takt.domain.model.EventColor
import app.takt.domain.model.TaktEvent
import app.takt.domain.text.Ru
import app.takt.ui.art.Icon
import app.takt.ui.art.TaktIcon
import app.takt.ui.art.Tik
import app.takt.ui.art.icon
import app.takt.ui.components.*
import app.takt.ui.theme.*
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

/** Backgrounds of the story picture: name, top and bottom of the gradient, light text or dark. */
internal data class StoryLook(private val ru: String, val top: Color, val bottom: Color, val light: Boolean) {
    val name: String get() = tr(ru)
}

internal val STORY_LOOKS = listOf(
    StoryLook("Кобальт", Color(0xFF5B61F0), Color(0xFF3238B8), light = true),
    StoryLook("Закат", Color(0xFFFFB27A), Color(0xFFFF7FB8), light = false),
    StoryLook("Мята", Color(0xFFC9F27E), Color(0xFF7FDCD2), light = false),
    StoryLook("Ночь", Color(0xFF1E2340), Color(0xFF0E1124), light = true),
)

/**
 * «Мой день» для сторис: a 9:16 picture of the day — coloured tiles, the progress and Tik — to share as an image.
 * Titles can be hidden: then only colours, pictograms and times leave the phone.
 */
@Composable
fun StoryScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val day = m.day
    val events = m.eventsOn(day, data.events)
    val mood = m.page(day, data).mood
    var look by remember { mutableStateOf(0) }
    var hide by remember { mutableStateOf(false) }
    val layer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    ScreenColumn {
        TopBar(tr("Поделиться днём"), m::back)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(
                Modifier.widthIn(max = 340.dp).fillMaxWidth().aspectRatio(9f / 16f)
                    .clip(RoundedCornerShape(Radius.card))
                    .drawWithContent {
                        layer.record { this@drawWithContent.drawContent() }
                        drawLayer(layer)
                    }
                    .semantics { contentDescription = tr("Картинка дня: {0}, {1}", Ru.dayMonth(day), Ru.plural(events.size)) },
            ) { StoryCard(day, events, mood, STORY_LOOKS[look], hide) }
        }
        Card(padding = 16.dp) {
            CardTitle(tr("Фон"))
            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                STORY_LOOKS.forEachIndexed { i, l ->
                    val on = i == look
                    Box(
                        Modifier.size(48.dp).clip(CircleShape)
                            .background(Brush.verticalGradient(listOf(l.top, l.bottom)))
                            .border(if (on) 3.dp else 1.dp, if (on) c.accent else c.hair, CircleShape)
                            .selectable(on, role = Role.RadioButton) { look = i }
                            .semantics { contentDescription = l.name },
                        contentAlignment = Alignment.Center,
                    ) { if (on) Icon(TaktIcon.Tick, if (l.light) Color.White else Palette.onPaint, 20.dp, strokeWidth = 2.6f) }
                }
            }
            SwitchRow(tr("Скрыть названия"), hide, { hide = it }, flat = true, hint = tr("Только цвета, значки и время"))
        }
        PrimaryButton(tr("Поделиться"), {
            scope.launch {
                val png = app.takt.platform.encodePng(layer.toImageBitmap())
                m.shareStory(day, png)
            }
        }, icon = TaktIcon.Upload)
    }
}

/** The picture itself. Sized by its box; everything inside scales with the width. */
@Composable
internal fun StoryCard(day: LocalDate, events: List<TaktEvent>, mood: Int?, look: StoryLook, hide: Boolean) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(look.top, look.bottom)))) {
        val u = maxWidth.value / 340f
        val ink = if (look.light) Color.White else Palette.onPaint
        val ink2 = if (look.light) Color.White.copy(alpha = 0.78f) else Palette.onPaint2
        val done = events.count { it.done }
        val shown = events.sortedWith(compareBy({ it.startMinute ?: 1500 }, { it.title })).take(6)
        Column(Modifier.fillMaxSize().padding(horizontal = (20 * u).dp, vertical = (24 * u).dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicText(Ru.weekday(day), style = TaktType.smallStrong.copy(color = ink2, fontSize = (15 * u).sp, lineHeight = (18 * u).sp), modifier = Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy((6 * u).dp)) {
                    Box(Modifier.size((8 * u).dp).clip(CircleShape).background(ink))
                    BasicText(tr("Такт"), style = TaktType.smallStrong.copy(color = ink, fontSize = (15 * u).sp))
                }
            }
            BasicText(Ru.dayMonth(day), style = TaktType.title.copy(color = ink, fontSize = (34 * u).sp, lineHeight = (38 * u).sp))
            BasicText(tr("Мой день"), style = TaktType.h3.copy(color = ink2, fontSize = (17 * u).sp, lineHeight = (22 * u).sp))
            Spacer(Modifier.height((16 * u).dp))
            Column(verticalArrangement = Arrangement.spacedBy((8 * u).dp)) {
                shown.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy((8 * u).dp)) {
                        pair.forEach { e -> MiniTile(e, hide, u, Modifier.weight(1f)) }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (events.size > shown.size) {
                    BasicText(tr("и ещё {0}", Ru.plural(events.size - shown.size)), style = TaktType.smallStrong.copy(color = ink2, fontSize = (14 * u).sp), modifier = Modifier.padding(start = (4 * u).dp))
                }
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy((8 * u).dp)) {
                    if (mood != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy((8 * u).dp)) {
                        MoodFace(mood, Modifier.size((28 * u).dp))
                        BasicText(MOODS[mood - 1], style = TaktType.smallStrong.copy(color = ink, fontSize = (15 * u).sp))
                    }
                    if (events.isNotEmpty()) {
                        BasicText(
                            if (done == events.size) tr("Всё сделано!") else tr("{0} из {1} готово", done, events.size),
                            style = TaktType.h3.copy(color = ink, fontSize = (20 * u).sp, lineHeight = (24 * u).sp),
                        )
                        Box(Modifier.fillMaxWidth(0.9f).height((10 * u).dp).clip(CircleShape).background(ink.copy(alpha = 0.22f))) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(done.toFloat() / events.size).clip(CircleShape).background(if (done == events.size) Palette.lime else ink))
                        }
                    } else {
                        BasicText(tr("Свободный день"), style = TaktType.h3.copy(color = ink, fontSize = (20 * u).sp))
                    }
                }
                Tik(Modifier.width((104 * u).dp).aspectRatio(330f / 316f))
            }
        }
    }
}

@Composable
private fun MiniTile(e: TaktEvent, hide: Boolean, u: Float, modifier: Modifier) {
    val fill = if (e.color == EventColor.Gray) Color.White else Palette.fill(e.color)
    val deep = Palette.deep(e.color)
    Column(
        modifier.clip(RoundedCornerShape((18 * u).dp)).background(fill).padding((10 * u).dp).heightIn(min = (if (hide) 62 * u else 82 * u).dp)
            .clearAndSetSemantics { },
        verticalArrangement = Arrangement.spacedBy((6 * u).dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size((30 * u).dp).clip(RoundedCornerShape((9 * u).dp)).background(Color.White.copy(alpha = 0.82f)), contentAlignment = Alignment.Center) {
                Icon(e.symbol.icon(), deep, (17 * u).dp)
            }
            Spacer(Modifier.weight(1f))
            if (e.done) Box(Modifier.size((22 * u).dp).clip(CircleShape).background(Color(0xFF4F55DF)), contentAlignment = Alignment.Center) {
                Icon(TaktIcon.Tick, Color.White, (13 * u).dp, strokeWidth = 2.6f)
            }
        }
        if (!hide) BasicText(
            e.title.ifBlank { tr("Событие") },
            style = TaktType.tileTitle.copy(color = Palette.onPaint, fontSize = (14 * u).sp, lineHeight = (17 * u).sp, textDecoration = if (e.done) TextDecoration.LineThrough else null),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        BasicText(
            if (e.startMinute == null) Ru.duration(e.durationMin) else Ru.range(e),
            style = TaktType.time.copy(color = Palette.onPaint2, fontSize = (12 * u).sp, lineHeight = (15 * u).sp),
        )
    }
}
