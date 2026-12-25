package com.ifyou.axonory

import android.app.Application
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Place
import com.ifyou.axonory.ui.VaultScreen
import com.ifyou.axonory.ui.common.AxonoryTheme

class MainActivity : ComponentActivity() {
    private val model by viewModels<EditorModel>()

    // The screen handles Escape itself while something in it has the focus.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_ESCAPE) return super.onKeyDown(keyCode, event)
        event.startTracking()
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_ESCAPE) return super.onKeyUp(keyCode, event)
        val back = event.isTracking && !event.isCanceled && onBackPressedDispatcher.hasEnabledCallbacks()
        if (back) onBackPressedDispatcher.onBackPressed()
        return true
    }

    /** Another app may have changed the files in the meantime. */
    override fun onStart() {
        super.onStart()
        if (model.away) model.editor.checker.start(returned = true)
        model.away = false
    }

    override fun onStop() {
        super.onStop()
        model.away = !isChangingConfigurations
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AxonoryTheme { Surface { VaultScreen(model.editor) } }
        }
    }
}

private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()

/** Keeps the editor while the activity is recreated and its place while the process is. */
class EditorModel(app: Application, saved: SavedStateHandle) : AndroidViewModel(app) {
    /** The user may have been in another app, which a rotation is not. */
    internal var away = true
    internal val editor = Editor(viewModelScope, worker, Vaults(app), Place.from(saved["place"]))
    init { saved.setSavedStateProvider("place") { editor.vaults.place.bundle() } }

    /** The worker outlives the editor, and the next one must not wait for a reading that nobody needs. */
    override fun onCleared() = editor.checker.forget()
}
