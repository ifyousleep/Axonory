package com.ifyou.axonory

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.ifyou.axonory.di.AppScope
import com.ifyou.axonory.di.WriterDispatcher
import com.ifyou.axonory.di.WriterScope
import com.ifyou.axonory.files.AppearancePreferences
import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.WindowSnapshot
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactoryKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/** Keeps the editor across configuration changes and persists its navigation place across process death. */
@AssistedInject
class AxonoryViewModel internal constructor(
    @Assisted savedStateHandle: SavedStateHandle,
    vaults: Vaults,
    strings: AppStringResolver,
    internal val appearance: AppearancePreferences,
    @WriterDispatcher workerDispatcher: CoroutineDispatcher,
    @WriterScope workerScope: CoroutineScope,
) : ViewModel() {
    internal val editor = Editor(
        uiScope = viewModelScope,
        workerDispatcher = workerDispatcher,
        vaults = vaults,
        start = WindowSnapshot.from(savedStateHandle["place"]),
        workerScope = workerScope,
        strings = strings,
    )

    init {
        savedStateHandle.setSavedStateProvider("place") { editor.vaults.place.bundle() }
    }

    override fun onCleared() = editor.close()

    @AssistedFactory
    @ViewModelAssistedFactoryKey(AxonoryViewModel::class)
    @ContributesIntoMap(AppScope::class)
    fun interface Factory : ViewModelAssistedFactory {
        override fun create(extras: CreationExtras): AxonoryViewModel =
            create(extras.createSavedStateHandle())

        fun create(@Assisted savedStateHandle: SavedStateHandle): AxonoryViewModel
    }
}
