package com.ifyou.axonory.files

import com.ifyou.axonory.TestAppStrings
import com.ifyou.axonory.contract.BackupSample
import com.ifyou.axonory.contract.BackupWriter
import com.ifyou.axonory.contract.MemorySource
import com.ifyou.axonory.storage.Backup
import com.ifyou.axonory.storage.BackupIssue
import com.ifyou.axonory.storage.RestoreAs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RestorePublicationTest {
    @get:Rule val temporary = TemporaryFolder()
    private val base by lazy { temporary.newFolder("disk").canonicalFile }
    private val docs by lazy { DiskDocs(base) }

    @Test fun failedIndexCreationAllowsANewOriginalWithoutDeletingTheOldChild() {
        val sample = BackupSample(true, sum = ::sha)
        val backup = checkNotNull(Backup.check(MemorySource(BackupWriter(::sha).write(sample.files()))).backup)
        val parent = base.resolve("parent").also { check(it.mkdir()) }
        val drafts = temporary.newFolder("drafts").canonicalFile
        val stage = temporary.newFolder("restore").canonicalFile.resolve(sample.identity)
        val fail = object : Docs by docs {
            override fun create(parent: String, name: String, data: ByteArray?): Node {
                check(!name.startsWith(".index."))
                return docs.create(parent, name, data)
            }
        }
        fun restore(provider: Docs) = Folders(provider, "tree", parent.name, drafts, TestAppStrings)
            .restore(sample.identity, stage, backup, RestoreAs.ORIGINAL, { true }) {}
        assertThrows(ArchiveFailure::class.java) { restore(fail) }
        val first = parent.listFiles()!!.single()
        val service = first.resolve(".axonory")
        assertTrue(stage.resolve("link").isFile)
        assertTrue(service.resolve("${sample.home}.0").isFile)
        assertTrue(service.resolve("${sample.deleted}.trash").isFile)
        assertFalse(service.resolve("index").exists())
        service.resolve("foreign").writeText("keep")
        val before = first.walk().filter { it.isFile }.associateWith { it.readBytes() }
        val next = restore(docs)
        assertNotEquals(first.name, next.name)
        assertTrue(base.resolve(next.key).resolve(".axonory/index").isFile)
        for ((file, bytes) in before) assertArrayEquals(bytes, file.readBytes())
        assertEquals(0, docs.count("delete"))
    }

    @Test fun completeIndexStageAndLostRenameAcknowledgmentBothProtectTheOriginal() {
        val sample = BackupSample(true, sum = ::sha)
        val backup = checkNotNull(Backup.check(MemorySource(BackupWriter(::sha).write(sample.files()))).backup)
        for (published in listOf(false, true)) {
            val parent = base.resolve("parent-$published").also { check(it.mkdir()) }
            val drafts = temporary.newFolder("drafts-$published").canonicalFile
            val stage = temporary.newFolder("restore-$published").canonicalFile.resolve(sample.identity)
            val fail = object : Docs by docs {
                override fun rename(key: String, name: String): Node {
                    if (name != "index") return docs.rename(key, name)
                    if (published) docs.rename(key, name)
                    error("lost confirmation")
                }
            }
            fun folders(provider: Docs) = Folders(provider, "tree", parent.name, drafts, TestAppStrings)
            fun restore(provider: Docs) = folders(provider).restore(sample.identity, stage, backup, RestoreAs.ORIGINAL, { true }) {}
            assertThrows(ArchiveFailure::class.java) { restore(fail) }
            val child = parent.listFiles()!!.single()
            assertEquals(published, child.resolve(".axonory/index").isFile)
            val failure = assertThrows(ArchiveFailure::class.java) { restore(docs) }
            assertEquals(BackupIssue.NOT_EMPTY, failure.problem.issue)
            assertEquals(child, parent.listFiles()!!.single())
            assertTrue(stage.resolve("link").isFile)
            assertTrue(stage.resolve(sample.identity).resolve("${sample.plan}.draft").isFile)
            assertEquals(sample.identity, folders(docs).open(child.relativeTo(base).path).vault.identity)
        }
    }
}
