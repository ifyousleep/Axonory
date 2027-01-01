package com.ifyou.axonory.ui.vault

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Bar
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.Panel
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.bar
import com.ifyou.axonory.files.DOCUMENTS_TREE_URI
import com.ifyou.axonory.notes.BackupOmission
import com.ifyou.axonory.notes.OmissionKind
import com.ifyou.axonory.ui.Lasting
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.common.Banner
import com.ifyou.axonory.ui.common.BottomAction
import com.ifyou.axonory.ui.common.ButtonText
import com.ifyou.axonory.ui.common.MainButton
import com.ifyou.axonory.ui.common.MessageBanner
import com.ifyou.axonory.ui.common.RowText
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.common.Tone

/** One copy on its way: what is asked, how far it is and how it has ended. */
@Immutable
internal class BackupPageState(
    val creating: Boolean,
    /** The words for the step that it is at. */
    val status: Int,
    /** With the drafts, or with a new ID. */
    val option: Boolean = true,
    val drafts: Int = 0,
    val progressing: Boolean = false,
    val detail: String = "",
    /** A vault has come out of the copy and can be opened. */
    val restored: Boolean = false,
    val openError: String = "",
    val omissions: List<BackupOmission> = emptyList(),
) {
    val reviewing get() = status == R.string.backup_review || status == R.string.backup_review_restore
    val configuring get() = status == R.string.backup_create || status == R.string.backup_restore
    val choosing get() = configuring || status == R.string.backup_parent
    val finished get() = !choosing && !progressing
}

@Immutable
internal class BackupActions(
    val select: (Boolean) -> Unit = {},
    val choose: () -> Unit = {},
    val open: () -> Unit = {},
    val close: () -> Unit = {},
    val confirm: () -> Unit = {},
)

@Composable
internal fun BackupScreen(controller: VaultController, drafts: Int, flush: () -> Unit) {
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) flush()
        controller.picked(it)
    }
    val source = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), controller::picked)
    val parent = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree(), controller::parent)
    val status = controller.dialog
    val state = if (status == 0) {
        null
    } else {
        BackupPageState(
            controller.creating,
            status,
            controller.option,
            drafts,
            controller.progressing,
            controller.detail,
            controller.restored != null,
            controller.openError,
            controller.omissions,
        )
    }
    val navState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(
        state = navState,
        isBackEnabled = state?.progressing == true,
        onBackCompleted = controller::dismiss,
    )
    val actions = remember(controller, tree, source, parent) {
        BackupActions(
            select = { controller.option = it },
            choose = {
                when (controller.dialog) {
                    R.string.backup_create -> tree.launch(DOCUMENTS_TREE_URI)
                    R.string.backup_restore -> source.launch(arrayOf("*/*"))
                    else -> parent.launch(DOCUMENTS_TREE_URI)
                }
            },
            open = controller::openRestored,
            close = controller::dismiss,
            confirm = controller::confirmIncomplete,
        )
    }
    val enabled = !LocalVisualBusy.current
    Lasting(state) { shown, live -> BackupPage(shown, live && enabled, actions) }
}

@Composable
internal fun BackupPage(state: BackupPageState, enabled: Boolean, actions: BackupActions) {
    val title = stringResource(if (state.creating) R.string.backup_create else R.string.backup_restore)
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (state.configuring) {
            ScreenTopBar(title, enabled, close = true, back = actions.close)
        } else {
            Bar {
                Text(
                    title,
                    Modifier.padding(horizontal = Space.s).semantics { heading() },
                    style = MaterialTheme.typography.bar,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(
            Modifier.weight(1f).widthIn(max = 580.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = Space.l, vertical = Space.s),
            Arrangement.spacedBy(Space.l),
        ) {
            if (state.openError.isNotEmpty()) MessageBanner(state.openError, Tone.DANGER)
            if (state.configuring) {
                Configuring(state, enabled, actions.select)
            } else if (state.finished) {
                val tone = when (state.status) {
                    R.string.backup_saved, R.string.backup_restored -> if (state.omissions.isEmpty()) Tone.GOOD else Tone.ATTENTION
                    R.string.selection_canceled -> Tone.ATTENTION
                    else -> Tone.DANGER
                }
                Banner(words(state), tone = tone)
            } else {
                Panel(spacing = Arrangement.spacedBy(Space.m)) {
                    Text(words(state), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if (!state.choosing && !state.reviewing) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            if (state.reviewing || (state.finished && state.status in listOf(R.string.backup_saved, R.string.backup_restored))) {
                if (state.omissions.isNotEmpty()) {
                    Text(stringResource(R.string.backup_incomplete), Modifier.semantics { heading() })
                    Text(omissionReport(state.omissions))
                }
            }
        }
        BottomAction { modifier ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.s)) {
                when {
                    state.reviewing -> {
                        val back = if (state.creating) R.string.backup_repair else R.string.action_cancel
                        val confirm = if (state.creating) R.string.backup_skip else R.string.backup_accept
                        MainButton(actions.close, modifier, enabled) { Text(stringResource(back)) }
                        FilledTonalButton(actions.confirm, modifier, enabled) { Text(stringResource(confirm)) }
                    }

                    state.choosing -> {
                        val label = if (state.status == R.string.backup_restore) R.string.backup_file else R.string.backup_folder
                        MainButton(actions.choose, modifier, enabled) { ButtonText(stringResource(label)) }
                        if (!state.configuring) {
                            FilledTonalButton(actions.close, modifier, enabled) { ButtonText(stringResource(R.string.action_cancel)) }
                        }
                    }

                    state.restored && state.finished -> {
                        MainButton(actions.open, modifier, enabled) { ButtonText(stringResource(R.string.backup_open)) }
                        FilledTonalButton(actions.close, modifier, enabled) { ButtonText(stringResource(R.string.action_close)) }
                    }

                    state.finished -> MainButton(actions.close, modifier, enabled) { ButtonText(stringResource(R.string.action_close)) }

                    else -> FilledTonalButton(actions.close, modifier, enabled) { ButtonText(stringResource(R.string.action_cancel)) }
                }
            }
        }
    }
}

@Composable
private fun omissionReport(omissions: List<BackupOmission>): String {
    val note = stringResource(R.string.backup_omitted_note)
    val attachment = stringResource(R.string.backup_omitted_attachment)
    val previous = stringResource(R.string.backup_omitted_previous)
    val trash = stringResource(R.string.backup_omitted_trash)
    return omissions.joinToString("\n") {
        val label = when (it.kind) {
            OmissionKind.NOTE -> note
            OmissionKind.ATTACHMENT -> attachment
            OmissionKind.PREVIOUS -> previous
            OmissionKind.TRASH -> trash
        }
        "$label · ${it.path}"
    }
}

@Composable
private fun words(state: BackupPageState) = listOf(stringResource(state.status), state.detail).filter { it.isNotEmpty() }.joinToString("\n")

@Composable
private fun Configuring(state: BackupPageState, enabled: Boolean, select: (Boolean) -> Unit) {
    Text(
        stringResource(if (state.creating) R.string.backup_warning else R.string.backup_destination),
        style = MaterialTheme.typography.bodyLarge,
    )
    BlockRow(
        0,
        1,
        Modifier.heightIn(min = 56.dp).clip(MaterialTheme.shapes.large)
            .toggleable(state.option, enabled, Role.Checkbox, onValueChange = select),
    ) {
        Checkbox(state.option, onCheckedChange = null)
        RowText(if (state.creating) stringResource(R.string.backup_drafts, state.drafts) else stringResource(R.string.backup_fork), null)
    }
}
