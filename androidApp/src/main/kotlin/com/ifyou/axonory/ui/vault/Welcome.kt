package com.ifyou.axonory.ui.vault

import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.files.privateName
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.ErrorBanner
import com.ifyou.axonory.ui.common.aboveBar
import com.ifyou.axonory.ui.common.end
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.vault.FolderNames

internal class VaultActions(
    val create: (copy: Boolean) -> Unit, val open: () -> Unit, val import: () -> Unit, val export: () -> Unit
)

/** The first launch, and every launch that finds no vault to open. */
@Composable
internal fun Welcome(editor: Editor, actions: VaultActions) {
    Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 580.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        modifier = Modifier.size(52.dp),
                        shape = RoundedCornerShape(16.dp),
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
            if (editor.message.isNotEmpty()) item {
                ErrorBanner(editor.message)
            }
            item {
                Surface(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
                        CardHeader(
                            R.drawable.folder,
                            stringResource(R.string.welcome_local_title),
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            stringResource(R.string.welcome_local_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(2.dp))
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
            }
            item {
                Surface(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Column(Modifier.padding(20.dp), Arrangement.spacedBy(10.dp)) {
                        CardHeader(
                            R.drawable.projects,
                            stringResource(R.string.welcome_try_title),
                            MaterialTheme.colorScheme.tertiaryContainer,
                            MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        Text(
                            stringResource(R.string.welcome_try_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(2.dp))
                        FilledTonalButton(editor.vaults::openExample, Modifier.fillMaxWidth().heightIn(min = 46.dp)) {
                            Text(stringResource(R.string.welcome_create_sample))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ editor.vaults.open(null) }, Modifier.weight(1f)) {
                                Text(stringResource(R.string.welcome_try_editor))
                            }
                            TextButton(actions.import, Modifier.weight(1f)) {
                                Text(stringResource(R.string.welcome_import_copy))
                            }
                        }
                    }
                }
            }
            if (editor.vaults.links.isNotEmpty() || editor.vaults.ids.isNotEmpty()) item {
                Text(
                    stringResource(R.string.welcome_existing_heading),
                    modifier = Modifier.padding(top = 8.dp, start = 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(editor.vaults.links.entries.toList(), key = { it.key }) { (id, link) ->
                Known(link.name, link.path, true, { editor.vaults.askRemoval(id) }) { editor.vaults.open(id) }
            }
            items(editor.vaults.ids, key = { it }) { id ->
                Known(privateName(id), stringResource(R.string.vault_private_location), false, { editor.vaults.askRemoval(id) }) { editor.vaults.open(id) }
            }
            end()
        }
    }
}

@Composable
private fun Known(title: String, place: String, linked: Boolean, remove: () -> Unit, action: () -> Unit) {
    Surface(
        onClick = action,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(Modifier.padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(
                modifier = Modifier.size(38.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    AppIcon(if (linked) R.drawable.folder else R.drawable.layers)
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(place, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            RemoveVault(title, linked, remove)
        }
    }
}

@Composable
private fun CardHeader(icon: Int, text: String, container: Color, tint: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            modifier = Modifier.size(38.dp),
            shape = RoundedCornerShape(12.dp),
            color = container,
            contentColor = tint,
        ) {
            Box(contentAlignment = Alignment.Center) { AppIcon(icon) }
        }
        Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    }
}

/** The name comes first: the system picker can only choose the place. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewVaultScreen(
    name: String, copy: Boolean, busy: Boolean, change: (String) -> Unit, close: () -> Unit, choose: () -> Unit
) {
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
        TopAppBar(
            title = { Text(stringResource(if (copy) R.string.vault_new_copy_title else R.string.vault_new_title), style = MaterialTheme.typography.titleLarge) },
            windowInsets = WindowInsets(0),
            navigationIcon = { IconButton(close) { Icon(painterResource(R.drawable.close), stringResource(R.string.action_close)) } },
        )
        Column(
            Modifier.widthIn(max = 580.dp).verticalScroll(rememberScrollState()).padding(20.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            OutlinedTextField(
                name, change, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.vault_name_label)) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                isError = problem != null,
                supportingText = { problem?.let { Text(it) } },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions { if (ready) choose() },
            )
            val folderSuffix = if (value.isEmpty() || problem != null) "" else " \"$value\""
            Surface(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.vault_pick_place_hint, folderSuffix), style = MaterialTheme.typography.bodyMedium)
                    if (copy) Text(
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
    Surface(
        modifier = inset.padding(vertical = 8.dp).fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.first_step_title), style = MaterialTheme.typography.titleMedium)
            editor.session.own?.location?.let {
                Text(
                    stringResource(R.string.first_step_folder, it.path),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button({ editor.forms.propose(FormKind.Project) }, Modifier.fillMaxWidth().heightIn(min = 46.dp), enabled = !editor.busy) {
                Text(stringResource(R.string.first_step_create_project))
            }
            FilledTonalButton({ editor.inbox.startThought() }, Modifier.fillMaxWidth().heightIn(min = 46.dp), enabled = !editor.busy) {
                Text(stringResource(R.string.first_step_capture))
            }
        }
    }
}
