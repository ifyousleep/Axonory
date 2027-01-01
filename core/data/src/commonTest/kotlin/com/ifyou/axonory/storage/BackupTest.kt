package com.ifyou.axonory.storage

import com.ifyou.axonory.contract.BackupContract
import com.ifyou.axonory.contract.BackupSample
import com.ifyou.axonory.contract.BackupWriter
import com.ifyou.axonory.contract.MemorySource
import com.ifyou.axonory.contract.Packed
import com.ifyou.axonory.notes.BackupOmission
import com.ifyou.axonory.notes.OmissionKind
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.workflow.ThoughtDraft
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlin.uuid.Uuid

class IncompleteBackupTest {
    private val both = listOf(false, true)
    private val writer = BackupWriter(::sha256)

    @Test fun missingNoteRequiresAChoice() = both.forEach { visible ->
        val source = used(visible)
        val files = RowFiles(source)
        val row = Ledger(files).current().entries.single { it.path == "a.md" }
        assertNotNull(source.texts.remove(files.name(row)))
        val before = source.texts.toMap()
        val step = vaultOn(source).snapshot(true, Buffer()).finish()
        assertNull(step.snapshot)
        assertEquals(BackupIssue.MISSING, step.problem?.issue)
        assertEquals("notes/a.md", step.problem?.path)
        assertEquals(before, source.texts)
    }

    @Test fun missingVersionAndTrashShareAPathButKeepDistinctManifestNames() = both.forEach { visible ->
        val sample = BackupSample(visible, sum = ::sha256)
        val expected = listOf(
            BackupOmission("service/${sample.deleted}.1", "Сад/Старое.md", OmissionKind.PREVIOUS),
            BackupOmission("service/${sample.deleted}.trash", "Сад/Старое.md", OmissionKind.TRASH),
            BackupOmission("notes/Сад/Фото/план.png", "Сад/Фото/план.png", OmissionKind.ATTACHMENT),
            BackupOmission("notes/Сад/Полив.md", "Сад/Полив.md", OmissionKind.NOTE),
        )
        val names = expected.map { it.archiveName }
        val kept = sample.files().filterNot { it.name in names }
        val bytes = writer.zip(listOf(writer.manifest(kept, missing = names)) + kept)
        val backup = Backup.check(MemorySource(bytes)).sound()
        assertEquals(names, backup.missing)
        assertEquals(expected, backup.omissions)
        val target = Files(visible)
        backup.confirmIncomplete()
        assertNull(backup.restore(target, RestoreAs.FORK))
        val step = vaultOn(target).snapshot(true, Buffer()).finish()
        assertEquals(expected.toSet(), step.omissions.toSet())
        assertEquals(step.missing, step.omissions.map { it.archiveName })
        assertEquals(step.omissions, step.confirmIncomplete().pack(Buffer()) { true }.sound().omissions)
    }

    @Test fun partialSnapshotPreservesRowsAndDraftsThroughWriteFailures() = both.forEach { visible ->
        val source = used(visible)
        val files = RowFiles(source)
        val rows = Ledger(files).current().entries
        val note = rows.single { it.path == "Лес/c.md" }
        val picture = rows.single { it.kind == "bin" }
        val old = rows.single { it.path == "a.md" }
        val trash = rows.single { it.kind == DELETED }
        for (row in listOf(note, picture, trash)) assertNotNull(source.texts.remove(files.name(row)))
        assertNotNull(source.texts.remove("${old.id}.${old.backup}"))
        val before = source.texts.toMap()
        val step = vaultOn(source).snapshot(true, Buffer()).finish()
        assertNull(step.snapshot)
        val missing = setOf(BackupNames.content(note), BackupNames.content(picture), BackupNames.content(trash), BackupNames.previous(old))
        assertEquals(missing, step.missing.toSet())
        val frozen = step.confirmIncomplete()
        val output = Buffer()
        val backup = frozen.pack(output) { true }.sound()
        assertEquals(step.missing, backup.missing)
        repeat(output.writes) { stop ->
            val broken = Buffer().also { it.fail = stop }
            assertEquals(BackupIssue.NOT_WRITTEN, frozen.pack(broken) { true }.problem?.issue)
            assertNull(Backup.check(broken).backup)
        }
        for (how in RestoreAs.entries) {
            val checked = Backup.check(output).sound()
            val target = Files(visible, checked.targetIdentity(how))
            assertEquals(BackupIssue.MISSING, checked.restore(target, how)?.issue)
            assertTrue(target.leftovers().isEmpty())
            checked.confirmIncomplete()
            var writes = 0
            target.before = {
                writes++
                Status.OK
            }
            assertNull(checked.restore(target, how))
            assertEquals(source.kept(), target.kept())
            assertEquals("черновик", vaultOn(target).read(note.path).document!!.initial)
            repeat(writes) { stop ->
                val failed = Files(visible, target.identity)
                var left = stop
                failed.before = { if (left-- == 0) Status.FAILED else Status.OK }
                assertEquals(BackupIssue.NOT_WRITTEN, checked.restore(failed, how)?.issue)
                assertNull(failed.texts[VaultFolder.INDEX])
            }
        }
        assertEquals(before, source.texts)
    }

    @Test fun aReappearingFileRestartsCaptureAndOutsideEditsNeverCommitToSource() {
        val source = used(true)
        val before = source.texts.filterKeys(VaultFolder::registry)
        val path = "/Лес/c.md"
        val bytes = source.texts.remove(path)!!
        source.texts["/a.md"] = "external"
        val cursor = vaultOn(source).snapshot(true, Buffer())
        var reads = 0
        source.onRead = {
            if (it == path && ++reads == 2) source.texts[path] = bytes
        }
        val step = cursor.finish()
        assertTrue(step.missing.isEmpty())
        assertNotNull(step.snapshot).pack(Buffer()) { true }.sound()
        assertEquals(before, source.texts.filterKeys(VaultFolder::registry))
    }

