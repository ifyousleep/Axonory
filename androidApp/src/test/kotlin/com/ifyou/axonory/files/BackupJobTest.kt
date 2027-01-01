package com.ifyou.axonory.files

import android.net.Uri
import com.ifyou.axonory.R
import com.ifyou.axonory.TestAppStrings
import com.ifyou.axonory.contract.BackupSample
import com.ifyou.axonory.contract.BackupWriter
import com.ifyou.axonory.presentation.BackupIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.InMemoryVaultPreferences
import com.ifyou.axonory.ui.Threads
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupJobTest {
    @get:Rule val folder = TemporaryFolder()
    private val threads = Threads()
    private lateinit var device: Vaults
    private lateinit var editor: Editor
    private val folderArchive = Uri.parse("content://folder/backup.zip")
    private var closed = false
    private val vaults get() = editor.vaults

    @Before fun setUp() {
        val home = folder.newFolder("home").canonicalFile
        val sample = BackupSample(false, sum = ::sha)
        val missing = listOf("service/${sample.home}.0")
        val kept = sample.files().filterNot { it.name in missing }
        val writer = BackupWriter(::sha)
        val bytes = writer.zip(listOf(writer.manifest(kept, missing = missing)) + kept)
        val archives = object : Archives(home, { error("no provider") }, threads.workerDispatcher) {
            override fun open(uri: Uri) = when (uri) {
                Uri.EMPTY -> bytes.inputStream()
                folderArchive -> writer.write(BackupSample(true, sum = ::sha).files()).inputStream()
                else -> throw IOException("read failed")
            }
        }
        device = Vaults(
            InMemoryVaultPreferences(),
            home,
            { error("no provider") },
            folderAccess = SyntheticFolderAccess(folder.root),
            strings = TestAppStrings,
            archives = archives,
        ) { error("no demo") }
        editor = Editor(threads.scope, threads.workerDispatcher, device, null, threads.workerScope, TestAppStrings)
        threads.settle()
    }

    @After fun close() {
        if (closed) return
        closed = true
        editor.close()
        threads.settle()
    }

    private fun review() {
        vaults.configure(create = false)
        vaults.picked(Uri.EMPTY)
        threads.settle()
        assertEquals(R.string.backup_review_restore, vaults.dialog)
        assertTrue(vaults.progressing)
    }

    @Test fun closingDuringReviewPropagatesCancellationInsteadOfReturningAnArchiveResult() {
        var reviewing = false
        val task = BackupJob(device, threads.workerDispatcher) { reviewing = it is BackupIntent.Review }
        val worker = threads.workerScope.launch { task.run(Uri.EMPTY, null, true) }
        threads.settle()
        assertTrue(reviewing)
        task.cancel()
        threads.settle()
        assertTrue(worker.isCompleted && worker.isCancelled)
    }

    @Test fun cancellingWhileAwaitingConsentReleasesTheWindowWithoutAResult() {
        review()
        threads.workerScope.coroutineContext.cancelChildren()
        threads.settle()
        assertFalse(editor.busy)
        assertFalse(vaults.progressing)
        assertEquals(0, vaults.dialog)
        assertTrue(vaults.ids.isEmpty())

        review()
        vaults.dismiss()
        threads.settle()
        assertEquals(R.string.selection_canceled, vaults.dialog)
        assertFalse(vaults.progressing)
        assertTrue(vaults.ids.isEmpty())
    }

    @Test fun closingWhileChoosingTheParentCancelsRestoreWithoutADialogOrResult() {
        vaults.configure(create = false)
        vaults.picked(folderArchive)
        threads.settle()
        assertEquals(R.string.backup_parent, vaults.dialog)
        assertTrue(vaults.progressing)
        val worker = threads.workerScope.coroutineContext.job.children.single()
        assertTrue(worker.isActive)

        close()

        assertTrue(worker.isCompleted && worker.isCancelled)
        assertFalse(editor.busy)
        assertFalse(vaults.progressing)
        assertEquals(0, vaults.dialog)
        assertNull(vaults.restored)
        assertTrue(vaults.ids.isEmpty())
    }

    @Test fun readFailureStillReportsAnError() {
        vaults.configure(create = false)
        vaults.picked(Uri.parse("content://broken"))
        threads.settle()
        assertEquals(R.string.backup_write_failed, vaults.dialog)
        assertFalse(vaults.progressing)
        assertFalse(editor.busy)
    }
}
