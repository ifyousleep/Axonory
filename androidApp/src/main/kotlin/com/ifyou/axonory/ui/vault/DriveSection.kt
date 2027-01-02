package com.ifyou.axonory.ui.vault

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ifyou.axonory.R
import com.ifyou.axonory.Stage1DriveCoordinator
import com.ifyou.axonory.Stage2DriveCoordinator
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.files.DriveAuth
import com.ifyou.axonory.files.DriveSignInStep
import com.ifyou.axonory.ui.common.Caption
import com.ifyou.axonory.ui.common.Question
import com.ifyou.axonory.ui.common.RowText
import com.ifyou.axonory.ui.common.inset
import kotlinx.coroutines.launch

/** Experimental Drive sign-in for test accounts. Hidden from screenshot previews. */
@Composable
internal fun DriveSection(drive: DriveAuth, stage1: Stage1DriveCoordinator, stage2: Stage2DriveCoordinator, enabled: Boolean) {
    val state by drive.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current
    val consent = rememberDriveConsent(drive)
    var confirmRevoke by remember { mutableStateOf(false) }
    Column(inset.padding(bottom = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Caption(stringResource(R.string.drive_experimental_heading))
        Text(
            stringResource(R.string.drive_experimental_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!state.available) {
            Text(stringResource(R.string.drive_unavailable), style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        BlockRow(0, 7, onClick = {
            if (!enabled || state.busy || activity == null) return@BlockRow
            scope.launch {
                if (state.canRetryRestore) {
                    drive.restore()
                    return@launch
                }
                consent(null)
                val step = drive.signIn()
                if (step is DriveSignInStep.Consent) consent(step)
            }
        }, enabled = enabled && !state.busy && !state.signedIn) {
            if (state.canRetryRestore) {
                RowText(stringResource(R.string.drive_restore), stringResource(R.string.drive_restore_desc))
            } else {
                RowText(stringResource(R.string.drive_sign_in), stringResource(R.string.drive_sign_in_desc))
            }
        }
        BlockRow(1, 7, onClick = {
            if (!enabled || !state.canSignOut) return@BlockRow
            consent(null)
            scope.launch { drive.signOut() }
        }, enabled = enabled && state.canSignOut) {
            RowText(stringResource(R.string.drive_sign_out), stringResource(R.string.drive_sign_out_desc))
        }
        BlockRow(2, 7, onClick = {
            if (!enabled || state.busy) return@BlockRow
            confirmRevoke = true
        }, enabled = enabled && !state.busy && (state.signedIn || state.canRetryRevoke)) {
            RowText(
                stringResource(if (state.canRetryRevoke) R.string.drive_revoke_retry else R.string.drive_revoke),
                stringResource(R.string.drive_revoke_desc),
            )
        }
        BlockRow(3, 7, onClick = {
            if (!enabled || state.busy || !state.signedIn) return@BlockRow
            scope.launch { drive.roundTrip(stage1) }
        }, enabled = enabled && !state.busy && state.signedIn) {
            RowText(stringResource(R.string.drive_round_trip), stringResource(R.string.drive_round_trip_desc))
        }
        BlockRow(4, 7, onClick = {
            if (!enabled || state.busy || !state.signedIn) return@BlockRow
            scope.launch { drive.leaveTestNote(stage1) }
        }, enabled = enabled && !state.busy && state.signedIn) {
            RowText(stringResource(R.string.drive_leave), stringResource(R.string.drive_leave_desc))
        }
        BlockRow(5, 7, onClick = {
            if (!enabled || state.busy || !state.signedIn) return@BlockRow
            scope.launch { drive.readOtherTestNote(stage1) }
        }, enabled = enabled && !state.busy && state.signedIn) {
            RowText(stringResource(R.string.drive_read_other), stringResource(R.string.drive_read_other_desc))
        }
        BlockRow(6, 7, onClick = {
            if (!enabled || state.busy || !state.signedIn) return@BlockRow
            scope.launch { drive.deleteTestNotes(stage1) }
        }, enabled = enabled && !state.busy && state.signedIn) {
            RowText(stringResource(R.string.drive_delete_all), stringResource(R.string.drive_delete_all_desc))
        }
        EncryptedSection(drive, stage2, state, enabled)
        if (state.status.isNotEmpty()) {
            Text(driveStatusText(state.status), style = MaterialTheme.typography.bodyMedium)
        } else if (state.signedIn && !state.busy) {
            Text(stringResource(R.string.drive_signed_in), style = MaterialTheme.typography.bodyMedium)
        }
        if (state.forgetFailed) {
            Text(stringResource(R.string.drive_forget_failed), style = MaterialTheme.typography.bodyMedium)
        }
        if (state.earlierAccess && !state.canRetryRevoke) {
            Text(stringResource(R.string.drive_earlier_access), style = MaterialTheme.typography.bodyMedium)
        }
        if (confirmRevoke) {
            Question(
                title = stringResource(R.string.drive_revoke_title),
                confirm = stringResource(R.string.drive_revoke),
                agree = {
                    confirmRevoke = false
                    consent(null)
                    scope.launch { drive.revokeAccess() }
                },
                dismiss = stringResource(R.string.drive_revoke_cancel),
                close = { confirmRevoke = false },
                danger = true,
                text = { Text(stringResource(R.string.drive_revoke_confirm)) },
            )
        }
    }
}

/**
 * Opens the consent screen of Google under a key of its own request. Its answer, even one that arrives after the process
 * was recreated, is then never taken for the answer to another request. Null drops the open one: the saved state of the
 * window is another place than the file of the session, so this holds even when the disk refuses every write.
 */
@Composable
private fun rememberDriveConsent(drive: DriveAuth): (DriveSignInStep.Consent?) -> Unit {
    val scope = rememberCoroutineScope()
    val registry = LocalActivityResultRegistryOwner.current?.activityResultRegistry
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var start by remember { mutableStateOf<DriveSignInStep.Consent?>(null) }
    DisposableEffect(registry, open) {
        val request = open
        val launcher = if (request == null) {
            null
        } else {
            registry?.register("drive-consent-$request", ActivityResultContracts.StartIntentSenderForResult()) { result ->
                scope.launch { drive.finishConsent(request, result.data) }
            }
        }
        start?.let { step ->
            start = null
            launcher?.launch(IntentSenderRequest.Builder(step.intentSender).build())
        }
        onDispose { launcher?.unregister() }
    }
    return { step ->
        start = step
        open = step?.request
    }
}

@Composable
private fun driveStatusText(status: String): String = when (status) {
    "ok" -> stringResource(R.string.drive_round_trip_ok)

    "revoked" -> stringResource(R.string.drive_revoked)

    "revoke_unconfirmed" -> stringResource(R.string.drive_revoke_unconfirmed)

    "authorization", "signed_out" -> stringResource(R.string.drive_need_sign_in)

    "restoring" -> stringResource(R.string.drive_restoring)

    "other_account" -> stringResource(R.string.drive_other_account)

    "TRANSIENT" -> stringResource(R.string.drive_offline)

    "busy" -> stringResource(R.string.drive_writer_busy)

    "draft_failed" -> stringResource(R.string.drive_draft_failed)

    "none" -> stringResource(R.string.drive_none_other)

    else -> when {
        status.startsWith("left:") -> stringResource(R.string.drive_left, status.removePrefix("left:"))
        status.startsWith("read:") -> stringResource(R.string.drive_read_ok, status.removePrefix("read:"))
        status.startsWith("deleted:") -> stringResource(R.string.drive_deleted, status.removePrefix("deleted:"))
        else -> encryptedStatusText(status) ?: stringResource(R.string.drive_failed)
    }
}
