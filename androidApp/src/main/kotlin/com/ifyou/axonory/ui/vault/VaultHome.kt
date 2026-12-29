package com.ifyou.axonory.ui.vault

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.files.AppearancePreferences
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.LocalListPane
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.common.BEHIND_FAB
import com.ifyou.axonory.ui.common.CreateFab
import com.ifyou.axonory.ui.common.MessageBanner
import com.ifyou.axonory.ui.common.tint
import com.ifyou.axonory.ui.drafts.UnsavedNotice
import com.ifyou.axonory.ui.inbox.CaptureButton
import com.ifyou.axonory.ui.inbox.PageInboxNotices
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
    if (menu) VaultMenu(editor, actions) { menu = false }
    var settings by rememberSaveable { mutableStateOf(false) }
    if (settings && appearance != null) SettingsSheet(appearance) { settings = false }
    val managed = store is WorkingBrowser
    val area = editor.session.area
    val waiting = editor.session.board?.inbox?.size ?: 0
    val reviewing = LocalListPane.current && area == Area.INBOX
    val rail = !reviewing && !beside && currentWindowAdaptiveInfoV2().windowSizeClass
        .isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)
    val bar = managed && !rail && !reviewing && area != Area.FILES
    Row(Modifier.fillMaxSize()) {
        if (managed && rail) AreaRail(area, waiting, enabled, editor.navigator::turn)
        val alone = !reviewing && (!beside || editor.notes.document == null)
        Column(Modifier.weight(1f)) {
            if (!reviewing) {
                Row(
                    Modifier.fillMaxWidth().padding(start = Space.s, end = Space.m, top = Space.xs, bottom = Space.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.xs),
                ) {
                    if (managed && area == Area.FILES) {
                        IconButton(editor.navigator::back, enabled = enabled) {
                            Icon(painterResource(R.drawable.back), stringResource(R.string.action_back))
                        }
                    }
                    val vaultLabel = if (store is Demo) stringResource(R.string.vault_demo) else store.label
                    Box(Modifier.weight(1f)) { VaultButton(vaultLabel, enabled) { menu = true } }
                    if (alone) {
                        IconButton(editor.search::open, enabled = enabled) {
                            Icon(
                                painterResource(R.drawable.search),
                                stringResource(R.string.search_vault_cd),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (managed && area != Area.INBOX && alone) {
                        CaptureButton(enabled, editor.inbox::startThought)
                    }
                    if (appearance != null) {
                        IconButton({ settings = true }, enabled = enabled) {
                            Icon(
                                painterResource(R.drawable.settings),
                                stringResource(R.string.settings_title),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            // Outside the list, so that a scrolled list cannot hide it.
            if (alone) {
                MessageBanner(editor.message)
                UnsavedNotice(editor.session.unsaved, enabled, editor.navigator::openText)
            }
            BoxWithConstraints(Modifier.weight(1f)) {
                val form = areaBarForm(maxWidth, LocalDensity.current.fontScale)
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
                val action = if (managed && !reviewing) areaAction(editor, area) else null
                if (bar) {
                    AreaBar(area, waiting, enabled, form, editor.navigator::turn, action)
                } else if (action != null) {
                    CreateFab(action.label, action.icon, enabled = enabled, action = action.run)
                }
                // With the names under the icons the bar is higher.
                if (!reviewing) {
                    val noticeGap = when {
                        bar && form == AreaBarForm.STACKED -> BEHIND_FAB
                        bar -> 96.dp
                        else -> 84.dp
                    }
                    PageInboxNotices(editor, above = noticeGap)
                }
            }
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
private fun areaAction(editor: Editor, area: Area): AreaAction? = when (area) {
    Area.INBOX -> AreaAction(stringResource(R.string.inbox_write), R.drawable.capture) {
        if (!editor.busy) editor.inbox.startThought()
    }

    Area.PROJECTS -> AreaAction(stringResource(R.string.projects_add_label), R.drawable.plus) {
        if (!editor.busy) editor.forms.propose(FormKind.Project)
    }.takeIf { editor.session.board != null }

    Area.FILES -> AreaAction(stringResource(R.string.notes_add_label), R.drawable.plus) {
        if (!editor.busy) editor.forms.createNote()
    }
}

private const val DISABLED = 0.38f

/** The open vault. It leads to the menu with all of them, and leaves the first look to the page. */
@Composable
private fun VaultButton(label: String, enabled: Boolean, open: () -> Unit) {
    val spoken = stringResource(R.string.vault_choose_cd)
    Surface(
        onClick = open,
        enabled = enabled,
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.semantics {
            role = Role.Button
            contentDescription = spoken
            stateDescription = label
        },
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = Space.m).alpha(if (enabled) 1f else DISABLED),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            Icon(painterResource(R.drawable.layers), null, Modifier.size(20.dp), MaterialTheme.colorScheme.primary)
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(painterResource(R.drawable.expand), null, Modifier.size(16.dp))
        }
    }
}
