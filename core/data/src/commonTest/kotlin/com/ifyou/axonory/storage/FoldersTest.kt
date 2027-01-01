package com.ifyou.axonory.storage

import com.ifyou.axonory.contract.FolderContract
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** New empty folders, in a private vault and in a folder of the user. */
class FoldersTest {
    /** A disk with directories. Only these methods make or show them, so a test sees what a vault has done. */
    private class Tree(val disk: WorkingTest.Disk) :
        WorkingFiles by disk,
        FolderSurvey,
        StagedFolders {
        val made = mutableListOf<String>()

        /** What happens at the last step, when the folder gets its name. */
        var answer: (String) -> Status? = { null }
        var closed: String? = null
        override fun mkdir(path: String): Status {
            check(visible)
            if (path in made) return Status.CONFLICT
            made += path
            return Status.OK
        }
        override fun publish(stage: String, path: String): Status {
            answer(path)?.let { return it }
            check(stage in made)
            if (path in made) return Status.CONFLICT
            move(stage, path)
            return Status.OK
        }
        fun move(from: String, to: String) {
            for (i in made.indices) if (made[i] == from || made[i].startsWith("$from/")) made[i] = to + made[i].removePrefix(from)
        }
        override fun rmdir(path: String) = if (made.none { it.startsWith("$path/") } && made.remove(path)) Status.OK else Status.ACCESS
        override fun fetch(name: String): FileValue {
            check(name.drop(1) !in made)
            return disk.fetch(name)
        }
        override fun children(folder: String): List<Item> {
            check(folder != closed && (folder.isEmpty() || folder in made))
            val files = disk.files.keys.filter { it.startsWith('/') }.map { it.drop(1) }
            return made.filter { Paths.parent(it) == folder }.map { Item(it.substringAfterLast('/'), true) } +
                files.filter { Paths.parent(it) == folder }.map { Item(it.substringAfterLast('/'), false) }
        }
        override fun inspect(name: String) = fetch(name)
    }

    private fun tree(visible: Boolean) = Tree(WorkingTest.Disk(visible))
    private fun started(tree: Tree) = vaultOn(tree).also { assertEquals(Status.OK, it.initialize(null).status) }
    private fun both(check: (Tree, WorkingVault) -> Unit) =
        listOf(false, true).forEach { tree(it).let { files -> check(files, started(files)) } }

    @Test fun bothVaultsKeepTheContract() = listOf(false, true).forEach {
        val files = tree(it)
        FolderContract.verify({ files }) { path -> files.made += path }
    }

    @Test fun anEmptyFolderStaysAndTakesNotes() = both { files, vault ->
        assertEquals(Status.OK, vault.createFolder("Лес", false).status)
        assertEquals(Status.OK, vault.createFolder("Лес/Дизайн", false).status)
        assertEquals(if (files.visible) listOf("Лес", "Лес/Дизайн") else emptyList(), files.made)
        val again = vaultOn(files)
        assertEquals(listOf("Дизайн", "Лес"), again.folders()!!.map { it.substringAfterLast('/') })
        assertEquals(again.folders(), again.store.folders())
        assertEquals(listOf("Дизайн" to true), again.list("Лес").items.map { it.name to it.directory })
        assertTrue(again.list("Лес/Дизайн").let { it.status == Status.OK && it.items.isEmpty() })
        assertEquals(Status.OK, again.seed("Лес/Дизайн/a.md", "text").status)
        assertEquals("text", vaultOn(files).read("Лес/Дизайн/a.md").document!!.body)
    }

    @Test fun refusalsWriteNothing() = both { files, vault ->
        vault.createFolder("Лес", false)
        vault.seed("Лес/a.md", "text")
        val made = files.made.toList()
        val before = files.disk.files.toMap()
        fun refused(path: String, status: Status, problem: Problem, parents: Boolean = false) {
            val result = vault.createFolder(path, parents)
            assertEquals(status to problem, result.status to result.problem, path)
            assertEquals(before, files.disk.files)
            assertEquals(made, files.made)
        }
        refused("Лес", Status.CONFLICT, Problem("Лес", Reason.PATH_TAKEN))
        refused("лес", Status.CONFLICT, Problem("Лес", Reason.PATH_TAKEN))
        refused("лес/Новая", Status.CONFLICT, Problem("Лес", Reason.PATH_TAKEN), parents = true)
        refused("Лес/A.md", Status.CONFLICT, Problem("Лес/a.md", Reason.PATH_TAKEN))
        refused("Лес/a.md/Новая", Status.CONFLICT, Problem("Лес/a.md", Reason.PATH_TAKEN), parents = true)
        refused("Сад/Новая", Status.CONFLICT, Problem("Сад", Reason.FOLDER_MISSING))
        for (path in listOf("", "/", "Лес/", "..", "Лес/../x", "a:b", ".axonory", "con", "x ", "a\nb")) {
            refused(path, Status.FAILED, Problem(path, Reason.NOT_PORTABLE), parents = true)
        }
        "я".repeat(128).let { refused(it, Status.FAILED, Problem(it, Reason.LONG_NAME)) }
        List(64) { "x" }.joinToString("/").let { refused(it, Status.FAILED, Problem(it, Reason.TOO_DEEP), parents = true) }
    }

    @Test fun theDeepestFolderStillTakesANote() = both { _, vault ->
        val deep = List(63) { "x" }.joinToString("/")
        assertEquals(Status.OK, vault.createFolder(deep, true).status)
        assertEquals(63, vault.folders()!!.size)
        assertEquals(Status.OK, vault.seed("$deep/a.md", "text").status)
    }