    @Test fun omissionsMustExactlyMatchMissingRegisteredPayloads() {
        val files = BackupSample(true, sum = ::sha256).files()
        val note = "notes/Дом.md"
        val kept = files.filterNot { it.name == note }
        fun invalid(parts: List<Packed>, vararg omissions: String) {
            val zip = writer.zip(listOf(writer.manifest(parts, missing = omissions.toList())) + parts)
            assertNull(Backup.check(MemorySource(zip)).backup)
        }
        invalid(files, note)
        invalid(kept, note, note)
        invalid(kept, "notes/other.md")
        invalid(kept, note, "../bad")
        invalid(kept, note, "registry")
        invalid(kept.filterNot { it.name.startsWith("drafts/") }, note, BackupNames.THOUGHT)
    }

    @Test fun unreadableCorruptAndVanishingDraftAreNeverOptional() = both.forEach { visible ->
        val source = used(visible)
        val own = RowFiles(source)
        val rows = Ledger(own).current().entries
        val note = rows.single { it.path == "a.md" }
        val other = rows.single { it.path == "Лес/c.md" }
        source.texts.remove(own.name(other))
        source.denied = own.name(note)
        fun capture() = vaultOn(source).snapshot(true, Buffer()).finish()
        val unreadable = capture()
        assertTrue(unreadable.missing.isEmpty())
        assertEquals(BackupIssue.UNREADABLE, unreadable.problem?.issue)
        source.denied = null
        val draft = source.texts.getValue(other.draft)
        source.texts[other.draft] = "damaged"
        assertEquals(BackupIssue.INCONSISTENT, capture().confirmIncomplete().pack(Buffer()) { true }.problem?.issue)
        source.texts[other.draft] = draft
        val cursor = vaultOn(source).snapshot(true, Buffer())
        cursor.advance()
        source.texts.remove(other.draft)
        val vanished = cursor.finish()
        assertTrue(vanished.missing.isEmpty())
        assertEquals(BackupIssue.MISSING, vanished.problem?.issue)
    }
}

class BackupTest {
    private val both = listOf(false, true)
    private val writer = BackupWriter(::sha256)

    @Test fun draftArrivingAfterBothPassesProtectsTheOpenRevisionEvenWhenDraftsAreExcluded() {
        val files = Files(true)
        val vault = vaultOn(files)
        assertEquals(Status.OK, vault.initialize(null).status)
        val open = vault.seed("a.md", "A").document!!
        val registered = Ledger(RowFiles(files)).current().entries.single()
        files.texts["/a.md"] = "B"
        val capture = vault.snapshot(false, Buffer())
        repeat(2) {
            val step = capture.advance()
            assertNull(step.snapshot)
            assertNull(step.problem)
        }
        assertTrue(open.checkpoint("mine"))
        val result = capture.finish()
        assertTrue(open.checkpoint("more"))
        assertEquals(registered, Ledger(RowFiles(files)).current().entries.single())
        assertEquals("B", files.texts["/a.md"])
        assertEquals("more", vault.read("a.md").document!!.initial)
        assertNull(result.snapshot)
        assertEquals(BackupIssue.INCONSISTENT, result.problem?.issue)
        assertEquals("notes/a.md", result.problem?.path)
    }

    @Test fun stableOutsideEditsAndTheUnsentThoughtAreCaptured() {
        val source = used(true)
        source.texts["/a.md"] = "changed outside"
        source.texts["/Лес/b.png"] = "AAEC"
        val backup = source.freeze().pack(Buffer()) { true }.sound()
        val target = Files(true, backup.targetIdentity(RestoreAs.FORK))
        val id = backup.targetIdentity(RestoreAs.ORIGINAL)
        assertEquals(source.identity, id)
        assertEquals(BackupIssue.WRONG_IDENTITY, backup.preflight(id, true, false, Long.MAX_VALUE)?.issue)
        assertEquals(BackupIssue.NOT_EMPTY, backup.preflight(id, false, true, Long.MAX_VALUE)?.issue)
        assertEquals(BackupIssue.NO_SPACE, backup.preflight(id, false, false, 0)?.issue)
        assertNull(backup.preflight(target.identity, false, false, backup.requiredBytes))
        assertNull(backup.restore(target, RestoreAs.FORK))
        assertEquals(source.kept() - "rows", target.kept() - "rows")
        assertEquals("changed outside", vaultOn(target).read("a.md").document!!.initial)
    }

    @Test fun cancellationBeforeEveryPieceLeavesNoRegistry() {
        val source = used(true)
        val backup = source.freeze().pack(Buffer()) { true }.sound()
        var checks = 0
        assertNull(
            backup.restoreChecked(Files(true), RestoreAs.FORK, Long.MAX_VALUE) {
                checks++
                true
            },
        )
        repeat(checks) { stop ->
            val target = Files(true)
            var remaining = stop
            val problem = backup.restoreChecked(target, RestoreAs.FORK, Long.MAX_VALUE) { remaining-- > 0 }
            assertEquals(BackupIssue.CANCELLED, problem?.issue)
            assertNull(target.texts[VaultFolder.INDEX])
        }
    }

    private fun Files.freeze(drafts: Boolean = true): FrozenBackup {
        val session = VaultSession(object : VaultLocks {
            override fun acquire(key: String) = object : VaultLock {
                override fun unlock() = Unit
            }
        })
        try {
            assertTrue(session.prepare(identity, identity))
            session.bind(vaultOn(this))
            session.accept()
            val step = assertNotNull(session.snapshot(identity, drafts, Buffer())).finish()
            return assertNotNull(step.snapshot, step.problem.toString())
        } finally {
            session.close()
        }
    }

