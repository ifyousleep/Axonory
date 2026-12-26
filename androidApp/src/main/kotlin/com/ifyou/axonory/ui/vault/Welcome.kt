package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.IconPlate
import com.ifyou.axonory.designsystem.Panel
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.Banner
import com.ifyou.axonory.ui.common.RowText
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.common.icon
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.vault.FolderNames

/** The first launch, and every launch that finds no vault to open. */
@Composable
internal fun Welcome(editor: Editor, actions: VaultActions) {
    Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 580.dp),
            contentPadding = PaddingValues(horizontal = Space.l, vertical = Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.l),
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(top = Space.m, bottom = Space.xs),
                    verticalArrangement = Arrangement.spacedBy(Space.m),
                ) {
                    Surface(
                        modifier = Modifier.size(52.dp),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.layers), contentDescription = null, modifier = Modifier.size(28.dp))
                        }
                    }
                    Text(
                        stringResource(R.string.welcome_title),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineLarge,
                    )
                    Text(
                        stringResource(R.string.welcome_subtitle),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (editor.message.isNotEmpty()) {
                item {
                    Banner(editor.message)
                }
            }
            item {
                Panel(spacing = Arrangement.spacedBy(Space.m)) {
                    CardHeader(R.drawable.folder, stringResource(R.string.welcome_local_title), accent = true)
                    Text(
                        stringResource(R.string.welcome_local_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button({ actions.create(false) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.welcome_create_new))
                    }
                    FilledTonalButton(actions.open, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.welcome_open_existing))
                    }
                    Text(
                        stringResource(R.string.welcome_keeping),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Panel(spacing = Arrangement.spacedBy(Space.m)) {
                    CardHeader(R.drawable.projects, stringResource(R.string.welcome_try_title), accent = false)
                    Text(
                        stringResource(R.string.welcome_try_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(editor.vaults::openExample, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.welcome_create_sample))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        OutlinedButton({ editor.vaults.open(null) }, Modifier.weight(1f)) {
                            Text(stringResource(R.string.welcome_try_editor))
                        }
                        TextButton(actions.import, Modifier.weight(1f)) {
                            Text(stringResource(R.string.welcome_import_copy))
                        }
                    }
                }
            }
            if (editor.vaults.links.isNotEmpty() || editor.vaults.ids.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.welcome_existing_heading),
                        modifier = Modifier.padding(top = Space.s, start = Space.xs).semantics { heading() },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(editor.vaults.links.entries.toList(), key = { it.key }) { (id, link) ->
                Known(link.name, link.displayPath(stringResource(R.string.internal_storage_prefix)), true, {
                    editor.vaults.askRemoval(id)
                }) { editor.vaults.open(id) }
            }
            items(editor.vaults.ids, key = { it }) { id ->
                Known(stringResource(R.string.vault_name, id.take(8)), stringResource(R.string.vault_private_location), false, {
                    editor.vaults.askRemoval(id)
                }) { editor.vaults.open(id) }
            }
            end()
        }
    }
}

@Composable
private fun Known(title: String, place: String, linked: Boolean, remove: () -> Unit, action: () -> Unit) {
    BlockRow(0, 1, onClick = action) {
        IconPlate(accent = false) { AppIcon(if (linked) R.drawable.folder else R.drawable.layers) }
        RowText(title, place)
        RemoveVault(title, linked, remove)
    }
}

@Composable
private fun CardHeader(icon: Int, text: String, accent: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
        IconPlate(accent) { AppIcon(icon) }
        Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    }
}

/** The name comes first: the system picker can only choose the place. */
@Composable
internal fun NewVaultScreen(name: String, copy: Boolean, busy: Boolean, change: (String) -> Unit, close: () -> Unit, choose: () -> Unit) {
    val backState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(state = backState, onBackCompleted = close)
    val value = name.trim()
    val problem = when {
        name.isEmpty() -> null
        value.isEmpty() -> stringResource(R.string.vault_name_empty)
        !FolderNames.valid(value) || value.encodeToByteArray().size > 120 -> stringResource(R.string.vault_name_invalid)
        else -> null
    }
    val ready = value.isNotEmpty() && problem == null && !busy
    Column(Modifier.fillMaxSize().aboveBar()) {
        ScreenTopBar(
            stringResource(if (copy) R.string.vault_new_copy_title else R.string.vault_new_title),
            enabled = true,
            close = true,
            back = close,
        )
        Column(
            Modifier.widthIn(max = 580.dp).verticalScroll(rememberScrollState()).padding(Space.l),
            Arrangement.spacedBy(Space.l),
        ) {
            OutlinedTextField(
                name, change, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.vault_name_label)) },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                isError = problem != null,
                supportingText = { problem?.let { Text(it) } },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions { if (ready) choose() },
            )
            val folderSuffix = if (value.isEmpty() || problem != null) "" else " \"$value\""
            Panel {
                Text(stringResource(R.string.vault_pick_place_hint, folderSuffix), style = MaterialTheme.typography.bodyMedium)
                if (copy) {
                    Text(
                        stringResource(R.string.vault_copy_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Button(choose, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = ready) {
                Text(stringResource(R.string.vault_choose_place))
            }
        }
    }
}

/** An empty vault offers the first step instead of an empty list. */
@Composable
internal fun FirstStep(editor: Editor) {
    Panel(inset.padding(vertical = Space.s), spacing = Arrangement.spacedBy(Space.m)) {
        Text(stringResource(R.string.first_step_title), style = MaterialTheme.typography.titleLarge)
        editor.session.own?.location?.let {
            Text(
                stringResource(R.string.first_step_folder, it.displayPath(stringResource(R.string.internal_storage_prefix))),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Button({ editor.forms.propose(FormKind.Project) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !editor.busy) {
            Text(stringResource(R.string.first_step_create_project))
        }
        FilledTonalButton({ editor.inbox.startThought() }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !editor.busy) {
            Text(stringResource(R.string.first_step_capture))
        }
    }
}
