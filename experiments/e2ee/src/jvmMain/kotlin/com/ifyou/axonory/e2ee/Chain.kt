package com.ifyou.axonory.e2ee

/** What genesis has to agree with. It never comes from the storage. */
sealed interface Anchor {
    /** The recovery signing key, derived from the secret on paper. */
    class Recovery(val signing: Id) : Anchor

    /** The digest of genesis that was confirmed when pairing. */
    class Genesis(val digest: Id) : Anchor
}

/** Who belongs to the vault and which key is current after one accepted control record. */
class Membership(
    val head: Id,
    val genesis: Body.Genesis,
    val epoch: EpochKey,
    val members: Map<Id, Member>,
    val cutoffs: Map<Id, Seen>,
    /** Keys whose control records are ancestors of [head]. */
    val keys: Map<Id, EpochKey>,
    val depth: Int,
) {
    val active get() = members.keys - cutoffs.keys

    fun apply(crypto: Crypto, opened: Opened): Membership? {
        val statement = opened.statement
        if (statement.control != head) return null
        val signer = when {
            statement.author.isZero -> genesis.signing
            statement.author in active -> members.getValue(statement.author).signing
            else -> return null
        }
        if (!crypto.verify(signer.bytes, statement.signed, statement.signature)) return null
        val body = Body.parseOrNull(statement.body) ?: return null
        if (statement.author.isZero != (body is Body.Recover)) return null
        return when (body) {
            is Body.Admit -> if (opened.key == epoch && admits(body.member)) next(statement, epoch, added = body.member) else null

            is Body.Rotate -> if (starts(crypto, opened.key, body.start)) next(statement, opened.key) else null

            is Body.Revoke -> {
                val target = body.cutoff.device
                val allowed = target in active && target != statement.author && starts(crypto, opened.key, body.start)
                if (allowed) next(statement, opened.key, removed = listOf(body.cutoff)) else null
            }

            is Body.Recover -> {
                val fits = opened.key.id !in keys && opened.key.commitment(crypto) == body.commitment &&
                    keys.values.all { it in body.keys } && body.cutoffs.all { it.device in active } &&
                    active.size - body.cutoffs.size < MOST_DEVICES && body.member.id !in members
                if (fits) next(statement, opened.key, body.member, body.cutoffs) else null
            }

            is Body.Change, is Body.Genesis -> null
        }
    }

    private fun admits(member: Member) = member.id !in members && active.size < MOST_DEVICES

    private fun starts(crypto: Crypto, key: EpochKey, start: Start) =
        key.id !in keys && start.previous == epoch && key.commitment(crypto) == start.commitment

    private fun next(statement: Statement, key: EpochKey, added: Member? = null, removed: List<Seen> = emptyList()) = Membership(
        statement.digest,
        genesis,
        key,
        if (added == null) members else members + (added.id to added),
        cutoffs + removed.associateBy { it.device },
        keys + (key.id to key),
        depth + 1,
    )

    companion object {
        fun genesis(crypto: Crypto, opened: Opened, anchor: Anchor): Membership? {
            val statement = opened.statement
            if (!statement.author.isZero || !statement.control.isZero) return null
            if (anchor is Anchor.Genesis && anchor.digest != statement.digest) return null
            val body = Body.parseOrNull(statement.body) as? Body.Genesis ?: return null
            if (anchor is Anchor.Recovery && anchor.signing != body.signing) return null
            if (!crypto.verify(body.signing.bytes, statement.signed, statement.signature)) return null
            if (opened.key.commitment(crypto) != body.commitment) return null
            val key = opened.key
            return Membership(statement.digest, body, key, mapOf(body.first.id to body.first), emptyMap(), mapOf(key.id to key), 0)
        }
    }
}

/** Decrypted with [key], which proves nothing yet. */
class Opened(val envelope: Envelope, val key: EpochKey, val statement: Statement)

enum class Verdict {
    TRUSTED,

    /** No genesis fits the anchor. Nothing is shown. */
    NO_ANCHOR,

    /** A record that somebody relied on is not there. */
    INCOMPLETE,

    /** Two valid successors. Only a recover record may decide. */
    FORK,

    /** Recover records on different branches. The incarnation cannot go on. */
    RECOVERY_CONFLICT,
}

class Resolution(
    val verdict: Verdict,
    /** The last accepted record. With a fork this is the one before it. */
    val membership: Membership?,
    /** Every record that is valid after its parent, on any branch. */
    val all: Map<Id, Membership>,
    val path: List<Id>,
    val control: List<Opened>,
    /** A recover record has removed something that this device had accepted. */
    val overruled: Boolean = false,
) {
    /** The same records as they look when [head] is chosen. */
    fun at(head: Id): Resolution {
        val parents = control.associate { it.statement.digest to it.statement.control }
        val path = generateSequence(head) { parents[it] }.takeWhile { it in all }.toList().asReversed()
        return Resolution(Verdict.TRUSTED, all.getValue(head), all, path, control)
    }

    /** Heads of all branches. */
    val tips get() = all.keys - control.filter { it.statement.digest in all }.map { it.statement.control }.toSet()
}

object Chain {
    /** A bound for keys that arrive in slots. Junk then costs bounded time. */
    private const val MOST_CANDIDATES = 256

