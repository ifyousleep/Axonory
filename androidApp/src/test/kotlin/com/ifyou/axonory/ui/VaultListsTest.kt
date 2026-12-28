package com.ifyou.axonory.ui

import android.os.Parcel
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VaultListsTest {
    @get:Rule val rule = createComposeRule()
    private var registry = SaveableStateRegistry(null) { true }
    private var mounted by mutableStateOf(true)
    private var vault by mutableStateOf("first")
    private var projects by mutableStateOf((1..300).map { "project-$it" })
    private var selected by mutableStateOf("project-1")
    private var initial = 1
    private var position = -1

    private fun show() {
        rule.setContent {
            if (mounted) {
                CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                    val lists = rememberVaultLists(vault, projects, selected)
                    lists.SaveableStateProvider("project/$selected") {
                        val list = rememberLazyListState(initial)
                        SideEffect { position = list.firstVisibleItemIndex }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun visit(id: Int, start: Int = 0) {
        rule.runOnIdle {
            initial = start
            selected = "project-$id"
        }
        rule.waitForIdle()
    }

    private fun recreate(parcel: Boolean) {
        val saved = rule.runOnIdle { registry.performSave() }
        rule.runOnIdle { mounted = false }
        rule.waitForIdle()
        initial = 0
        val restored = if (parcel) {
            val data = Parcel.obtain()
            try {
                data.writeMap(saved)
                assertTrue(data.dataSize() < 32 * 1024)
                data.setDataPosition(0)
                data.readHashMap(javaClass.classLoader, String::class.java, List::class.java)
            } finally {
                data.recycle()
            }
        } else {
            saved
        }
        registry = SaveableStateRegistry(restored) { true }
        rule.runOnIdle { mounted = true }
        rule.waitForIdle()
    }

    @Test fun recentPositionsSurviveRecreationAndProcessRestoreButOldOnesExpire() {
        show()
        for (id in 2..300) visit(id, id)
        recreate(parcel = false)
        assertEquals(300, position)
        recreate(parcel = true)
        assertEquals(300, position)
        visit(299)
        assertEquals(299, position)
        visit(1)
        assertEquals(0, position)
    }

    @Test fun deletedAndRecreatedProjectAndAnotherVaultStartFresh() {
        show()
        visit(2, 42)
        visit(1)
        rule.runOnIdle { projects = projects - "project-2" }
        rule.waitForIdle()
        rule.runOnIdle { projects = projects + "project-2" }
        visit(2)
        assertEquals(0, position)
        visit(1)
        assertEquals(1, position)
        rule.runOnIdle { vault = "other" }
        rule.waitForIdle()
        assertEquals(0, position)
    }
}
