package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.NewFiles
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.vault.FolderNames
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status

/** Direct children only. Reads must never finish an interrupted write or follow a link. */
interface FolderSurvey {
    @Throws(Exception::class)
    fun children(folder: String): List<Item>

    @Throws(Exception::class)
    fun inspect(name: String): FileValue
}

private val temporary =
    Regex("""(^[~#]|[~#]$|[._ -](tmp|temp|part|partial|bak|swp|download)$|conflict|конфликт)""", RegexOption.IGNORE_CASE)

internal class Discovery(private val files: WorkingFiles, private val ledger: Ledger, private val folder: FolderSurvey) {
    fun discover(proceed: () -> Boolean): NewFiles? {
        val index = ledger.stable(folder)
        val found = survey(index, null, proceed)
        return if (found.isEmpty()) null else Offer(found)
    }

    private inner class Offer(val offered: Map<String, String>) : NewFiles {
        override val count = offered.size

        override fun accept() = attempt {
            val index = ledger.stable(folder)
            val now = survey(index, offered, { true })
            val added = now.filter { (path, hash) -> offered[path] == hash }
            val rows = added.map { (path, hash) -> Entry(uuid(), uuid(), "md", hash, "-", path) }
            if (rows.isNotEmpty()) ledger.commit(Index(index.entries + rows))
            VaultResult(Status.OK, skipped = (offered.keys - added.keys).map { Problem(it, Reason.FILE_CHANGED) })
        }
    }

    /** Visit a registered directory only through its unambiguous exact entry in the parent listing. */
    private fun survey(index: Index, offered: Map<String, String>?, proceed: () -> Boolean): Map<String, String> {
        val known = index.entries.filter { it.live }.groupBy { it.name }
        val found = mutableMapOf<String, String>()
        val pending = ArrayDeque<String>()
        pending.add("")
        while (pending.isNotEmpty()) {
            if (!proceed()) return emptyMap()
            val parent = pending.removeFirst()
            val items = runCatching { folder.children(parent) }.getOrNull() ?: continue
            if (parent.isNotEmpty() && items.any { nameKey(it.name) == VaultFolder.SERVICE }) continue
            val siblings = items.groupingBy { nameKey(it.name) }.eachCount()
            for (item in items) {
                val name = item.name
                if (item.unsupported || siblings[nameKey(name)] != 1) continue
                val path = Paths.child(parent, name)
                val rows = known[nameKey(path)]
                if (item.directory) {
                    val row = rows?.singleOrNull()
                    if (row?.kind == "dir" && row.path == path && FolderNames.valid(name)) pending.add(path)
                } else if (rows == null && eligible(path, name, offered)) {
                    if (!proceed()) return emptyMap()
                    fingerprint(path)?.let { found[path] = it }
                }
            }
        }
        return found
    }

    private fun eligible(path: String, name: String, offered: Map<String, String>?): Boolean {
        if (offered != null && path !in offered) return false
        return FolderNames.valid(name) && Paths.document(files.identity, path) != null && !temporary.containsMatchIn(name.dropLast(3))
    }

    private fun fingerprint(path: String) = runCatching {
        folder.inspect("/$path").text?.takeIf { it.encodeToByteArray().size <= 4 * 1024 * 1024 }?.let(files::digest)
    }.getOrNull()
}
