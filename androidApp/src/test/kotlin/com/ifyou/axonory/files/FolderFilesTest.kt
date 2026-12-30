@file:OptIn(com.ifyou.axonory.workflow.RunsCommands::class)

package com.ifyou.axonory.files

import com.ifyou.axonory.TestAppStrings
import com.ifyou.axonory.android.storage.PrivateFiles
import com.ifyou.axonory.contract.BackupContract
import com.ifyou.axonory.contract.BackupSample
import com.ifyou.axonory.contract.BackupWriter
import com.ifyou.axonory.contract.MemorySource
import com.ifyou.axonory.contract.StoreContract
import com.ifyou.axonory.storage.Backup
import com.ifyou.axonory.storage.BackupIssue
import com.ifyou.axonory.storage.FileValue
import com.ifyou.axonory.storage.ImportSource
import com.ifyou.axonory.storage.RestoreAs
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.workflow.ThoughtDraft
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlin.time.measureTimedValue

/** Behaves like the storage provider of the system: never overwrites, renames to a free name. */
internal class DiskDocs(private val base: File) : Docs {
    var budget = Int.MAX_VALUE
    var before: (String) -> Unit = {}
    private fun file(key: String) = base.resolve(key)
    private fun change(name: String) {
        before(name)
        if (budget-- <= 0) error("stopped")
    }
    private fun free(parent: File, name: String) = generateSequence(0) { it + 1 }
        .map { parent.resolve(if (it == 0) name else "$name ($it)") }.first { !it.exists() }
    private fun node(file: File) = Node(
        file.name,
        file.relativeTo(base).path,
        file.isDirectory,
        stamp = Stamp(file.lastModified(), file.length()),
    )

    val listed = java.util.concurrent.ConcurrentLinkedQueue<String>()
    val counts = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
    private fun bump(op: String) = counts.computeIfAbsent(op) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet()
    fun resetCounts() {
        counts.clear()
        listed.clear()
        reads.set(0)
    }
    fun count(op: String) = counts[op]?.get() ?: 0

    override fun children(parent: String) = checkNotNull(file(parent).listFiles()).map(::node).also {
        listed += parent
        bump("children")
    }
    override fun find(key: String) = node(file(key).also { check(it.exists()) }).also { bump("find") }
    val reads = java.util.concurrent.atomic.AtomicInteger()
    override fun read(key: String) = file(key).readBytes().also {
        bump("read")
        if (key.endsWith(".md")) reads.incrementAndGet()
    }
    override fun create(parent: String, name: String, data: ByteArray?): Node {
        bump("create")
        val target = free(file(parent).also { check(it.isDirectory) }, name.replace('?', '_'))
        if (data == null) {
            change("mkdir")
            check(target.mkdir())
        } else {
            // A stop may leave an empty file or a part of the text.
            change("create")
            target.createNewFile()
            change("part")
            target.writeBytes(data.copyOf(data.size / 2))
            change("write")
            target.writeBytes(data)
            bump("sync")
        }
        return node(target)
    }
    override fun write(key: String, data: ByteArray, sync: Boolean) {
        bump("write")
        val target = file(key).also { check(it.isFile) }
        change("empty")
        target.writeBytes(ByteArray(0))
        change("part")
        target.writeBytes(data.copyOf(data.size / 2))
        change("write")
        target.writeBytes(data)
        if (sync) bump("sync")
    }
    override fun rename(key: String, name: String): Node {
        bump("rename")
        change("rename")
        val target = free(file(key).parentFile!!, name)
        check(file(key).renameTo(target))
        return node(target)
    }
    override fun delete(key: String) {
        bump("delete")
        change("delete")
        check(file(key).deleteRecursively())
    }
}

class FolderFilesTest {
    @get:Rule val temporary = TemporaryFolder()
    private val base by lazy { temporary.newFolder("disk").canonicalFile }
    private val docs by lazy { DiskDocs(base) }
    private var installs = 0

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
        val before = tree()
        val next = restore(docs)
        assertNotEquals(first.name, next.name)
        assertTrue(base.resolve(next.key).resolve(".axonory/index").isFile)
        for ((key, text) in before) assertEquals(text, base.resolve(key).readText())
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

    /** Every installation starts with empty private data. */
    private fun folders(root: String = "Документы") = Folders(
        docs,
        "tree",
        root,
        temporary.newFolder("app${installs++}").canonicalFile,
        TestAppStrings,
    )
    private fun refusal(action: () -> Unit) = assertThrows(Refusal::class.java) { action() }.message!!
    private fun tree() = base.walk().filter { it.isFile }.associate { it.relativeTo(base).path to it.readText() }

