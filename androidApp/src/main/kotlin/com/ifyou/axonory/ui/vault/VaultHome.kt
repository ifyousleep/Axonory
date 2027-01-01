package com.ifyou.axonory.ui.vault

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import com.ifyou.axonory.R
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.LocalListPane
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.common.BEHIND_FAB
import com.ifyou.axonory.ui.common.CreateFab
import com.ifyou.axonory.ui.common.MessageBanner
import com.ifyou.axonory.ui.drafts.UnsavedNotice
import com.ifyou.axonory.ui.inbox.PageInboxNotices
import com.ifyou.axonory.ui.titleRes
import com.ifyou.axonory.window.Area

@Composable
internal fun VaultHome(
    editor: Editor,
    lists: SaveableStateHolder,
    actions: VaultActions,
    openPage: (VaultPage) -> Unit,
    hub: Boolean = false,
    turnTab: (Area) -> Unit = editor.navigator::turn,
    beside: Boolean = false,
) {
    val store = editor.session.storage
    val enabled = !LocalVisualBusy.current
    if (store == null) {
        if (editor.vaults.ready || !editor.busy) {
            Welcome(
                editor.message,
                editor.vaults.links,
                editor.vaults.names,
                remember(editor, actions) {
                    welcomeActions(editor, actions)
                },
                editor.tone,
            )
        }
        return
    }
    var menu by rememberSaveable { mutableStateOf(false) }
    if (menu) VaultMenu(editor, actions) { menu = false }
    val managed = store is WorkingBrowser
    val area = if (managed && hub) Area.FILES else editor.session.area
    val waiting = editor.session.board?.inbox?.size ?: 0
    val reviewing = LocalListPane.current && area == Area.INBOX
    val rail = !reviewing && !beside && currentWindowAdaptiveInfoV2().windowSizeClass
        .isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)
    val bar = managed && !rail && !reviewing
    Row(Modifier.fillMaxSize()) {
        if (managed && rail) AreaRail(area, waiting, enabled, turnTab)
        val alone = !reviewing && (!beside || editor.notes.document == null)
        Column(Modifier.weight(1f)) {
            HomeBar(
                homeTitle(editor, area, managed),
                enabled,
                search = if (reviewing) null else editor.search::open,
                demo = if (managed) null else DemoActions(choose = { menu = true }, settings = { openPage(VaultPage.SETTINGS) }),
            )
            // Outside the list, so that a scrolled list cannot hide it.
            if (alone) {
                MessageBanner(editor.message, editor.tone)
                UnsavedNotice(editor.session.unsaved, enabled, editor.navigator::openText)
            }
            BoxWithConstraints(Modifier.weight(1f)) {
                val form = areaBarForm(maxWidth, LocalDensity.current.fontScale)
                val motion = MaterialTheme.motionScheme
                AnimatedContent(
                    targetState = area,
                    transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
                    label = "area",
                ) { target ->
                    lists.SaveableStateProvider(target.name) { AreaScreen(editor, target, openPage) { menu = true } }
                }
                val action = if (managed && !reviewing) areaAction(editor, area) else null
                if (bar) {
                    AreaBar(area, waiting, enabled, form, turnTab, action)
                } else if (action != null) {
                    CreateFab(action.label, action.icon, enabled, action.run)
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
    sample = editor.vaults::openExample,
    open = editor.vaults::open,
    remove = editor.vaults::askRemoval,
    restore = { editor.vaults.configure(false) },
)

/** The demo has only its files, so its page is named after the open folder. */
@Composable
private fun homeTitle(editor: Editor, area: Area, managed: Boolean) = when {
    !managed -> editor.session.folder.substringAfterLast('/').ifEmpty { stringResource(R.string.area_files) }
    area == Area.FILES -> stringResource(R.string.vault_page_title)
    else -> stringResource(area.titleRes)
}

/** The first thing to add to each area. */
@Composable
private fun areaAction(editor: Editor, area: Area): AreaAction? = when (area) {
    Area.INBOX, Area.FILES -> AreaAction(stringResource(R.string.inbox_write), R.drawable.capture) {
        if (!editor.busy) editor.inbox.startThought()
    }

    Area.PROJECTS -> AreaAction(stringResource(R.string.projects_add_label), R.drawable.plus) {
        if (!editor.busy) editor.forms.propose(FormKind.Project)
    }.takeIf { editor.session.board != null }
}
