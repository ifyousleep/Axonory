@file:OptIn(com.ifyou.axonory.workflow.RunsCommands::class)

package com.ifyou.axonory.files

import com.ifyou.axonory.android.storage.PrivateFiles
import com.ifyou.axonory.contract.BackupContract
import com.ifyou.axonory.contract.BackupSample
import com.ifyou.axonory.contract.BackupWriter
import com.ifyou.axonory.contract.FolderContract
import com.ifyou.axonory.contract.MemorySource
import com.ifyou.axonory.contract.StoreContract
import com.ifyou.axonory.storage.Backup
import com.ifyou.axonory.storage.BackupIssue
import com.ifyou.axonory.storage.ExportTarget
import com.ifyou.axonory.storage.ImportSource
import com.ifyou.axonory.storage.RestoreAs
import com.ifyou.axonory.storage.VaultFolder
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.workflow.ThoughtDraft
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

class PrivateFilesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun privateStoreKeepsTheContract() {
        val root = folder.newFolder(UUID.randomUUID().toString()).canonicalFile
        WorkingVault(PrivateFiles(root)).initialize(null).checked()
        StoreContract.verify { WorkingVault(PrivateFiles(root)).store }
    }

    @Test fun newFoldersKeepTheContract() {
        val root = folder.newFolder("0f8fad5b-d9cb-469f-a165-70867728950e").canonicalFile
        FolderContract.verify({ PrivateFiles(root) }) { error(it) }
    }

    @Test fun aBackupIsRestoredIntoPrivateFiles() {
        val base = folder.newFolder().canonicalFile
        BackupContract.verify(false, ::sha) { id -> PrivateFiles(base.resolve(id).also { it.mkdirs() }) }
    }

    /** A backup must be of use without the app, too. */
    @Test fun anyProgramCanTakeTheNotesOutOfABackup() {
        val sample = BackupSample(false, sum = ::sha)
        val file = folder.newFile("backup.zip").also { it.writeBytes(BackupWriter(::sha).write(sample.files())) }
        ZipFile(file).use { zip ->
            fun bytes(name: String) = zip.getInputStream(zip.getEntry(name)).readBytes()
            assertEquals(sample.files().map { it.name }, zip.entries().toList().map { it.name }.drop(1))
            assertEquals(sample.homeText, bytes("notes/Дом.md").decodeToString())
            assertArrayEquals(sample.pictureBytes, bytes("notes/Сад/Фото/план.png"))
        }
    }

    /** Whatever the check lets through has to be a sound archive for other programs, too. */
    @Test fun anAcceptedBackupIsAValidArchive() {
        val sample = BackupSample(false, pictureSize = 300, sum = ::sha)
        val bytes = BackupWriter(::sha).write(sample.files())
        val sizes = (listOf(BackupWriter(::sha).manifest(sample.files())) + sample.files()).map { it.name to it.bytes.size }
        val file = folder.newFile("changed.zip")
        var accepted = 0
        for (at in bytes.indices) {
            for (bit in 0 until 8) {
                val changed = bytes.copyOf().also { it[at] = (it[at].toInt() xor (1 shl bit)).toByte() }
                if (Backup.check(MemorySource(changed)).backup == null) continue
                accepted++
                file.writeBytes(changed)
                // Reading to the end compares the checksums.
                ZipFile(file).use { zip ->
                    assertEquals(sizes, zip.entries().toList().map { it.name to zip.getInputStream(it).readBytes().size })
                }
                ZipInputStream(file.inputStream()).use { zip ->
                    assertEquals(sizes, generateSequence { zip.nextEntry }.map { it.name to zip.readBytes().size }.toList())
                }
            }
        }
        assertTrue(accepted > 0)
    }

    @Test fun aBackupIsRestoredOnlyIntoAnEmptyDirectory() {
        val backup = checkNotNull(Backup.check(MemorySource(BackupWriter(::sha).write(BackupSample(false, sum = ::sha).files()))).backup)
        val strange = listOf<(File) -> Unit>(
            { it.resolve("foreign.txt").writeText("mine") },
            { it.resolve(".hidden").writeText("") },
            { it.resolve("folder").mkdir() },
            { Files.createSymbolicLink(it.toPath().resolve("link"), folder.root.toPath().resolve("nowhere")) },
        )
        for (add in strange) {
            val root = folder.newFolder(UUID.randomUUID().toString()).canonicalFile.also(add)
            val before = root.list()!!.toList()
            assertEquals(BackupIssue.NOT_EMPTY, backup.restore(PrivateFiles(root), RestoreAs.FORK)?.issue)
            assertEquals(before, root.list()!!.toList())
        }
    }

    @Test fun importEditExportAndConflict() {
        val root = folder.newFolder(UUID.randomUUID().toString()).canonicalFile
        val vault = WorkingVault(PrivateFiles(root))
        // The day of another program stays as it is, so the bytes can be compared.
        val bytes = "\uFEFF---\r\next: 🌱\r\nupdated: 2026-12-31\r\n---\r\n[[Сад]]  \r\n"
        val source = object : ImportSource {
            override fun childrenAt(folder: String) = if (folder == "") {
                listOf(Item("sub", true), Item("x", false))
            } else {
                listOf(Item("a.md", false))
            }
            override fun load(path: String, binary: Boolean) = if (binary) "AP8=" else bytes
        }
        vault.initialize(source).checked()
        val path = "sub/a.md"
        var doc = WorkingBrowser(vault).open(path)
        val id = doc.version!!.noteId
        repeat(3) {
            val result = doc.save(doc.body + "!")
            assertTrue(result.success)
            assertNotEquals(doc.version!!.revision, result.document.version!!.revision)
            doc = result.document
            assertEquals(id, doc.version!!.noteId)
        }
        val file = root.resolve("$id.md")
        assertArrayEquals((bytes + "!!!").encodeToByteArray(), file.readBytes())
        assertEquals(bytes + "!!", vault.previous(doc.version!!).text)
        val new = vault.create("new.md", "new").document!!
        val moved = vault.rename(new.version!!, "sub/new.md").document!!
        assertEquals(new.version!!.noteId, moved.version!!.noteId)
        assertNotEquals(new.version!!.noteId, vault.create("new.md", "").document!!.version!!.noteId)
        val exported = mutableMapOf<String, String?>()
        val target = object : ExportTarget {
            override fun add(path: String, binary: Boolean, data: String?): Status {
                if (path in exported) return Status.CONFLICT
                exported[path] = data
                return Status.OK
            }
        }
        vault.exportTo(target).checked()
        assertEquals(Status.CONFLICT, vault.exportTo(target).status)
        assertEquals(bytes + "!!!", exported[path])
        assertEquals("AP8=", exported["x"])
        assertTrue(file.setReadOnly())
        assertEquals(Status.ACCESS, doc.save("retry").status)
        assertTrue(file.setWritable(true))
        val retry = WorkingBrowser(WorkingVault(PrivateFiles(root))).open(path)
        assertEquals("retry", retry.initial)
        val fresh = retry.save("retry").document
        file.writeText("external")
        assertEquals(Status.CONFLICT, fresh.save("mine").status)
        assertEquals("external", file.readText())
        file.delete()
        Files.createSymbolicLink(file.toPath(), folder.newFile().toPath())
        assertNotEquals(Status.OK, vault.read(path).status)
    }

    @Test fun deletedNoteReturnsAndPurgedOneLeavesNoText() {
        val root = folder.newFolder(UUID.randomUUID().toString()).canonicalFile
        val vault = WorkingVault(PrivateFiles(root))
        vault.initialize(null).checked()
        val control = BoardController(vault.store)
        val note = vault.create("a.md", "один").document!!.save("два").document.version!!
        vault.delete(note).checked()
        assertEquals("два", vault.restore(control.trash().items!!.single().version).checked().document!!.body)
        vault.delete(vault.read("a.md").document!!.version!!).checked()
        vault.purge(control.trash().items!!.single().version).checked()
        assertEquals(listOf("index", "log"), root.list()!!.sorted() - VaultFolder.derived.toSet())
        for (name in listOf("index", "log")) assertThrows(IllegalArgumentException::class.java) { PrivateFiles(root).put(name, "", null) }
    }

    @Test fun erasedVaultLeavesTheOthersAlone() {
        val roots = folder.root.canonicalFile
        val ids = List(2) { UUID.randomUUID().toString() }.sorted()
        for (id in ids) WorkingVault(PrivateFiles(folder.newFolder(id).canonicalFile)).also { it.initialize(null) }.create("a.md", id)
        assertEquals(ids, privateVaults(roots))
        for (wrong in listOf("..", "", ids[0] + "/../" + ids[1])) {
            assertThrows(IllegalArgumentException::class.java) { eraseVault(roots, wrong) }
        }
        eraseVault(roots, ids[0])
        assertEquals(listOf(ids[1]), roots.list()!!.toList())
        // The process ended between the two steps.
        assertTrue(folder.newFolder(ids[0] + ".deleted").resolve("index").createNewFile())
        assertEquals(listOf(ids[1]), privateVaults(roots))
        assertEquals(listOf(ids[1]), roots.list()!!.toList())
        assertEquals(ids[1], WorkingBrowser(WorkingVault(PrivateFiles(roots.resolve(ids[1])))).open("a.md").body)
    }

    @Test fun rootReplacedByALinkIsRefused() {
        val root = folder.newFolder(UUID.randomUUID().toString()).canonicalFile
        val disk = PrivateFiles(root)
        assertEquals(Status.OK, disk.put("a.md", null, "текст"))
        val outside = folder.newFolder("outside")
        outside.resolve("a.md").writeText("текст")
        assertTrue(root.renameTo(root.resolveSibling("moved")))
        Files.createSymbolicLink(root.toPath(), outside.toPath())
        fun refused(action: () -> Unit) = assertThrows(IllegalArgumentException::class.java) { action() }
        refused { disk.put("new.md", null, "x") }
        refused { disk.put("a.md", "текст", "x") }
        refused { disk.put("a.md", "текст", null) }
        refused { disk.fetch("a.md") }
        refused { disk.remember("x") }
        refused { disk.recall() }
        refused { disk.rememberSearch(0, "x") }
        refused { disk.recallSearch(0) }
        refused { disk.drafts() }
        refused { disk.sweep() }
        assertEquals(emptyMap<String, String>(), disk.stamps(listOf("a.md")))
        assertEquals(listOf("a.md"), outside.list()!!.toList())
        assertEquals("текст", outside.resolve("a.md").readText())
    }

    @Test fun onlyStagesOfInterruptedWritesAreSwept() {
        val root = folder.newFolder(UUID.randomUUID().toString()).canonicalFile
        val disk = PrivateFiles(root)
        WorkingVault(disk).initialize(null).checked()
        assertEquals(Status.OK, disk.put("stage.draft", null, "черновик"))
        disk.remember("words")
        root.resolve("foreign.tmp").writeText("mine")
        val kept = root.list()!!.toSet()
        // The same name that an interrupted write leaves.
        repeat(2) { File.createTempFile("stage", ".tmp", root).writeText("слова") }
        assertEquals(kept.size + 2, disk.leftovers().size)
        disk.sweep()
        assertEquals(kept, root.list()!!.toSet())
        assertEquals("черновик", disk.fetch("stage.draft").text)
    }

    /** A write stages only regular files, so anything else under such a name is not ours. */
    @Test fun aFolderOrALinkNamedLikeAStageIsNotSwept() {
        val root = folder.newFolder(UUID.randomUUID().toString()).canonicalFile
        val target = folder.newFile("target").also { it.writeText("mine") }
        assertTrue(root.resolve("stage1.tmp").mkdir())
        Files.createSymbolicLink(root.toPath().resolve("stage2.tmp"), target.toPath())
        Files.createSymbolicLink(root.toPath().resolve("stage3.tmp"), folder.root.toPath().resolve("nowhere"))
        root.resolve("stage4.tmp").writeText("слова")
        PrivateFiles(root).sweep()
        assertEquals(listOf("stage1.tmp", "stage2.tmp", "stage3.tmp"), root.list()!!.sorted())
        assertEquals("mine", target.readText())
    }

    @Test fun aFileIsMissingOnlyWhenItIsGone() {
        val root = folder.newFolder(UUID.randomUUID().toString()).canonicalFile
        val disk = PrivateFiles(root)
        assertEquals(Status.OK, disk.put("a.bin", null, "AAAA"))
        // Too large to be read, and still there.
        java.io.RandomAccessFile(root.resolve("b.bin"), "rw").use { it.setLength(17L * 1024 * 1024) }
        Files.createSymbolicLink(root.resolve("c.bin").toPath(), root.resolve("none").toPath())
        val names = listOf("a.bin", "b.bin", "c.bin", "d.bin")
        assertEquals(setOf("d.bin"), disk.missing(names))
        assertTrue(root.resolve("a.bin").delete())
        assertEquals(setOf("a.bin", "d.bin"), disk.missing(names))
    }

    @Test fun restartAfterPublication() {
        val root = folder.newFolder(UUID.randomUUID().toString()).canonicalFile
        val disk = PrivateFiles(root)
        val vault = WorkingVault(disk)
        vault.initialize(null).checked()
        val old = vault.create("test.md", "base").document!!
        val id = old.version!!.noteId
        val interrupted = object : WorkingFiles by disk {
            override fun put(name: String, expected: String?, value: String?): Status {
                if (name == "log" && expected!!.lines()[2].isNotEmpty()) return Status.FAILED
                return disk.put(name, expected, value)
            }
        }
        val doc = WorkingVault(interrupted).read("test.md").document!!
        assertFalse(doc.save("new").success)
        assertEquals("new", root.resolve("$id.md").words())
        assertTrue(root.resolve("$id.draft").exists())
        val restarted = WorkingVault(PrivateFiles(root))
        val recovered = restarted.read("test.md").document!!
        assertEquals("new", recovered.body)
        assertEquals(id, recovered.version!!.noteId)
        assertNotEquals(old.version!!.revision, recovered.version!!.revision)
        assertFalse(root.resolve("$id.draft").exists())
        assertEquals("base", restarted.previous(recovered.version!!).text?.words())
    }

    @Test fun invalidUtf8ThoughtDraftDoesNotWedgeStore() {
        val root = folder.newFolder(UUID.randomUUID().toString()).canonicalFile
        val disk = PrivateFiles(root)
        val vault = WorkingVault(disk)
        vault.initialize(null).checked()
        val draftFile = root.resolve("thought.draft")
        draftFile.writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
        assertNull(vault.store.thoughtDraft())
        assertTrue(vault.store.keepThoughtDraft(ThoughtDraft("после сбоя")))
        assertEquals("после сбоя", vault.store.thoughtDraft()?.text)
        assertTrue(vault.store.keepThoughtDraft(null))
        assertFalse(draftFile.exists())
    }
}
