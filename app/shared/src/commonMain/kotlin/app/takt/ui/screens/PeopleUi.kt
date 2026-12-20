package app.takt.ui.screens

import app.takt.domain.text.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.takt.domain.model.Person
import app.takt.domain.text.Ru
import app.takt.ui.art.Icon
import app.takt.ui.art.TaktIcon
import app.takt.ui.components.*
import app.takt.ui.theme.*

/** «Люди»: friends with their colour and the events you share; add one by name. */
@Composable
fun PeopleScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    var name by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<String?>(null) }
    ScreenColumn {
        TopBar(tr("Люди"), m::back)
        if (data.people.isEmpty()) {
            EmptyState(tr("Пока никого"), tr("Добавь друзей — их можно отмечать в событиях и обмениваться встречами"))
        } else {
            ListGroup(rows = data.people.map { p ->
                {
                    val shared = data.events.count { p.id in it.people && it.date >= m.today }
                    Column {
                        Row(
                            Modifier.fillMaxWidth().tactile(RoundedCornerShape(Radius.inner), scale = 0.985f, onClick = { open = if (open == p.id) null else p.id })
                                .heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Avatar(p, 40.dp)
                            Column(Modifier.weight(1f)) {
                                BasicText(p.name, style = TaktType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                BasicText(if (shared == 0) tr("Нет общих планов") else tr("Общих планов: {0}", shared), style = TaktType.small.copy(color = c.muted))
                            }
                            Icon(if (open == p.id) TaktIcon.Down else TaktIcon.Right, c.hint, 18.dp)
                        }
                        if (open == p.id) Column(Modifier.padding(start = 64.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            ColorPicker(p.color, { m.recolorPerson(p.id, it) }, framed = false)
                            m.eventsWith(p.id).take(5).forEach { e ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    BasicText(Ru.dayMonth(e.date) + (e.startMinute?.let { ", " + Ru.time(it) } ?: ""), style = TaktType.time.copy(color = c.muted))
                                    BasicText(e.title, style = TaktType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            TextAction(tr("Убрать из людей"), { m.removePerson(p.id); open = null }, color = c.danger, icon = TaktIcon.Trash)
                        }
                    }
                }
            })
        }
        // The people first; adding one comes after them, as at the end of a list in iOS.
        Card(padding = 16.dp) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TaktTextField(name, { name = it }, tr("Новый человек"), Modifier.weight(1f), surface = FieldSurface.Card, placeholder = tr("Имя"), maxLength = 40)
                IconButton(TaktIcon.Plus, tr("Добавить"), { if (m.addPerson(name) != null) name = "" }, style = IconStyle.Accent, enabled = name.isNotBlank(), size = 56.dp)
            }
        }
        Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(TaktIcon.Upload, c.mutedBg, 18.dp)
            Note(tr("Поделиться встречей: событие → «Пригласить»"))
        }
    }
}

/** «С кем» in the editor: toggle friends, or type a new name. */
@Composable
fun PeopleChooser(selected: List<String>, all: List<Person>, onToggle: (String) -> Unit, onAdd: (String) -> Unit) {
    val c = LocalTaktColors.current
    var adding by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BasicText(tr("С кем"), style = TaktType.label.copy(color = c.ink2), modifier = Modifier.padding(horizontal = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            all.forEach { p ->
                val on = p.id in selected
                Row(
                    Modifier.clip(RoundedCornerShape(Radius.capsule)).background(if (on) c.accentSoft else c.sunken)
                        .toggleable(on, role = Role.Checkbox) { onToggle(p.id) }
                        .semantics { contentDescription = p.name }
                        .padding(start = 4.dp, end = 14.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Avatar(p, 32.dp)
                    BasicText(p.name, style = TaktType.label.copy(color = if (on) c.accentText else c.ink2))
                    if (on) Icon(TaktIcon.Tick, c.accentText, 16.dp)
                }
            }
            if (!adding) Row(
                Modifier.clip(RoundedCornerShape(Radius.capsule)).background(c.sunken)
                    .tactile(RoundedCornerShape(Radius.capsule), onClick = { adding = true })
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(TaktIcon.Plus, c.ink2, 18.dp)
                BasicText(if (all.isEmpty()) tr("Добавить человека") else tr("Ещё"), style = TaktType.label.copy(color = c.ink2))
            }
        }
        if (adding) Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TaktTextField(name, { name = it }, null, Modifier.weight(1f), placeholder = tr("Имя"), maxLength = 40, accessibleLabel = tr("Имя нового человека"))
            IconButton(TaktIcon.Tick, tr("Добавить"), { onAdd(name); name = ""; adding = false }, style = IconStyle.Accent, enabled = name.isNotBlank(), size = 56.dp)
        }
    }
}