    @Test fun liveBackupSurvivesClosureAndRestoresEveryRegisteredByte() = both.forEach { visible ->
        val source = used(visible)
        val expected = source.kept()
        val snapshot = source.freeze()
        source.texts.clear()
        val backup = snapshot.pack(Buffer()) { true }.sound()
        for (how in RestoreAs.entries) {
            val target = if (how == RestoreAs.ORIGINAL) Files(visible, source.identity) else Files(visible)
            val bytes = backup.requiredBytes
            assertEquals(BackupIssue.NO_SPACE, backup.restoreChecked(target, how, bytes - 1) { true }?.issue)
            assertEquals(BackupIssue.CANCELLED, backup.restoreChecked(target, how, bytes) { false }?.issue)
            assertTrue(target.leftovers().isEmpty())
            assertNull(backup.restoreChecked(target, how, bytes) { true })
            assertEquals(expected, target.kept())
            assertEquals(BackupIssue.NOT_EMPTY, backup.restore(target, how)?.issue)
        }
    }

    @Test fun failedOrCancelledPackingCannotProduceASuccess() {
        val source = used(false)
        val frozen = source.freeze(false)
        val complete = Buffer()
        assertTrue(!frozen.pack(complete) { true }.sound().draftsIncluded)
        assertEquals(BackupIssue.NOT_EMPTY, frozen.pack(complete) { true }.problem?.issue)
        repeat(complete.writes) { stop ->
            val output = Buffer().also { it.fail = stop }
            assertEquals(BackupIssue.NOT_WRITTEN, frozen.pack(output) { true }.problem?.issue)
            assertNull(Backup.check(output).backup)
        }
        assertEquals(BackupIssue.CANCELLED, frozen.pack(Buffer()) { false }.problem?.issue)
    }

    @Test fun changesBetweenPassesAreBoundedAndNameTheFile() {
        val source = used(true)
        val vault = vaultOn(source)
        val cursor = vault.snapshot(true, Buffer())
        repeat(200) { n ->
            source.texts["/a.md"] = "edit $n"
            val step = cursor.advance()
            if (step.problem != null) {
                assertEquals(BackupIssue.INCONSISTENT, step.problem.issue)
                assertEquals("notes/a.md", step.problem.path)
                return
            }
            assertNull(step.snapshot)
        }
        error("Concurrent edits must stop the backup")
    }

    @Test fun retiredVaultMissingFileAndForeignDraftCannotBeSilentlyCopied() {
        val source = used(true)
        val vault = vaultOn(source)
        val cursor = vault.snapshot(true, Buffer())
        cursor.advance()
        vault.retire()
        assertEquals(BackupIssue.WRONG_IDENTITY, cursor.advance().problem?.issue)
        source.texts["unknown.draft"] = "unrelated"
        assertEquals(BackupIssue.UNEXPECTED, vaultOn(source).snapshot(true, Buffer()).finish().problem?.issue)
        source.texts.remove("/a.md")
        assertEquals("notes/a.md", vaultOn(source).snapshot(false, Buffer()).finish().problem?.path)
    }

    private fun check(files: List<Packed>, drafts: Boolean = true) = Backup.check(MemorySource(writer.write(files, drafts)))
    private fun refused(issue: BackupIssue, path: String?, bytes: ByteArray) {
        val found = Backup.check(MemorySource(bytes))
        assertNull(found.backup, "$issue · $path")
        assertEquals("$issue · $path", found.problem.toString())
    }
    private fun refused(issue: BackupIssue, path: String?, files: List<Packed>, drafts: Boolean = true) =
        refused(issue, path, writer.write(files, drafts))

    private fun registry(visible: Boolean, identity: String, rows: List<Entry>) = Packed(
        "registry",
        encodeIndex(registryTitle(if (visible) VISIBLE else PRIVATE, identity), 1, rows) {
            sha256(it.encodeToByteArray())
        }.encodeToByteArray(),
    )

    /** The files that a vault at rest gives to a backup. Nobody writes to it meanwhile. */
    private fun packed(files: Files): List<Packed> {
        val own = RowFiles(files)
        val rows = Ledger(own).current().entries
        fun pack(name: String, file: String) = files.texts[file]?.let {
            Packed(name, if (name.endsWith(".png")) Base64.decode(it) else it.encodeToByteArray())
        }
        val texts = rows.filter { it.kind != GONE && it.kind != "dir" }.flatMap { row ->
            listOf(
                pack(BackupNames.content(row), own.name(row)),
                if (row.backup == "-") null else pack(BackupNames.previous(row), "${row.id}.${row.backup}"),
                pack(BackupNames.draft(row), row.draft),
            )
        }
        return (listOf(registry(files.visible, files.identity, rows)) + texts + pack(BackupNames.THOUGHT, VaultFolder.THOUGHT_DRAFT))
            .filterNotNull()
    }

    @Test fun aRestoredVaultKeepsTheContract() = both.forEach { visible ->
        val disks = mutableMapOf<String, Files>()
        BackupContract.verify(visible, ::sha256) { id -> disks.getOrPut(id) { Files(visible, id) } }
    }

    @Test fun aUsedVaultComesBackByteByByte() = both.forEach { visible ->
        val files = used(visible)
        val backup = check(packed(files)).sound()
        for ((target, how) in listOf(Files(visible, files.identity) to RestoreAs.ORIGINAL, Files(visible) to RestoreAs.FORK)) {
            assertNull(backup.restore(target, how))
            assertEquals(files.kept(), target.kept())
            assertEquals(if (visible) setOf("Лес", "Лес/Дизайн") else emptySet(), target.folders)
            assertEquals(setOf("Лес", "Лес/Дизайн"), vaultOn(target).folders()!!.toSet())
            assertEquals("черновик", vaultOn(target).read("Лес/c.md").document!!.initial)
        }
        assertEquals(files.contents(), backup.contents.run { listOf(notes, drafts, trashed, attachments) })
    }
    private fun Files.contents() = vaultOn(this).contents()!!.run { listOf(notes, drafts, trashed, attachments) }

