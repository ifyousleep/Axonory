package com.ifyou.axonory.ui.trash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.texts.kind
import com.ifyou.axonory.texts.summary
import com.ifyou.axonory.trash.*
import com.ifyou.axonory.ui.common.InboxBar
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.end
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.workflow.Trashed
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun RemovalDialog(form: Removing, enabled: Boolean, send: (TrashIntent) -> Unit) {
    val impact = form.impact?.takeIf { it.cards > 0 }
    val close = { send(TrashIntent.Keep) }
    AlertDialog(onDismissRequest = close,
        title = { Text("Удалить «${form.note.displayTitle}»?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (impact == null) "Файл переместится в корзину этого хранилища. Вернуть его можно в меню хранилища → «Корзина»."
                    else impact.summary)
                if (impact != null && impact.targets.isNotEmpty()) Column(Modifier.padding(top = 12.dp).selectableGroup()) {
                    Target("Оставить как есть", "Задачи и заметки останутся в проекте без описания", form.target == null) {
                        send(TrashIntent.Aim(null))
                    }
                    for (note in impact.targets) Target("Перенести в «${note.project}»", null, form.target == note.version) {
                        send(TrashIntent.Aim(note.version))
                    }
                }
            }
        },
        confirmButton = { TextButton({ send(TrashIntent.Delete) }, enabled = enabled) {
            Text(if (form.target == null) "В корзину" else "Перенести и удалить")
        } },
        dismissButton = { TextButton(close) { Text("Отмена") } })
}

@Composable
private fun Target(title: String, hint: String?, selected: Boolean, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = choose).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RadioButton(selected, null)
        Column {
            Text(title)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Null items mean that the trash could not be read. */
@Composable
internal fun TrashScreen(state: TrashState, items: List<Trashed>?, message: String, enabled: Boolean, send: (TrashIntent) -> Unit) {
    BackHandler { send(TrashIntent.Close) }
    state.purging?.let { item ->
        AlertDialog(onDismissRequest = { send(TrashIntent.Keep) },
            title = { Text("Удалить «${item.displayTitle}» навсегда?") },
            text = { Text("Текст и его предыдущая версия будут стёрты. Вернуть их будет нельзя.") },
            confirmButton = { TextButton({ send(TrashIntent.Purge(item)) }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text("Удалить навсегда")
            } },
            dismissButton = { TextButton({ send(TrashIntent.Keep) }) { Text("Отмена") } })
    }
    val dates = remember { DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.forLanguageTag("ru")) }
    Column(Modifier.fillMaxSize()) {
        InboxBar("Корзина", enabled, back = { send(TrashIntent.Close) })
        if (message.isNotEmpty()) Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { Notice(message) }
        if (items == null) Button({ send(TrashIntent.Open) }, inset.padding(vertical = 8.dp), enabled) { Text("Повторить чтение") }
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Notice(if (items.isEmpty()) "Корзина пуста." else "Файлы лежат здесь, пока вы не удалите их навсегда.") }
            items(items, key = { it.version.noteId }) { item ->
                Column(inset.padding(top = 12.dp)) {
                    Text(item.displayTitle, fontWeight = FontWeight.Medium)
                    Text("${item.kind} · ${item.path} · удалено ${dates.format(Date(item.removed))}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (item.damaged) Text("Текст не читается или изменён вне приложения, восстановить его нельзя.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    FlowRow {
                        TextButton({ send(TrashIntent.Restore(item)) }, Modifier.semantics { contentDescription = "Восстановить ${item.displayTitle}" },
                            enabled = enabled && !item.damaged) { Text("Восстановить") }
                        TextButton({ send(TrashIntent.AskPurge(item)) }, Modifier.semantics { contentDescription = "Удалить навсегда ${item.displayTitle}" },
                            enabled = enabled) { Text("Удалить навсегда…") }
                    }
                }
                HorizontalDivider()
            }
            end()
        }
    }
}