    /** Steps 1 and 2 of the proposal: decrypt whatever opens. Nothing here is trusted. */
    fun open(crypto: Crypto, envelopes: List<Envelope>, secret: ByteArray, known: Collection<EpochKey>): List<Opened> {
        val candidates = known.toMutableSet()
        envelopes.forEach { candidates += it.candidates(crypto, secret) }
        val tried = mutableSetOf<Pair<Envelope, EpochKey>>()
        val opened = mutableListOf<Opened>()
        do {
            var more = false
            for (key in candidates.take(MOST_CANDIDATES)) {
                for (envelope in envelopes) {
                    if (envelope.epoch != key.id || !tried.add(envelope to key)) continue
                    val statement = envelope.open(crypto, key) ?: continue
                    opened += Opened(envelope, key, statement)
                    // This body is read before its signature can be checked. The keys in it are candidates again.
                    val keys = when (val body = Body.parseOrNull(statement.body)) {
                        is Body.Revoke -> listOf(body.start.previous)
                        is Body.Rotate -> listOf(body.start.previous)
                        is Body.Recover -> body.keys
                        else -> emptyList()
                    }
                    if (candidates.addAll(keys)) more = true
                }
            }
        } while (more)
        return opened
    }

    /** Steps 3 and 4: find genesis, then accept only what follows from it. [accepted] is a head that this device relies on. */
    fun resolve(crypto: Crypto, control: List<Opened>, anchor: Anchor, accepted: Id?): Resolution {
        val start = control.firstNotNullOfOrNull { Membership.genesis(crypto, it, anchor) }
            ?: return Resolution(Verdict.NO_ANCHOR, null, emptyMap(), emptyList(), control)
        val all = linkedMapOf(start.head to start)
        val waiting = ArrayDeque(listOf(start))
        val children = control.groupBy { it.statement.control }
        while (waiting.isNotEmpty()) {
            val parent = waiting.removeFirst()
            children[parent.head].orEmpty().mapNotNull { parent.apply(crypto, it) }.forEach { child ->
                if (all.putIfAbsent(child.head, child) == null) waiting += child
            }
        }
        val parents = control.associate { it.statement.digest to it.statement.control }
        fun path(head: Id) = generateSequence(head) { parents[it] }.takeWhile { it in all }.toList().asReversed()

        fun end(verdict: Verdict, at: Id, overruled: Boolean = false) =
            Resolution(verdict, all.getValue(at), all, path(at), control, overruled)

        if (signedButDetached(crypto, start, all, control) || (accepted != null && accepted !in all)) {
            return end(Verdict.INCOMPLETE, deepestAgreed(all.values, ::path))
        }
        val recovered = control.filter { it.statement.digest in all && it.statement.author.isZero && it.statement.digest != start.head }
            .map { it.statement.digest }.distinct()
        val latest = recovered.filter { one -> recovered.none { it != one && one in path(it) } }
        if (latest.size > 1) return end(Verdict.RECOVERY_CONFLICT, start.head)
        val recover = latest.singleOrNull()
        val overruled = accepted != null && recover != null && recover !in path(accepted) && accepted !in path(recover)
        var head = when {
            recover == null -> accepted ?: start.head
            accepted != null && recover in path(accepted) -> accepted
            else -> recover
        }
        fun next(from: Id) = all.values.filter { it.head != start.head && parents[it.head] == from }
        while (true) {
            val follow = next(head)
            if (follow.size > 1) return end(Verdict.FORK, head, overruled)
            head = follow.singleOrNull()?.head ?: break
        }
        // A sibling beside the accepted path. After a recover record it is settled.
        val line = path(head)
        val settled = recover?.let(line::indexOf) ?: 0
        val now = all.getValue(head)
        line.drop(settled).zipWithNext().forEach { (parent, chosen) ->
            val rivals = next(parent).filter { it.head != chosen }
            val authors = control.associate { it.statement.digest to it.statement.author }
            if (rivals.any { authors[it.head] in now.active }) return end(Verdict.FORK, parent, overruled)
        }
        return end(Verdict.TRUSTED, head, overruled)
    }

    /** A record of a known signer whose parent is missing. A stranger's junk does not count. */
    private fun signedButDetached(crypto: Crypto, start: Membership, all: Map<Id, Membership>, control: List<Opened>): Boolean {
        val signers = all.values.flatMap { it.members.values }.associate { it.id to it.signing } + (NO_DEVICE to start.genesis.signing)
        val present = control.map { it.statement.digest }.toSet()
        return control.any { opened ->
            val statement = opened.statement
            val signer = signers[statement.author]
            statement.digest !in all && !statement.control.isZero && statement.control !in present && signer != null &&
                crypto.verify(signer.bytes, statement.signed, statement.signature)
        }
    }

    /** The last record before the branches part. */
    private fun deepestAgreed(all: Collection<Membership>, path: (Id) -> List<Id>): Id {
        val paths = all.map { path(it.head) }
        return paths.first().first().let { genesis ->
            generateSequence(genesis) { at ->
                paths.mapNotNull { it.getOrNull(it.indexOf(at) + 1).takeIf { _ -> at in it } }.distinct().singleOrNull()
            }
                .last()
        }
    }
}