    @Test fun draftsCanBeLeftOut() {
        val files = used(false)
        val without = packed(files).filter { !it.name.startsWith("drafts/") }
        val backup = check(without, drafts = false).sound()
        assertEquals(false to 0, backup.draftsIncluded to backup.contents.drafts)
        val target = Files(false)
        assertNull(backup.restore(target, RestoreAs.FORK))
        assertTrue(target.drafts().isEmpty())
        refused(BackupIssue.UNEXPECTED, "drafts/thought.draft", without + Packed("drafts/thought.draft", "x".encodeToByteArray()), false)
    }

    /** An edit from outside that waits for the user beside a draft, and an attachment that no row follows. */
    @Test fun editsFromOutsideAreNotLost() {
        val files = used(true)
        files.texts["/Лес/c.md"] = "outside"
        files.texts["/Лес/b.png"] = "AAAA"
        val target = Files(true)
        assertNull(check(packed(files)).sound().restore(target, RestoreAs.FORK))
        val open = vaultOn(target).read("Лес/c.md").document!!
        assertTrue(open.conflict)
        assertEquals("черновик", open.initial)
        assertEquals("outside" to "AAAA", target.texts["/Лес/c.md"] to target.texts["/Лес/b.png"])
        // Without a draft nobody has asked for this text, so the vault was not at rest.
        refused(BackupIssue.INCONSISTENT, "notes/Лес/c.md", packed(files).filter { !it.name.startsWith("drafts/") })
    }

    @Test fun onlyKnownVersionsAreRead() {
        val sample = BackupSample(false, sum = ::sha256).files()
        refused(BackupIssue.UNKNOWN_VERSION, null, writer.zip(listOf(writer.manifest(sample, version = "AXB2")) + sample))
        // The version comes before everything else, so the rest of a later format need not be understood.
        refused(BackupIssue.UNKNOWN_VERSION, null, writer.zip(listOf(Packed("axonory-backup.txt", "AXB10\n?".encodeToByteArray()))) + 1)
        val later = writer.sealed("SBV4\tprivate\t${Uuid.random()}\t1")
        refused(BackupIssue.UNKNOWN_VERSION, "registry", listOf(Packed("registry", later.encodeToByteArray())))
        refused(BackupIssue.NOT_A_BACKUP, null, ByteArray(0))
        refused(BackupIssue.NOT_A_BACKUP, null, ByteArray(500) { it.toByte() })
        refused(BackupIssue.NOT_A_BACKUP, null, writer.zip(sample))
        refused(BackupIssue.NOT_A_BACKUP, null, writer.zip(listOf(Packed("axonory-backup.txt", "hello".encodeToByteArray()))))
    }

    private fun sample(visible: Boolean = true) = BackupSample(visible, sum = ::sha256).files()
    private val extra = "x".encodeToByteArray()

    @Test fun namesStayInsideAndApart() {
        for (name in listOf("../x.md", "notes/../../x.md", "/etc/x.md", "notes//x.md", "notes/..\\x.md", "notes/x\u0000.md", "notes/")) {
            refused(BackupIssue.BAD_NAME, name, sample() + Packed(name, extra))
        }
        refused(BackupIssue.COLLISION, "notes/дОМ.md", sample() + Packed("notes/дОМ.md", extra))
        refused(BackupIssue.COLLISION, "notes/Дом.md", sample() + Packed("notes/Дом.md", extra))
        refused(
            BackupIssue.COLLISION,
            "notes/e\u0301.md",
            sample() + Packed("notes/\u00e9.md", extra) + Packed("notes/e\u0301.md", extra),
        )
    }

    private val hash = sha256(ByteArray(0))
    private fun row(path: String, kind: String = "dir", hash: String = this.hash, backup: String = "-") =
        Entry(Uuid.random().toString(), Uuid.random().toString(), kind, hash, backup, path)

    @Test fun theRegistryIsNotTrustedEither() {
        fun refused(issue: BackupIssue, path: String?, visible: Boolean, vararg rows: Entry) =
            refused(issue, path, listOf(registry(visible, Uuid.random().toString(), rows.toList())))
        for (visible in both) {
            refused(BackupIssue.BAD_NAME, "../up", visible, row("../up"))
            refused(BackupIssue.BAD_NAME, "", visible, row(""))
            refused(BackupIssue.COLLISION, "лес", visible, row("Лес"), row("лес"))
            refused(BackupIssue.COLLISION, "e\u0301", visible, row("\u00e9"), row("e\u0301"))
            refused(BackupIssue.INCONSISTENT, "a", visible, row("a/b"))
            refused(BackupIssue.INCONSISTENT, "registry", visible, row("a", kind = "link"))
            refused(BackupIssue.INCONSISTENT, "registry", visible, row("b").copy(revision = "../x"))
            refused(BackupIssue.INCONSISTENT, "registry", visible, row("a", backup = "7"))
            refused(BackupIssue.MISSING, "notes/a.md", visible, row("a.md", kind = "md"))
        }
        for (path in listOf(".axonory", "CON", "a:b", ".git")) refused(BackupIssue.BAD_NAME, path, true, row(path))
        refused(BackupIssue.INCONSISTENT, "registry", listOf(registry(true, "../../etc", emptyList())))
        val twice = row("a")
        refused(
            BackupIssue.INCONSISTENT,
            "registry",
            listOf(registry(true, Uuid.random().toString(), listOf(twice, twice.copy(path = "b")))),
        )
        val cut = registry(true, Uuid.random().toString(), listOf(twice)).bytes.dropLast(1).toByteArray()
        refused(BackupIssue.INCONSISTENT, "registry", listOf(Packed("registry", cut)))
    }

