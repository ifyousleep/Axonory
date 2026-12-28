package com.ifyou.axonory

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ifyou.axonory.designsystem.AxonoryTheme
import com.ifyou.axonory.designsystem.LocalEditorFontSize
import com.ifyou.axonory.files.ThemeMode
import com.ifyou.axonory.ui.VaultScreen
import dev.zacsweers.metrox.viewmodel.LocalMetroViewModelFactory
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel

private val DefaultLightScrim = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val DefaultDarkScrim = Color.argb(0x80, 0x1b, 0x1b, 0x1b)

class MainActivity : ComponentActivity() {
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        val appGraph = (application as AxonoryApplication).appGraph
        setContent {
            CompositionLocalProvider(LocalMetroViewModelFactory provides appGraph.viewModelFactory) {
                val viewModel: AxonoryViewModel = assistedMetroViewModel()
                val appearance by viewModel.appearance.settings.collectAsStateWithLifecycle()
                OnVaultReturn(viewModel.returns, { isChangingConfigurations }) { viewModel.editor.navigator.look() }
                val darkTheme = when (appearance.theme) {
                    ThemeMode.SYSTEM -> isSystemInDarkTheme()
                    ThemeMode.LIGHT -> false
                    ThemeMode.DARK -> true
                }
                val appliedDarkTheme = remember { arrayOfNulls<Boolean>(1) }
                SideEffect {
                    if (appliedDarkTheme[0] != darkTheme) {
                        appliedDarkTheme[0] = darkTheme
                        enableEdgeToEdge(
                            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkTheme },
                            navigationBarStyle = SystemBarStyle.auto(DefaultLightScrim, DefaultDarkScrim) { darkTheme },
                        )
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            window.isNavigationBarContrastEnforced = false
                        }
                    }
                }
                CompositionLocalProvider(LocalEditorFontSize provides appearance.editorScale.spValue.sp) {
                    AxonoryTheme(darkTheme = darkTheme, dynamicColor = appearance.dynamicColor) {
                        Surface { VaultScreen(viewModel.editor, viewModel.appearance) }
                    }
                }
            }
        }
    }
}

/** Ignore a pause caused by rotation, but preserve an earlier pause across a background recreation. */
@Composable
internal fun OnVaultReturn(state: VaultReturnState, changingConfiguration: () -> Boolean, refresh: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latest by rememberUpdatedState(refresh)
    val changing by rememberUpdatedState(changingConfiguration)
    DisposableEffect(lifecycle, state) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> if (!changing()) state.paused = true

                Lifecycle.Event.ON_RESUME -> if (state.paused) {
                    state.paused = false
                    latest()
                }

                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}
