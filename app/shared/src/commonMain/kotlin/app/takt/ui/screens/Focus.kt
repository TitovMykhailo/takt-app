package app.takt.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.takt.domain.model.TaktEvent
import app.takt.domain.text.Ru
import app.takt.domain.text.tr
import app.takt.logic.Now
import app.takt.ui.art.Icon
import app.takt.ui.art.TaktIcon
import app.takt.ui.art.icon
import app.takt.ui.components.*
import app.takt.ui.theme.*

/** «12:05» or «1:02:05» from seconds. */
private fun clock(seconds: Int): String {
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val s = seconds % 60
    fun two(n: Int) = n.toString().padStart(2, '0')
    return if (h > 0) "$h:${two(m)}:${two(s)}" else "${two(m)}:${two(s)}"
}

/** The second of the day, refreshed every [everyMs]. */
@Composable
private fun ticking(everyMs: Long): State<Int> {
    val m = LocalModel.current
    return produceState(m.secondOfDay()) {
        while (true) { value = m.secondOfDay(); kotlinx.coroutines.delay(everyMs) }
    }
}

/**
 * «Сейчас» on today: the event going on with the time left and a thin bar; a tap opens the focus timer.
 * With nothing going on, the next event in one line, unless it is right at the top of the plan anyway.
 */
@Composable
fun NowStrip(events: List<TaktEvent>) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val second by ticking(20_000)
    val minute = second / 60
    val now = Now.current(events, m.today, minute)
    if (now != null) {
        val left = Now.secondsLeft(now, second)
        val part = 1f - left / (now.durationMin * 60f)
        Column(
            Modifier.fillMaxWidth().appear(0, "now-${now.id}").card(color = c.paint(now.color))
                .clickable(onClickLabel = tr("Открыть")) { m.openDetail(now.id, "now") }.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.7f)), contentAlignment = Alignment.Center) {
                    Icon(now.symbol.icon(), Palette.deep(now.color), 24.dp)
                }
                Column(Modifier.weight(1f)) {
                    BasicText(tr("Сейчас · до {0}", Ru.time((now.startMinute!! + now.durationMin).coerceAtMost(1439))), style = TaktType.smallStrong.copy(color = Palette.onPaint2))
                    BasicText(now.title, style = TaktType.h3.copy(color = Palette.onPaint), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.6f))) {
                Box(Modifier.fillMaxWidth(part.coerceIn(0.02f, 1f)).fillMaxHeight().clip(CircleShape).background(Palette.deep(now.color)))
            }
            BasicText(tr("Осталось {0}", Ru.duration(maxOf(1, (left + 59) / 60))), style = TaktType.small.copy(color = Palette.onPaint2))
            // The two things to do now, as real buttons.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NowAction(tr("Начать фокус"), TaktIcon.Play, Modifier.weight(1f)) { m.openFocus(now.id, "now") }
                NowAction(tr("Готово"), TaktIcon.Tick, Modifier.weight(1f)) { m.toggleDone(now.id) }
            }
        }
        Now.next(events.filter { it.id != now.id }, m.today, minute, withinMin = 180)?.let { NextLine(it, minute) }
        return
    }
    val next = Now.next(events, m.today, minute) ?: return
    // When the next one is already the first tiles of the plan, the line would only repeat it.
    if (events.count { it.date == m.today && it.startMinute != null && it.startMinute < next.startMinute!! } < 2) return
    NextLine(next, minute)
}

@Composable
private fun NowAction(label: String, icon: TaktIcon, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.heightIn(min = 48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.85f))
            .clickable(role = Role.Button) { onClick() }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, Palette.onPaint, 16.dp)
        BasicText(label, style = TaktType.smallStrong.copy(color = Palette.onPaint), maxLines = 1)
    }
}

/** «Дальше · через 35 мин» and the next event in one tappable line. */
@Composable
private fun NextLine(next: TaktEvent, minute: Int) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    Row(
        Modifier.fillMaxWidth().appear(0, "next-${next.id}").card().clickable(onClickLabel = tr("Открыть")) { m.openDetail(next.id, "next") }
            .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(Palette.deep(next.color)))
        Column(Modifier.weight(1f)) {
            BasicText(tr("Дальше · через {0}", Ru.duration(next.startMinute!! - minute)), style = TaktType.small.copy(color = c.muted))
            BasicText(Ru.time(next.startMinute) + " — " + next.title, style = TaktType.bodyStrong.copy(color = c.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The focus timer: one event, the time left in a big ring, «Готово» and «+10 минут». Nothing else on screen. */
@Composable
fun FocusScreen(id: String) {
    val m = LocalModel.current
    val data by m.data.collectAsState()
    val e = data.events.firstOrNull { it.id == id }
    if (e == null || e.startMinute == null) { LaunchedEffect(Unit) { m.back() }; return }
    val second by ticking(1_000)
    // The timer stays in sight: the screen does not dim while it is open.
    DisposableEffect(Unit) { m.services.keepAwake(true); onDispose { m.services.keepAwake(false) } }
    val total = e.durationMin * 60
    // Before the start the timer shows the whole length; after the end it says the time is up.
    val left = if (second < e.startMinute * 60) total else Now.secondsLeft(e, second)
    val part = 1f - left / total.toFloat()
    val c = LocalTaktColors.current
    // Light theme: the whole screen in the task's colour. Dark theme: a black screen with a coloured ring, so a
    // timer left on the nightstand does not light up the room.
    val dark = c.dark
    val ink = if (dark) c.ink else Palette.onPaint
    val track = if (dark) c.line else Color.White.copy(alpha = 0.55f)
    val arc = if (dark) c.paint(e.color) else Palette.deep(e.color)
    Column(
        Modifier.fillMaxSize().background(if (dark) c.bg else c.paint(e.color)).safeDrawingPadding().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(TaktIcon.Close, tr("Закрыть"), m::back, style = IconStyle.Card)
            Spacer(Modifier.weight(1f))
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(280.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val w = 18.dp.toPx()
                val inset = w / 2
                val size = Size(this.size.width - w, this.size.height - w)
                drawArc(track, 0f, 360f, false, Offset(inset, inset), size, style = Stroke(w))
                drawArc(arc, -90f, 360f * part.coerceIn(0f, 1f), false, Offset(inset, inset), size, style = Stroke(w, cap = StrokeCap.Round))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(e.symbol.icon(), arc, 32.dp)
                BasicText(
                    if (left == 0) tr("Время вышло") else clock(left),
                    style = TaktType.title.copy(color = ink, fontSize = if (left == 0) 28.sp else 52.sp, textAlign = TextAlign.Center),
                    modifier = Modifier.semantics { contentDescription = if (left == 0) tr("Время вышло") else tr("Осталось {0}", Ru.duration(maxOf(1, (left + 59) / 60))); liveRegion = LiveRegionMode.Polite },
                )
                BasicText(Ru.range(e), style = TaktType.small.copy(color = if (dark) c.muted else Palette.onPaint2))
            }
        }
        Spacer(Modifier.height(24.dp))
        BasicText(e.title, style = TaktType.h2.copy(color = ink, textAlign = TextAlign.Center), modifier = Modifier.semantics { heading() })
        Spacer(Modifier.weight(1f))
        Column(Modifier.widthIn(max = 540.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(tr("Готово"), { m.finishFocus(id) }, icon = TaktIcon.Tick)
            TextAction(tr("+10 минут"), { m.extendFocus(id) }, Modifier.align(Alignment.CenterHorizontally), color = ink)
        }
    }
}