    @Test fun missingParentsAreMadeOnlyWhenAllowed() = both { files, vault ->
        assertEquals(Status.OK, vault.createFolder("Сад/План/Дизайн", true).status)
        assertEquals(setOf("Сад", "Сад/План", "Сад/План/Дизайн"), vaultOn(files).folders()!!.toSet())
        assertEquals(Status.OK, vault.createFolder("Сад/План/Звук", true).status)
        assertEquals(4, vault.folders()!!.size)
    }

    /** Names were not always checked in a private vault. Notes still go into such a folder, and so do new folders. */
    @Test fun anOlderNameTakesNewFolders() {
        val files = tree(visible = false)
        val import = object : ImportSource {
            override fun childrenAt(folder: String) = if (folder.isEmpty()) listOf(Item("Идеи?", true)) else listOf(Item("a.md", false))
            override fun load(path: String, binary: Boolean) = "text"
        }
        val vault = vaultOn(files)
        assertEquals(Status.OK, vault.initialize(import).status)
        assertEquals(Status.OK, vault.createFolder("Идеи?/Дизайн", false).status)
        assertEquals(setOf("Идеи?", "Идеи?/Дизайн"), vaultOn(files).folders()!!.toSet())
        assertEquals(Reason.NOT_PORTABLE, vault.createFolder("Идеи?/a:b", false).problem?.reason)
    }

    @Test fun strangersKeepTheirNames() {
        val files = tree(visible = true)
        val vault = started(files)
        files.made += "Чужая"
        files.disk.files["/файл"] = "foreign"
        for (name in listOf("Чужая", "файл")) {
            val result = vault.createFolder(name, false)
            assertEquals(Status.CONFLICT to Problem(name, Reason.FILE_EXISTS), result.status to result.problem)
        }
        // It appears between the check and the step itself.
        files.answer = { Status.CONFLICT.also { _ -> files.made += "Позже" } }
        assertEquals(Problem("Позже", Reason.FILE_EXISTS), vault.createFolder("Позже", false).problem)
        assertEquals(emptyList(), vaultOn(files).folders())
        assertEquals(listOf("Чужая", "Позже"), files.made)
        assertEquals("foreign", files.disk.files["/файл"])
    }

    @Test fun aRefusedDirectoryLeavesNoFolder() {
        val files = tree(visible = true)
        val vault = started(files)
        files.answer = { Status.ACCESS }
        assertEquals(Status.ACCESS, vault.createFolder("Дизайн", false).status)
        assertEquals(emptyList(), vault.folders())
        files.answer = { null }
        assertEquals(Status.OK, vault.createFolder("Дизайн", false).status)
        assertEquals(listOf("Дизайн"), vaultOn(files).folders())
    }

    @Test fun anInterruptedStepIsMetTheNextTime() {
        for (reached in listOf(false, true)) {
            val files = tree(visible = true)
            val vault = started(files)
            vault.createFolder("Лес", false)
            // The process ends right before or right after the directory appears.
            files.answer = { path ->
                if (reached) files.move(files.made.first { it.endsWith(VaultFolder.SERVICE) }, path)
                files.disk.fail = { true }
                files.closed = "Лес"
                Status.ACCESS
            }
            assertEquals(Status.ACCESS, vault.createFolder("Лес/Дизайн", false).status)
            files.disk.fail = { false }
            files.answer = { null }
            // Nobody can tell yet, so nothing is decided.
            assertNull(vaultOn(files).folders())
            files.closed = null
            val again = vaultOn(files)
            assertEquals(if (reached) setOf("Лес", "Лес/Дизайн") else setOf("Лес"), again.folders()!!.toSet())
            assertEquals(if (reached) Status.CONFLICT else Status.OK, again.createFolder("Лес/Дизайн", false).status)
            assertEquals(listOf("Лес", "Лес/Дизайн"), files.made)
        }
    }

    @Test fun aMissingParentEndsTheIntent() {
        val files = tree(visible = true)
        val vault = started(files)
        vault.createFolder("Лес", false)
        files.answer = {
            files.made.clear()
            Status.ACCESS
        }
        assertEquals(Status.ACCESS, vault.createFolder("Лес/Дизайн", false).status)
        assertEquals(listOf("Лес"), assertNotNull(vaultOn(files).folders()))
    }

    /** Another program makes the folder after the step has failed, whether the intent could be taken back or not. */
    @Test fun aStrangerThatComesLaterIsNotTakenOver() {
        for (broken in listOf(false, true)) {
            val files = tree(visible = true)
            val vault = started(files)
            files.answer = { Status.ACCESS.also { files.disk.fail = { broken } } }
            assertEquals(Status.ACCESS, vault.createFolder("Дизайн", false).status)
            files.made += "Дизайн"
            files.disk.fail = { false }
            repeat(2) { assertEquals(emptyList(), vaultOn(files).folders()) }
            assertEquals(listOf("Дизайн"), files.made)
            assertEquals(Problem("Дизайн", Reason.FILE_EXISTS), vaultOn(files).createFolder("Дизайн", false).problem)
        }
    }

    @Test fun anUnwrittenIntentLeavesNothing() {
        val files = tree(visible = true)
        val vault = started(files)
        files.disk.fail = { true }
        assertEquals(Status.ACCESS, vault.createFolder("Дизайн", false).status)
        assertEquals(emptyList(), files.made)
    }

    @Test fun anUnconfirmedFolderThatIsThereCounts() {
        val files = tree(visible = true)
        val vault = started(files)
        var writes = 0
        files.disk.fail = { it == VaultFolder.LOG && ++writes == 2 }
        assertEquals(Status.OK, vault.createFolder("Дизайн", false).status)
        assertEquals(listOf("Дизайн"), vaultOn(files).folders())
        assertEquals(listOf("Дизайн"), files.made)
    }
}