    @Test fun onlyPlainFilesAreRead() {
        fun add(attributes: Long) = sample() + Packed("notes/link.md", "../../secret".encodeToByteArray(), attributes)
        refused(BackupIssue.LINK, "notes/link.md", add(0xA1FF_0000))
        refused(BackupIssue.UNEXPECTED, "notes/link.md", add(0x41ED_0000))
        refused(BackupIssue.UNEXPECTED, "notes/link.md", add(0x10))
        refused(BackupIssue.UNEXPECTED, "notes/link.md", add(0x2000_0000))
        assertNotNull(check(sample().map { Packed(it.name, it.bytes, 0x81A4_0000) }).backup)
    }

    @Test fun everyFileIsAccountedFor() {
        val files = sample()
        val manifest = writer.manifest(files)
        for (file in files) refused(BackupIssue.MISSING, file.name, writer.zip(listOf(manifest) + (files - file)))
        for (file in files.filter { it.name.startsWith("notes/") || it.name.startsWith("service/") }) {
            refused(BackupIssue.MISSING, file.name, files - file)
        }
        refused(BackupIssue.UNEXPECTED, "notes/x.md", writer.zip(listOf(manifest) + files + Packed("notes/x.md", extra)))
        val stranger = "service/${Uuid.random()}.0"
        val names =
            listOf("notes/x.md", stranger, "drafts/${Uuid.random()}.draft", "service/search.cache", "service/token", "settings.json")
        for (name in names) refused(BackupIssue.UNEXPECTED, name, files + Packed(name, extra))
        refused(BackupIssue.MISSING, "registry", emptyList<Packed>())
        // Two names for one place are refused before their contents matter.
        refused(BackupIssue.COLLISION, "registry", files + files.first())
    }

    @Test fun everyByteIsAccountedFor() {
        val files = packed(used(true))
        val bytes = writer.write(files)
        val expected = Files(true).also { assertNull(check(files).sound().restore(it, RestoreAs.FORK)) }.kept()
        var harmless = 0
        for (at in bytes.indices) {
            val changed = bytes.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
            val backup = Backup.check(MemorySource(changed)).backup ?: continue
            // The system that made the archive and the attributes say nothing about the contents.
            val target = Files(true)
            assertNull(backup.restore(target, RestoreAs.FORK))
            assertEquals(expected, target.kept(), "byte $at")
            harmless++
        }
        assertTrue(harmless <= (files.size + 1) * 8, "$harmless of ${bytes.size}")
        for (size in bytes.indices) assertNull(Backup.check(MemorySource(bytes.copyOf(size))).backup, "cut to $size")
    }

    private fun ByteArray.at(text: String): Int {
        val sign = text.encodeToByteArray()
        return indices.first { at -> at + sign.size <= size && sign.indices.all { i -> this[at + i] == sign[i] } }
    }

    @Test fun changingTheOmissionListAfterConsentStopsRestoreBeforeAnyWrite() {
        val missing = listOf("notes/Дом.md")
        val kept = sample().filterNot { it.name in missing }
        val bytes = writer.zip(listOf(writer.manifest(kept, missing = missing)) + kept)
        val checked = Backup.check(MemorySource(bytes)).sound()
        checked.confirmIncomplete()
        bytes[bytes.at("incomplete\t")] = 0
        val target = Files(true)
        assertEquals(BackupIssue.CHECKSUM, checked.restore(target, RestoreAs.FORK)?.issue)
        assertTrue(target.leftovers().isEmpty())
    }

    @Test fun checksumsNameTheFile() {
        val files = sample()
        val bytes = writer.write(files)
        val older = "service/00000004-0000-4000-8000-000000000000.1"
        refused(BackupIssue.CHECKSUM, older, bytes.copyOf().also { it[it.at("ещё старее") + 1] = 0x20 })
        refused(BackupIssue.CHECKSUM, "registry", bytes.copyOf().also { it[it.at("SBV3\t") + 4] = 0x20 })
        refused(BackupIssue.CHECKSUM, "axonory-backup.txt", bytes.copyOf().also { it[it.at("drafts\n")] = 0x20 })
    }

    private fun ByteArray.number(at: Int) = (0 until 4).fold(0) { sum, i -> sum or ((this[at + i].toInt() and 0xff) shl (8 * i)) }

    /** Other programs refuse a file whose own checksum is wrong, although its bytes are right. */
    @Test fun theChecksumOfZipHasToBeRight() {
        val files = sample()
        val bytes = writer.write(files)
        var at = bytes.number(bytes.size - 6)
        for (name in listOf("axonory-backup.txt") + files.map { it.name }) {
            val local = bytes.number(at + 42)
            // The same wrong number in both headers.
            val changed = bytes.copyOf().also { for (place in listOf(at + 16, local + 14)) it[place] = (it[place].toInt() xor 1).toByte() }
            refused(BackupIssue.CHECKSUM, name, changed)
            at += 46 + name.encodeToByteArray().size
        }
        // The digest of the manifest is not less important: ZIP is content with this text.
        val listed = files.map { if (it.name == "notes/Дом.md") Packed(it.name, it.bytes.reversedArray()) else it }
        refused(BackupIssue.CHECKSUM, "notes/Дом.md", writer.zip(listOf(writer.manifest(files)) + listed))
        val manifest = writer.manifest(files).let {
            Packed(it.name, it.bytes.decodeToString().replace("\ndrafts\n", "\nDrafts\n").encodeToByteArray())
        }
        refused(BackupIssue.DAMAGED, "axonory-backup.txt", writer.zip(listOf(manifest) + files))
    }

