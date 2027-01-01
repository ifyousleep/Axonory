package com.ifyou.axonory.presentation

import com.ifyou.axonory.notes.BackupOmission

enum class BackupPhase {
    CLOSED,
    CREATE,
    RESTORE,
    READING,
    PACKING,
    PUBLISHING,
    CHECKING,
    REVIEW,
    PARENT,
    RESTORING,
    FINISHED,
}

/** The two safe defaults are independent. The native picker and its permission never enter the store. */
data class BackupState(
    val phase: BackupPhase = BackupPhase.CLOSED,
    val source: String? = null,
    val drafts: Boolean = true,
    val fork: Boolean = true,
    val omissions: List<BackupOmission> = emptyList(),
) {
    val configuring get() = phase == BackupPhase.CREATE || phase == BackupPhase.RESTORE
    val running get() = !configuring && phase != BackupPhase.CLOSED && phase != BackupPhase.FINISHED
}

sealed interface BackupIntent {
    class Create(val id: String) : BackupIntent
    data object Restore : BackupIntent
    class Select(val enabled: Boolean) : BackupIntent
    data object Start : BackupIntent
    class Review(val omissions: List<BackupOmission>) : BackupIntent
    class Progress(val phase: BackupPhase) : BackupIntent
    data object Finish : BackupIntent
    data object Dismiss : BackupIntent
}

class BackupStore :
    Feature<BackupIntent, BackupState, Unit>(
        store("Backup", BackupState(), ::BackupSteps) { next: BackupState -> next },
    )

private class BackupSteps : Steps<BackupIntent, BackupState, BackupState, Unit>() {
    override fun executeIntent(intent: BackupIntent) {
        when (intent) {
            is BackupIntent.Create -> if (!state.running) dispatch(BackupState(BackupPhase.CREATE, intent.id))

            BackupIntent.Restore -> if (!state.running) dispatch(BackupState(BackupPhase.RESTORE))

            is BackupIntent.Select -> when (state.phase) {
                BackupPhase.CREATE -> dispatch(state.copy(drafts = intent.enabled))
                BackupPhase.RESTORE -> dispatch(state.copy(fork = intent.enabled))
                else -> Unit
            }

            BackupIntent.Start -> if (state.configuring) {
                dispatch(state.copy(phase = if (state.source == null) BackupPhase.CHECKING else BackupPhase.READING))
            }

            is BackupIntent.Review -> if (state.phase == BackupPhase.READING || state.phase == BackupPhase.CHECKING) {
                dispatch(state.copy(phase = BackupPhase.REVIEW, omissions = intent.omissions))
            }

            is BackupIntent.Progress -> if (state.running) dispatch(state.copy(phase = intent.phase))

            BackupIntent.Finish -> if (state.running) dispatch(BackupState(BackupPhase.FINISHED, omissions = state.omissions))

            BackupIntent.Dismiss -> if (state.running) publish(Unit) else dispatch(BackupState())
        }
    }
}
