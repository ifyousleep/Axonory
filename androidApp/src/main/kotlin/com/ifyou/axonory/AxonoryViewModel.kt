package com.ifyou.axonory

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.ifyou.axonory.di.AppScope
import com.ifyou.axonory.files.AppearancePreferences
import com.ifyou.axonory.files.DriveAuth
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.WindowSnapshot
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactoryKey
import kotlinx.coroutines.launch

/** Keeps the editor across configuration changes and persists its navigation place across process death. */
@AssistedInject
class AxonoryViewModel internal constructor(
    @Assisted savedStateHandle: SavedStateHandle,
    editorFactory: Editor.Factory,
    internal val appearance: AppearancePreferences,
    internal val drive: DriveAuth,
) : ViewModel() {
    internal val returns = VaultReturnState()
    internal val editor = editorFactory.create(
        uiScope = viewModelScope,
        start = WindowSnapshot.from(savedStateHandle["place"]),
    )

    init {
        savedStateHandle.setSavedStateProvider("place") {
            editor.inbox.syncInput()
            editor.vaults.place.bundle()
        }
        viewModelScope.launch { drive.restore() }
    }

    override fun onCleared() = editor.close()

    @AssistedFactory
    @ViewModelAssistedFactoryKey(AxonoryViewModel::class)
    @ContributesIntoMap(AppScope::class)
    fun interface Factory : ViewModelAssistedFactory {
        override fun create(extras: CreationExtras): AxonoryViewModel = create(extras.createSavedStateHandle())

        fun create(@Assisted savedStateHandle: SavedStateHandle): AxonoryViewModel
    }
}

/** A pause belongs to the retained window. A fresh process reads the vault at startup. */
internal class VaultReturnState {
    var paused = false
}
