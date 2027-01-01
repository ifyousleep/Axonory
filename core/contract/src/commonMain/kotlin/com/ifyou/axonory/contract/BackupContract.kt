package com.ifyou.axonory.contract

import com.ifyou.axonory.knowledge.LinkIndex
import com.ifyou.axonory.notes.OpenNotice
import com.ifyou.axonory.storage.Backup
import com.ifyou.axonory.storage.BackupIssue
import com.ifyou.axonory.storage.RestoreAs
import com.ifyou.axonory.storage.SearchFiles
import com.ifyou.axonory.storage.StampedFiles
import com.ifyou.axonory.storage.VaultFolder
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.workflow.NewNote
import com.ifyou.axonory.workflow.ThoughtDraft
import com.ifyou.axonory.workflow.Workspace
import kotlin.io.encoding.Base64

/** An invented vault whose registry is written out by hand, so the format of a backup cannot change unnoticed. */
class BackupSample(
    private val visible: Boolean,
    pictureSize: Int = 100_000,
    val identity: String = "aaaaaaaa-0000-4000-8000-000000000000",
    private val sum: (ByteArray) -> String,
) {
    val home = "00000001-0000-4000-8000-000000000000"
    val plan = "00000002-0000-4000-8000-000000000000"
    val picture = "00000003-0000-4000-8000-000000000000"
    val deleted = "00000004-0000-4000-8000-000000000000"
    val erased = "00000005-0000-4000-8000-000000000000"
    private val folders = listOf("00000006-0000-4000-8000-000000000000" to "Сад", "00000007-0000-4000-8000-000000000000" to "Сад/Фото")

    val homeText = "\uFEFF---\r\ntype: project\r\nproject: 'Дом'\r\nunknown: [я, 🌱] # keep  \r\n" +
        "nested:\r\n  deep: {a: 1}\r\n---\r\n# Дом  \r\n\r\n"
    val homeBefore = "\uFEFF---\r\ntype: project\r\nproject: 'Дом'\r\n---\r\n"
    val planText = "---\ntype: note\n# a comment\n---\n[[Дом]] и ![](Фото/план.png), насос"
    val planDraft = "[[Дом]] и ![](Фото/план.png), насос и шланг"
    val pictureBytes = ByteArray(pictureSize) { (it * 31 + it / 256).toByte() }
    val deletedText = "старое\n"
    val thought = "мысль"

    fun revision(id: String) = "9" + id.drop(1)

    fun registry(): String {
        fun row(id: String, kind: String, hash: String, backup: String, path: String, vararg removed: String) =
            listOf(id, revision(id), kind, hash, backup, path, *removed).joinToString("\t")
        fun text(value: String) = sum(value.encodeToByteArray())
        val rows = folders.map { (id, path) -> row(id, "dir", text(""), "-", path) } + listOf(
            row(home, "md", text(homeText), "0", "Дом.md"),
            row(plan, "md", text(planText), "-", "Сад/Полив.md"),
            // The storage ports carry an attachment as Base64, and so does its hash.
            row(picture, "bin", text(Base64.encode(pictureBytes)), "-", "Сад/Фото/план.png"),
            row(deleted, "del", text(deletedText), "1", "Сад/Старое.md", "1700000000000"),
            row(erased, "gone", "-", "-", "-", "1700000000001"),
        )
        val title = "SBV3\t${if (visible) "folder" else "private"}\t$identity\t1"
        return BackupWriter(sum).sealed((listOf(title) + rows).joinToString("\n"))
    }

    /** Typed on in the plan, whose text has not changed since. */
    fun draft(): String {
        val fields = listOf(plan, "Сад/Полив.md", revision(plan), planText, planDraft)
        val sizes = fields.joinToString(" ") { it.encodeToByteArray().size.toString() }
        val text = "AXC1 managed BODY $sizes - -\n" + fields.joinToString("")
        return text + sum(text.encodeToByteArray())
    }

    fun files() = listOf(
        "registry" to registry(),
        "notes/Дом.md" to homeText,
        "notes/Сад/Полив.md" to planText,
        "service/$home.0" to homeBefore,
        "service/$deleted.trash" to deletedText,
        "service/$deleted.1" to "ещё старее",
        "drafts/$plan.draft" to draft(),
        "drafts/thought.draft" to "SBT1 - ${thought.length}\n$thought",
    ).map { (name, text) -> Packed(name, text.encodeToByteArray()) } + Packed("notes/Сад/Фото/план.png", pictureBytes)
}