    @Test fun nothingLiesBetweenTheFiles() {
        val bytes = writer.write(sample())
        refused(BackupIssue.NOT_A_BACKUP, null, extra + bytes)
        refused(BackupIssue.DAMAGED, null, bytes + extra)
        val list = bytes.size - 22
        // The list says one file less than there is.
        refused(BackupIssue.DAMAGED, null, bytes.copyOf().also { for (at in listOf(8, 10)) it[list + at]-- })
        val first = bytes.number(list + 16)
        // Packed, encrypted, for a program that does not exist, with a time or with a place of its own.
        for ((list, local) in listOf(first + 6 to 4, first + 12 to 10)) {
            val changed = bytes.copyOf()
            for (at in listOf(list, local)) changed[at] = 99
            refused(BackupIssue.DAMAGED, "axonory-backup.txt", changed)
        }
        refused(BackupIssue.DAMAGED, "axonory-backup.txt", bytes.copyOf().also { it[first + 10] = 8 })
        refused(BackupIssue.DAMAGED, "axonory-backup.txt", bytes.copyOf().also { it[first + 8] = 1 })
        refused(BackupIssue.DAMAGED, "axonory-backup.txt", bytes.copyOf().also { it[first + 42] = 1 })
    }

    @Test fun limitsAreCheckedBeforeReading() {
        val identity = Uuid.random().toString()
        fun with(size: Int): List<Packed> {
            val picture = ByteArray(size)
            return listOf(registry(true, identity, listOf(row("a.png", "bin"))), Packed("notes/a.png", picture))
        }
        assertNotNull(check(with(NOTE_LIMIT)).backup)
        refused(BackupIssue.LIMIT, "notes/a.png", with(NOTE_LIMIT + 1))
        val bytes = writer.write(sample())
        val end = bytes.size - 22
        refused(BackupIssue.LIMIT, null, bytes.copyOf().also { file -> for (at in 8..11) file[end + at] = -1 })
        refused(BackupIssue.LIMIT, null, bytes.copyOf().also { it[end + 15] = 0x7f })
        val huge = object : BackupSource by MemorySource(bytes) {
            override val size = 1L shl 40
        }
        assertEquals(BackupIssue.LIMIT, Backup.check(huge).problem!!.issue)
    }

    /** The memory that is needed depends on the largest file and not on the backup. */
    @Test fun oneFileIsReadAtATime() {
        val size = 2 * 1024 * 1024
        val pictures = List(16) { i -> Packed("notes/$i.png", ByteArray(size) { (it * (i + 3)).toByte() }) }
        val rows = List(pictures.size) { row("$it.png", "bin") }
        val source = MemorySource(writer.write(listOf(registry(true, Uuid.random().toString(), rows)) + pictures))
        val backup = Backup.check(source).sound()
        assertEquals(size * 16L, backup.bytes)
        val target = Files(true)
        assertNull(backup.restore(target, RestoreAs.FORK))
        assertEquals(size, source.largest)
        for ((i, picture) in pictures.withIndex()) assertTrue(picture.bytes.contentEquals(Base64.decode(target.texts.getValue("/$i.png"))))
    }

    @Test fun contentsBelongToTheirRows() {
        fun changed(visible: Boolean, name: String, bytes: ByteArray) =
            sample(visible).map { if (it.name == name) Packed(name, bytes) else it }
        val text = "other".encodeToByteArray()
        val plan = "drafts/00000002-0000-4000-8000-000000000000.draft"
        for (visible in both) {
            refused(BackupIssue.INCONSISTENT, "notes/Дом.md", changed(visible, "notes/Дом.md", text))
            val deleted = "service/00000004-0000-4000-8000-000000000000.trash"
            refused(BackupIssue.INCONSISTENT, deleted, changed(visible, deleted, text))
            refused(BackupIssue.INCONSISTENT, plan, changed(visible, plan, text))
            refused(BackupIssue.INCONSISTENT, "drafts/thought.draft", changed(visible, "drafts/thought.draft", text))
            refused(BackupIssue.INCONSISTENT, plan, changed(visible, plan, byteArrayOf(-1, -2)))
        }
        // Only in a folder does somebody else edit files.
        refused(BackupIssue.INCONSISTENT, "notes/Сад/Полив.md", changed(false, "notes/Сад/Полив.md", text))
        refused(BackupIssue.INCONSISTENT, "notes/Сад/Фото/план.png", changed(false, "notes/Сад/Фото/план.png", text))
    }

    /** A draft goes with its note only if it was made from the registered text or has become that text. */
    @Test fun aDraftBelongsToItsNote() = both.forEach { visible ->
        val invented = BackupSample(visible, sum = ::sha256)
        val (id, now) = invented.plan to invented.planText
        val plan = "drafts/$id.draft"
        fun with(text: String) = sample(visible).map { if (it.name == plan) Packed(plan, text.encodeToByteArray()) else it }
        val record = assertNotNull(CheckpointCodec.decode(invented.draft()))
        fun with(draft: DocumentCheckpoint) = with(CheckpointCodec.encode(draft))
        fun bound(id: String = invented.plan, path: String = "Сад/Полив.md", revision: String = invented.revision(id)) =
            record.copy(binding = CheckpointBinding.Managed(id, path, revision))
        val newer = "0" + id.drop(1)

        for (draft in listOf(
            // The same text, but of another note, of a note at another place and of another revision.
            bound(id = invented.home),
            bound(path = "Полив.md"),
            bound(revision = newer),
            record.copy(binding = CheckpointBinding.Plain(invented.identity, "Сад/Полив.md")),
            // An older text, and a save that is not the one in the registry.
            record.copy(base = "$now "),
            bound(revision = newer).copy(base = "было", prepared = PreparedSave(uuid(), now)),
            bound(revision = newer).copy(base = "было", prepared = PreparedSave(invented.revision(id), "$now ")),
        )) {
            refused(BackupIssue.INCONSISTENT, plan, with(draft))
        }
        // The format before the first release is not read any more, so an archive with such a draft is refused as a whole.
        refused(BackupIssue.INCONSISTENT, plan, with("SB1 ${now.length} 1\n${now}x"))
        assertNull(check(sample(visible).filter { it.name != plan }).sound().restore(Files(visible), RestoreAs.FORK))

        fun restored(draft: DocumentCheckpoint, how: RestoreAs): WorkingDocument {
            val target = if (how == RestoreAs.ORIGINAL) Files(visible, invented.identity) else Files(visible)
            assertNull(check(with(draft)).sound().restore(target, how))
            return vaultOn(target).read("Сад/Полив.md").session!!
        }
        for (how in RestoreAs.entries) {
            // Stopped before the text was published: the whole save goes on later, with the time that it was given then.
            val text = now + invented.planDraft.removePrefix(Note(now).body)
            val dated = datedMarkdown(now, text) { Instant.parse("2026-12-31T10:15:00Z") }
            val waiting = restored(record.copy(prepared = PreparedSave(newer, dated)), how)
            assertEquals(invented.planDraft to now, waiting.initial to waiting.registered)
            val done = waiting.save(waiting.initial).document as WorkingDocument
            assertEquals(newer to dated, done.version.revision to done.registered)
            // Stopped after that and before its draft was removed.
            val old = "---\ntype: note\n# a comment\n---\nбыло"
            val over = bound(revision = newer).copy(
                base = old,
                editor = EditorInput(EditorMode.BODY, Note(now).body),
                prepared = PreparedSave(invented.revision(id), now),
            )
            val open = restored(over, how)
            assertEquals(Triple(false, false, null), Triple(open.conflict, open.hasDraft, open.notice))
            assertEquals(now to invented.revision(id), open.registered to open.version.revision)
        }
    }

