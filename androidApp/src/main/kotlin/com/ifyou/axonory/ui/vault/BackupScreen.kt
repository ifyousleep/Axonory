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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.Panel
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.files.DOCUMENTS_TREE_URI
import com.ifyou.axonory.ui.Lasting
import com.ifyou.axonory.ui.common.Banner
import com.ifyou.axonory.ui.common.BottomAction
import com.ifyou.axonory.ui.common.ButtonText
import com.ifyou.axonory.ui.common.MainButton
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
) {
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
        )
    }
    Lasting(state) { shown, live ->
        BackupPage(
            shown,
            live,
            BackupActions(
                select = { controller.option = it },
                choose = {
                    when (shown.status) {
                        R.string.backup_create -> tree.launch(DOCUMENTS_TREE_URI)
                        R.string.backup_restore -> source.launch(arrayOf("*/*"))
                        else -> parent.launch(DOCUMENTS_TREE_URI)
                    }
                },
                open = controller::openRestored,
                close = controller::dismiss,
            ),
        )
    }
}

@Composable
internal fun BackupPage(state: BackupPageState, enabled: Boolean, actions: BackupActions) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        ScreenTopBar(
            stringResource(if (state.creating) R.string.backup_create else R.string.backup_restore),
            enabled,
            close = true,
            back = actions.close,
        )
        Column(
            Modifier.weight(1f).widthIn(max = 580.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = Space.l, vertical = Space.s),
            Arrangement.spacedBy(Space.l),
        ) {
            if (state.configuring) {
                Configuring(state, enabled, actions.select)
            } else if (state.finished) {
                val saved = state.status == R.string.backup_saved || state.status == R.string.backup_restored
                Banner(words(state), tone = if (saved) Tone.GOOD else Tone.ATTENTION)
            } else {
                Panel(spacing = Arrangement.spacedBy(Space.m)) {
                    Text(words(state), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if (!state.choosing) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
        BottomAction { modifier ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.s)) {
                if (state.choosing) {
                    val label = if (state.status == R.string.backup_restore) R.string.backup_file else R.string.backup_folder
                    MainButton(actions.choose, modifier, enabled) { ButtonText(stringResource(label)) }
                } else if (state.restored && state.finished) {
                    MainButton(actions.open, modifier, enabled) { ButtonText(stringResource(R.string.backup_open)) }
                }
                if (!state.configuring) {
                    FilledTonalButton(actions.close, modifier, enabled) {
                        ButtonText(stringResource(if (state.finished) R.string.action_close else R.string.action_cancel))
                    }
                }
            }
        }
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
