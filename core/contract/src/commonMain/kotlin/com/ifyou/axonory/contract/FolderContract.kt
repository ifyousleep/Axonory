package com.ifyou.axonory.contract

import com.ifyou.axonory.storage.FolderSurvey
import com.ifyou.axonory.storage.StagedFolders
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status

/** What a new folder means on the files of either platform, in a private vault and in a folder of the user. */
object FolderContract {
    /** Open gives the files again as after a restart. At first there is nothing. Stranger makes a directory past the vault. */
    @Throws(IllegalStateException::class)
    fun verify(open: () -> WorkingFiles, stranger: (String) -> Unit) {
        fun same(expected: Any?, found: Any?, step: String) = check(expected == found) { "$step: expected $expected, found $found" }
        fun vault() = WorkingVault(open())
        fun known() = checkNotNull(vault().folders()) { "the folders cannot be told" }.sorted()
        same(Status.OK, vault().initialize(null).status, "initialize")

        same(Status.OK, vault().createFolder("Проект/Дизайн", parents = true).status, "a folder with its parent")
        same(Status.OK, vault().createFolder("Проект/Архитектура").status, "a folder next to it")
        val made = listOf("Проект", "Проект/Архитектура", "Проект/Дизайн")
        same(made, known(), "after a restart")
        same(emptyList<String>(), vault().list("Проект/Дизайн").items.map { it.name }, "an empty folder")

        for ((path, reason) in listOf(
            "Проект/дизайн" to Reason.PATH_TAKEN,
            "Нет/Дизайн" to Reason.FOLDER_MISSING,
            "Проект/a:b" to Reason.NOT_PORTABLE,
            "../Дизайн" to Reason.NOT_PORTABLE,
        )) {
            same(reason, vault().createFolder(path).problem?.reason, "refusal of $path")
        }
        same(made, known(), "after the refusals")

        same(Status.OK, vault().create("Проект/Дизайн/Цвета.md", "текст").status, "a note in the folder")
        same("текст", vault().read("Проект/Дизайн/Цвета.md").document?.body, "the note after a restart")
        if (open().visible) visible(open, stranger, made)
    }

    private fun visible(open: () -> WorkingFiles, stranger: (String) -> Unit, made: List<String>) {
        fun known() = checkNotNull(WorkingVault(open()).folders()).sorted()
        stranger("Проект/Чужая")
        check(WorkingVault(open()).createFolder("Проект/Чужая").problem?.reason == Reason.FILE_EXISTS) { "a stranger was taken over" }
        check(known() == made) { "after the stranger: ${known()}" }
        for ((name, reached) in listOf("Не дошла" to false, "Дошла" to true)) {
            val path = "Проект/$name"
            check(WorkingVault(Interrupted(open(), reached)).createFolder(path).status != Status.OK) { "$name: nobody has noticed" }
            check((path in known()) == reached) { "$name: ${known()}" }
            val again = WorkingVault(open()).createFolder(path).status
            check(again == if (reached) Status.CONFLICT else Status.OK) { "$name again: $again" }
            check(path in known()) { "$name after the second attempt: ${known()}" }
        }
        // Somebody is faster, and the registry cannot be written for a while: until the next step, or until the vault is opened again.
        // The provider may even give the directory another name and leave it there.
        val races = listOf(false, true).flatMap { lost -> listOf(0, 1, 2, Int.MAX_VALUE).map { lost to it } }
        for ((lost, failures) in races) {
            val path = "Проект/Занята$failures$lost"
            val before = known()
            val files = Outrun(open(), failures, lost) { stranger(path) }
            val vault = WorkingVault(files)
            val result = vault.createFolder(path)
            check(result.status == Status.CONFLICT && result.problem?.reason == Reason.FILE_EXISTS) { "$path: ${result.status}" }
            check(path !in vault.folders().orEmpty()) { "$path was taken over" }
            check(known() == before && known() == before) { "$path was taken over later: ${known()}" }
            check(WorkingVault(open()).createFolder(path).problem?.reason == Reason.FILE_EXISTS) { "$path is free again" }
        }
        // Nothing of ours is left, and everything of the stranger is.
        val names = (open() as FolderSurvey).children("Проект").map { it.name }
        val foreign = listOf("Чужая") + races.flatMap { (lost, failures) ->
            "Занята$failures$lost".let { if (lost) listOf(it, it + OTHER) else listOf(it) }
        }
        check(
            names.toSet() == (
                known().filter {
                    it.startsWith("Проект/")
                }.map { it.removePrefix("Проект/") } + foreign
                ).toSet(),
        ) { "left: $names" }
    }

    private abstract class Wrapped(protected val files: WorkingFiles) :
        WorkingFiles by files,
        FolderSurvey,
        StagedFolders {
        protected val staged get() = files as StagedFolders
        override fun rmdir(path: String) = staged.rmdir(path)
        override fun children(folder: String) = (files as FolderSurvey).children(folder)
        override fun inspect(name: String) = (files as FolderSurvey).inspect(name)
    }

    /** The process ends right before or right after the directory gets its name. */
    private class Interrupted(files: WorkingFiles, private val reached: Boolean) : Wrapped(files) {
        private var over = false
        private fun <T> alive(step: () -> T): T {
            check(!over)
            return step()
        }
        override fun publish(stage: String, path: String): Status {
            if (reached) check(staged.publish(stage, path) == Status.OK)
            over = true
            error(path)
        }
        override fun rmdir(path: String) = alive { super.rmdir(path) }
        override fun fetch(name: String) = alive { files.fetch(name) }
        override fun put(name: String, expected: String?, value: String?) = alive { files.put(name, expected, value) }
        override fun children(folder: String) = alive { super.children(folder) }
        override fun inspect(name: String) = alive { super.inspect(name) }
    }

    /** Somebody takes the name right before the last step, and then the writes of the vault fail so many times. */
    private class Outrun(files: WorkingFiles, private val failures: Int, private val lost: Boolean, private val stranger: () -> Unit) :
        Wrapped(files) {
        private var left = 0
        override fun publish(stage: String, path: String): Status {
            stranger()
            left = failures
            if (!lost) return staged.publish(stage, path)
            check(staged.publish(stage, path + OTHER) == Status.OK)
            return Status.CONFLICT
        }
        override fun put(name: String, expected: String?, value: String?): Status {
            if (left == 0) return files.put(name, expected, value)
            left--
            return Status.ACCESS
        }
    }

    private const val OTHER = "-1"
}
