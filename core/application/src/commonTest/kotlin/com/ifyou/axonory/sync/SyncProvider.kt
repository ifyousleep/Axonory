package com.ifyou.axonory.sync

/** Synthetic decoded objects only. The transport does not compare revisions. */
internal data class Binding(val provider: String, val account: String, val vault: String, val epoch: String)
internal data class Checkpoint(val binding: Binding, val token: String)
internal data class Change(val binding: Binding, val id: String, val parent: String?, val revision: Revision) {
    init {
        require(id.isNotBlank() && revision.version.address.vault == binding.vault)
    }
}

internal data class Page(val changes: List<Change>, val after: Checkpoint, val more: Boolean)
internal enum class Receipt { CONFIRMED, UNKNOWN, COLLISION }

internal interface SyncProvider {
    val binding: Binding

    /** Null input starts inventory. Null output requires reconciliation. */
    fun read(after: Checkpoint?): Page?
    fun publish(change: Change): Receipt
}

internal class OrderedServer(override val binding: Binding) : SyncProvider {
    private val log = mutableMapOf<String, Change>()

    override fun read(after: Checkpoint?): Page? {
        val head = Cursor(binding.vault, binding.epoch, log.size.toLong())
        val start = if (after == null) 0L else after.token.toLongOrNull() ?: return null
        if (after != null && after.binding != binding) return null
        if (start < 0 || !head.copy(sequence = start).canResumeAt(head)) return null
        return Page(log.values.drop(start.toInt()), Checkpoint(binding, head.sequence.toString()), false)
    }

    override fun publish(change: Change): Receipt {
        require(change.binding == binding)
        val existing = log.getOrPut(change.id) { change }
        return if (existing == change) Receipt.CONFIRMED else Receipt.COLLISION
    }
}

/** Each create adds a physical file. Children can arrive before parents on separate pages. */
internal class FileSpace(override val binding: Binding) : SyncProvider {
    private val files = mutableListOf<Change>()
    private val tokens = mutableMapOf<String, Set<Int>>()

    override fun read(after: Checkpoint?): Page? {
        if (after != null && after.binding != binding) return null
        val seen = if (after == null) emptySet() else tokens[after.token] ?: return null
        val pending = files.indices.reversed().filterNot(seen::contains)
        val page = pending.take(1)
        val token = "opaque/${tokens.size}"
        tokens[token] = seen + page
        return Page(page.map(files::get), Checkpoint(binding, token), pending.size > page.size)
    }

    override fun publish(change: Change): Receipt {
        require(change.binding == binding)
        if (files.any { it.id == change.id && it != change }) return Receipt.COLLISION
        files.add(change)
        return Receipt.CONFIRMED
    }
}
