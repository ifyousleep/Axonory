package com.ifyou.axonory.ui.vault

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.files.AppearancePreferences
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.CreateFab
import com.ifyou.axonory.ui.common.MessageBanner
import com.ifyou.axonory.ui.common.tint
import com.ifyou.axonory.ui.drafts.UnsavedNotice
import com.ifyou.axonory.ui.inbox.InboxNotices
import com.ifyou.axonory.window.Area

@Composable
internal fun VaultHome(
    editor: Editor,
    lists: SaveableStateHolder,
    actions: VaultActions,
    appearance: AppearancePreferences? = null,
    beside: Boolean = false,
) {
    val store = editor.session.storage
    val enabled = !LocalVisualBusy.current
    if (store == null) {
        if (editor.vaults.ready || !editor.busy) {
            Welcome(
                editor.message,
                editor.vaults.links,
                editor.vaults.ids,
                remember(editor, actions) {
                    welcomeActions(editor, actions)
                },
            )
        }
        return
    }
    var menu by rememberSaveable { mutableStateOf(false) }
    if (menu) VaultMenu(editor, actions, appearance) { menu = false }
    val managed = store is WorkingBrowser
    val area = editor.session.area
    val rail = !beside && currentWindowAdaptiveInfoV2().windowSizeClass
        .isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)
    val bar = managed && !rail
    Row(Modifier.fillMaxSize()) {
        if (managed && rail) AreaRail(area, enabled, editor.navigator::turn)
        val alone = !beside || editor.notes.document == null
        Column(Modifier.weight(1f)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.s),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                val vaultLabel = if (store is Demo) stringResource(R.string.vault_demo) else store.label
                VaultButton(vaultLabel, enabled, Modifier.weight(1f)) { menu = true }
                if (managed && area != Area.INBOX && alone) {
                    FilledTonalIconButton(editor.inbox::startThought, enabled = enabled) {
                        Icon(painterResource(R.drawable.write), stringResource(R.string.vault_new_thought_cd))
                    }
                }
            }
            // Outside the list, so that a scrolled list cannot hide it.
            if (alone) {
                MessageBanner(editor.message)
                UnsavedNotice(editor.session.unsaved, enabled, editor.navigator::openText)
            }
            // The bar below already stands above the system one.
            val below = if (bar) Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)) else Modifier
            Box(Modifier.weight(1f).then(below)) {
                val activeFolder = if (area == Area.FILES) editor.session.folder else ""
                AnimatedContent(
                    targetState = area to activeFolder,
                    transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(100)) },
                    label = "area",
                ) { (targetArea, targetFolder) ->
                    lists.SaveableStateProvider("${targetArea.name}/$targetFolder") {
                        AreaScreen(editor, targetArea, targetFolder)
                    }
                }
                if (managed) AreaFab(editor, area)
                Box(Modifier.align(Alignment.BottomCenter).aboveBar().padding(bottom = 84.dp)) {
                    InboxNotices(editor, editor.session.captured)
                }
            }
            if (bar) AreaBar(area, enabled, editor.navigator::turn)
        }
    }
}

private fun welcomeActions(editor: Editor, actions: VaultActions) = WelcomeActions(
    create = { actions.create(false) },
    openFolder = actions.open,
    import = actions.import,
    sample = editor.vaults::openExample,
    open = editor.vaults::open,
    remove = editor.vaults::askRemoval,
)

/** The first thing to add to each area. */
@Composable
private fun BoxScope.AreaFab(editor: Editor, area: Area) = when (area) {
    Area.INBOX -> CreateFab(stringResource(R.string.inbox_write), R.drawable.write, editor.inbox::startThought)

    Area.PROJECTS -> if (editor.session.board != null) {
        CreateFab(stringResource(R.string.projects_add_label)) {
            if (!editor.busy) editor.forms.propose(FormKind.Project)
        }
    } else {
        Unit
    }

    Area.FILES -> CreateFab(stringResource(R.string.notes_add_label)) {
        if (!editor.busy) editor.forms.createNote()
    }
}

/** The open vault. It leads to the menu with all of them. */
@Composable
private fun VaultButton(label: String, enabled: Boolean, modifier: Modifier, open: () -> Unit) {
    val spoken = stringResource(R.string.vault_choose_cd)
    Surface(
        onClick = open,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.semantics {
            role = Role.Button
            contentDescription = spoken
        },
    ) {
        Row(
            Modifier.padding(horizontal = Space.m, vertical = Space.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            AppIcon(R.drawable.layers, tint = MaterialTheme.colorScheme.primary)
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            AppIcon(R.drawable.expand, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