    /** The file was edited outside while the note was open. Its row has moved on, and nothing but the draft knows the text before. */
    @Test fun aConflictWithoutItsFormerTextHasToBeSettledFirst() {
        val files = used(true)
        val vault = vaultOn(files)
        val open = vault.read("a.md").document!!
        files.texts["/a.md"] = "outside"
        vault.read("a.md")
        assertTrue(open.checkpoint("mine") && open.conflict)
        val draft = "drafts/${open.version!!.noteId}.draft"
        refused(BackupIssue.INCONSISTENT, draft, packed(files))
        val failed = files.freeze().pack(Buffer()) { true }
        assertEquals(BackupIssue.INCONSISTENT, failed.problem?.issue)
        assertEquals(draft, failed.problem?.path)
        assertTrue(open.saveCopy("mine").success)
        assertNull(check(packed(files)).sound().restore(Files(true), RestoreAs.FORK))
    }

    /** Stop before each write, and with every way to fail. */
    @Test fun aStoppedRestorationLeavesNoVault() = both.forEach { visible ->
        val backup = check(sample(visible)).sound()
        var steps = 0
        Files(visible).let {
            it.before = { Status.OK.also { steps++ } }
            assertNull(backup.restore(it, RestoreAs.FORK))
        }
        assertEquals(if (visible) 12 else 10, steps)
        for (stop in 0 until steps) {
            for (fail in listOf({ Status.ACCESS }, { Status.FAILED }, { error("no space left") })) {
                val target = Files(visible)
                var left = stop
                target.before = { if (left-- > 0) Status.OK else fail() }
                assertEquals(BackupIssue.NOT_WRITTEN, backup.restore(target, RestoreAs.FORK)?.issue, "step $stop")
                target.before = { Status.OK }
                assertNull(target.texts[VaultFolder.INDEX])
                assertEquals(Status.FAILED, vaultOn(target).list("").status, "step $stop")
                assertEquals(stop, target.texts.size + target.folders.size)
                if (stop > 0) assertEquals(BackupIssue.NOT_EMPTY, backup.restore(target, RestoreAs.FORK)?.issue, "step $stop")
            }
        }
        // The backup is as good as before.
        assertNull(backup.restore(Files(visible), RestoreAs.FORK))
    }

    @Test fun nothingIsReplaced() = both.forEach { visible ->
        val backup = check(sample(visible)).sound()
        val home = "00000001-0000-4000-8000-000000000000"
        for (name in listOf(
            "index",
            "log",
            "thought.draft",
            "$home.draft",
            "$home.0",
            "strange",
            if (visible) "/mine.md" else "$home.md",
        )) {
            val target = Files(visible).also { it.texts[name] = "mine" }
            val issue = backup.restore(target, RestoreAs.FORK)?.issue
            assertEquals(BackupIssue.NOT_EMPTY, issue, name)
            assertEquals("mine", target.texts[name])
            assertNull(target.texts["index"].takeIf { name != "index" })
        }
        val used = used(visible)
        val before = used.texts.toMap()
        assertEquals(BackupIssue.NOT_EMPTY, backup.restore(used, RestoreAs.FORK)?.issue)
        assertEquals(before, used.texts)
    }

    @Test fun theTargetIsWhatWasAskedFor() {
        val backup = check(sample(true)).sound()
        assertEquals(BackupIssue.WRONG_KIND, backup.restore(Files(false), RestoreAs.FORK)?.issue)
        assertEquals(BackupIssue.WRONG_IDENTITY, backup.restore(Files(true), RestoreAs.ORIGINAL)?.issue)
        assertEquals(BackupIssue.WRONG_IDENTITY, backup.restore(Files(true, backup.identity), RestoreAs.FORK)?.issue)
        assertEquals(BackupIssue.WRONG_IDENTITY, backup.restore(Files(true, "x"), RestoreAs.FORK)?.issue)
        // Files that cannot be listed may hold anything.
        for (visible in both) {
            val issue = check(sample(visible)).sound().restore(WorkingTest.Disk(visible), RestoreAs.FORK)?.issue
            assertEquals(BackupIssue.NOT_EMPTY, issue)
        }
    }

