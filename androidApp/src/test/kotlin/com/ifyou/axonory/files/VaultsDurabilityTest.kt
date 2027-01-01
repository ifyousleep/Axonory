package com.ifyou.axonory.files

import android.net.Uri
import androidx.core.net.toUri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.ifyou.axonory.TestAppStrings
import com.ifyou.axonory.contract.BackupSample
import com.ifyou.axonory.contract.BackupWriter
import com.ifyou.axonory.contract.MemorySource
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.storage.Backup
import com.ifyou.axonory.storage.RestoreAs
import com.ifyou.axonory.storage.VaultFolder
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Threads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID

/** Minimal File-backed Docs for synthetic folder durability tests. */
private class SyntheticDocs(private val base: File, private val checkAccess: () -> Unit) : Docs {
    private fun file(key: String): File {
        checkAccess()
        return base.resolve(key)
    }

    private fun free(parent: File, name: String) = generateSequence(0) { it + 1 }
        .map { parent.resolve(if (it == 0) name else "$name ($it)") }
        .first { !it.exists() }

    private fun node(file: File) = Node(
        name = file.name,
        key = file.relativeTo(base).path,
        directory = file.isDirectory,
        stamp = Stamp(file.lastModified(), file.length()),
    )

    override fun children(parent: String): List<Node> {
        val dir = file(parent)
        return checkNotNull(dir.listFiles()).map(::node)
    }

    override fun find(key: String): Node {
        val target = file(key)
        check(target.exists())
        return node(target)
    }

    override fun read(key: String): ByteArray = file(key).readBytes()

    override fun create(parent: String, name: String, data: ByteArray?): Node {
        val dir = file(parent)
        check(dir.isDirectory)
        val target = free(dir, name)
        if (data == null) {
            check(target.mkdir())
        } else {
            target.writeBytes(data)
        }
        return node(target)
    }

    override fun write(key: String, data: ByteArray, sync: Boolean) {
        val target = file(key)
        check(target.isFile)
        target.writeBytes(data)
    }

    override fun rename(key: String, name: String): Node {
        val source = file(key)
        val target = free(source.parentFile!!, name)
        check(source.renameTo(target))
        return node(target)
    }

    override fun delete(key: String) {
        check(file(key).deleteRecursively())
    }
}

/** Fake persisted URI permission registry backed by real synthetic temporary folders. */
internal class SyntheticFolderAccess(private val diskRoot: File) : FolderAccess {
    val persistedTrees = mutableSetOf<Uri>()
    private val mappings = mutableMapOf<Uri, String>()

    fun register(tree: Uri, relativeRoot: String) {
        mappings[tree] = relativeRoot
    }

    fun revoke(tree: Uri) {
        persistedTrees.remove(tree)
    }

    fun createVault(relativeRoot: String, vaultName: String, noteName: String, noteText: String): Pair<Uri, String> {
        val parentDir = diskRoot.resolve(relativeRoot).also { assertTrue(it.mkdirs()) }
        val tempDrafts = diskRoot.resolve("_seed_drafts_$vaultName").also { assertTrue(it.mkdirs()) }
        val docs = SyntheticDocs(diskRoot) {}
        val opened = Folders(docs, "seed", relativeRoot, tempDrafts, TestAppStrings).create(vaultName)
        opened.vault.create(noteName, noteText).checked()
        tempDrafts.deleteRecursively()
        val tree = "content://com.android.externalstorage.documents/tree/primary%3A$relativeRoot%2F$vaultName".toUri()
        val key = "$relativeRoot/$vaultName"
        assertTrue(parentDir.resolve(vaultName).isDirectory)
        register(tree, key)
        return tree to opened.vault.identity
    }

    override fun hasPermission(tree: Uri): Boolean = tree in persistedTrees

    override fun hasAnyPermission(tree: Uri): Boolean = tree in persistedTrees

    override fun keep(tree: Uri) {
        persistedTrees += tree
    }

