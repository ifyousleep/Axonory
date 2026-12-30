package com.ifyou.axonory.ui.vault

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.ifyou.axonory.R
import com.ifyou.axonory.files.DOCUMENTS_TREE_URI

@Composable
internal fun BackupDialog(controller: VaultController, drafts: Int, flush: () -> Unit) {
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) flush()
        controller.picked(it)
    }
    val source = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), controller::picked)
    val parent = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree(), controller::parent)
    val status = controller.dialog
    if (status == 0) return
    val create = status == R.string.backup_create
    val restore = status == R.string.backup_restore
    val choosing = create || restore || status == R.string.backup_parent
    AlertDialog(
        onDismissRequest = controller::dismiss,
        title = { Text(stringResource(status)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (create || restore) {
                    Text(stringResource(if (create) R.string.backup_warning else R.string.backup_destination))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(controller.option, { controller.option = it })
                        Text(if (create) stringResource(R.string.backup_drafts, drafts) else stringResource(R.string.backup_fork))
                    }
                } else if (controller.progressing && !choosing) {
                    LinearProgressIndicator()
                }
                if (controller.detail.isNotEmpty()) Text(controller.detail)
            }
        },
        confirmButton = {
            if (choosing) {
                TextButton(onClick = {
                    when {
                        create -> tree.launch(DOCUMENTS_TREE_URI)
                        restore -> source.launch(arrayOf("*/*"))
                        else -> parent.launch(DOCUMENTS_TREE_URI)
                    }
                }) { Text(stringResource(if (restore) R.string.backup_file else R.string.backup_folder)) }
            }
        },
        dismissButton = {
            TextButton(onClick = controller::dismiss) {
                Text(stringResource(if (choosing || controller.progressing) R.string.action_cancel else R.string.action_close))
            }
        },
    )
}
