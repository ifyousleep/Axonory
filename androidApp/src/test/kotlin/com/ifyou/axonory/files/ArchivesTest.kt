package com.ifyou.axonory.files

import android.net.Uri
import com.ifyou.axonory.contract.BackupSample
import com.ifyou.axonory.contract.BackupWriter
import com.ifyou.axonory.contract.MemorySource
import com.ifyou.axonory.storage.Backup
import com.ifyou.axonory.storage.BackupIssue
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ArchivesTest {
    @get:Rule val folder = TemporaryFolder()
    private val bytes by lazy { BackupWriter(::sha).write(BackupSample(true, sum = ::sha).files()) }

    /** The provider can create but cannot delete. Rename produces a different document.
     * The old handle still reads the original bytes, so rereading it would hide a substitution. */
    private inner class Provider : ArchiveDestination {
        override val name = "provider (2).partial"
        val stage: File = folder.newFile(name)
        val publishedFile = folder.root.resolve("published (3).zip")
        var afterWrite: () -> Unit = {}
        var afterRename: () -> Unit = {}
        var published = false
        var opened = false

        override fun write(copy: (OutputStream) -> Unit) {
            stage.outputStream().use(copy)
            afterWrite()
        }
        override fun read() = stage.inputStream()
        override fun taken() = publishedFile.exists()
        override fun publish(): ArchiveDocument {
            published = true
            stage.copyTo(publishedFile)
            afterRename()
            return object : ArchiveDocument {
                override val name = publishedFile.name
                override fun read() = publishedFile.inputStream().also { opened = true }
            }
        }

        fun save(): String {
            val archives = object : Archives(folder.root, { error("synthetic provider") }) {
                override fun destination(tree: Uri, name: String) = this@Provider
            }
            return archives.scratch { true }.use {
                it.append(bytes)
                archives.publish(Uri.EMPTY, it)
            }
        }

        fun failure() = assertThrows(ArchiveFailure::class.java) { save() }.problem
    }

    @Test fun truncatedStageReportsTheProvidersActualPartialName() {
        val provider = Provider()
        provider.afterWrite = { provider.stage.writeBytes(byteArrayOf(1)) }
        val problem = provider.failure()
        assertEquals(BackupIssue.NOT_WRITTEN, problem.issue)
        assertEquals(provider.stage.name, problem.path)
        assertFalse(provider.published)
        assertArrayEquals(byteArrayOf(1), provider.stage.readBytes())
    }

    @Test fun verifyTheNewHandleAfterRenameEvenWhenTheStageStillReadsCorrectly() {
        val provider = Provider()
        provider.afterRename = { provider.publishedFile.writeBytes(byteArrayOf(1)) }
        assertEquals(provider.publishedFile.name, provider.failure().path)
        assertArrayEquals(bytes, provider.stage.readBytes())
        assertNull(Backup.check(MemorySource(provider.publishedFile.readBytes())).backup)
    }

    @Test fun sameLengthSubstitutionAfterRenameFails() {
        val provider = Provider()
        provider.afterRename = {
            val changed = bytes.copyOf()
            changed[changed.lastIndex] = 1
            provider.publishedFile.writeBytes(changed)
        }
        val problem = provider.failure()
        assertEquals(BackupIssue.CHECKSUM, problem.issue)
        assertEquals(provider.publishedFile.name, problem.path)
    }

    @Test fun aNameTakenDuringCopyProtectsBothDocuments() {
        val provider = Provider()
        provider.afterWrite = { provider.publishedFile.writeText("foreign") }
        val problem = provider.failure()
        assertEquals(BackupIssue.COLLISION, problem.issue)
        assertEquals(provider.stage.name, problem.path)
        assertFalse(provider.published)
        assertEquals("foreign", provider.publishedFile.readText())
        assertArrayEquals(bytes, provider.stage.readBytes())
    }

    @Test fun anIntactDocumentUnderANewNameCanBePublishedWithoutDeletePermission() {
        val provider = Provider()
        assertEquals(provider.publishedFile.name, provider.save())
        assertEquals(true, provider.opened)
        assertNotNull(Backup.check(MemorySource(provider.publishedFile.readBytes())).backup)
    }
}
