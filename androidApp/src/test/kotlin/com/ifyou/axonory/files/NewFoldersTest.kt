package com.ifyou.axonory.files

import com.ifyou.axonory.android.storage.PrivateFiles
import com.ifyou.axonory.contract.FolderContract
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.vault.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** New empty folders behind a document provider that gives another name when one is taken. */
class NewFoldersTest {
    @get:Rule val temporary = TemporaryFolder()
    private val base by lazy { temporary.newFolder("disk").canonicalFile }
    private val docs by lazy { DiskDocs(base) }
    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    /** The folder that a vault gets before it is filled, with private files for its drafts. */
    private fun files(name: String, id: String, drafts: File): FolderFiles {
        base.resolve("$name/.axonory").mkdirs()
        return FolderFiles(FolderStore(docs, name, ::sha), PrivateFiles(drafts.resolve(id).also { it.mkdirs() }))
    }

    @Test fun newFoldersKeepTheContract() {
        val drafts = temporary.newFolder("folderDrafts").canonicalFile
        FolderContract.verify({
            files("Папки", "0f8fad5b-d9cb-469f-a165-70867728950e", drafts)
        }) { assertTrue(base.resolve("Папки/$it").mkdir()) }
        assertTrue(base.resolve("Папки/Проект/Дизайн/Цвета.md").isFile && base.resolve("Папки/Проект/Чужая").isDirectory)
    }

    /** Somebody takes the name after the last look, so the provider gives the folder another one. */
    @Test fun aRenamedFolderNeverStaysUnderTheOtherName() {
        base.resolve("Сад/.axonory").mkdirs()
        val files = files("Сад", UUID.randomUUID().toString(), temporary.newFolder("renamedDrafts").canonicalFile)
        assertEquals(Status.OK, files.mkdir(".a"))
        docs.before = { if (it == "rename" && !base.resolve("Сад/Дизайн").exists()) assertTrue(base.resolve("Сад/Дизайн/чужое").mkdirs()) }
        assertEquals(Status.CONFLICT, files.publish(".a", "Дизайн"))
        assertEquals(setOf(".axonory", ".a", "Дизайн"), base.resolve("Сад").list()!!.toSet())
        // Now the listing tells, in other letters too.
        docs.resetCounts()
        assertEquals(Status.CONFLICT, files.publish(".a", "дизайн"))
        assertEquals(0, docs.count("rename"))
        assertEquals(Status.CONFLICT, files.rmdir("Дизайн"))
        assertEquals(Status.OK, files.rmdir(".a"))
        assertTrue(base.resolve("Сад/Дизайн/чужое").isDirectory)
        // The way back fails, and the vault still takes over nothing.
        val vault = WorkingVault(files)
        assertEquals(Status.OK, vault.initialize(null).status)
        var renames = 0
        docs.before = {
            if (it == "rename") {
                if (++renames == 1) assertTrue(base.resolve("Сад/Звук").mkdir()) else error("no access")
            }
        }
        assertEquals(Status.CONFLICT, vault.createFolder("Звук", false).status)
        assertEquals(2, renames)
        docs.before = {}
        assertEquals(emptyList<String>(), vault.folders())
        assertEquals(setOf(".axonory", "Дизайн", "Звук"), base.resolve("Сад").list()!!.toSet())
        // A refused deletion of the other name is still a refusal.
        docs.before = { if (it == "delete") error("no access") }
        assertEquals(Status.CONFLICT, files.mkdir("Дизайн"))
    }

    /** Somebody takes the name during the rename, and from then on the provider refuses everything until the vault is opened again. */
    @Test fun aStrangerIsNotTakenOverWhenTheProviderStopsInTheMiddle() {
        val id = UUID.randomUUID().toString()
        val drafts = temporary.newFolder("stoppedDrafts").canonicalFile
        val vault = WorkingVault(files("Сад", id, drafts))
        assertEquals(Status.OK, vault.initialize(null).status)
        var renamed = false
        docs.before = {
            if (renamed) error("no access")
            if (it == "rename") {
                assertTrue(base.resolve("Сад/Дизайн").mkdir())
                renamed = true
            }
        }
        assertEquals(Status.CONFLICT, vault.createFolder("Дизайн", false).status)
        docs.before = {}
        repeat(2) { assertEquals(emptyList<String>(), WorkingVault(files("Сад", id, drafts)).folders()) }
        assertEquals(Status.CONFLICT, WorkingVault(files("Сад", id, drafts)).createFolder("Дизайн", false).status)
        assertEquals(emptyList<String>(), base.resolve("Сад/Дизайн").list()!!.toList())
    }
}
