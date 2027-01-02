package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.IconPlate
import com.ifyou.axonory.designsystem.Panel
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.files.AppearancePreferences
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.DriveAuth
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Lasting
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.Banner
import com.ifyou.axonory.ui.common.Chevron
import com.ifyou.axonory.ui.common.Heading
import com.ifyou.axonory.ui.common.MessageBanner
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.RowText
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.common.inset

/** The pages about the vault and the app. They stand over a place of the window and change nothing in it. */
internal enum class VaultPage { COPIES, ABOUT, SETTINGS }

private val PAGE_MAX_WIDTH = 600.dp

/** Most pages pin feedback above the rows. Long vault details scroll with the message in a single list. */
@Composable
private fun RowsPage(
    title: String,
    enabled: Boolean,
    message: String,
    tone: Tone,
    back: () -> Unit,
    longDetails: Boolean = false,
    content: LazyListScope.() -> Unit,
) = Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
    ScreenTopBar(title, enabled, wrapTitle = longDetails, back = back)
    val list = rememberLazyListState()
    if (longDetails) {
        LaunchedEffect(message) {
            if (message.isNotEmpty()) list.scrollToItem(0)
        }
    } else {
        Box(Modifier.widthIn(max = PAGE_MAX_WIDTH).fillMaxWidth()) {
            MessageBanner(message, tone)
        }
    }
    LazyColumn(
        Modifier.weight(1f).widthIn(max = PAGE_MAX_WIDTH).fillMaxWidth(),
        state = list,
        contentPadding = PaddingValues(top = Space.xs, bottom = Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.joint),
    ) {
        if (longDetails && message.isNotEmpty()) {
            item(key = "/message") {
                Banner(inset.padding(vertical = Space.s), tone) {
                    WrappedValue(message, MaterialTheme.typography.bodyMedium)
                }
            }
        }
        content()
        end()
    }
}