    override fun release(tree: Uri) {
        persistedTrees.remove(tree)
    }

    override fun open(tree: Uri, drafts: File): Folders {
        val root = mappings[tree] ?: error("Unregistered synthetic tree: $tree")
        val docs = SyntheticDocs(diskRoot) {
            if (tree !in persistedTrees) throw SecurityException("Permission revoked for $tree")
        }
        return Folders(docs, tree.toString(), root, drafts, TestAppStrings)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VaultsDurabilityTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var diskRoot: File
    private lateinit var home: File
    private lateinit var demoDir: File
    private lateinit var prefsFile: File
    private lateinit var folderAccess: SyntheticFolderAccess
    private lateinit var threads: Threads
    private var dataStoreScope: CoroutineScope? = null
    private lateinit var faultyDataStore: FaultyDataStore
    private lateinit var editor: Editor
    private lateinit var device: Vaults

    @Before fun setUp() {
        diskRoot = folder.newFolder("synthetic_disk").canonicalFile
        home = folder.newFolder("home").canonicalFile
        home.resolve("Working").mkdirs()
        demoDir = folder.newFolder("demo").canonicalFile.also { it.resolve("Demo.md").writeText("Demo") }
        prefsFile = folder.newFile("vault.preferences_pb").also { it.delete() }
        folderAccess = SyntheticFolderAccess(diskRoot)
        threads = Threads()
        startSession()
    }

    @After fun tearDown() {
        editor.close()
        threads.settle()
        dataStoreScope?.let { scope -> runBlocking { scope.coroutineContext[Job]?.cancelAndJoin() } }
    }

    private fun startSession(readFailure: Throwable? = null, writeFailure: Throwable? = null) {
        if (::editor.isInitialized) {
            editor.close()
            threads.settle()
        }
        // Simulate immediate termination of the previous DataStore scope with zero delay.
        dataStoreScope?.let { scope -> runBlocking { scope.coroutineContext[Job]?.cancelAndJoin() } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        dataStoreScope = scope
        faultyDataStore = FaultyDataStore(PreferenceDataStoreFactory.create(scope = scope) { prefsFile }).apply {
            this.readFailure = readFailure
            this.writeFailure = writeFailure
        }
        val prefs = DataStoreVaultPreferences(faultyDataStore, scope)
        device = Vaults(
            prefs = prefs,
            home = home,
            resolver = { error("SAF ContentResolver should not be used in synthetic test") },
            folderAccess = folderAccess,
            strings = TestAppStrings,
            demo = { Demo(demoDir, it) },
        )
        editor = Editor(threads.scope, threads.workerDispatcher, device, null, threads.workerScope, TestAppStrings)
        threads.settle()
    }

    private fun did(action: Editor.() -> Unit) {
        editor.action()
        threads.settle()
        assertFalse(editor.busy)
    }

    private fun readNoteFromActive(noteName: String): String {
        val result = editor.session.storage!!.notes.read(noteName)
        return checkNotNull(result.document).initial
    }

    @Test fun privateRestoreAcceptsAnAliasedAppHome() = restoreFromAliasedHome(visible = false)

    @Test fun folderRestoreAcceptsAnAliasedAppHome() = restoreFromAliasedHome(visible = true)

    private fun restoreFromAliasedHome(visible: Boolean) {
        val physicalHome = home
        val alias = folder.root.resolve("home-alias")
        Files.createSymbolicLink(alias.toPath(), physicalHome.toPath())
        assertNotEquals(alias.absoluteFile, alias.canonicalFile)
        home = alias
        startSession()
        val sample = BackupSample(visible, sum = ::sha)
        val backup = checkNotNull(Backup.check(MemorySource(BackupWriter(::sha).write(sample.files()))).backup)
        val tree = if (visible) {
            check(diskRoot.resolve("Restores").mkdir())
            "content://com.android.externalstorage.documents/tree/primary%3ARestores".toUri().also {
                folderAccess.register(it, "Restores")
            }
        } else {
            null
        }
        val writer = device.forWriter()
        try {
            val restored = writer.restore(backup, RestoreAs.FORK, tree) { true }
            assertNotEquals(sample.identity, restored.id)
            val link = restored.known.links[restored.id]
            val notes = if (visible) diskRoot.resolve(checkNotNull(link).key) else physicalHome.resolve("Working/${restored.id}")
            val drafts = if (visible) physicalHome.resolve("Folders/${restored.id}") else notes
            val note = notes.resolve(if (visible) "Дом.md" else "${sample.home}.md")
            val attachment = notes.resolve(if (visible) "Сад/Фото/план.png" else "${sample.picture}.bin")
            assertArrayEquals(sample.homeText.encodeToByteArray(), note.readBytes())
            assertArrayEquals(sample.pictureBytes, attachment.readBytes())
            assertTrue(drafts.resolve("${sample.plan}.draft").isFile)
            assertFalse(physicalHome.resolve("Restore/${restored.id}").exists())
            val opened = writer.open(restored.id) as WorkingBrowser
            assertEquals(restored.id, opened.identity)
            assertEquals(sample.planDraft, opened.notes.read("Сад/Полив.md").document?.initial)
            assertEquals(sample.thought, opened.store.thoughtDraft()?.text)
        } finally {
            writer.owner.close()
        }
        // Restoring beside the current vault must not select it automatically.
        assertNull(device.last())
    }

    @Test fun safHandoffWaitsForTheLastQueuedDraftEvenWhenTheWindowCloses() {
        val (tree, id) = folderAccess.createVault("Docs", "Garden", "note.md", "old")
        did { vaults.openIn(tree) }
        val other = Threads()
        val second = Editor(other.scope, other.workerDispatcher, device, null, other.workerScope, TestAppStrings)
        other.settle()
        assertNull(second.session.storage)
        assertEquals(TestAppStrings.vaultBusy, second.message)
        did { inbox.startThought() }
        editor.inbox.type("pending")
        editor.close()
        second.vaults.openIn(tree)
        other.settle()
        assertNull(second.session.storage)
        assertTrue(tree in folderAccess.persistedTrees)
        threads.settle()
        second.vaults.open(id)
        other.settle()
        assertEquals(id, second.session.storage?.key)
        assertEquals("pending", second.inbox.thought?.text)
        assertEquals("old", second.session.storage!!.notes.read("note.md").document!!.initial)
        editor = second
        threads = other
    }

    @Test fun firstEntryAndProjectRemainInTheFolderAcrossSampleRestartAndFreshInstall() {
        assertNull(editor.session.storage)
        assertTrue(editor.vaults.ids.isEmpty())
        val parent = "content://com.android.externalstorage.documents/tree/primary%3ADocs".toUri()
        assertTrue(diskRoot.resolve("Docs").mkdir())
        folderAccess.register(parent, "Docs")
        did { vaults.createIn(parent, "Garden", copy = false) }
        val id = requireNotNull(editor.session.own).identity
        assertEquals("Garden", editor.session.own?.label)
        did { inbox.startThought() }
        editor.inbox.type("First entry")
        did { inbox.capture() }
        did { forms.propose(FormKind.Project, title = "Spring") }
        did { forms.submit() }

        fun verifyFolder() {
            assertEquals(id, editor.session.own?.identity)
            assertEquals("First entry", editor.session.board!!.inbox.single().text)
            assertEquals(listOf("Spring"), editor.session.board!!.projects.toList())
        }
        startSession()
        verifyFolder()
        did { vaults.openExample() }
        val sample = requireNotNull(editor.session.own)
        assertTrue(sample.identity != id)
        assertEquals("Sample vault", sample.label)
        assertFalse("Spring" in editor.session.board!!.projects)
        startSession()
        assertEquals(sample.label, editor.vaults.names[sample.identity])
        assertEquals(sample.identity, editor.session.own?.identity)
        did { vaults.open(id) }
        verifyFolder()

        // New app storage, no preferences or grants. Only the user's folder survives.
        home = folder.newFolder("reinstalled").canonicalFile
        prefsFile = home.resolve("vault.preferences_pb")
        folderAccess = SyntheticFolderAccess(diskRoot)
        startSession()
        assertNull(editor.session.storage)
        val tree = "content://com.android.externalstorage.documents/tree/primary%3ADocs%2FGarden".toUri()
        folderAccess.register(tree, "Docs/Garden")
        did { vaults.openIn(tree) }
        verifyFolder()
        assertTrue(editor.vaults.ids.isEmpty())
    }

    @Test fun failedSamplePreferenceWriteLeavesNoHiddenVault() {
        faultyDataStore.writeFailure = IOException("disk full")
        did { vaults.openExample() }
        assertNull(editor.session.storage)
        assertTrue(home.resolve("Working").listFiles()!!.isEmpty())
        startSession()
        assertNull(editor.session.storage)
        assertTrue(editor.vaults.ids.isEmpty())
    }

    @Test fun switchFromAToBFailsDurablyOnDataStoreErrorThenSucceedsOnRetry() {
        val (treeA, idA) = folderAccess.createVault("DocsA", "VaultA", "NoteA.md", "Content A")
        val (treeB, idB) = folderAccess.createVault("DocsB", "VaultB", "NoteB.md", "Content B")
        val noteAFile = diskRoot.resolve("DocsA/VaultA/NoteA.md")
        val noteBFile = diskRoot.resolve("DocsB/VaultB/NoteB.md")
        val originalA = noteAFile.readBytes()
        val originalB = noteBFile.readBytes()

        did { vaults.openIn(treeA) }
        assertEquals(idA, editor.session.own?.identity)
        assertTrue(treeA in folderAccess.persistedTrees)

        // Inject DataStore write failure while switching to B.
        faultyDataStore.writeFailure = IOException("disk full")
        did { vaults.openIn(treeB) }

        assertEquals(TestAppStrings.vaultEnterFailed, editor.message)
        assertEquals(idA, editor.session.own?.identity)
        assertTrue(idA in editor.vaults.links)
        assertFalse(idB in editor.vaults.links)
        assertTrue(treeA in folderAccess.persistedTrees)
        assertFalse(treeB in folderAccess.persistedTrees)
        assertTrue(originalA.contentEquals(noteAFile.readBytes()))
        assertTrue(originalB.contentEquals(noteBFile.readBytes()))

        // Immediate restart keeps A available and untouched.
        startSession()
        assertEquals(idA, editor.session.own?.identity)
        assertEquals("Content A", readNoteFromActive("NoteA.md"))
        assertTrue(treeA in folderAccess.persistedTrees)
        assertFalse(treeB in folderAccess.persistedTrees)

        // Retry after fault clears: switch to B succeeds and survives immediate restart.
        did { vaults.openIn(treeB) }
        assertEquals(idB, editor.session.own?.identity)
        assertEquals("Content B", readNoteFromActive("NoteB.md"))
        assertTrue(treeB in folderAccess.persistedTrees)
        assertTrue(treeA in folderAccess.persistedTrees)

        startSession()
        assertEquals(idB, editor.session.own?.identity)
        assertEquals("Content B", readNoteFromActive("NoteB.md"))
        assertTrue(originalA.contentEquals(noteAFile.readBytes()))
        assertTrue(originalB.contentEquals(noteBFile.readBytes()))
    }

    @Test fun switchingBetweenKnownFoldersFailsSafelyOnRememberError() {
        val (treeA, idA) = folderAccess.createVault("DocsA", "VaultA", "NoteA.md", "Content A")
        val (treeB, idB) = folderAccess.createVault("DocsB", "VaultB", "NoteB.md", "Content B")

        did { vaults.openIn(treeA) }
        did { vaults.openIn(treeB) }
        did { vaults.open(idA) }
        assertEquals(idA, editor.session.own?.identity)

        faultyDataStore.writeFailure = IOException("cannot persist active vault")
        did { vaults.open(idB) }

        assertEquals(TestAppStrings.vaultOpenFailed, editor.message)
        assertEquals(idA, editor.session.own?.identity)

        startSession()
        assertEquals(idA, editor.session.own?.identity)

        did { vaults.open(idB) }
        assertEquals(idB, editor.session.own?.identity)

        startSession()
        assertEquals(idB, editor.session.own?.identity)
        assertEquals("Content B", readNoteFromActive("NoteB.md"))
        assertTrue(treeA in folderAccess.persistedTrees)
        assertTrue(treeB in folderAccess.persistedTrees)
    }

    @Test fun reconnectingMovedVaultDoesNotReleaseOldUriPermissionWhenWriteFails() {
        val (treeA1, idA) = folderAccess.createVault("Loc1", "VaultA", "NoteA.md", "Moved content")
        did { vaults.openIn(treeA1) }
        assertEquals(idA, editor.session.own?.identity)
        assertTrue(treeA1 in folderAccess.persistedTrees)

        // Move the vault directory to a new location while keeping the old URI permission recorded.
        val sourceDir = diskRoot.resolve("Loc1/VaultA")
        val targetParent = diskRoot.resolve("Loc2").also { assertTrue(it.mkdirs()) }
        val targetDir = targetParent.resolve("VaultA")
        assertTrue(sourceDir.renameTo(targetDir))
        val treeA2 = "content://com.android.externalstorage.documents/tree/primary%3ALoc2%2FVaultA".toUri()
        folderAccess.register(treeA2, "Loc2/VaultA")

        faultyDataStore.writeFailure = IOException("write failed during reconnect")
        did { vaults.openIn(treeA2) }

        assertEquals(TestAppStrings.vaultEnterFailed, editor.message)
        assertTrue(treeA1 in folderAccess.persistedTrees)
        assertFalse(treeA2 in folderAccess.persistedTrees)
        assertEquals(treeA1.toString(), editor.vaults.links[idA]?.tree)

        // Once DataStore recovers, reconnecting switches link to treeA2 and releases treeA1.
        faultyDataStore.writeFailure = null
        did { vaults.openIn(treeA2) }

        assertEquals(idA, editor.session.own?.identity)
        assertFalse(treeA1 in folderAccess.persistedTrees)
        assertTrue(treeA2 in folderAccess.persistedTrees)
        assertEquals(treeA2.toString(), editor.vaults.links[idA]?.tree)

        startSession()
        assertEquals(idA, editor.session.own?.identity)
        assertEquals("Moved content", readNoteFromActive("NoteA.md"))
    }

    @Test fun removeFolderFailureKeepsLinkAndUriPermission() {
        val (treeA, idA) = folderAccess.createVault("DocsA", "VaultA", "NoteA.md", "Keep me")
        val noteAFile = diskRoot.resolve("DocsA/VaultA/NoteA.md")
        did { vaults.openIn(treeA) }
        assertEquals(idA, editor.session.own?.identity)

        faultyDataStore.writeFailure = IOException("cannot remove link")
        did { vaults.askRemoval(idA) }
        assertNotNull(editor.vaults.loss)
        did { vaults.remove() }

        assertEquals(TestAppStrings.vaultRemoveFailed, editor.message)
        assertEquals(idA, editor.session.own?.identity)
        assertTrue(idA in editor.vaults.links)
        assertTrue(treeA in folderAccess.persistedTrees)

        startSession()
        assertEquals(idA, editor.session.own?.identity)
        assertEquals("Keep me", readNoteFromActive("NoteA.md"))

        // Every copy with words of the notes leaves the device, a draft stays.
        val drafts = home.resolve("Folders/$idA")
        for (name in VaultFolder.derived + "kept.draft") drafts.resolve(name).writeText("words")
        did { vaults.askRemoval(idA) }
        did { vaults.remove() }
        assertEquals(listOf("kept.draft"), drafts.list()!!.toList())
        assertNull(editor.session.storage)
        assertFalse(idA in editor.vaults.links)
        assertFalse(treeA in folderAccess.persistedTrees)
        assertEquals("Keep me", noteAFile.readText())
    }

    /** What a process leaves when it ends during a write. */
    private fun interrupted(root: File) = File.createTempFile("stage", ".tmp", root).also { it.writeText("words") }

    @Test fun stagesOfInterruptedWritesGoWhenAFolderIsOpenedAndForgotten() {
        val (tree, id) = folderAccess.createVault("Docs", "Garden", "note.md", "text")
        val drafts = home.resolve("Folders/$id").also { assertTrue(it.mkdirs()) }
        val draft = drafts.resolve("${UUID.randomUUID()}.draft").also { it.writeText("kept") }

        // Found in the folder, then opened as a known vault.
        val found = interrupted(drafts)
        did { vaults.openIn(tree) }
        assertEquals(id, editor.session.own?.identity)
        assertFalse(found.exists())
        val known = interrupted(drafts)
        startSession()
        assertEquals(id, editor.session.own?.identity)
        assertFalse(known.exists())
        assertEquals("kept", draft.readText())

        val last = interrupted(drafts)
        did { vaults.askRemoval(id) }
        did { vaults.remove() }
        assertNull(editor.session.storage)
        assertFalse(last.exists())
        assertEquals("kept", draft.readText())
        assertEquals("text", diskRoot.resolve("Docs/Garden/note.md").readText())
    }

    @Test fun stagesOfInterruptedWritesGoWhenAPrivateVaultIsOpened() {
        did { vaults.openExample() }
        val id = requireNotNull(editor.session.own).identity
        val root = home.resolve("Working/$id")
        val draft = root.resolve("${UUID.randomUUID()}.draft").also { it.writeText("kept") }
        val stage = interrupted(root)
        startSession()
        assertEquals(id, editor.session.own?.identity)
        assertFalse(stage.exists())
        assertEquals("kept", draft.readText())
    }

    @Test fun aWindowThatMayNotHaveTheVaultLeavesItsStagesAlone() {
        val (tree, folderId) = folderAccess.createVault("Docs", "Garden", "note.md", "text")
        did { vaults.openExample() }
        val privateId = requireNotNull(editor.session.own).identity
        val other = device.forWriter()

        // The first window holds the vault, so this may be the stage of its running write.
        fun refused(root: File, attempt: () -> Unit) {
            val stage = interrupted(root)
            assertThrows(Refusal::class.java) { attempt() }
            assertEquals("words", stage.readText())
        }
        try {
            refused(home.resolve("Working/$privateId")) { other.open(privateId) }
            did { vaults.openIn(tree) }
            val drafts = home.resolve("Folders/$folderId")
            val link = checkNotNull(editor.vaults.links[folderId])
            refused(drafts) { other.open(folderId) }
            refused(drafts) { other.openIn(tree) }
            refused(drafts) { other.remove(folderId, link) }
        } finally {
            other.owner.close()
        }
    }

    @Test fun initialDataStoreReadErrorDoesNotSilentlyOpenFirstLaunch() {
        val (treeA, idA) = folderAccess.createVault("DocsA", "VaultA", "NoteA.md", "Content A")
        did { vaults.openIn(treeA) }
        assertEquals(idA, editor.session.own?.identity)

        startSession(readFailure = IOException("unreadable preferences"))
        assertNull(editor.session.storage)
        assertEquals(TestAppStrings.vaultLastOpenFailed, editor.message)

        // After read error clears, persisted vault opens intact without losing anything.
        startSession()
        assertEquals(idA, editor.session.own?.identity)
        assertEquals("Content A", readNoteFromActive("NoteA.md"))
    }

    @Test fun revokedUriAccessShowsClearReSelectPromptWithoutCreatingEmptyCopy() {
        val (treeA, idA) = folderAccess.createVault("DocsA", "VaultA", "NoteA.md", "Content A")
        val noteAFile = diskRoot.resolve("DocsA/VaultA/NoteA.md")
        did { vaults.openIn(treeA) }
        val linkA = checkNotNull(editor.vaults.links[idA])

        folderAccess.revoke(treeA)
        startSession()

        assertNull(editor.session.storage)
        assertEquals(TestAppStrings.folderNoAccess(linkA.displayPath(TestAppStrings.internalStoragePrefix)), editor.message)
        assertTrue(idA in editor.vaults.links)
        assertTrue(home.resolve("Working").listFiles().orEmpty().isEmpty())
        assertEquals("Content A", noteAFile.readText())

        // Re-selecting the folder restores access cleanly with no duplicate links or empty copy.
        did { vaults.openIn(treeA) }
        assertEquals(idA, editor.session.own?.identity)
        assertEquals("Content A", readNoteFromActive("NoteA.md"))
        assertEquals(1, editor.vaults.links.size)
        assertTrue(home.resolve("Working").listFiles().orEmpty().isEmpty())

        startSession()
        assertEquals(idA, editor.session.own?.identity)
        assertEquals("Content A", readNoteFromActive("NoteA.md"))
    }

    @Test fun cancelledDataStoreWriteLeavesPreviousVaultIntact() {
        val (treeA, idA) = folderAccess.createVault("DocsA", "VaultA", "NoteA.md", "Content A")
        val (treeB, idB) = folderAccess.createVault("DocsB", "VaultB", "NoteB.md", "Content B")
        did { vaults.openIn(treeA) }
        assertEquals(idA, editor.session.own?.identity)

        dataStoreScope?.cancel()
        did { vaults.openIn(treeB) }

        assertEquals(TestAppStrings.vaultEnterFailed, editor.message)
        assertEquals(idA, editor.session.own?.identity)
        assertFalse(idB in editor.vaults.links)
        assertTrue(treeA in folderAccess.persistedTrees)
        assertFalse(treeB in folderAccess.persistedTrees)

        startSession()
        assertEquals(idA, editor.session.own?.identity)
        assertEquals("Content A", readNoteFromActive("NoteA.md"))
    }

    @Test fun securityExceptionReadingVaultIndexReportsNoAccessInsteadOfCorruption() {
        val (tree, _) = folderAccess.createVault("DocsSec", "VaultSec", "Note.md", "Keep")
        val baseDocs = SyntheticDocs(diskRoot) {}
        val throwingIndexDocs = object : Docs by baseDocs {
            override fun read(key: String): ByteArray {
                if (key.endsWith("/${VaultFolder.INDEX}")) throw SecurityException("revoked mid-open")
                return baseDocs.read(key)
            }
        }
        val folders = Folders(throwingIndexDocs, tree.toString(), "DocsSec/VaultSec", home.resolve("Folders"), TestAppStrings)
        val link = FolderLink(tree.toString(), "DocsSec/VaultSec")
        try {
            folders.open()
            throw AssertionError("Expected Refusal for SecurityException reading index")
        } catch (e: Refusal) {
            assertEquals(TestAppStrings.folderNoAccess(link.displayPath(TestAppStrings.internalStoragePrefix)), e.message)
        }
    }

    @Test fun removePrivateVaultFailureKeepsVaultFilesOnDisk() {
        did { vaults.openExample() }
        val privateId = checkNotNull(editor.session.own?.identity)
        val vaultDir = home.resolve("Working/$privateId")
        assertTrue(vaultDir.isDirectory)

        faultyDataStore.writeFailure = IOException("cannot update preferences")
        did { vaults.askRemoval(privateId) }
        assertNotNull(editor.vaults.loss)
        did { vaults.remove() }

        assertEquals(TestAppStrings.vaultRemoveFailed, editor.message)
        assertEquals(privateId, editor.session.own?.identity)
        assertTrue(vaultDir.isDirectory)

        startSession()
        assertEquals(privateId, editor.session.own?.identity)
    }
}
