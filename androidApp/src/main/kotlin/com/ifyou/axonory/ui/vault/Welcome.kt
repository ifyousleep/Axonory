package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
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
import com.ifyou.axonory.ui.common.Caption
import com.ifyou.axonory.ui.common.MainButton
import com.ifyou.axonory.ui.common.RowText
import com.ifyou.axonory.ui.common.Tone

/** The first launch, and every launch that finds no vault to open. */
@Composable
internal fun Welcome(
    message: String,
    links: Map<String, FolderLink>,
    names: Map<String, String>,
    actions: WelcomeActions,
    tone: Tone = Tone.ATTENTION,
) {
    Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 580.dp),
            contentPadding = PaddingValues(horizontal = Space.l, vertical = Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.l),
        ) {
            item(key = "/hero", contentType = "hero") {
                Column(
                    Modifier.fillMaxWidth().padding(top = Space.m, bottom = Space.xs),
                    verticalArrangement = Arrangement.spacedBy(Space.m),
                ) {
                    Surface(
                        modifier = Modifier.size(56.dp),
                        shape = MaterialTheme.shapes.medium,
                        color = colorResource(R.color.icon),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            // The drawing has the margins that a launcher cuts off.
                            Image(painterResource(R.drawable.icon), contentDescription = null, modifier = Modifier.requiredSize(84.dp))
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
                item(key = "/message", contentType = "banner") {
                    Banner(message, tone = tone)
                }
            }
            item(key = "/local", contentType = "panel") {
                Panel(spacing = Arrangement.spacedBy(Space.m)) {
                    CardHeader(R.drawable.folder, stringResource(R.string.welcome_local_title), accent = true)
                    Text(
                        stringResource(R.string.welcome_local_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    MainButton(actions.create, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.welcome_create_new))
                    }
                    FilledTonalButton(actions.openFolder, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.welcome_open_existing))
                    }
                    Text(
                        stringResource(R.string.welcome_keeping),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item(key = "/sample", contentType = "panel") {
                Panel(spacing = Arrangement.spacedBy(Space.m)) {
                    CardHeader(R.drawable.projects, stringResource(R.string.welcome_try_title), accent = false)
                    Text(
                        stringResource(R.string.welcome_try_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(actions.sample, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.welcome_sample))
                    }
                }
            }
            item(key = "/restore") {
                FilledTonalButton(actions.restore, Modifier.fillMaxWidth()) { Text(stringResource(R.string.backup_restore)) }
            }
            if (links.isNotEmpty() || names.isNotEmpty()) {
                item(key = "/existing", contentType = "heading") {
                    Caption(stringResource(R.string.welcome_existing_heading), Modifier.padding(top = Space.s))
                }
                item(key = "/vaults", contentType = "vaults") {
                    val prefix = stringResource(R.string.internal_storage_prefix)
                    val privatePlace = stringResource(R.string.vault_private_location)
                    val existing = links.entries.map { (id, link) -> Triple(id, link.name, link.displayPath(prefix)) to true } +
                        names.entries.map { (id, name) -> Triple(id, name, privatePlace) to false }
                    Column(verticalArrangement = Arrangement.spacedBy(Space.joint)) {
                        existing.forEachIndexed { index, (entry, linked) ->
                            val (id, title, place) = entry
                            Known(index, existing.size, title, place, linked, { actions.remove(id) }) { actions.open(id) }
                        }
                    }
                }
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
    val sample: () -> Unit = {},
    val restore: () -> Unit = {},
    val open: (id: String) -> Unit = {},
    val remove: (id: String) -> Unit = {},
)

@Composable
private fun Known(index: Int, count: Int, title: String, place: String, linked: Boolean, remove: () -> Unit, action: () -> Unit) {
    BlockRow(
        index,
        count,
        onClick = action,
        padding = PaddingValues(start = Space.l, end = Space.xs, top = 14.dp, bottom = 14.dp),
    ) {
        IconPlate(accent = false) { AppIcon(if (linked) R.drawable.folder else R.drawable.layers) }
        RowText(title, place)
        RemoveVault(title, linked, action = remove)
    }
}

@Composable
private fun CardHeader(icon: Int, text: String, accent: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
        IconPlate(accent) { AppIcon(icon) }
        Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    }
}