/** What a restored vault has to be, whatever keeps its files. */
object BackupContract {
    /** Files gives the storage of a vault with this identity, a new and empty one at first and the same one after a restart.
     * Throws at the first step that differs. */
    @Throws(IllegalStateException::class)
    fun verify(visible: Boolean, sum: (ByteArray) -> String, files: (identity: String) -> WorkingFiles) {
        val sample = BackupSample(visible, sum = sum)
        verifyArchive(visible, sum, BackupWriter(sum).write(sample.files()), files)
        incomplete(visible, sum, files)
    }

    private fun incomplete(visible: Boolean, sum: (ByteArray) -> String, files: (String) -> WorkingFiles) {
        val sample = BackupSample(visible, identity = "11111111-0000-4000-8000-000000000000", sum = sum)
        val missing = listOf("notes/Сад/Полив.md", "notes/Сад/Фото/план.png", "service/${sample.home}.0")
        val kept = sample.files().filterNot { it.name in missing }
        val writer = BackupWriter(sum)
        val bytes = writer.zip(listOf(writer.manifest(kept, missing = missing)) + kept)
        for (how in RestoreAs.entries) {
            val backup = checkNotNull(Backup.check(MemorySource(bytes)).backup)
            same(missing, backup.missing, "omission report")
            val id = backup.targetIdentity(how)
            same(BackupIssue.MISSING, backup.restore(files(id), how)?.issue, "no consent")
            backup.confirmIncomplete()
            same(null, backup.restore(files(id), how)?.issue, "restore incomplete")
            val vault = WorkingVault(files(id))
            val workspace = Workspace(vault.store)
            same(Status.OK, workspace.rebuild(), "scan incomplete")
            same(sample.home, workspace.index?.query()?.single()?.version?.noteId, "remaining note")
            val plan = vault.read("Сад/Полив.md").document
            same(OpenNotice.FILE_MISSING, plan?.notice, "missing note")
            same(sample.planDraft, plan?.initial, "recoverable draft")
            same(sample.plan, plan?.version?.noteId, "registered identity")
        }
    }

    fun verifyArchive(visible: Boolean, sum: (ByteArray) -> String, bytes: ByteArray, files: (identity: String) -> WorkingFiles) {
        val sample = BackupSample(visible, sum = sum)
        val source = MemorySource(bytes)
        val checked = Backup.check(source)
        val backup = checkNotNull(checked.backup) { "check: ${checked.problem}" }
        same(sample.identity to visible, backup.identity to backup.visible, "the vault of a backup")
        same(listOf(2, 1, 1, 1), backup.contents.run { listOf(notes, drafts, trashed, attachments) }, "its contents")

        val fork = "bbbbbbbb-0000-4000-8000-000000000000"
        same(BackupIssue.WRONG_IDENTITY, backup.restore(files(fork), RestoreAs.ORIGINAL)?.issue, "another identity")
        verifyOnlyEmpty(backup, files)
        for ((identity, how) in listOf(sample.identity to RestoreAs.ORIGINAL, fork to RestoreAs.FORK)) {
            same(null, backup.restore(files(identity), how)?.toString(), "$how")
            check((files(identity) as? StampedFiles)?.recall() == null) { "$how has brought a cache" }
            val search = files(identity) as? SearchFiles
            check((0 until VaultFolder.SEARCH_PARTS).all { search?.recallSearch(it) == null }) { "$how has brought a search index" }
            same(BackupIssue.NOT_EMPTY, backup.restore(files(identity), how)?.issue, "$how for the second time")
            verifyFiles(sample, visible, files(identity))
            verifyVault(sample, WorkingVault(files(identity)), identity)
        }
    }

