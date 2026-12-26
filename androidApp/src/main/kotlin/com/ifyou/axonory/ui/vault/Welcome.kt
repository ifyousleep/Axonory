package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.IconPlate
import com.ifyou.axonory.designsystem.Panel
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.files.FolderLink
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.Banner
import com.ifyou.axonory.ui.common.PreviewPage
import com.ifyou.axonory.ui.common.RowText
import com.ifyou.axonory.ui.common.ThemePreviews
import com.ifyou.axonory.ui.common.icon
import com.ifyou.axonory.ui.projects.projects

/** The first launch, and every launch that finds no vault to open. */
@Composable
internal fun Welcome(message: String, links: Map<String, FolderLink>, ids: List<String>, actions: WelcomeActions) {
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
            if (message.isNotEmpty()) {
                item {
                    Banner(message)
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
                    Button(actions.create, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.welcome_create_new))
                    }
                    FilledTonalButton(actions.openFolder, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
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
                    FilledTonalButton(actions.sample, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.welcome_create_sample))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        OutlinedButton({ actions.open(null) }, Modifier.weight(1f)) {
                            Text(stringResource(R.string.welcome_try_editor))
                        }
                        TextButton(actions.import, Modifier.weight(1f)) {
                            Text(stringResource(R.string.welcome_import_copy))
                        }
                    }
                }
            }
            if (links.isNotEmpty() || ids.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.welcome_existing_heading),
                        modifier = Modifier.padding(top = Space.s, start = Space.xs).semantics { heading() },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(links.entries.toList(), key = { it.key }) { (id, link) ->
                Known(link.name, link.displayPath(stringResource(R.string.internal_storage_prefix)), true, {
                    actions.remove(id)
                }) { actions.open(id) }
            }
            items(ids, key = { it }) { id ->
                Known(stringResource(R.string.vault_name, id.take(8)), stringResource(R.string.vault_private_location), false, {
                    actions.remove(id)
                }) { actions.open(id) }
            }
            end()
        }
    }
}

/** What the first launch offers. */
@Immutable
internal class WelcomeActions(
    val create: () -> Unit = {},
    val openFolder: () -> Unit = {},
    val import: () -> Unit = {},
    val sample: () -> Unit = {},
    /** Null opens the demo. */
    val open: (id: String?) -> Unit = {},
    val remove: (id: String) -> Unit = {},
)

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

@ThemePreviews
@Composable
private fun WelcomePreview() = PreviewPage { Welcome("", emptyMap(), listOf("7b1f4c52-3f0e"), WelcomeActions()) }
