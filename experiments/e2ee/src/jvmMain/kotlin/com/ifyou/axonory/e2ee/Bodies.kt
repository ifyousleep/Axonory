package com.ifyou.axonory.e2ee

const val MOST_DEVICES = SLOTS - 1

/** The last statement of a device that somebody has seen or accepts. */
data class Seen(val device: Id, val sequence: Long, val digest: Id)

/** The identifier follows from the signing key, so nobody can claim one with another key. */
data class Member(val signing: Id, val agreement: Id, val name: String) {
    val id = Id(sha256(joined("device", signing.bytes)).copyOf(16))
}

enum class Standing { LIVE, TRASHED, PURGED }

/** What every statement of a device says about its own history and about what it knew. */
data class Trace(val sequence: Long, val previous: Id, val frontier: List<Seen>) {
    companion object {
        val NONE = Trace(0, NO_DIGEST, emptyList())
    }
}

/** Starts an epoch and hands over the key before it. The new key opens this record, so it is not repeated here. */
class Start(val previous: EpochKey, val commitment: Id)

sealed interface Body {
    val trace: Trace

    class Change(
        override val trace: Trace,
        val note: Id,
        val time: Long,
        val standing: Standing,
        val path: String,
        val content: ByteArray,
    ) : Body

    /** Signed by the recovery key. */
    class Genesis(val vault: Id, val signing: Id, val agreement: Id, val first: Member, val commitment: Id) : Body {
        override val trace = Trace.NONE
    }

    class Admit(override val trace: Trace, val member: Member) : Body

    class Revoke(override val trace: Trace, val cutoff: Seen, val start: Start) : Body

    class Rotate(override val trace: Trace, val start: Start) : Body

    /** Signed by the recovery key. Holds every epoch key that was found, overruled branches included. */
    class Recover(val member: Member, val cutoffs: List<Seen>, val keys: List<EpochKey>, val commitment: Id) : Body {
        override val trace = Trace.NONE
    }

    fun bytes(): ByteArray {
        val out = Writer().u8(kinds.indexOf(this::class) + 1)
        out.u64(trace.sequence).raw(trace.previous).u32(trace.frontier.size)
        trace.frontier.forEach { out.seen(it) }
        when (this) {
            is Change -> out.raw(note).u64(time).u8(standing.ordinal).text(path).blob(content)

            is Genesis -> out.raw(vault).raw(signing).raw(agreement).member(first).raw(commitment)

            is Admit -> out.member(member)

            is Revoke -> out.seen(cutoff).start(start)

            is Rotate -> out.start(start)

            is Recover -> {
                out.member(member).u32(cutoffs.size)
                cutoffs.forEach { out.seen(it) }
                out.u32(keys.size)
                keys.forEach { out.key(it) }
                out.raw(commitment)
            }
        }
        return out.bytes()
    }

    companion object {
        private val kinds = listOf(Change::class, Genesis::class, Admit::class, Revoke::class, Rotate::class, Recover::class)
        private const val SEEN_SIZE = 16 + 8 + 32

        private fun Writer.seen(it: Seen) = raw(it.device).u64(it.sequence).raw(it.digest)

        private fun Writer.member(it: Member) = raw(it.signing).raw(it.agreement).text(it.name)

        private fun Writer.key(it: EpochKey) = raw(it.id).raw(it.secret)

        private fun Writer.start(it: Start) = key(it.previous).raw(it.commitment)

        private fun Reader.seen() = Seen(id(16), u64(), id(32))

        private fun Reader.seenList() = list(SEEN_SIZE) { seen() }.also { all ->
            if (all.zipWithNext().any { (a, b) -> a.device >= b.device }) throw Malformed("order")
        }

        private fun Reader.member() = Member(id(KEY_SIZE), id(KEY_SIZE), text())

        private fun Reader.key() = EpochKey(id(EPOCH_ID_SIZE), raw(KEY_SIZE))

        private fun Reader.start() = Start(key(), id(32))

        fun parse(bytes: ByteArray): Body {
            val reader = Reader(bytes)
            val kind = kinds.getOrNull(reader.u8() - 1) ?: throw Malformed("kind")
            val trace = Trace(reader.u64(), reader.id(32), reader.seenList())
            val body = when (kind) {
                Change::class -> Change(
                    trace,
                    reader.id(16),
                    reader.u64(),
                    Standing.entries.getOrNull(reader.u8()) ?: throw Malformed("standing"),
                    reader.text(),
                    reader.blob(),
                )

                Genesis::class -> Genesis(reader.id(16), reader.id(KEY_SIZE), reader.id(KEY_SIZE), reader.member(), reader.id(32))

                Admit::class -> Admit(trace, reader.member())

                Revoke::class -> Revoke(trace, reader.seen(), reader.start())

                Rotate::class -> Rotate(trace, reader.start())

                else -> Recover(reader.member(), reader.seenList(), reader.list(EPOCH_ID_SIZE + KEY_SIZE) { key() }, reader.id(32))
            }
            reader.end()
            if (body.trace !== trace && trace != Trace.NONE) throw Malformed("trace")
            return body
        }

        fun parseOrNull(bytes: ByteArray) = try {
            parse(bytes)
        } catch (_: Malformed) {
            null
        }
    }
}
