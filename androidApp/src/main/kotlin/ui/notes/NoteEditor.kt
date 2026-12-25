package com.ifyou.axonory.ui.notes

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ifyou.axonory.R
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.Symbol
import com.ifyou.axonory.ui.common.aboveBar
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.window.Route
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first

/** A dialog in front of an action that destroys text. */
private enum class Loss { DISK, DISCARD }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NoteEditor(editor: Editor, doc: Document, beside: Boolean = false) {
    val status = editor.notes.status
    val trouble = status.trouble
    val enabled = !editor.busy
    val manager = LocalFocusManager.current
    val root = remember { FocusRequester() }
    var loss by rememberSaveable(editor.notes.opened) { mutableStateOf<Loss?>(null) }
    loss?.let { LossDialog(it, editor, status) { loss = null } }
    // Shortcuts have to work before the text gets the focus.
    LaunchedEffect(editor.notes.opened) { root.requestFocus() }
    // A failed draft may be fixed while typing goes on. The other states wait for a choice, so make room for it.
    LaunchedEffect(trouble, status.leaving) {
        if (status.leaving || trouble == Trouble.CONFLICT || trouble == Trouble.SAVE) root.requestFocus()
    }
    BoxWithConstraints(Modifier.fillMaxSize().focusRequester(root).focusTarget().onPreviewKeyEvent {
        val down = it.type == KeyEventType.KeyDown
        when {
            it.key == Key.S && it.isCtrlPressed -> { if (down) editor.notes.save(); true }
            it.key == Key.Tab && !it.isCtrlPressed && !it.isAltPressed -> {
                if (down) manager.moveFocus(if (it.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
                true
            }
            else -> false
        }
    }) {
        val compact = maxHeight < 250.dp
        val large = LocalDensity.current.fontScale > 1.3f
        val half = maxHeight * 0.55f
        val savable = trouble == null && status.phase != Phase.SAVED
        val save: @Composable () -> Unit = {
            if (savable) TextButton(editor.notes::save, enabled = enabled) {
                Text("Сохранить", style = MaterialTheme.typography.titleMedium)
            }
        }
        val typing = WindowInsets.isImeVisible
        var choose by remember(trouble) { mutableStateOf(false) }
        if (choose && compact && trouble != null) Dialog({ choose = false }) {
            Surface(shape = MaterialTheme.shapes.large) {
                TroublePanel(editor, status, trouble, Dp.Infinity, { choose = false }) { loss = it }
            }
        }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().heightIn(min = if (compact) 48.dp else 56.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(editor.navigator::back, enabled = enabled) {
                    // Next to its list the note is put away, there is nowhere to go back to.
                    if (beside) Icon(painterResource(R.drawable.close), "Закрыть заметку") else Icon(painterResource(R.drawable.back), "Назад")
                }
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(editor.notes.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                        maxLines = if (compact) 1 else 4, overflow = TextOverflow.Ellipsis)
                    if (compact && trouble == null) Text(status.phase.label, style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary)
                }
                if (!large || compact) save()
                if (doc.version != null) Menu(editor, doc, enabled)
            }
            if (compact && trouble != null) Row(Modifier.padding(start = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(trouble.title(status), Modifier.weight(1f), maxLines = 1, color = MaterialTheme.colorScheme.error)
                // Without the keyboard the panel usually fits. A very low window shows it above the text.
                TextButton({ if (typing) root.requestFocus() else choose = true }) { Text("Что делать") }
            }
            if (!compact) {
                Text(doc.id.path.replace("/", " / "), inset.padding(bottom = 12.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider()
                if (trouble != null) TroublePanel(editor, status, trouble, half, {}) { loss = it }
                val quiet = trouble == Trouble.DRAFT || trouble == Trouble.CONFLICT && !status.own
                if (!quiet) StatusLine(status.phase)
                if (large) Box(Modifier.padding(horizontal = 8.dp)) { save() }
            }
            if (editor.message.isNotEmpty()) Text(editor.message,
                Modifier.fillMaxWidth().heightIn(max = half / 2).verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextArea(editor, enabled || editor.notes.saving, Modifier.weight(1f))
        }
    }
}

@Composable
private fun StatusLine(phase: Phase) {
    // Typing changes the label all the time. Only a finished save is worth an announcement.
    val quiet = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
    Row(if (phase == Phase.SAVED) quiet.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite } else quiet,
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(if (phase == Phase.SAVED) R.drawable.check else R.drawable.write), null,
            tint = MaterialTheme.colorScheme.primary)
        Text(phase.label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Menu(editor: Editor, doc: Document, enabled: Boolean) {
    var open by remember { mutableStateOf(false) }
    val clean = enabled && editor.notes.status.phase == Phase.SAVED && editor.notes.status.trouble == null
    Box {
        IconButton({ open = true }, enabled = enabled) { Icon(painterResource(R.drawable.more), "Действия с заметкой") }
        DropdownMenu(open, { open = false }) {
            @Composable
            fun entry(label: String, active: Boolean = clean, action: () -> Unit) = DropdownMenuItem({ Text(label) }, {
                open = false
                action()
            }, enabled = active)
            if (editor.notes.card != null) entry("Открыть карточку задачи", enabled, editor.navigator::openCard)
            entry(if (doc.source) "Скрыть свойства" else "Править свойства", action = editor.notes::toggleSource)
            entry("Переименовать или перенести", action = editor.forms::move)
            if (editor.notes.assignable && editor.session.own != null) entry("Проект…") { doc.version?.let(editor.projects::askProject) }
            if (editor.session.place?.route !is Route.Folder) entry("Показать в файлах", enabled) { editor.navigator.reveal(doc.id.path) }
            entry("Удалить…") { doc.version?.let { editor.trash.send(TrashIntent.Ask(it)) } }
            if (!clean) Text("Свойства, проект, имя, перенос и удаление доступны после сохранения.",
                Modifier.widthIn(max = 260.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun Trouble.title(status: NoteStatus) = when (this) {
    Trouble.DRAFT -> "Ошибка записи черновика"
    Trouble.CONFLICT -> if (status.missing) "Файл удалён с диска" else "Файл изменён на диске"
    Trouble.SAVE -> "Файл не сохранён"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TroublePanel(editor: Editor, status: NoteStatus, trouble: Trouble, height: Dp, done: () -> Unit, ask: (Loss) -> Unit) {
    val context = LocalContext.current
    val managed = editor.notes.document?.version != null
    val enabled = !editor.busy
    val color = MaterialTheme.colorScheme.onErrorContainer
    @Composable
    fun primary(label: String, action: () -> Unit) =
        Button({ done(); action() }, Modifier.widthIn(max = 420.dp).fillMaxWidth().heightIn(min = 48.dp), enabled) { Text(label, textAlign = TextAlign.Center) }
    @Composable
    fun secondary(label: String, action: () -> Unit) = TextButton({ done(); action() }, enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = color)) { Text(label) }
    val copy = @Composable { secondary("Скопировать текст") { editor.message = context.copyText(editor.notes.draft.text) } }
    Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = color) {
        Column(Modifier.fillMaxWidth().heightIn(max = height).verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // Announced once when the panel appears.
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                heading()
                liveRegion = LiveRegionMode.Polite
            }, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Symbol(R.drawable.warning)
                Text(trouble.title(status), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            }
            Text(when (trouble) {
                Trouble.DRAFT -> if (status.leaving) "Редактор остался открытым, чтобы текст не потерялся. Выберите, что с ним сделать."
                    else "Не закрывайте редактор. Скопируйте текст или попробуйте записать черновик ещё раз."
                Trouble.CONFLICT -> when {
                    status.own && status.missing -> "Ваш текст остаётся в редакторе. Можно сохранить его отдельной заметкой."
                    status.own -> "Ваш текст остаётся в редакторе. Можно сохранить его рядом с исходным файлом."
                    status.missing -> "Черновика нет. Запись о заметке можно убрать из хранилища."
                    else -> "В редакторе версия с диска. Примите её, чтобы продолжить работу."
                }
                Trouble.SAVE -> status.failure.orEmpty()
            }, Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp))
            when (trouble) {
                Trouble.DRAFT -> {
                    primary("Повторить запись черновика", editor.notes::retryDraft)
                    copy()
                    if (managed) secondary("Сохранить мой текст отдельно", editor.notes::saveCopy)
                    if (status.leaving) secondary("Закрыть без записи…") { ask(Loss.DISCARD) }
                }
                Trouble.CONFLICT -> if (status.own) {
                    primary("Сохранить мой текст отдельно", editor.notes::saveCopy)
                    secondary(if (status.missing) "Удалить черновик и запись…" else "Взять версию с диска…") { ask(Loss.DISK) }
                } else if (status.missing) primary("Убрать запись…") { ask(Loss.DISK) }
                else primary("Принять версию с диска", editor.notes::acceptDisk)
                Trouble.SAVE -> {
                    primary("Повторить сохранение", editor.notes::save)
                    copy()
                }
            }
        }
    }
}

/** The clipboard goes through a system transaction with a size limit. */
private fun Context.copyText(text: String) = runCatching {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Axonory", text))
}.fold({ "Текст скопирован" }, { "Текст не скопирован. Возможно, он слишком большой для буфера обмена." })

@Composable
private fun LossDialog(loss: Loss, editor: Editor, status: NoteStatus, close: () -> Unit) {
    val disk = loss == Loss.DISK
    AlertDialog(onDismissRequest = close,
        title = { Text(when {
            !disk -> "Закрыть без записи?"
            status.missing -> "Убрать запись о заметке?"
            else -> "Взять версию с диска?"
        }) },
        text = { Text(when {
            !disk -> "Правки после последнего записанного черновика будут потеряны."
            status.missing && status.own -> "Файла на диске нет. Ваш черновик будет удалён, а запись о заметке исчезнет из хранилища. Чтобы оставить текст, сохраните его отдельно."
            status.missing -> "Файла на диске нет. Запись о заметке исчезнет из хранилища."
            else -> "Ваш черновик этой заметки будет удалён. Чтобы оставить оба текста, сохраните свой отдельно."
        }) },
        confirmButton = { TextButton({
            close()
            if (disk) editor.notes.acceptDisk() else editor.navigator.discard()
        }) { Text(when {
            !disk -> "Закрыть"
            status.missing -> "Убрать"
            else -> "Взять с диска"
        }) } },
        dismissButton = { TextButton(close) { Text("Отмена") } })
}

@Composable
private fun TextArea(editor: Editor, writable: Boolean, modifier: Modifier) {
    val session = editor.notes.opened
    val keyboard = LocalSoftwareKeyboardController.current
    // A window that is going away drops its focus and selection. The next one needs them.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun live() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val height = maxHeight
        // About 72 characters of the editor font.
        val width = with(LocalDensity.current) { (18.sp * 36).toDp() } + 40.dp
        key(session) {
            val scroll = remember { ScrollState(0) }
            val focus = remember { FocusRequester() }
            val typing = remember { editor.notes.typing } // before the new field reports that it has no focus yet
            val layout = remember { mutableStateOf<TextLayoutResult?>(null) }
            LaunchedEffect(Unit) {
                val first = snapshotFlow { layout.value }.first { it != null }!!
                val anchor = editor.notes.anchor.coerceAtMost(first.layoutInput.text.length)
                if (anchor > 0) scroll.scrollTo(first.getLineTop(first.getLineForOffset(anchor)).toInt())
                if (typing || editor.notes.draft.text.isEmpty() && editor.notes.status.trouble == null) focus.requestFocus()
                snapshotFlow { scroll.value }.drop(1).collect { y ->
                    val text = layout.value ?: return@collect
                    editor.notes.anchor = text.getLineStart(text.getLineForVerticalPosition(y.toFloat()))
                }
            }
            LaunchedEffect(Unit) {
                // Focus first shows the caret. Left far above, it would pull the page away from the tapped line.
                // It follows once the page stands still, because every move of the caret draws the whole field again.
                snapshotFlow { scroll.isScrollInProgress }.drop(1).collect { moving ->
                    if (!moving && !editor.notes.typing) editor.notes.edit(session, editor.notes.draft.copy(selection = TextRange(editor.notes.anchor)))
                }
            }
            // The scroll belongs to a parent, otherwise a screen reader takes the field for a list.
            Box(Modifier.verticalScroll(scroll).fillMaxWidth()) {
                BasicTextField(editor.notes.draft, { if (live() || it.text != editor.notes.draft.text) editor.notes.edit(session, it) },
                    Modifier.widthIn(max = width).fillMaxWidth().heightIn(min = height)
                        .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp).aboveBar().focusRequester(focus)
                        .onFocusChanged {
                            if (live()) {
                                // After Tab the keyboard would stay and cover the list next to the editor.
                                if (editor.notes.typing && !it.isFocused) keyboard?.hide()
                                editor.notes.typing = it.isFocused
                            }
                        },
                    readOnly = !writable, onTextLayout = { layout.value = it },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 28.sp,
                        color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { field ->
                        Box {
                            if (editor.notes.draft.text.isEmpty()) Text("Начните писать", fontSize = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            field()
                        }
                    })
            }
        }
    }
}
