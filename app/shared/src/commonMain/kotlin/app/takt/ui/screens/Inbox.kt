package app.takt.ui.screens

import app.takt.domain.text.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.takt.domain.model.EventColor
import app.takt.domain.model.TaktEvent
import app.takt.domain.text.Ru
import app.takt.ui.art.Icon
import app.takt.ui.art.TaktIcon
import app.takt.ui.components.*
import app.takt.ui.theme.*

/**
 * «Входящие»: tasks said without a time wait here until Takt finds them a window. One tap — «Найти время»
 * for one task or for all; a tap on a task opens it; the circle marks it done.
 */
@Composable
fun InboxScreen(modifier: Modifier = Modifier) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val list = remember(data, m.today) { m.inbox(data) }
    ScreenColumn(modifier, reserveBottom = DockHeight, backdrop = true) {
        Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText(tr("Входящие"), style = TaktType.title, modifier = Modifier.semantics { heading() })
            BasicText(tr("Дела без времени. Такт найдёт им свободное окно."), style = TaktType.body.copy(color = c.ink2))
        }
        if (list.isEmpty()) {
            EmptyState(tr("Здесь пусто"), tr("Дела, которым ещё не выбрано время, подождут здесь."))
            PrimaryButton(tr("Рассказать о делах"), m::quickVoice, icon = TaktIcon.Mic)
            return@ScreenColumn
        }
        if (list.size > 1) PrimaryButton(tr("Найти время для всех"), { m.findTime(list.map { it.id }) }, icon = TaktIcon.Plan)
        list.groupBy { if (it.date < m.today) null else it.date }.forEach { (d, rows) ->
            BasicText(
                if (d == null) tr("Раньше") else dayLabel(d, m.today),
                style = TaktType.h3, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp).semantics { heading() },
            )
            ListGroup(inset = 16.dp, rows = rows.map { e -> { InboxRow(e) } })
        }
    }
}

@Composable
private fun InboxRow(e: TaktEvent) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // The done circle: 48 × 48 to tap.
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .toggleable(e.done, role = Role.Checkbox) { m.toggleDone(e.id) }
                .semantics { contentDescription = tr("Сделано: {0}", e.title) },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(26.dp).clip(CircleShape).background(if (e.color == EventColor.Gray) c.card else c.paint(e.color))
                    .border(2.dp, if (e.color == EventColor.Gray) c.muted else c.deep(e.color), CircleShape),
            )
        }
        Column(
            Modifier.weight(1f).clip(RoundedCornerShape(Radius.inner)).clickable(role = Role.Button, onClickLabel = tr("Открыть")) { m.openDetail(e.id, "inbox-${e.id}") }
                .padding(vertical = 6.dp),
        ) {
            BasicText(e.title.ifBlank { tr("Без названия") }, style = TaktType.bodyStrong, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (e.date < m.today) BasicText(Ru.weekday(e.date) + ", " + Ru.dayMonth(e.date), style = TaktType.small.copy(color = c.muted))
        }
        TextAction(tr("Найти время"), { m.findTime(listOf(e.id)) })
    }
}
