package com.ifyou.axonory.ui.vault

import android.content.ClipData
import android.content.ClipDescription
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.ifyou.axonory.R
import com.ifyou.axonory.Stage1OperationHandle
import com.ifyou.axonory.Stage2Access
import com.ifyou.axonory.Stage2DriveCoordinator
import com.ifyou.axonory.Stage2KeyUse
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.Field
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.code
import com.ifyou.axonory.designsystem.outdented
import com.ifyou.axonory.files.DriveAuth
import com.ifyou.axonory.files.DriveAuthState
import com.ifyou.axonory.ui.common.Caption
import com.ifyou.axonory.ui.common.Question
import com.ifyou.axonory.ui.common.RowText
import kotlinx.coroutines.launch

private class NewKey(val use: Stage2KeyUse, val text: String)

/** The synthetic exchange of Stage 2, encrypted as ADR 0010 proposes. Recovery keys never go into a saved state. */
@Composable
internal fun EncryptedSection(drive: DriveAuth, stage2: Stage2DriveCoordinator, state: DriveAuthState, enabled: Boolean) {
    val scope = rememberCoroutineScope()
    var shown by remember { mutableStateOf<NewKey?>(null) }
    var typing by remember { mutableStateOf(false) }
    val ready = enabled && !state.busy && state.signedIn
    fun run(start: (Stage2Access, (String) -> Unit) -> Stage1OperationHandle) {
        if (ready) scope.launch { drive.encrypted(start) }
    }
    fun show(use: Stage2KeyUse) {
        if (ready) shown = stage2.nextRecoveryKey(use)?.let { NewKey(use, it) }
    }
    val rows = listOf(
        Row(R.string.sealed_create, R.string.sealed_create_desc, ready) { show(Stage2KeyUse.CREATE) },
        Row(R.string.sealed_unlock, R.string.sealed_unlock_desc, ready) { typing = true },
        Row(R.string.sealed_leave, R.string.sealed_leave_desc, ready) {
            run { access, done -> stage2.leaveNote(access, "android", System.currentTimeMillis(), done) }
        },
        Row(R.string.sealed_read, R.string.sealed_read_desc, ready) {
            run { access, done -> stage2.readOtherNote(access, "android", done) }
        },
        Row(R.string.sealed_change, R.string.sealed_change_desc, ready) { show(Stage2KeyUse.CHANGE) },
        Row(R.string.sealed_replace, R.string.sealed_replace_desc, ready) { show(Stage2KeyUse.REPLACE) },
        Row(R.string.sealed_forget, R.string.sealed_forget_desc, enabled && !state.busy) { scope.launch { drive.forgetKeys() } },
        Row(R.string.sealed_delete, R.string.sealed_delete_desc, ready) { run(stage2::deleteStore) },
    )
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Caption(stringResource(R.string.sealed_heading))
        Text(
            stringResource(R.string.sealed_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        rows.forEachIndexed { index, row ->
            BlockRow(index, rows.size, onClick = { if (row.enabled) row.action() }, enabled = row.enabled) {
                RowText(stringResource(row.title), stringResource(row.description))
            }
        }
    }
    shown?.let { key ->
        NewKeyQuestion(key.text, close = { shown = null }) {
            shown = null
            run { access, done ->
                when (key.use) {
                    Stage2KeyUse.CREATE -> stage2.createStore(access, key.text, done)
                    Stage2KeyUse.CHANGE -> stage2.changeRecoveryKey(access, key.text, done)
                    Stage2KeyUse.REPLACE -> stage2.replaceKeys(access, key.text, done)
                }
            }
        }
    }
    if (typing) {
        TypedKeyQuestion(close = { typing = false }) { text ->
            typing = false
            run { access, done -> stage2.unlock(access, text, done) }
        }
    }
}

private class Row(val title: Int, val description: Int, val enabled: Boolean, val action: () -> Unit)

/** The key is used only after the person says that it is written down. */
@Composable
internal fun NewKeyQuestion(key: String, close: () -> Unit, agree: () -> Unit) = Question(
    title = stringResource(R.string.sealed_new_key_title),
    confirm = stringResource(R.string.sealed_new_key_confirm),
    agree = agree,
    dismiss = stringResource(R.string.drive_revoke_cancel),
    close = close,
    secret = true,
) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.m)) {
        Text(stringResource(R.string.sealed_new_key_text))
        Text(key, style = MaterialTheme.typography.code)
        CopyKey(key)
    }
}

