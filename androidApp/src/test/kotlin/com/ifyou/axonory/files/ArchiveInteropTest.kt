@file:OptIn(com.ifyou.axonory.workflow.RunsCommands::class)

package com.ifyou.axonory.files

import com.ifyou.axonory.android.storage.PrivateFiles
import com.ifyou.axonory.contract.BackupContract
import com.ifyou.axonory.contract.BackupSample
import com.ifyou.axonory.contract.BackupWriter
import com.ifyou.axonory.contract.MemorySource
import com.ifyou.axonory.storage.Backup
import com.ifyou.axonory.storage.RestoreAs
import com.ifyou.axonory.storage.VaultSession
import com.ifyou.axonory.storage.WorkingVault
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ArchiveInteropTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun liveBackupMatchesMacAndRestoresOnAndroid() {
        val base = temporary.newFolder("disk").canonicalFile
        val docs = DiskDocs(base)
        fun files(name: String, id: String, drafts: File): FolderFiles {
            base.resolve("$name/.axonory").mkdirs()
            return FolderFiles(FolderStore(docs, name, ::sha), PrivateFiles(drafts.resolve(id).also { it.mkdirs() }))
        }
        val sample = BackupSample(true, sum = ::sha)
        val id = sample.identity
        val source = files("source", id, temporary.newFolder("drafts").canonicalFile)
        val seed = Backup.check(MemorySource(BackupWriter(::sha).write(sample.files()))).backup!!
        assertEquals(null, seed.restore(source, RestoreAs.ORIGINAL))
        val owner = VaultSession(DeviceLocks(temporary.newFolder("locks")))
        val bytes = try {
            check(owner.prepare(id, "source"))
            owner.bind(WorkingVault(source))
            owner.accept()
            Scratch(base) { true }.use { spool ->
                val cursor = checkNotNull(owner.snapshot(id, true, spool))
                val frozen = generateSequence { cursor.advance() }.first { it.snapshot != null || it.problem != null }
                Scratch(base) { true }.use { output ->
                    checkNotNull(checkNotNull(frozen.snapshot).pack(output) { true }.backup)
                    output.read(0, output.size.toInt())
                }
            }
        } finally {
            owner.close()
        }
        val golden = File("../fixtures/backup/roundtrip.zip")
        assertArrayEquals(golden.readBytes(), bytes)
        val drafts = temporary.newFolder("restored").canonicalFile
        BackupContract.verifyArchive(true, ::sha, golden.readBytes()) { key -> files(key, key, drafts) }
    }
}