/** The rows of a page. Each one leads further, and the chosen one is where the user already is. */
internal fun LazyListScope.choices(block: String, choices: List<Choice>, enabled: Boolean, heading: String? = null) {
    if (choices.isEmpty()) return
    if (heading != null) item(key = "/$block", contentType = "heading") { Heading(heading) }
    itemsIndexed(choices, key = { index, _ -> "/$block/$index" }, contentType = { _, _ -> "choice" }) { index, choice ->
        BlockRow(
            index,
            choices.size,
            inset.semantics { if (choice.chosen) selected = true },
            choice.run,
            enabled,
            if (choice.chosen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            IconPlate(accent = false, danger = choice.danger) { AppIcon(choice.icon) }
            RowText(
                choice.title,
                choice.caption,
                titleColor = if (choice.danger) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
            when {
                choice.chosen -> AppIcon(R.drawable.check, tint = MaterialTheme.colorScheme.primary)
                choice.dialog -> Unit
                else -> Chevron()
            }
        }
    }
}

/** The way to a page. */
@Composable
internal fun page(page: VaultPage, open: (VaultPage) -> Unit) = when (page) {
    VaultPage.COPIES -> Choice(R.drawable.archive, stringResource(R.string.copies_title), stringResource(R.string.copies_desc), {
        open(page)
    })

    VaultPage.ABOUT -> Choice(R.drawable.info, stringResource(R.string.vault_about), stringResource(R.string.vault_about_desc), {
        open(page)
    })

    VaultPage.SETTINGS -> Choice(
        R.drawable.settings,
        stringResource(R.string.app_settings_title),
        stringResource(R.string.app_settings_desc),
        { open(page) },
    )
}

/** What the page of copies offers. Without a vault of the user nothing can be copied, only brought in. */
@Immutable
internal class CopiesState(val working: Boolean, val private: Boolean, val message: String = "", val tone: Tone = Tone.ATTENTION)

@Immutable
internal class CopiesActions(
    val back: () -> Unit = {},
    val backup: () -> Unit = {},
    val restore: () -> Unit = {},
    val copy: () -> Unit = {},
    val export: () -> Unit = {},
    val import: () -> Unit = {},
)

@Composable
internal fun CopiesScreen(editor: Editor, actions: VaultActions, back: () -> Unit, active: Boolean = true) {
    val own = editor.session.own
    val state = if (active && editor.session.storage != null) {
        CopiesState(own != null, own != null && own.location == null, editor.message, editor.tone)
    } else {
        null
    }
    val enabled = !LocalVisualBusy.current
    Lasting(state) { shown, live ->
        CopiesPage(
            shown,
            enabled && live,
            CopiesActions(
                back,
                { editor.vaults.configure(true) },
                { editor.vaults.configure(false) },
                { actions.create(true) },
                actions.export,
                actions.import,
            ),
        )
    }
}

@Composable
internal fun CopiesPage(state: CopiesState, enabled: Boolean, actions: CopiesActions) {
    val zip = listOfNotNull(
        Choice(R.drawable.up, stringResource(R.string.backup_create), stringResource(R.string.backup_create_desc), actions.backup)
            .takeIf { state.working },
        Choice(R.drawable.down, stringResource(R.string.backup_restore), stringResource(R.string.backup_restore_desc), actions.restore),
    )
    val folder = listOfNotNull(
        // A vault in a folder of the user is a copy already.
        Choice(R.drawable.folder, stringResource(R.string.vault_save_copy), stringResource(R.string.vault_save_copy_desc), actions.copy)
            .takeIf { state.private },
        Choice(
            R.drawable.up,
            stringResource(R.string.vault_export),
            stringResource(R.string.vault_export_desc),
            actions.export,
            dialog = true,
        ).takeIf { state.working },
        Choice(
            R.drawable.down,
            stringResource(R.string.welcome_import_copy),
            stringResource(R.string.vault_import_desc),
            actions.import,
            dialog = true,
        ),
    )
    val zipHeading = stringResource(R.string.copies_backup_heading)
    val folderHeading = stringResource(R.string.copies_folder_heading)
    RowsPage(stringResource(R.string.copies_title), enabled, state.message, state.tone, actions.back) {
        choices("zip", zip, enabled, zipHeading)
        choices("folder", folder, enabled, folderHeading)
    }
}

@Immutable
internal class AboutState(
    val vault: KnownVault,
    val path: String,
    /** Every other vault of the device. One that does not open any more can only be removed from here. */
    val others: List<KnownVault> = emptyList(),
    val message: String = "",
    val tone: Tone = Tone.ATTENTION,
)

@Composable
internal fun AboutVaultScreen(editor: Editor, back: () -> Unit, active: Boolean = true) {
    val prefix = stringResource(R.string.internal_storage_prefix)
    val privateLocation = stringResource(R.string.vault_private_location)
    val vaults = knownVaults(editor.vaults)
    val state = editor.session.own?.takeIf { active }?.let { own ->
        val location = own.location?.displayPath(prefix)
        AboutState(
            KnownVault(own.identity, own.label, location.orEmpty(), linked = location != null),
            location ?: privateLocation,
            vaults.filter { it.id != own.identity },
            editor.message,
            editor.tone,
        )
    }
    val enabled = !LocalVisualBusy.current
    Lasting(state) { shown, live -> AboutVaultPage(shown, enabled && live, back, editor.vaults::askRemoval) }
}

@Composable
internal fun AboutVaultPage(state: AboutState, enabled: Boolean, back: () -> Unit, remove: (id: String) -> Unit) {
    val vault = state.vault
    val removal = Choice(
        if (vault.linked) R.drawable.close else R.drawable.trash,
        stringResource(if (vault.linked) R.string.vault_disconnect_action else R.string.action_delete_permanently_ellipsis),
        stringResource(if (vault.linked) R.string.vault_disconnect_desc else R.string.vault_delete_desc),
        { remove(vault.id) },
        dialog = true,
        danger = !vault.linked,
    )
    val removeHeading = stringResource(R.string.vault_remove_heading)
    val othersHeading = stringResource(R.string.vault_others_heading)
    RowsPage(stringResource(R.string.vault_about), enabled, state.message, state.tone, back, longDetails = true) {
        item(key = "/facts", contentType = "panel") {
            Panel(inset, spacing = Arrangement.spacedBy(Space.m)) {
                Fact(stringResource(R.string.vault_name_label), vault.name)
                Fact(stringResource(R.string.vault_place_label), state.path, selectable = true)
                Fact("ID", vault.id, selectable = true)
            }
        }
        item(key = "/hint", contentType = "hint") {
            Notice(stringResource(if (vault.linked) R.string.welcome_keeping else R.string.vault_private_details))
        }
        choices("remove", listOf(removal), enabled, removeHeading)
        others(state.others, enabled, othersHeading, remove)
    }
}

/** Read as one: the name of the fact and the fact. */
@Composable
private fun Fact(label: String, value: String, selectable: Boolean = false) = Column(
    Modifier.semantics(mergeDescendants = true) {},
    Arrangement.spacedBy(Space.xs),
) {
    Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (selectable) {
        SelectionContainer { WrappedValue(value, MaterialTheme.typography.path) }
    } else {
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun WrappedValue(value: String, style: TextStyle) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints {
        val width = constraints.maxWidth
        val text = remember(value, width, style, measurer) {
            wrapValue(value) { measurer.measure(it, style).size.width <= width }
        }
        Text(text, style = style)
    }
}

// Paragraph boundaries affect layout only. Selection and accessibility still see one unchanged string.
private fun wrapValue(value: String, fits: (String) -> Boolean): AnnotatedString = buildAnnotatedString {
    append(value)
    if (fits(value)) return@buildAnnotatedString

    var lineStart = 0
    var lineEnd = 0
    fun includeThrough(end: Int) {
        if (lineEnd > lineStart && !fits(value.substring(lineStart, end))) {
            addStyle(ParagraphStyle(), lineStart, lineEnd)
            lineStart = lineEnd
        }
        lineEnd = end
    }

    // Pack whole folders first. Only split a segment into hyphen groups if it cannot fit by itself.
    // Compose wraps an oversized unbroken name at character boundaries.
    for (index in value.indices) {
        if (value[index] != '/' && index != value.lastIndex) continue
        val end = index + 1
        if (!fits(value.substring(lineEnd, end))) {
            for (part in lineEnd until index) {
                if (value[part] == '-') includeThrough(part + 1)
            }
        }
        includeThrough(end)
    }
}

/** Vaults that are not open. They are opened from the menu, here they can go. */
private fun LazyListScope.others(vaults: List<KnownVault>, enabled: Boolean, heading: String, remove: (id: String) -> Unit) {
    if (vaults.isEmpty()) return
    item(key = "/others", contentType = "heading") { Heading(heading) }
    itemsIndexed(vaults, key = { _, vault -> vault.key }, contentType = { _, _ -> "vault" }) { index, vault ->
        BlockRow(
            index,
            vaults.size,
            inset,
            padding = PaddingValues(start = Space.l, end = Space.xs, top = 14.dp, bottom = 14.dp),
        ) {
            IconPlate(accent = false) { AppIcon(vault.icon) }
            RowText(vault.name, vault.place)
            RemoveVault(vault.name, vault.linked, enabled) { remove(vault.id) }
        }
    }
}

/** What concerns the app and no vault. The demo has no page of a vault, so its ways out are here, too. */
@Immutable
internal class SettingsState(
    val demo: Boolean,
    val vaults: List<KnownVault> = emptyList(),
    val message: String = "",
    val tone: Tone = Tone.ATTENTION,
)

@Immutable
internal class SettingsActions(
    val back: () -> Unit = {},
    val open: (VaultPage) -> Unit = {},
    val demo: () -> Unit = {},
    val sample: () -> Unit = {},
    val remove: (id: String) -> Unit = {},
)

@Composable
internal fun SettingsScreen(
    editor: Editor,
    appearance: AppearancePreferences?,
    drive: DriveAuth?,
    open: (VaultPage) -> Unit,
    back: () -> Unit,
    active: Boolean = true,
) {
    val demo = editor.session.storage is Demo
    val state = if (active && editor.session.storage != null) {
        SettingsState(
            demo,
            if (demo) knownVaults(editor.vaults) else emptyList(),
            editor.message,
            editor.tone,
        )
    } else {
        null
    }
    val enabled = !LocalVisualBusy.current
    Lasting(state) { shown, live ->
        SettingsPage(
            shown,
            enabled && live,
            SettingsActions(
                back,
                open,
                { if (demo) back() else editor.vaults.open(null) },
                editor.vaults::openExample,
                editor.vaults::askRemoval,
            ),
        ) {
            if (appearance != null) AppearanceSection(appearance)
            if (drive != null) DriveSection(drive, editor.stage1, editor.stage2, enabled && live)
        }
    }
}

@Composable
internal fun SettingsPage(state: SettingsState, enabled: Boolean, actions: SettingsActions, appearance: @Composable () -> Unit) {
    val extras = listOf(
        Choice(
            R.drawable.file,
            stringResource(R.string.vault_demo),
            stringResource(R.string.vault_demo_desc),
            actions.demo,
            chosen = state.demo,
            dialog = true,
        ),
        Choice(
            R.drawable.projects,
            stringResource(R.string.welcome_create_sample),
            stringResource(R.string.vault_sample_desc),
            actions.sample,
            dialog = true,
        ),
    )
    val copies = page(VaultPage.COPIES, actions.open)
    val tryHeading = stringResource(R.string.app_settings_try_heading)
    val safetyHeading = stringResource(R.string.vault_safety_heading)
    val vaultsHeading = stringResource(R.string.vault_heading_vaults)
    RowsPage(stringResource(R.string.app_settings_title), enabled, state.message, state.tone, actions.back) {
        item(key = "/appearance", contentType = "section") { appearance() }
        choices("try", extras, enabled, tryHeading)
        if (state.demo) {
            choices("safety", listOf(copies), enabled, safetyHeading)
            others(state.vaults, enabled, vaultsHeading, actions.remove)
        }
    }
}
