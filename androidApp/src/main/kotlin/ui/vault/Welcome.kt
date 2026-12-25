package com.ifyou.axonory.ui.vault

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.files.privateName
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.Symbol
import com.ifyou.axonory.ui.common.aboveBar
import com.ifyou.axonory.ui.common.end
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.projects.NewCard
import com.ifyou.axonory.vault.FolderNames

internal class VaultActions(
    val create: (copy: Boolean) -> Unit, val open: () -> Unit, val import: () -> Unit, val export: () -> Unit
)

internal const val DEFAULT_VAULT = "Мои заметки"
/** A hint for the picker. The system ignores it when there is no such folder. */
internal val DOCUMENTS: Uri = Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADocuments")
internal const val KEEPING = "Сохранённые заметки лежат в вашей папке и останутся в ней, если удалить приложение. " +
    "Чтобы вернуться к ним, нажмите «Открыть существующее» и укажите ту же папку. Несохранённые черновики есть только в приложении."

/** The first launch, and every launch that finds no vault to open. */
@Composable
internal fun Welcome(editor: Editor, actions: VaultActions) {
    val plain = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer)
    Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 600.dp), contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Text("Где хранить заметки?", Modifier.padding(top = 24.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineLarge)
                Text("Axonory работает с обычными файлами Markdown. Аккаунт не нужен.", Modifier.padding(top = 8.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (editor.message.isNotEmpty()) item {
                Card(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    colors = CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer,
                        MaterialTheme.colorScheme.onErrorContainer)) { Text(editor.message, Modifier.padding(16.dp)) }
            }
            item {
                Card(Modifier.fillMaxWidth(), colors = plain) {
                    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
                        Title(R.drawable.folder, "Локальное хранилище")
                        Text("Заметки лежат в папке, которую вы выберете на этом устройстве.")
                        Button({ actions.create(false) }, Modifier.fillMaxWidth()) { Text("Создать новое") }
                        FilledTonalButton(actions.open, Modifier.fillMaxWidth()) { Text("Открыть существующее") }
                        Text(KEEPING, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth(), colors = plain) {
                    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
                        Title(R.drawable.projects, "Сначала посмотреть")
                        Text("Пример появится внутри приложения. Удалить его можно в любой момент.")
                        FilledTonalButton(editor.vaults::openExample, Modifier.fillMaxWidth()) { Text("Создать пример задач") }
                        TextButton({ editor.vaults.open(null) }, Modifier.fillMaxWidth()) { Text("Попробовать редактор") }
                        TextButton(actions.import, Modifier.fillMaxWidth()) { Text("Импортировать копию папки") }
                    }
                }
            }
            if (editor.vaults.links.isNotEmpty() || editor.vaults.ids.isNotEmpty()) item {
                Text("Уже на этом устройстве", Modifier.padding(top = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium)
            }
            items(editor.vaults.links.entries.toList(), key = { it.key }) { (id, link) ->
                Known(link.name, link.path, "Отключить", { editor.vaults.askRemoval(id) }) { editor.vaults.open(id) }
            }
            items(editor.vaults.ids, key = { it }) { id ->
                Known(privateName(id), "Внутри приложения", "Удалить", { editor.vaults.askRemoval(id) }) { editor.vaults.open(id) }
            }
            end()
        }
    }
}

@Composable
private fun Known(title: String, place: String, verb: String, remove: () -> Unit, action: () -> Unit) {
    OutlinedCard(action, Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(16.dp)) {
                Text(title)
                Text(place, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            RemoveVault(title, verb, remove)
        }
    }
}

@Composable
private fun Title(icon: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Symbol(icon)
        Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    }
}

/** The name comes first: the system picker can only choose the place. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewVaultScreen(
    name: String, copy: Boolean, busy: Boolean, change: (String) -> Unit, close: () -> Unit, choose: () -> Unit
) {
    BackHandler(onBack = close)
    val value = name.trim()
    val problem = when {
        name.isEmpty() -> null
        value.isEmpty() -> "Введите имя"
        !FolderNames.valid(value) || value.encodeToByteArray().size > 120 ->
            "Уберите точку в начале и символы / \\ \" * : < > ? |"
        else -> null
    }
    val ready = value.isNotEmpty() && problem == null && !busy
    Column(Modifier.fillMaxSize().aboveBar()) {
        TopAppBar({ Text(if (copy) "Копия в папке" else "Новое хранилище") }, windowInsets = WindowInsets(0),
            navigationIcon = { IconButton(close) { Icon(painterResource(R.drawable.close), "Закрыть") } })
        Column(Modifier.widthIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(20.dp),
            Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(name, change, Modifier.fillMaxWidth(), label = { Text("Имя") }, singleLine = true,
                isError = problem != null, supportingText = { problem?.let { Text(it) } },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions { if (ready) choose() })
            Text("Теперь выберите место, например «Документы». Axonory создаст там папку" +
                (if (value.isEmpty() || problem != null) "" else " «$value»") + " и будет хранить в ней заметки обычными файлами Markdown.")
            if (copy) Text("Нынешнее хранилище останется внутри приложения без изменений. Черновики не копируются.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(choose, Modifier.fillMaxWidth(), enabled = ready) { Text("Выбрать место") }
        }
    }
}

/** An empty vault offers the first step instead of an empty list. */
@Composable
internal fun FirstStep(editor: Editor) {
    Column(inset.padding(vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
        Text("Хранилище готово. С чего начнём?", style = MaterialTheme.typography.titleMedium)
        editor.session.own?.location?.let {
            Text("Заметки сохраняются в папке ${it.path}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Button({ editor.projects.beginCreation(NewCard()) }, Modifier.fillMaxWidth(), enabled = !editor.busy) {
            Text("Создать первый проект")
        }
        FilledTonalButton({ editor.inbox.startThought() }, Modifier.fillMaxWidth(), enabled = !editor.busy) {
            Text("Записать мысль")
        }
    }
}
