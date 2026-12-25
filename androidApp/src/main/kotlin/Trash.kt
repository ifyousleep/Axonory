package com.ifyou.axonory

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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.files.VaultLoss
import com.ifyou.axonory.notes.Contents
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.texts.kind
import com.ifyou.axonory.texts.summary
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Impact
import com.ifyou.axonory.workflow.Trashed
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** A note on its way to the trash. The target is the project that takes the cards of a deleted one. */
internal data class Removing(val version: Version, val title: String, val impact: Impact?, val target: Version? = null)

/** Null items mean that the trash could not be read. */
internal class Bin(val items: List<Trashed>?)

/** A menu in a title bar, so that a deletion always takes two steps before its question. */
@Composable
internal fun CardMenu(label: String, enabled: Boolean, reveal: () -> Unit, removable: Boolean = true, delete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }, enabled = enabled) { Icon(painterResource(R.drawable.more), "Действия") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text("Показать в файлах") }, {
                open = false
                reveal()
            }, leadingIcon = { Symbol(R.drawable.folder) })
            DropdownMenuItem({ Text(label) }, {
                open = false
                delete()
            }, enabled = removable, leadingIcon = { Symbol(R.drawable.trash) })
        }
    }
}

@Composable
internal fun RemovalDialog(editor: Editor, form: Removing) {
    val impact = form.impact?.takeIf { it.cards > 0 }
    val close = { editor.trash.removing = null }
    AlertDialog(onDismissRequest = close,
        title = { Text("Удалить «${form.title}»?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (impact == null) "Файл переместится в корзину этого хранилища. Вернуть его можно в меню хранилища → «Корзина»."
                    else impact.summary)
                if (impact != null && impact.targets.isNotEmpty()) Column(Modifier.padding(top = 12.dp).selectableGroup()) {
                    Target("Оставить как есть", "Задачи и заметки останутся в проекте без описания", form.target == null) {
                        editor.trash.removing = form.copy(target = null)
                    }
                    for (note in impact.targets) Target("Перенести в «${note.project}»", null, form.target == note.version) {
                        editor.trash.removing = form.copy(target = note.version)
                    }
                }
            }
        },
        confirmButton = { TextButton(editor.trash::delete, enabled = !editor.busy) {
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

@Composable
internal fun VaultLossDialog(editor: Editor, loss: VaultLoss, copy: () -> Unit) {
    val private = loss.link == null
    val close = { editor.vaults.loss = null }
    AlertDialog(onDismissRequest = close,
        title = { Text(if (private) "Удалить «${loss.name}» навсегда?" else "Отключить «${loss.name}»?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text(loss.text)
                if (private && loss.contents != null) {
                    if (loss.open) TextButton({
                        close()
                        copy()
                    }) { Text("Сначала сохранить копию в папке") }
                    else Text("Чтобы сохранить копию в папке, сначала откройте это хранилище.")
                }
            }
        },
        confirmButton = { TextButton(editor.vaults::remove, enabled = !editor.busy,
            colors = if (private) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                else ButtonDefaults.textButtonColors()) { Text(if (private) "Удалить навсегда" else "Отключить") } },
        dismissButton = { TextButton(close) { Text("Отмена") } })
}

@Composable
internal fun TrashScreen(editor: Editor, bin: Bin) {
    val enabled = !editor.busy
    var purging by remember { mutableStateOf<Trashed?>(null) }
    BackHandler { if (enabled) editor.trash.close() }
    purging?.let { item ->
        AlertDialog(onDismissRequest = { purging = null },
            title = { Text("Удалить «${item.displayTitle}» навсегда?") },
            text = { Text("Текст и его предыдущая версия будут стёрты. Вернуть их будет нельзя.") },
            confirmButton = { TextButton({
                purging = null
                editor.trash.purge(item)
            }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text("Удалить навсегда")
            } },
            dismissButton = { TextButton({ purging = null }) { Text("Отмена") } })
    }
    val dates = remember { DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.forLanguageTag("ru")) }
    Column(Modifier.fillMaxSize()) {
        InboxBar("Корзина", enabled, back = editor.trash::close)
        if (editor.message.isNotEmpty()) Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { Notice(editor.message) }
        val items = bin.items
        if (items == null) Button(editor.trash::open, inset.padding(vertical = 8.dp), enabled) { Text("Повторить чтение") }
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
                        TextButton({ editor.trash.restore(item) }, Modifier.semantics { contentDescription = "Восстановить ${item.displayTitle}" },
                            enabled = enabled && !item.damaged) { Text("Восстановить") }
                        TextButton({ purging = item }, Modifier.semantics { contentDescription = "Удалить навсегда ${item.displayTitle}" },
                            enabled = enabled) { Text("Удалить навсегда…") }
                    }
                }
                HorizontalDivider()
            }
            end()
        }
    }
}