    @Test fun theBackupIsReadAgainWhileItIsRestored() {
        val bytes = writer.write(sample())
        val source = object : BackupSource {
            var gone = false
            override val size = bytes.size.toLong()
            override fun read(offset: Long, count: Int) =
                if (gone) error("the drive is gone") else bytes.copyOfRange(offset.toInt(), offset.toInt() + count)
        }
        val backup = Backup.check(source).sound()
        source.gone = true
        assertEquals(BackupIssue.UNREADABLE, backup.restore(Files(true), RestoreAs.FORK)?.issue)
        assertEquals(BackupIssue.UNREADABLE, Backup.check(source).problem?.issue)
        source.gone = false
        val at = bytes.at("ещё старее")
        bytes[at] = 0
        val target = Files(true)
        assertEquals(BackupIssue.CHECKSUM, backup.restore(target, RestoreAs.FORK)?.issue)
        assertNull(target.texts["index"])
        val short = object : BackupSource {
            override val size = bytes.size.toLong()
            override fun read(offset: Long, count: Int) = ByteArray(count - 1)
        }
        assertEquals(BackupIssue.UNREADABLE, Backup.check(short).problem?.issue)
    }
}

private class Buffer : BackupBuffer {
    var data = byteArrayOf()
    var writes = 0
    var fail = -1
    override val size get() = data.size.toLong()
    override fun read(offset: Long, count: Int) = data.copyOfRange(offset.toInt(), offset.toInt() + count)
    override fun append(bytes: ByteArray) {
        check(writes++ != fail)
        data += bytes
    }
    override fun reset() {
        data = byteArrayOf()
    }
}

private fun VaultSnapshot.finish(): SnapshotStep {
    repeat(200) {
        val result = advance()
        if (result.snapshot != null || result.problem != null) return result
    }
    error("Snapshot did not terminate")
}

/** New files of a vault as an adapter shows them, with folders and drafts that can be listed. */
private class Files(override val visible: Boolean, override val identity: String = Uuid.random().toString()) :
    WorkingFiles,
    FolderSurvey,
    StampedFiles,
    StagingFiles,
    StagedFolders {
    val texts = mutableMapOf<String, String>()
    val folders = mutableSetOf<String>()
    var before: () -> Status = { Status.OK }
    override fun digest(text: String) = sha256(text.encodeToByteArray())
    var onRead: (String) -> Unit = {}
    var denied: String? = null
    override fun fetch(name: String): FileValue {
        onRead(name)
        check(name != denied)
        return FileValue(texts[name])
    }
    override fun mkdir(path: String): Status {
        if (path in folders) return Status.CONFLICT
        return before().also { if (it == Status.OK) folders += path }
    }
    override fun publish(stage: String, path: String) = mkdir(path).also {
        if (it == Status.OK) {
            folders -= stage
            val inside = folders.filter { folder -> folder.startsWith("$stage/") }.toSet()
            folders -= inside
            folders += inside.map { folder -> path + folder.removePrefix(stage) }
        }
    }
    override fun rmdir(path: String) = if (folders.remove(path)) Status.OK else Status.ACCESS
    override fun put(name: String, expected: String?, value: String?): Status {
        if (texts[name] != expected) return Status.CONFLICT
        val status = before()
        if (status == Status.OK) if (value == null) texts.remove(name) else texts[name] = value
        return status
    }
    override fun children(folder: String) = listOf(Item(VaultFolder.SERVICE, true)) +
        folders.filter { '/' !in it }.map { Item(it, true) } +
        texts.keys.filter { it.startsWith('/') && it.count { sign -> sign == '/' } == 1 }.map { Item(it.drop(1), false) }
    override fun inspect(name: String) = fetch(name)
    override fun stamps(names: List<String>) = emptyMap<String, String>()
    override fun drafts() = texts.keys.filter { it.endsWith(".draft") }
    private var cache: String? = null
    override fun recall() = cache
    override fun remember(data: String) {
        cache = data
    }
    override fun leftovers() = texts.keys.toList() + folders + listOfNotNull(cache?.let { VaultFolder.COPY })
}

private fun BackupCheck.sound() = assertNotNull(backup, "$problem")

/** A vault that has been worked in: folders, an attachment, edits, a draft, the trash and an erased note. */
private fun used(visible: Boolean): Files {
    val files = Files(visible)
    val vault = vaultOn(files)
    val import = object : ImportSource {
        override fun childrenAt(folder: String) = when (folder) {
            "" -> listOf(Item("Лес", true), Item("a.md", false))
            "Лес" -> listOf(Item("b.png", false), Item("c.md", false))
            else -> emptyList()
        }
        override fun load(path: String, binary: Boolean) = if (binary) "AP8Q" else "\uFEFF---\r\nx: [1] # ?\r\n---\r\n$path\r\n"
    }
    assertEquals(Status.OK, vault.initialize(import).status)
    assertEquals(Status.OK, vault.createFolder("Лес/Дизайн").status)
    repeat(3) { step -> vault.read("a.md").document!!.let { assertTrue(it.save(it.body + step).success) } }
    assertTrue(vault.read("Лес/c.md").document!!.checkpoint("черновик"))
    val gone = vault.seed("gone.md", "erased").document!!.version!!
    vault.delete(gone)
    vault.trash { version, _, _ -> assertEquals(Status.OK, vault.purge(version).status) }
    assertEquals(Status.OK, vault.delete(vault.seed("old.md", "one").document!!.save("two").document.version!!).status)
    assertTrue(vault.store.keepThoughtDraft(ThoughtDraft("мысль")))
    return files
}

/** What a backup promises: everything but a slot that no row refers to. */
private fun Files.kept(): Map<String, String> {
    val rows = Ledger(RowFiles(this)).current().entries
    val slots = rows.filter { it.backup != "-" }.map { "${it.id}.${it.backup}" }
    return texts.filterKeys { !VaultFolder.registry(it) && (!VaultFolder.previous(it) || it in slots) } +
        ("rows" to rows.joinToString("\n") { it.encode() })
}
