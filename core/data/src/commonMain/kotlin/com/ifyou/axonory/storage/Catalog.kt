package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.FileRef
import com.ifyou.axonory.notes.Contents
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status

/** What a person sees in the folders of a vault. */
internal class Catalog(private val files: RowFiles, private val ledger: Ledger, private val readings: Readings) {
    fun list(folder: String): VaultResult = attempt {
        require(Paths.validFolder(folder))
        val rows = ledger.current().entries
        ensure(folder.isEmpty() || rows.any { it.path == folder && it.kind == "dir" })
        val found = rows.filter { it.live && it.kind != "bin" && Paths.parent(it.path) == folder }
        val read = readings.survey(found.filter { it.kind == "md" })
        val drafts = readings.drafts()
        buildListing(found, read, drafts)
    }

    fun listAll(folders: List<String>): Map<String, VaultResult> {
        if (folders.isEmpty()) return emptyMap()
        val unique = folders.distinct()
        return try {
            val rows = ledger.current().entries
            val drafts = readings.drafts()
            val dirs = rows.filter { it.kind == "dir" }.mapTo(HashSet()) { it.path }
            val existing = unique.filter { Paths.validFolder(it) && (it.isEmpty() || it in dirs) }.toSet()
            val grouped = rows.filter { it.live && it.kind != "bin" && Paths.parent(it.path) in existing }
                .groupBy { Paths.parent(it.path) }
            // Some providers can refuse an entire multi-folder request when just one folder is inaccessible.
            // Retry independently with the same registry and draft snapshot, not another full registry read.
            val read = runCatching { readings.survey(grouped.values.flatten().filter { it.kind == "md" }) }.getOrNull()
            unique.associateWith { folder ->
                when {
                    !Paths.validFolder(folder) -> VaultResult(Status.FAILED)

                    folder !in existing -> VaultResult(Status.CONFLICT)

                    else -> attempt {
                        val found = grouped[folder].orEmpty()
                        buildListing(found, read ?: readings.survey(found.filter { it.kind == "md" }), drafts)
                    }
                }
            }
        } catch (e: Rejected) {
            val failed = VaultResult(e.status, problem = e.problem)
            unique.associateWith { failed }
        } catch (_: Exception) {
            val failed = VaultResult(Status.FAILED)
            unique.associateWith { failed }
        }
    }

    private fun buildListing(found: List<Entry>, read: Map<String, Reading>, drafts: (Entry) -> Boolean): VaultResult {
        val items = found.map {
            val name = it.path.substringAfterLast('/')
            // A note that cannot be read stays in the list under the name of its file.
            if (it.kind == "dir") Item(name, true) else Item(name, false, drafts(it), note = read[it.id]?.note?.at(it, files.identity))
        }
        return VaultResult(
            Status.OK,
            items = requireNotNull(Paths.listing(items, emptyList())).sortedWith(
                compareBy({
                    !it.directory
                }, { !it.directory && it.heading == null }, { it.heading?.lowercase().orEmpty() }),
            ),
        )
    }

    fun folders(): List<String>? = runCatching {
        ledger.current().entries.filter { it.kind == "dir" }.map { it.path }
            .sortedWith(compareBy({ it.substringAfterLast('/').lowercase() }, { it.lowercase() }, { it }))
    }.getOrNull()

    /** Those with a file. The row of one that is gone stays, so the attachment is known again as soon as its file is back.
     * Null when the registry cannot be read. */
    fun attachments(): List<FileRef>? = runCatching {
        val rows = ledger.current().entries.filter { it.kind == "bin" }
        val gone = files.missing(rows)
        rows.filter { it !in gone }.map { FileRef(it.id, it.path) }
    }.getOrNull()

    /** Null when the registry cannot be read. */
    fun contents(): Contents? = runCatching {
        val rows = ledger.current().entries
        val notes = rows.filter { it.kind == "md" }
        Contents(
            notes.size,
            notes.count(readings.drafts()),
            rows.count { it.kind == DELETED },
            rows.count { it.kind == "bin" },
        )
    }.getOrNull()
}
