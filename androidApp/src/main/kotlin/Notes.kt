package com.ifyou.axonory

import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.texts.FileRow
import com.ifyou.axonory.texts.fileRows
import com.ifyou.axonory.vault.Paths
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

internal val inset = Modifier.padding(horizontal = 20.dp)

internal fun LazyListScope.notes(editor: Editor, focus: FocusRequester) {
    val enabled = !editor.busy
    val folder = editor.session.folder
    val rows = fileRows(editor.session.files)
    item(key = "/") {
        if (editor.session.storage is Demo) Button({ editor.vaults.openExample() }, inset, enabled) {
            Text("Создать пример задач")
        }
        if (folder.isNotEmpty()) {
            Trail(folder, enabled, editor.navigator::browse)
            val parent = Paths.parent(folder)
            ListItem(onClick = { editor.navigator.browse(parent) }, enabled = enabled,
                leadingContent = { Symbol(R.drawable.back) },
                supportingContent = { Text(parent.substringAfterLast('/').ifEmpty { "Файлы" }) }) {
                Text("Вверх", fontWeight = FontWeight.Medium)
            }
            HorizontalDivider()
        }
        when {
            !editor.session.listed -> Button({ editor.navigator.browse(folder) }, inset.padding(vertical = 8.dp), enabled) {
                Text("Повторить чтение")
            }
            editor.session.files.isEmpty() -> Notice("В этой папке пока нет заметок." +
                if (editor.session.own != null) " Создайте первую кнопкой «Заметка»." else "")
        }
    }
    items(rows, key = { "/" + it.item.name }) { row ->
        FileLine(editor, row, enabled, if (row.item.name == editor.session.origin) Modifier.focusRequester(focus) else Modifier)
    }
}

@Composable
private fun FileLine(editor: Editor, row: FileRow, enabled: Boolean, modifier: Modifier) {
    val file = row.item
    val open = editor.notes.document?.id?.path == Paths.child(editor.session.folder, file.name)
    val shown = editor.session.revealed == file.name
    // The listing is older than the text in the editor next to it.
    val draft = if (open) editor.notes.status.own else file.hasDraft
    ListItem(onClick = { editor.navigator.open(file) }, enabled = enabled,
        modifier = modifier.semantics { if (open || shown) selected = true },
        colors = if (open || shown) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            else ListItemDefaults.colors(),
        leadingContent = {
            Icon(painterResource(if (file.directory) R.drawable.folder else R.drawable.file),
                if (file.directory) "Папка" else null)
        },
        supportingContent = if (!draft && row.detail == null) null else {
            {
                Column {
                    row.detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    if (draft) Text("Черновик", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                }
            }
        },
        trailingContent = { Symbol(R.drawable.next) }) {
        Text(row.title, fontWeight = FontWeight.Medium, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
    HorizontalDivider()
}

/** Back from a note or a folder continues at its row. Touch input without a screen reader shows no focus. */
@Composable
internal fun ReturnFocus(editor: Editor, list: LazyListState, focus: FocusRequester) =
    ReturnFocus(editor, list, focus, { name -> "/$name" }) { name ->
        // The title and the folder come before the files.
        editor.session.files.indexOfFirst { it.name == name }.takeIf { it >= 0 }?.plus(2)
    }

/** The place counts everything in the list, not only its rows. */
@Composable
internal fun ReturnFocus(
    editor: Editor, list: LazyListState, focus: FocusRequester, key: (String) -> Any, place: (String) -> Int?
) {
    val name = editor.session.origin.takeIf { editor.notes.document == null }
    val input = LocalInputModeManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val reader = LocalContext.current.getSystemService(AccessibilityManager::class.java)
    LaunchedEffect(name) {
        val row = name?.let(place) ?: return@LaunchedEffect
        keyboard?.hide() // it may have come back with a key pressed in the editor
        if (reader?.isTouchExplorationEnabled == true) {
            delay(500) // TalkBack first settles on the changed screen and ignores a focus that comes earlier
            input.requestInputMode(InputMode.Keyboard)
        }
        val keys = input.inputMode == InputMode.Keyboard
        if (keys || name == editor.session.revealed) {
            // A row outside the screen does not exist yet.
            val visible = snapshotFlow { list.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
            if (visible.none { it.key == key(name) }) list.scrollToItem(row)
            if (keys) focus.requestFocus()
        }
        editor.navigator.returned()
    }
}

/** The whole path is one target and opens the list of folders above. */
@Composable
private fun Trail(folder: String, enabled: Boolean, open: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().clickable(enabled, "Показать папки выше", Role.Button) { menu = true }
            .heightIn(min = 48.dp).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(folder.replace("/", "  /  "), Modifier.weight(1f), color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleMedium)
            Symbol(R.drawable.expand)
        }
        DropdownMenu(menu, { menu = false }) {
            for (path in ancestors(folder)) DropdownMenuItem({ Text(path.ifEmpty { "Файлы" }) }, {
                menu = false
                open(path)
            }, leadingIcon = { Symbol(R.drawable.folder) })
        }
    }
}

@Composable
internal fun PathScreen(editor: Editor, form: PathForm) {
    val vault = (editor.session.storage as WorkingBrowser).identity
    val enabled = !editor.busy
    val problem = form.problem(vault)
    var confirm by rememberSaveable { mutableStateOf(false) }
    fun close() {
        if (enabled) if (form.changed) confirm = true else editor.notes.pathForm = null
    }
    BackHandler { close() }
    if (confirm) ConfirmLeave("Введённый путь исчезнет из формы.", { confirm = false }) { editor.notes.pathForm = null }
    val focus = remember { FocusRequester() }
    LaunchedEffect(form.error) { focus.requestFocus() }
    Column(Modifier.fillMaxSize()) {
        InboxBar(if (form.moving) "Имя и папка" else "Новая заметка", enabled, close = true, back = ::close)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            // A field that is going away reports its last selection and must not bring the form back.
            OutlinedTextField(form.input, { if (enabled && editor.notes.pathForm != null) editor.notes.pathForm = form.copy(input = it,
                error = form.error.takeIf { _ -> it.text == form.input.text }) },
                Modifier.fillMaxWidth().focusRequester(focus), readOnly = !enabled, label = { Text("Путь от корня") },
                isError = problem != null, singleLine = true,
                supportingText = problem?.let { { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { editor.notes.submitPath() }))
            Button(editor.notes::submitPath, enabled = enabled && form.ready(vault)) {
                Text(if (form.moving) "Применить" else "Создать заметку")
            }
            Text(if (form.moving) "Переименуется файл заметки, её текст останется прежним. Ссылки на неё в других файлах автоматически не изменятся."
                else "Папка должна существовать. Имя файла можно изменить позже.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