    @Test fun storeOfAFolderKeepsTheContract() {
        base.resolve("Документы").mkdir()
        val drafts = temporary.newFolder("contractDrafts").canonicalFile
        val key = Folders(docs, "tree", "Документы", drafts, TestAppStrings).create("Заметки").link.key
        StoreContract.verify { Folders(docs, "tree", key, drafts, TestAppStrings).open().vault.store }
    }

    /** The folder that a vault gets before it is filled, with private files for its drafts. */
    private fun files(name: String, id: String, drafts: File): FolderFiles {
        base.resolve("$name/.axonory").mkdirs()
        return FolderFiles(FolderStore(docs, name, ::sha), PrivateFiles(drafts.resolve(id).also { it.mkdirs() }))
    }

    @Test fun aBackupIsRestoredIntoAFolder() {
        val drafts = temporary.newFolder("restoredDrafts").canonicalFile
        BackupContract.verify(true, ::sha) { id -> files(id, id, drafts) }
    }

    /** The notes, the service folder and the private files for drafts all have to be new. */
    @Test fun aBackupIsRestoredOnlyIntoAnEmptyFolder() {
        val sample = BackupSample(true, sum = ::sha)
        val backup = checkNotNull(Backup.check(MemorySource(BackupWriter(::sha).write(sample.files()))).backup)
        for ((i, place) in listOf("folder/foreign.txt", "folder/.hidden", "folder/.axonory/foreign", "drafts/foreign.tmp").withIndex()) {
            val drafts = temporary.newFolder("strange$i").canonicalFile
            val target = files("Чужое $i", sample.identity, drafts)
            val file = if (place.startsWith("folder/")) {
                base.resolve("Чужое $i").resolve(place.removePrefix("folder/"))
            } else {
                drafts.resolve(sample.identity).resolve(place.removePrefix("drafts/"))
            }
            file.writeText("mine")
            assertEquals(place, BackupIssue.NOT_EMPTY, backup.restore(target, RestoreAs.ORIGINAL)?.issue)
            assertEquals("mine", file.readText())
            assertFalse(base.resolve("Чужое $i/.axonory/log").exists())
        }
    }

    /** The app stops before every change of the disk. What is left is never opened as a part of a vault. */
    @Test fun aStoppedRestorationIsNoVault() {
        val sample = BackupSample(true, sum = ::sha)
        val backup = checkNotNull(Backup.check(MemorySource(BackupWriter(::sha).write(sample.files()))).backup)
        var stop = 0
        do {
            val name = "Копия $stop"
            val drafts = temporary.newFolder("stopped$stop").canonicalFile
            val target = files(name, sample.identity, drafts)
            docs.budget = stop++
            val problem = backup.restore(target, RestoreAs.ORIGINAL)
            docs.budget = Int.MAX_VALUE
            val opened = runCatching { Folders(docs, "tree", name, drafts, TestAppStrings).open().vault }.getOrNull()
            if (problem != null) assertEquals(BackupIssue.NOT_WRITTEN, problem.issue)
            if (problem == null) checkNotNull(opened)
            // Only the last renaming can still be finished, and then everything is there.
            opened?.contents()?.let { assertEquals(listOf(2, 1, 1, 1), listOf(it.notes, it.drafts, it.trashed, it.attachments)) }
        } while (problem != null)
        assertTrue(stop > 30)
    }

    @Test fun createdVaultIsFoundAgainAfterReinstallation() {
        base.resolve("Документы").mkdir()
        val opened = folders().create("Заметки")
        assertEquals("Документы/Заметки", opened.link.key)
        assertEquals("Заметки", opened.link.name)
        val doc = opened.vault.create("Мысль.md", "один").document!!.save("два").document
        assertEquals("два", base.resolve("Документы/Заметки/Мысль.md").readText())
        assertTrue(doc.checkpoint("черновик"))
        assertFalse(tree().values.any { "черновик" in it })
        val again = folders("Документы/Заметки").open()
        assertEquals(opened.vault.identity, again.vault.identity)
        val note = again.vault.read("Мысль.md").document!!
        assertEquals(doc.version, note.version)
        assertEquals("два", note.initial)
        assertEquals("один", again.vault.previous(note.version!!).text)
        assertTrue(note.save("три").success)
        assertEquals("три", base.resolve("Документы/Заметки/Мысль.md").readText())
    }