/** Only a press copies. What is remembered here is how it went, never the key. */
@Composable
private fun CopyKey(key: String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember(key) { mutableStateOf<Boolean?>(null) }
    TextButton(
        { scope.launch { copied = runCatching { clipboard.setClipEntry(ClipEntry(sensitiveClip(key))) }.isSuccess } },
        Modifier.outdented(),
    ) { Text(stringResource(R.string.sealed_copy_key)) }
    copied?.let {
        // On a small screen the answer would stay below the edge of the dialog.
        val place = remember { BringIntoViewRequester() }
        LaunchedEffect(it) { place.bringIntoView() }
        Text(
            stringResource(if (it) R.string.sealed_key_copied else R.string.sealed_key_copy_failed),
            Modifier.bringIntoViewRequester(place).semantics { liveRegion = LiveRegionMode.Polite },
            color = with(MaterialTheme.colorScheme) { if (it) onSurfaceVariant else error },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** The mark keeps the text out of the previews of the system and of keyboards. Android before 13 takes it and does not use it. */
private fun sensitiveClip(text: String) = ClipData.newPlainText("Axonory", text).apply {
    description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
}

@Composable
internal fun TypedKeyQuestion(close: () -> Unit, agree: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    Question(
        title = stringResource(R.string.sealed_unlock),
        confirm = stringResource(R.string.sealed_unlock_confirm),
        agree = { agree(text) },
        dismiss = stringResource(R.string.drive_revoke_cancel),
        close = close,
        enabled = text.isNotBlank(),
        secret = true,
    ) {
        // The kind of a password keeps the key out of the dictionary of the keyboard.
        Field(
            text,
            { text = it },
            stringResource(R.string.sealed_key_label),
            hint = stringResource(R.string.sealed_key_hint),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Password,
            ),
        )
    }
}

/** Null for a result that has no words of its own here. */
@Composable
internal fun encryptedStatusText(status: String): String? {
    val (text, detail) = when (status) {
        "key_ready:cached" -> R.string.sealed_ready_cached to null

        "key_ready:memory" -> R.string.sealed_ready_memory to null

        "key_changed" -> R.string.sealed_changed to null

        "old_key_left" -> R.string.sealed_old_key_left to null

        "key_forgotten" -> R.string.sealed_forgotten to null

        "key_needed" -> R.string.sealed_key_needed to null

        "key_typo" -> R.string.sealed_key_typo to null

        "key_refused" -> R.string.sealed_key_refused to null

        "key_exists" -> R.string.sealed_key_exists to null

        "key_in_use" -> R.string.sealed_key_in_use to null

        "key_conflict" -> R.string.sealed_key_conflict to null

        "note_conflict" -> R.string.sealed_note_conflict to null

        "several_stores" -> R.string.sealed_several_stores to null

        "no_store" -> R.string.sealed_no_store to null

        "store_damaged", "corrupted_object" -> R.string.sealed_damaged to null

        "device_locked" -> R.string.sealed_device_locked to null

        "pending_stale" -> R.string.sealed_pending_stale to null

        else -> when {
            status.startsWith("sealed_left:") -> R.string.sealed_left to status.removePrefix("sealed_left:")
            status.startsWith("sealed_read:") -> R.string.sealed_read_ok to status.removePrefix("sealed_read:")
            status.startsWith("sealed_deleted:") -> R.string.sealed_deleted to status.removePrefix("sealed_deleted:")
            status.startsWith("rotated:") -> R.string.sealed_rotated to status.removePrefix("rotated:")
            else -> return null
        }
    }
    return if (detail == null) stringResource(text) else stringResource(text, detail)
}