    /** A file that no name of the backup meets still makes the target somebody else's. */
    private fun verifyOnlyEmpty(backup: Backup, files: (identity: String) -> WorkingFiles) {
        val slot = "dddddddd-0000-4000-8000-000000000000.0"
        val strange = "cccccccc-0000-4000-8000-000000000000"
        same(Status.OK, files(strange).put(slot, null, "foreign"), "a foreign file")
        same(BackupIssue.NOT_EMPTY, backup.restore(files(strange), RestoreAs.FORK)?.issue, "a target with a foreign file")
        same("foreign", files(strange).fetch(slot).text, "the foreign file")
        same(null, files(strange).fetch(VaultFolder.LOG).text, "the registry beside a foreign file")
        val cached = "eeeeeeee-0000-4000-8000-000000000000"
        val device = files(cached) as? StampedFiles ?: return
        device.remember("old")
        same(BackupIssue.NOT_EMPTY, backup.restore(files(cached), RestoreAs.FORK)?.issue, "a target with a cache")
    }

    private fun same(expected: Any?, found: Any?, step: String) = check(expected == found) { "$step: expected $expected, found $found" }

    private fun verifyFiles(sample: BackupSample, visible: Boolean, files: WorkingFiles) {
        fun name(id: String, path: String, end: String) = if (visible) "/$path" else "$id.$end"
        same(sample.homeText, files.fetch(name(sample.home, "Дом.md", "md")).text, "the bytes of a note")
        same(sample.planText, files.fetch(name(sample.plan, "Сад/Полив.md", "md")).text, "the bytes of a note with a draft")
        same(
            Base64.encode(sample.pictureBytes),
            files.fetch(name(sample.picture, "Сад/Фото/план.png", "bin")).text,
            "the bytes of an attachment",
        )
    }

    private fun verifyVault(sample: BackupSample, vault: WorkingVault, identity: String) {
        same(identity, vault.identity, "identity")
        val workspace = Workspace(vault.store)
        same(Status.OK, workspace.rebuild(), "scan")
        val index = checkNotNull(workspace.index)
        same(
            mapOf(sample.home to "Дом.md", sample.plan to "Сад/Полив.md").mapValues { (id, path) -> path to sample.revision(id) },
            index.query().associate { it.version.noteId to (it.path to it.version.revision) },
            "identifiers and revisions",
        )
        val attachments = checkNotNull(vault.store.attachments())
        same(listOf(sample.picture to "Сад/Фото/план.png"), attachments.map { it.id to it.path }, "attachments")
        val links = LinkIndex(index, attachments)
        same(listOf("Сад/Полив.md"), links.backlinks(sample.home).map { it.path }, "links to a note")
        same(listOf("Сад/Полив.md"), links.backlinks(sample.picture).map { it.path }, "links to an attachment")

        val home = checkNotNull(vault.read("Дом.md").document?.version)
        same(sample.homeBefore, vault.previous(home).text, "the previous version")
        same(ThoughtDraft(sample.thought, null), vault.store.thoughtDraft(), "the unsent thought")

        // Made again from the notes. The words of a draft are not in it.
        check(vault.store.indexBodies()) { "the search index was not made" }
        same(setOf(sample.plan), vault.store.matchBodies(listOf("насос"), emptyMap()).matchedIds, "search")
        same(emptySet<String>(), vault.store.matchBodies(listOf("шланг"), emptyMap()).matchedIds, "search for words of a draft")

        val open = checkNotNull(vault.read("Сад/Полив.md").document)
        same(sample.planDraft to OpenNotice.DRAFT_RESTORED, open.initial to open.notice, "the draft")
        val saved = open.save(open.initial)
        check(saved.success) { "the draft was not saved: ${saved.reply}" }
        same(sample.planText, saved.document.version?.let(vault::previous)?.text, "the version before the draft")

        val bin = mutableListOf<Pair<Version, Long>>()
        same(Status.OK, vault.store.trash { version, removed, _ -> bin += version to removed }.status, "trash")
        same(listOf(sample.deleted to 1_700_000_000_000), bin.map { it.first.noteId to it.second }, "the trash")
        val back = checkNotNull(vault.restore(bin.single().first).document) { "the deleted note did not come back" }
        same(sample.deletedText to "ещё старее", back.body to back.version?.let(vault::previous)?.text, "a note from the trash")
        same(Status.CONFLICT, vault.createAgain(sample.erased), "the identifier of an erased note")
    }

    private fun WorkingVault.createAgain(id: String) = store.create(id, "Снова.md", NewNote.Thought("x")).status
}
