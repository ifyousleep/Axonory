package com.ifyou.axonory

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Saved
import java.util.concurrent.Executors

/** The only writer of the process. It outlives a window, so the next one waits until the last one has written everything. */
private val worker = Executors.newSingleThreadExecutor()

/** Keeps the editor while the activity is recreated and its place while the process is. */
class EditorModel(app: Application, saved: SavedStateHandle) : AndroidViewModel(app) {
    /** The user may have been in another app, which a rotation is not. */
    internal var away = true
    internal val editor = Editor(viewModelScope, worker, Vaults(app), Saved.from(saved["place"]))
    init { saved.setSavedStateProvider("place") { editor.vaults.place.bundle() } }

    override fun onCleared() = editor.close()
}
