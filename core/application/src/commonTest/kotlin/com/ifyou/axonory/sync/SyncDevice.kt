package com.ifyou.axonory.sync

/** One synthetic note. Applied history models retained snapshots and durable replay receipts. */
internal class SyncDevice(private val binding: Binding) {
    private val applied = mutableMapOf<String, Change>()
    val history: Set<Change> get() = applied.values.toSet()
    private var needsInventory = false
    private var agreed: Change? = null
    var local: Change? = null
        private set
    var checkpoint: Checkpoint? = null
    var draft = false
    var missingFile = false

    fun edit(id: String, revision: Revision) {
        local = Change(binding, id, agreed?.id, revision)
    }

    /** Publish an immutable candidate. Even a confirmed create does not establish agreement. */
    fun push(provider: SyncProvider): Receipt {
        require(provider.binding == binding)
        check(!needsInventory && !draft && !missingFile)
        return provider.publish(checkNotNull(local))
    }

    /** Stage a whole scan so an incomplete inventory or late duplicate cannot authorize a write. */
    fun pull(provider: SyncProvider, crashAfterApply: Boolean = false): Decision {
        val start = if (needsInventory) null else checkpoint
        val decision = scan(provider, start, crashAfterApply)
        when (decision) {
            Decision.RECONCILE -> needsInventory = true

            Decision.PULL, Decision.AGREED -> if (!crashAfterApply) needsInventory = false

            Decision.PUSH -> {
                // A verified local-only edit can be sent, but its echo still needs a fresh read.
                if (needsInventory) checkpoint = null
                needsInventory = false
            }

            Decision.WAIT_FOR_EDITOR, Decision.MERGE -> Unit
        }
        return decision
    }

    private fun scan(provider: SyncProvider, start: Checkpoint?, crashAfterApply: Boolean): Decision {
        if (provider.binding != binding) return Decision.RECONCILE
        val staged = if (start == null) mutableMapOf() else applied.toMutableMap()
        var next = start
        val continuations = mutableSetOf<Checkpoint>()
        do {
            val page = provider.read(next) ?: return Decision.RECONCILE
            if (page.after.binding != binding) return Decision.RECONCILE
            for (change in page.changes) {
                if (change.binding != binding || staged.getOrPut(change.id) { change } != change) {
                    return Decision.RECONCILE
                }
            }
            if (page.more && !continuations.add(page.after)) return Decision.RECONCILE
            next = page.after
        } while (page.more)
        if (!staged.entries.containsAll(applied.entries)) return Decision.RECONCILE
        return apply(staged, checkNotNull(next), crashAfterApply)
    }

    private fun apply(staged: Map<String, Change>, next: Checkpoint, crashAfterApply: Boolean): Decision {
        val current = local
        if (current != null && staged[current.id]?.let { it != current } == true) return Decision.RECONCILE
        val notes = staged.values.map { it.revision.version.noteId } + listOfNotNull(current?.revision?.version?.noteId)
        if (notes.distinct().size != 1) return Decision.RECONCILE
        val parents = staged.values.mapNotNull(Change::parent).toSet()
        if (!staged.keys.containsAll(parents)) return Decision.RECONCILE
        val heads = staged.values.filterNot { it.id in parents }
        if (heads.size > 1) return if (draft || missingFile) Decision.WAIT_FOR_EDITOR else Decision.MERGE
        val remote = heads.singleOrNull()
        if (!completeChain(remote, staged)) return Decision.RECONCILE
        val comparison = Comparison(agreed?.revision, current?.revision, remote?.revision)
        val decision = comparison.decide(draft, missingFile)
        if (decision == Decision.PULL || decision == Decision.AGREED) {
            applied.putAll(staged)
            agreed = remote
            local = remote
            if (!crashAfterApply) checkpoint = next
        }
        return decision
    }

    private fun completeChain(head: Change?, staged: Map<String, Change>): Boolean {
        var node = head
        repeat(staged.size) {
            val current = node ?: return false
            node = current.parent?.let(staged::get)
        }
        return node == null
    }
}
