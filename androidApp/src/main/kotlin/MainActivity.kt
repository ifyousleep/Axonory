package com.ifyou.axonory

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.Surface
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
        if (model.away) model.editor.navigator.look()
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
