package com.ifyou.axonory.ui.notes

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.common.container
import com.ifyou.axonory.ui.common.content
import kotlinx.coroutines.launch

@Composable
internal fun TroublePanel(
    notes: NoteController,
    status: NoteStatus,
    trouble: Trouble,
    enabled: Boolean,
    height: Dp,
    done: () -> Unit,
    tell: (message: String) -> Unit,
    ask: (Loss) -> Unit,
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val managed = notes.document?.version != null
    val color = trouble.tone.content

    @Composable
    fun primary(label: String, action: () -> Unit) = Button({
        done()
        action()
    }, Modifier.widthIn(max = 420.dp).fillMaxWidth().heightIn(min = 48.dp), enabled) { Text(label, textAlign = TextAlign.Center) }

    @Composable
    fun secondary(label: String, action: () -> Unit) = TextButton(
        {
            done()
            action()
        },
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = color),
    ) { Text(label) }
    val copiedMsg = stringResource(R.string.editor_text_copied)
    val copyFailedMsg = stringResource(R.string.editor_text_copy_failed)
    val copy = @Composable {
        secondary(stringResource(R.string.editor_copy_text)) {
            val text = notes.draft.text
            scope.launch {
                val message = runCatching {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Axonory", text)))
                }.fold({ copiedMsg }, { copyFailedMsg })
                tell(message)
            }
        }
    }
    Surface(color = trouble.tone.container, contentColor = color) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = height).verticalScroll(rememberScrollState())
                .padding(Space.l),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
                horizontalArrangement = Arrangement.spacedBy(Space.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(R.drawable.warning)
                Text(stringResource(trouble.titleRes(status)), style = MaterialTheme.typography.titleMedium)
            }
            Text(
                when (trouble) {
                    Trouble.DRAFT -> stringResource(
                        if (status.leaving) R.string.editor_trouble_draft_leaving else R.string.editor_trouble_draft_stay,
                    )

                    Trouble.CONFLICT -> stringResource(
                        when {
                            status.own && status.missing -> R.string.editor_trouble_conflict_own_missing
                            status.own -> R.string.editor_trouble_conflict_own
                            status.missing -> R.string.editor_trouble_conflict_missing
                            else -> R.string.editor_trouble_conflict_disk
                        },
                    )

                    Trouble.SAVE -> status.failure?.message.orEmpty()
                },
                Modifier.fillMaxWidth().padding(top = Space.s, bottom = Space.m),
            )
            when (trouble) {
                Trouble.DRAFT -> {
                    primary(stringResource(R.string.editor_retry_draft), notes::retryDraft)
                    copy()
                    if (managed) secondary(stringResource(R.string.editor_save_copy), notes::saveCopy)
                    if (status.leaving) secondary(stringResource(R.string.editor_close_without_saving)) { ask(Loss.DISCARD) }
                }

                Trouble.CONFLICT -> if (status.own) {
                    primary(stringResource(R.string.editor_save_copy), notes::saveCopy)
                    secondary(
                        stringResource(if (status.missing) R.string.editor_delete_draft_and_entry else R.string.editor_take_disk_version),
                    ) {
                        ask(Loss.DISK)
                    }
                } else if (status.missing) {
                    primary(stringResource(R.string.editor_remove_entry)) { ask(Loss.DISK) }
                } else {
                    primary(stringResource(R.string.editor_accept_disk), notes::acceptDisk)
                }

                Trouble.SAVE -> {
                    primary(stringResource(R.string.editor_retry_save), notes::save)
                    copy()
                }
            }
        }
    }
}

/** A dialog in front of an action that destroys text. */
internal enum class Loss { DISK, DISCARD, EDIT }

/** A text that could not be written may be lost. A conflict only waits for a choice. */
internal val Trouble.tone get() = if (this == Trouble.CONFLICT) Tone.ATTENTION else Tone.DANGER

internal fun Trouble.titleRes(status: NoteStatus) = when (this) {
    Trouble.DRAFT -> R.string.editor_trouble_draft
    Trouble.CONFLICT -> if (status.missing) R.string.editor_trouble_missing else R.string.editor_trouble_conflict
    Trouble.SAVE -> R.string.editor_trouble_save
}

@Composable
internal fun LossDialog(loss: Loss, status: NoteStatus, close: () -> Unit, agree: () -> Unit) {
    val disk = loss == Loss.DISK
    AlertDialog(
        onDismissRequest = close,
        title = {
            Text(
                stringResource(
                    when {
                        !disk -> R.string.editor_loss_discard_title
                        status.missing -> R.string.editor_loss_remove_title
                        else -> R.string.editor_loss_disk_title
                    },
                ),
            )
        },
        text = {
            Text(
                stringResource(
                    when {
                        !disk -> R.string.editor_loss_discard_body
                        status.missing && status.own -> R.string.editor_loss_missing_own_body
                        status.missing -> R.string.editor_loss_missing_body
                        else -> R.string.editor_loss_disk_body
                    },
                ),
            )
        },
        confirmButton = {
            TextButton(
                {
                    close()
                    agree()
                },
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(
                    stringResource(
                        when {
                            !disk -> R.string.action_close
                            status.missing -> R.string.editor_loss_remove_confirm
                            else -> R.string.editor_loss_disk_confirm
                        },
                    ),
                )
            }
        },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.action_cancel)) } },
    )
}
