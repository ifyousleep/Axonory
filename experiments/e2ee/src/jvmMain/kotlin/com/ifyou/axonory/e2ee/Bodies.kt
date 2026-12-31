package com.ifyou.axonory.e2ee

/** The last statement of a device that somebody has seen or accepts. */
data class Seen(val device: Id, val sequence: Long, val digest: Id)

/** The identifier follows from the signing key, so nobody can claim one with another key. */
data class Member(val signing: Id, val name: String) {
    val id = Id(sha256(joined("device", signing.bytes)).copyOf(DEVICE_ID_SIZE))
}

enum class Standing { LIVE, TRASHED, PURGED }

/** What every statement of a device says about its own history and about what it knew. */
data class Trace(val sequence: Long, val previous: Id, val frontier: List<Seen>)

sealed interface Body {
    /** By a device. */
    sealed interface Said : Body {
        val trace: Trace
    }

    class Change(
        override val trace: Trace,
        val note: Id,
        val time: Long,
        val standing: Standing,
        val path: String,
        val content: ByteArray,
    ) : Said

    /** Adds a device to the epoch in which this is sealed. Several at once do not contradict each other. */
    class Admit(override val trace: Trace, val member: Member) : Said

    /** By the recovery key. Starts an epoch with exactly one device. No device can do this, so none can remove another. */
    sealed interface Start : Body {
        val member: Member
        val commitment: Id
    }

    class Genesis(val vault: Id, override val member: Member, override val commitment: Id) : Start

    class Recover(
        /** The record on which this one builds. */
        val parent: Id,
        /** Heads of all other branches. They are overruled. */
        val settles: List<Id>,
        override val member: Member,
        /** Every other device that was ever a member, with the last statement of it that counts. */
        val cutoffs: List<Seen>,
        /** The keys of all earlier epochs, overruled ones included. */
        val keys: List<EpochKey>,
        override val commitment: Id,
    ) : Start

    fun bytes(): ByteArray {
        val out = Writer().u8(kinds.indexOf(this::class) + 1)
        if (this is Said) {
            out.u64(trace.sequence).raw(trace.previous).u32(trace.frontier.size)
            trace.frontier.forEach { out.seen(it) }
        }
        when (this) {
            is Change -> out.raw(note).u64(time).u8(standing.ordinal).text(path).blob(content)

            is Admit -> out.member(member)

            is Genesis -> out.raw(vault).member(member).raw(commitment)

            is Recover -> {
                out.raw(parent).u32(settles.size)
                settles.forEach { out.raw(it) }
                out.member(member).u32(cutoffs.size)
                cutoffs.forEach { out.seen(it) }
                out.u32(keys.size)
                keys.forEach { out.raw(it.id).raw(it.secret) }
                out.raw(commitment)
            }
        }
        return out.bytes()
    }

    companion object {
        private val kinds = listOf(Change::class, Admit::class, Genesis::class, Recover::class)
        const val SEEN_SIZE = DEVICE_ID_SIZE + 8 + 32

        fun Writer.seen(it: Seen) = raw(it.device).u64(it.sequence).raw(it.digest)

        private fun Writer.member(it: Member) = raw(it.signing).text(it.name)

        private fun Reader.seenList() = list(SEEN_SIZE) { seen() }.also { all ->
            if (all.zipWithNext().any { (a, b) -> a.device >= b.device }) throw Malformed("order")
        }

        fun Reader.seen() = Seen(id(DEVICE_ID_SIZE), u64(), id(32))

        private fun Reader.member() = Member(id(KEY_SIZE), text())

        private fun Reader.trace() = Trace(u64().also { if (it == 0L) throw Malformed("number") }, id(32), seenList())

        /** The author decides which kinds are allowed: only the recovery key starts epochs, and it does nothing else. */
        fun parse(verified: Verified): Body = parse(verified.author, verified.body)

        internal fun parse(author: Id, bytes: ByteArray): Body {
            val reader = Reader(bytes)
            val kind = kinds.getOrNull(reader.u8() - 1) ?: throw Malformed("kind")
            val body = when (kind) {
                Change::class -> Change(
                    reader.trace(),
                    reader.id(16),
                    reader.u64(),
                    Standing.entries.getOrNull(reader.u8()) ?: throw Malformed("standing"),
                    reader.text(),
                    reader.blob(),
                )

                Admit::class -> Admit(reader.trace(), reader.member())

                Genesis::class -> Genesis(reader.id(16), reader.member(), reader.id(32))

                else -> Recover(
                    reader.id(32),
                    reader.list(32) { id(32) },
                    reader.member(),
                    reader.seenList(),
                    reader.list(EPOCH_ID_SIZE + KEY_SIZE) { EpochKey(id(EPOCH_ID_SIZE), raw(KEY_SIZE)) },
                    reader.id(32),
                )
            }
            reader.end()
            if (author.isZero != (body is Start)) throw Malformed("author")
            return body
        }

        fun parseOrNull(verified: Verified) = try {
            parse(verified)
        } catch (_: Malformed) {
            null
        }
    }
}
