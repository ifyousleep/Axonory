package com.ifyou.axonory

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VaultReturnTest {
    @get:Rule val rule = createComposeRule()

    private val retained = VaultReturnState()
    private var rotating = false

    private class Window : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    @Test fun immediateReturnRefreshesOnceWithoutWaitingForProcessStop() {
        var window by mutableStateOf(Window())
        var generation by mutableIntStateOf(0)
        val scans = mutableListOf<Int>()
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides window) {
                val current = generation
                OnVaultReturn(retained, { rotating }) { scans.add(current) }
            }
        }
        rule.runOnIdle { window.lifecycle.currentState = Lifecycle.State.RESUMED }
        rule.runOnIdle { generation++ }
        rule.runOnIdle {
            assertEquals(emptyList<Int>(), scans)
            window.lifecycle.currentState = Lifecycle.State.CREATED
            window.lifecycle.currentState = Lifecycle.State.RESUMED
            assertEquals(listOf(1), scans)
            rotating = true
            window.lifecycle.currentState = Lifecycle.State.DESTROYED
            rotating = false
            window = Window().also { it.lifecycle.currentState = Lifecycle.State.RESUMED }
        }
        rule.runOnIdle {
            assertEquals(listOf(1), scans)
            window.lifecycle.currentState = Lifecycle.State.STARTED
            window.lifecycle.currentState = Lifecycle.State.RESUMED
            assertEquals(listOf(1, 1), scans)
        }
    }

    @Test fun backgroundChangeSurvivesRecreationUntilTheNewWindowResumes() {
        var window by mutableStateOf(Window())
        var scans = 0
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides window) {
                OnVaultReturn(retained, { rotating }) { scans++ }
            }
        }
        rule.runOnIdle {
            window.lifecycle.currentState = Lifecycle.State.RESUMED
            window.lifecycle.currentState = Lifecycle.State.CREATED
        }
        rule.runOnIdle {
            rotating = true
            window.lifecycle.currentState = Lifecycle.State.DESTROYED
            rotating = false
            window = Window().also { it.lifecycle.currentState = Lifecycle.State.CREATED }
        }
        rule.runOnIdle {
            assertEquals(0, scans)
            window.lifecycle.currentState = Lifecycle.State.RESUMED
            assertEquals(1, scans)
        }
    }
}