    /** A listing tells whether an attachment is there, also for one that was written a moment ago and has no stamp yet. */
    @Test fun attachmentsAreLookedForWithoutReading() {
        base.resolve("Сад/.axonory").mkdirs()
        base.resolve("Сад/Фото").mkdir()
        base.resolve("Сад/Пусто").mkdir()
        fun sum(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        val drafts = temporary.newFolder(UUID.randomUUID().toString()).canonicalFile
        val files = FolderFiles(FolderStore(docs, "Сад", ::sum), PrivateFiles(drafts))
        assertEquals(Status.OK, files.put("/Фото/Лук.png", null, "AAAA"))
        docs.resetCounts()
        assertEquals(emptyMap<String, String>(), files.stamps(listOf("/Фото/Лук.png")))
        val names = listOf("/Фото/Лук.png", "/Фото/лук.PNG", "/Фото/Чай.png", "/Пусто/Лук.png", "/Нет/Лук.png")
        assertEquals(names.drop(2).toSet(), files.missing(names))
        assertEquals(0, docs.count("read"))
        // The stage of an interrupted write is the file, as soon as it is complete.
        val picture = base.resolve("Сад/Фото/Лук.png")
        val hash = sum(picture.readBytes()).take(16)
        assertTrue(picture.renameTo(picture.resolveSibling(".Лук.png.$hash.axonory")))
        picture.resolveSibling(".Чай.png.$hash.axonory").writeText("не всё")
        assertEquals(names.drop(2).toSet(), files.missing(names - "/Фото/лук.PNG"))
        assertTrue(picture.exists())
        // A folder that cannot be listed proves nothing.
        val blind = object : Docs by docs {
            override fun children(parent: String) = if (parent == "Сад") docs.children(parent) else error("denied")
        }
        assertEquals(setOf("/Нет/Лук.png"), FolderFiles(FolderStore(blind, "Сад", ::sum), PrivateFiles(drafts)).missing(names))
    }

    @Test fun emptyFolderWithTheSameNameIsUsedAsItIs() {
        base.resolve("Документы/Заметки").mkdirs()
        assertEquals("Документы/Заметки", folders("Документы/Заметки").create("Заметки").link.key)
        base.resolve("Документы/Дом").mkdirs()
        assertEquals("Документы/Дом", folders().create("дом").link.key)
        assertTrue(refusal { folders("Документы/Дом").create("Другое") }.contains("vault already exists"))
    }

    @Test fun foreignFoldersAreRefusedAndStayUntouched() {
        base.resolve("Документы/Obsidian/.obsidian").mkdirs()
        base.resolve("Документы/Obsidian/a.md").writeText("чужое")
        base.resolve("Битое/.axonory").mkdirs()
        base.resolve("Битое/.axonory/index").writeText("?")
        folders().create("Моё")
        val before = tree()
        docs.budget = 0
        assertTrue(refusal { folders("Документы/Obsidian").open() }.contains("Import folder copy"))
        assertTrue(refusal { folders().open() }.contains("Моё"))
        assertTrue(refusal { folders("Битое").open() }.contains("corrupted"))
        assertTrue(refusal { folders("Документы/Нет").open() }.contains("No access"))
        assertTrue(refusal { folders().create("Obsidian") }.contains("already exists"))
        assertTrue(refusal { folders().create("a/b") }.contains("folder name"))
        assertEquals(before, tree())
    }

    @Test fun failedCreationLeavesNothing() {
        base.resolve("Документы").mkdir()
        for (stop in 0..6) {
            docs.budget = stop
            val result = runCatching { folders().create("Заметки") }
            docs.budget = Int.MAX_VALUE
            if (result.isSuccess) continue
            // The app may also have been stopped before it could clean up. What is left is no vault or an empty one.
            base.resolve("Документы").listFiles()!!.forEach {
                val left = runCatching { folders("Документы/${it.name}").open() }
                left.onSuccess { found -> assertTrue(found.vault.list("").checked().items.isEmpty()) }
                    .onFailure { error -> assertTrue("$error", error is Refusal) }
                it.deleteRecursively()
            }
        }
        base.resolve("Документы").listFiles()!!.forEach { it.deleteRecursively() }
        assertEquals("Заметки", folders().create("Заметки").link.name)
    }

    /** Stop before every change on the disk, with half written files, and open the folder on a new installation. */
    @Test fun anyStopKeepsConfirmedText() {
        fun run(work: (WorkingVault) -> Unit): Int {
            var stop = 0
            while (true) {
                base.listFiles()!!.forEach { it.deleteRecursively() }
                base.resolve("Документы").mkdir()
                docs.budget = Int.MAX_VALUE
                val vault = folders().create("Заметки").vault
                vault.create("a.md", "старый").document!!
                docs.budget = stop
                work(vault)
                if (docs.budget > 0) return stop
                docs.budget = Int.MAX_VALUE
                val again = folders("Документы/Заметки").open().vault
                val items = again.list("").checked().items.map { it.name }
                assertTrue("step $stop $items", items.any { it == "a.md" || it == "b.md" })
                for (name in items) {
                    val note = again.read(name).document!!
                    assertFalse("step $stop", note.conflict)
                    assertTrue(note.body, note.body in listOf("старый", "новый текст"))
                    assertEquals(note.body, base.resolve("Документы/Заметки/$name").readText())
                    assertTrue(note.save(note.body + "!").success)
                }
                val shown = base.resolve("Документы/Заметки").listFiles()!!.map { it.name }.filter { !it.startsWith(".") }
                assertEquals("step $stop", items.sorted(), shown.sorted())
                stop++
            }
        }
        assertTrue(run { it.read("a.md").document!!.save("новый текст") } > 15)
        assertTrue(run { it.create("b.md", "новый текст") } > 10)
        assertTrue(run { it.rename(it.read("a.md").document!!.version!!, "b.md") } > 10)
    }

    /** Another device writes the log without the spare file, and then its copy arrives cut. */
    @Test fun forgottenSpareLogNeverReplacesANewerOne() {
        base.resolve("Документы").mkdir()
        val vault = folders().create("Заметки").vault
        vault.create("a.md", "a")
        val service = base.resolve("Документы/Заметки/.axonory")
        val old = service.resolve("log").readText()
        vault.create("b.md", "b")
        service.resolve("log.next").writeText(old)
        val again = folders("Документы/Заметки").open().vault
        assertEquals(2, again.list("").items.size)
        assertEquals("", service.resolve("log.next").readText())
        service.resolve("log").writeText(service.resolve("log").readText().dropLast(5))
        assertEquals(Status.FAILED, folders("Документы/Заметки").open().vault.list("").status)
    }

    /** Both slots for previous versions are taken, so they and the log are written in place. */
    @Test fun anyStopOfALaterSaveKeepsConfirmedText() {
        var stop = 0
        while (true) {
            base.listFiles()!!.forEach { it.deleteRecursively() }
            base.resolve("Документы").mkdir()
            docs.budget = Int.MAX_VALUE
            val vault = folders().create("Заметки").vault
            var doc = vault.create("a.md", "x").document!!
            for (text in listOf("xстарый", "xпрежний", "xстарый")) doc = doc.save(text).document
            docs.budget = stop
            doc.save("новый")
            val done = docs.budget > 0
            docs.budget = Int.MAX_VALUE
            val again = folders("Документы/Заметки").open().vault
            val note = again.read("a.md").document!!
            assertFalse("step $stop", note.conflict)
            assertTrue(note.body, note.body == "новый" || (!done && note.body == "xстарый"))
            assertEquals(note.body, base.resolve("Документы/Заметки/a.md").readText())
            assertTrue("step $stop", again.previous(note.version!!).text in listOf("xстарый", "xпрежний"))
            var next = note
            repeat(3) { next = next.save("$it").also { saved -> assertTrue("step $stop", saved.success) }.document }
            val service = base.resolve("Документы/Заметки/.axonory")
            assertEquals("", service.resolve("log.next").readText())
            assertEquals(listOf("index", "log", "log.next"), service.list()!!.filter { !it.contains(note.version!!.noteId) }.sorted())
            if (done) break
            stop++
        }
        assertTrue("stop was $stop", stop >= 18)
    }

    @Test fun everydayTaskChangeMinimizesDocsCalls() {
        base.resolve("Документы").mkdir()
        val vault = folders().create("Заметки").vault
        val board = BoardController(vault.store)
        val project = board.show(null, com.ifyou.axonory.workflow.CreateProject(Paths.document(vault.identity, "Дом.md")!!, "Дом"))
            .board!!.destinations.single().version
        val created = com.ifyou.axonory.workflow.CreateTask(
            Paths.document(vault.identity, "Задача.md")!!,
            project,
            "Задача",
            com.ifyou.axonory.knowledge.Priority.LOW,
        )
        val initial = board.show("Дом", created).board!!.note(created.noteId)!!
        // Warm both backup slots (.0 and .1) so subsequent changes write slots in place like everyday usage.
        val warm1 = board.show(
            "Дом",
            com.ifyou.axonory.workflow.ChangePriority(initial.version, com.ifyou.axonory.knowledge.Priority.MEDIUM),
        )
            .board!!.note(created.noteId)!!
        val warm2 = board.show("Дом", com.ifyou.axonory.workflow.ChangePriority(warm1.version, com.ifyou.axonory.knowledge.Priority.HIGH))
            .board!!.note(created.noteId)!!

        docs.resetCounts()
        val closed = board.show("Дом", com.ifyou.axonory.workflow.ChangeStatus(warm2.version, com.ifyou.axonory.knowledge.TaskStatus.DONE))
        assertTrue(closed.confirmed)
        val closeCounts = mapOf(
            "read" to docs.count("read"),
            "write" to docs.count("write"),
            "create" to docs.count("create"),
            "delete" to docs.count("delete"),
            "rename" to docs.count("rename"),
            "find" to docs.count("find"),
            "children" to docs.count("children"),
            "sync" to docs.count("sync"),
        )
        assertTrue("close counts: $closeCounts", closeCounts.getValue("read") <= 6)
        assertTrue("close counts: $closeCounts", closeCounts.getValue("write") <= 6)
        assertTrue("close counts: $closeCounts", closeCounts.getValue("sync") <= 6)
        assertEquals("close counts: $closeCounts", 0, closeCounts["find"])
        assertEquals("close counts: $closeCounts", 0, closeCounts["children"])

        val noteAfterClose = closed.board!!.note(created.noteId)!!
        docs.resetCounts()
        val reprioritized = board.show(
            "Дом",
            com.ifyou.axonory.workflow.ChangePriority(noteAfterClose.version, com.ifyou.axonory.knowledge.Priority.LOW),
        )
        assertTrue(reprioritized.confirmed)
        val prioCounts = mapOf(
            "read" to docs.count("read"),
            "write" to docs.count("write"),
            "create" to docs.count("create"),
            "delete" to docs.count("delete"),
            "rename" to docs.count("rename"),
            "find" to docs.count("find"),
            "children" to docs.count("children"),
            "sync" to docs.count("sync"),
        )
        assertTrue("priority counts: $prioCounts", prioCounts.getValue("read") <= 6)
        assertTrue("priority counts: $prioCounts", prioCounts.getValue("write") <= 6)
        assertTrue("priority counts: $prioCounts", prioCounts.getValue("sync") <= 6)
        assertEquals("priority counts: $prioCounts", 0, prioCounts["find"])
        assertEquals("priority counts: $prioCounts", 0, prioCounts["children"])
    }

    @Test fun interruptedCommitAfterIntentReusesSpareLogSafely() {
        for (crashPhase in listOf("empty", "part")) {
            base.listFiles()!!.forEach { it.deleteRecursively() }
            base.resolve("Документы").mkdir()
            docs.before = {}
            docs.budget = Int.MAX_VALUE
            val vault = folders().create("Заметки").vault
            var doc = vault.create("a.md", "v0").document!!
            doc = doc.save("v1").document
            doc = doc.save("v2").document
            var hit = false
            docs.before = { op ->
                if (!hit && op == crashPhase && base.resolve("Документы/Заметки/a.md").readText() == "v3") {
                    hit = true
                    docs.budget = 0
                }
            }
            assertFalse("phase $crashPhase", doc.save("v3").success)
            assertTrue("phase $crashPhase must trigger crash", hit)
            docs.before = {}
            docs.budget = Int.MAX_VALUE
            val reopened = folders("Документы/Заметки").open().vault
            val note = reopened.read("a.md").document!!
            assertFalse("phase $crashPhase", note.conflict)
            assertEquals("phase $crashPhase", "v3", note.body)
            assertEquals("phase $crashPhase", "v2", reopened.previous(note.version!!).text)
            assertEquals("phase $crashPhase", "", base.resolve("Документы/Заметки/.axonory/log.next").readText())
        }
    }

    @Test fun failedReplaceCleansUpIntentSpareAndRecoversCleanly() {
        base.resolve("Документы").mkdir()
        val vault = folders().create("Заметки").vault
        val doc = vault.create("a.md", "v0").document!!
        val file = base.resolve("Документы/Заметки/a.md")
        docs.before = { op ->
            if (op == "write" && file.parentFile!!.listFiles()!!.any { it.name.startsWith(".a.md.") }) {
                file.writeText("чужой")
            }
        }
        assertEquals(Status.CONFLICT, doc.save("мой").status)
        docs.before = {}
        assertEquals("чужой", file.readText())
        assertEquals("", base.resolve("Документы/Заметки/.axonory/log.next").readText())
        val reopened = folders("Документы/Заметки").open().vault
        assertEquals("чужой", reopened.read("a.md").document!!.body)
    }

    @Test fun postRenameVerificationFailureStopsBeforeFinalCommit() {
        base.resolve("Документы").mkdir()
        val file = base.resolve("Документы/Заметки/a.md")
        var corruptOnce = false
        val flakyDocs = object : Docs by docs {
            override fun read(key: String): ByteArray {
                val bytes = docs.read(key)
                if (corruptOnce && key == "Документы/Заметки/a.md") {
                    corruptOnce = false
                    return "corrupted".encodeToByteArray()
                }
                return bytes
            }
        }
        val vault = Folders(
            flakyDocs,
            "tree",
            "Документы",
            temporary.newFolder("flaky").canonicalFile,
            TestAppStrings,
        ).create("Заметки").vault
        val doc = vault.create("a.md", "v0").document!!
        docs.before = { op -> if (op == "rename") corruptOnce = true }
        assertFalse(doc.save("v1").success)
        docs.before = {}
        assertEquals("v1", file.readText())
        val reopened = folders("Документы/Заметки").open().vault
        val note = reopened.read("a.md").document!!
        assertFalse(note.conflict)
        assertEquals("v1", note.body)
        assertEquals("v0", reopened.previous(note.version!!).text)
    }

    @Test fun rollbackOfCollidingCreateDoesNotReuseIntentSpare() {
        base.resolve("Документы").mkdir()
        val vault = folders().create("Заметки").vault
        val file = base.resolve("Документы/Заметки/dup.md")
        docs.before = { op ->
            if (op == "create" && !file.exists()) {
                file.writeText("чужой")
            }
        }
        assertEquals(Status.CONFLICT, vault.create("dup.md", "мой").status)
        docs.before = {}
        assertEquals("чужой", file.readText())
        val reopened = folders("Документы/Заметки").open().vault
        assertTrue(reopened.list("").checked().items.isEmpty())
        assertEquals("", base.resolve("Документы/Заметки/.axonory/log.next").readText())
    }

    @Test fun damagedLogIsNotGuessed() {
        base.resolve("Документы").mkdir()
        val vault = folders().create("Заметки").vault
        vault.create("a.md", "один").document!!.save("два")
        val log = base.resolve("Документы/Заметки/.axonory/log")
        log.writeText(log.readText().dropLast(3))
        assertNotEquals(Status.OK, folders("Документы/Заметки").open().vault.list("").status)
    }

    /** The same for the way to the trash, back and out of it. The provider has no atomic step at all. */
    @Test fun anyStopLeavesADeletedNoteInOnePlace() {
        fun run(prepare: Boolean, purge: Boolean = false, work: (WorkingVault, Version) -> Unit): Int {
            var stop = 0
            while (true) {
                base.listFiles()!!.forEach { it.deleteRecursively() }
                base.resolve("Документы").mkdir()
                docs.budget = Int.MAX_VALUE
                val vault = folders().create("Заметки").vault
                var version = vault.create("a.md", "старый").document!!.save("текст").document.version!!
                if (prepare) {
                    vault.delete(version).checked()
                    version = BoardController(vault.store).trash().items!!.single().version
                }
                docs.budget = stop
                work(vault, version)
                if (docs.budget > 0) return stop
                docs.budget = Int.MAX_VALUE
                val again = folders("Документы/Заметки").open().vault
                val live = again.list("").checked().items.map { it.name }
                val items = BoardController(again.store).trash().items!!
                assertTrue("step $stop", items.none { it.damaged })
                assertTrue("step $stop $live", live.size + items.size == 1 || (purge && live.isEmpty() && items.isEmpty()))
                val home = base.resolve("Документы/Заметки")
                assertEquals("step $stop", live, home.list()!!.filter { !it.startsWith(".") })
                live.forEach { assertEquals("текст", home.resolve(it).readText()) }
                if (items.isEmpty()) {
                    assertFalse(home.resolve(".axonory").list()!!.any { it.endsWith(".trash") })
                } else {
                    assertEquals("текст", again.restore(items.single().version).document!!.body)
                }
                stop++
            }
        }
        assertTrue(run(false) { vault, note -> vault.delete(note) } > 10)
        assertTrue(run(true) { vault, note -> vault.restore(note) } > 10)
        assertTrue(run(true, true) { vault, note -> vault.purge(note) } > 8)
    }

    @Test fun unreadableTrashIsNamedAndLeftToTheUser() {
        base.resolve("Документы").mkdir()
        val vault = folders().create("Заметки").vault
        vault.delete(vault.create("a.md", "текст").document!!.version!!).checked()
        val item = BoardController(vault.store).trash().items!!.single()
        val file = base.resolve("Документы/Заметки/.axonory/${item.version.noteId}.trash")
        file.writeBytes(byteArrayOf(-1, -2, 0))
        assertTrue(BoardController(vault.store).trash().items!!.single().damaged)
        val refused = vault.purge(item.version)
        assertEquals(Status.FAILED, refused.status)
        assertEquals(".axonory/${file.name}", refused.problem!!.path)
        assertTrue(file.delete())
        vault.purge(item.version).checked()
        assertTrue(BoardController(vault.store).trash().items!!.isEmpty())
    }

    @Test fun theTrashDoesNotSlowDownTheNextScan() {
        base.resolve("Документы").mkdir()
        val vault = folders().create("Заметки").vault
        vault.create("a.md", "x")
        assertEquals(Status.OK, vault.delete(vault.create("b.md", "x").document!!.version!!).status)
        base.resolve("Документы/Заметки").walk().filter { it.isFile }.forEach { it.setLastModified(1_000_000L) }
        val board = BoardController(vault.store)
        fun both() = board.show(null, null).confirmed && board.trash().items!!.size == 1
        assertTrue(both())
        docs.reads.set(0)
        assertTrue(both())
        assertEquals(0, docs.reads.get())
    }

    @Test fun editFromOutsideDuringASaveIsNotOverwritten() {
        base.resolve("Документы").mkdir()
        val vault = folders().create("Заметки").vault
        val doc = vault.create("a.md", "старый").document!!
        val file = base.resolve("Документы/Заметки/a.md")
        docs.before =
            { if (it == "write" && file.parentFile!!.listFiles()!!.any { f -> f.name.startsWith(".a.md.") }) file.writeText("чужой") }
        assertEquals(Status.CONFLICT, doc.save("мой").status)
        docs.before = {}
        assertEquals("чужой", file.readText())
        assertEquals("мой", vault.read("a.md").document!!.initial)
        assertEquals(listOf(".axonory", "a.md"), file.parentFile!!.list()!!.sorted())
    }

    @Test fun aScanReadsOnlyChangedNotesAgain() {
        base.resolve("Документы").mkdir()
        val folders = folders()
        val vault = folders.create("Заметки").vault
        val home = base.resolve("Документы/Заметки")
        repeat(20) {
            vault.create("$it.md", "текст $it")
            home.resolve("$it.md").setLastModified(1_000_000L)
        }
        val board = BoardController(vault.store)
        fun scan() = board.show(null, null).board!!.loose.associate { it.path to it.lead }
        val first = scan()
        assertEquals(20, first.size)
        docs.reads.set(0)
        assertEquals(first, scan())
        // The copy on the device serves the next start, too.
        assertEquals(20, BoardController(folders.open("Документы/Заметки").vault.store).show(null, null).board!!.loose.size)
        assertEquals(0, docs.reads.get())
        home.resolve("3.md").writeText("другой 3") // just now, so it is not trusted yet
        home.resolve("4.md").delete()
        assertEquals("другой 3", scan()["3.md"])
        home.resolve("3.md").writeText("другое 3")
        assertEquals("другое 3", scan()["3.md"])
        assertFalse("4.md" in scan())
        assertTrue(docs.reads.get() < 10)
        // Saving never relies on the memory.
        val doc = vault.read("5.md").document!!
        home.resolve("5.md").apply {
            writeText("чужой 5")
            setLastModified(1_000_000L)
        }
        assertEquals(Status.CONFLICT, doc.save("мой").status)
        assertEquals("чужой 5", home.resolve("5.md").readText())
    }

    /** Listing a large folder is the slowest step of the provider. */
    @Test fun aNewNoteListsItsFolderOnce() {
        base.resolve("Документы").mkdir()
        val vault = folders().create("Заметки").vault
        val home = "Документы/Заметки"
        vault.create("a.md", "текст")
        docs.listed.clear()
        assertEquals(Status.OK, vault.create("b.md", "текст").status)
        assertEquals(1, docs.listed.count { it == home })
        docs.listed.clear()
        assertTrue(vault.read("b.md").document!!.save("новый").success)
        assertEquals(0, docs.listed.count { it == home })
    }

    @Test fun nameTakenAfterTheCheckIsNotOverwritten() {
        base.resolve("Документы").mkdir()
        val vault = folders().create("Заметки").vault
        val file = base.resolve("Документы/Заметки/a.md")
        docs.before = { if (it == "create") file.writeText("чужой") }
        assertNotEquals(Status.OK, vault.create("a.md", "мой").status)
        docs.before = {}
        assertEquals("чужой", file.readText())
        assertFalse(file.parentFile!!.list()!!.any { it.endsWith(".axonory") && it != ".axonory" })
    }

    @Test fun nameTakenDuringCreationIsNotOverwritten() {
        base.resolve("Документы").mkdir()
        val vault = folders().create("Заметки").vault
        val file = base.resolve("Документы/Заметки/a.md")
        docs.before =
            { if (it == "rename" && file.parentFile!!.listFiles()!!.any { f -> f.name.startsWith(".a.md.") }) file.writeText("чужой") }
        assertNotEquals(Status.OK, vault.create("a.md", "мой").status)
        docs.before = {}
        assertEquals("чужой", file.readText())
    }

    @Test fun privateVaultIsCopiedWithAttachments() {
        base.resolve("Документы").mkdir()
        val root = temporary.newFolder(java.util.UUID.randomUUID().toString()).canonicalFile
        val old = WorkingVault(PrivateFiles(root))
        old.initialize(object : ImportSource {
            override fun legacy(path: String) = FileValue(null)
            override fun childrenAt(folder: String) = if (folder ==
                ""
            ) {
                listOf(Item("Дом", true))
            } else {
                listOf(Item("x.png", false), Item("a.md", false))
            }
            override fun load(path: String, binary: Boolean) = if (binary) "AP8=" else "текст"
        }).checked()
        val next = folders().create("Копия", old)
        assertEquals("", next.report)
        assertArrayEquals(byteArrayOf(0, -1), base.resolve("Документы/Копия/Дом/x.png").readBytes())
        assertEquals(old.read("Дом/a.md").document!!.version!!.noteId, next.vault.read("Дом/a.md").document!!.version!!.noteId)
        assertNotEquals(old.identity, next.vault.identity)
        // Without the folder its notes are deleted, not unreadable.
        base.resolve("Документы/Копия/Дом").deleteRecursively()
        assertTrue(next.vault.read("Дом/a.md").document!!.missing)
    }

    @Test fun thoughtDraftStaysInPrivateStorageOnly() {
        base.resolve("Документы").mkdir()
        val drafts = temporary.newFolder("privateDrafts").canonicalFile
        val opened = Folders(docs, "tree", "Документы", drafts, TestAppStrings).create("Мысли")
        val vaultDir = base.resolve("Документы/Мысли")
        val beforeUser = vaultDir.list()!!.sorted()
        val beforeService = vaultDir.resolve(".axonory").list()!!.sorted()
        assertTrue(opened.vault.store.keepThoughtDraft(ThoughtDraft("приватная мысль")))
        assertEquals(ThoughtDraft("приватная мысль"), opened.vault.store.thoughtDraft())
        assertEquals(beforeUser, vaultDir.list()!!.sorted())
        assertEquals(beforeService, vaultDir.resolve(".axonory").list()!!.sorted())
        assertTrue(drafts.resolve(opened.vault.identity).resolve("thought.draft").isFile)
        assertTrue(opened.vault.store.keepThoughtDraft(null))
        assertEquals(null, opened.vault.store.thoughtDraft())
        assertFalse(drafts.resolve(opened.vault.identity).resolve("thought.draft").exists())
    }

    @Test fun interruptedDiscoveryOnlyWritesTheRegistry() {
        base.resolve("Документы").mkdir()
        for (limit in 0..15) {
            val opened = folders().create("Notes$limit")
            val root = opened.link.key
            val note = base.resolve("$root/new.md")
            val original = "\uFEFF# Garden\r\n".encodeToByteArray()
            note.writeBytes(original)
            val before = tree()
            val offer = opened.vault.discover { true }!!
            assertEquals(before, tree())
            docs.budget = limit
            offer.accept()
            docs.budget = Int.MAX_VALUE
            val again = folders(root).open().vault
            // The normal open reads the registry and recovers a torn SAF log first.
            assertEquals(Status.OK, again.list("").status)
            again.discover { true }?.accept()
            assertEquals("new.md", again.list("").items.single().name)
            assertEquals(1, again.contents()!!.notes)
            assertArrayEquals(original, note.readBytes())
        }
    }

    @Test fun discoverLargeFolderOnDisk() {
        base.resolve("Документы").mkdir()
        val opened = folders().create("Notes")
        val dir = base.resolve(opened.link.key)
        repeat(5000) { dir.resolve("old-$it.md").writeText("# $it") }
        val vault = opened.vault
        assertEquals(Status.OK, vault.discover { true }!!.accept().status)
        repeat(1201) { dir.resolve("new-$it.md").writeText("# New $it") }
        docs.resetCounts()
        val (offer, elapsed) = measureTimedValue { vault.discover { true }!! }
        assertEquals(1, docs.count("children"))
        assertEquals(1201, docs.reads.get())
        assertEquals(1201, offer.count)
        val (result, added) = measureTimedValue { offer.accept() }
        assertEquals(Status.OK, result.status)
        docs.resetCounts()
        val (empty, repeated) = measureTimedValue { vault.discover { true } }
        assertEquals(null, empty)
        assertEquals(0, docs.reads.get())
        assertEquals(1, docs.count("children"))
        assertEquals(6201, vault.contents()!!.notes)
        println("DiskDocs 5000 + 1201: $elapsed, accept $added, unchanged $repeated")
    }
}
