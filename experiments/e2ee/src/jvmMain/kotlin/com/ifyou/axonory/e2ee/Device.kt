package com.ifyou.axonory.e2ee

import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncObject
import com.ifyou.axonory.sync.SyncTransport
import com.ifyou.axonory.sync.TransportException

class Identity(val seed: ByteArray, val agreement: ByteArray, val member: Member) {
    val id = member.id

    companion object {
        fun fresh(crypto: Crypto, name: String): Identity {
            val seed = crypto.signingSeed()
            val agreement = crypto.agreementSecret()
            return Identity(seed, agreement, Member(Id(crypto.signingPublic(seed)), Id(crypto.agreementPublic(agreement)), name))
        }
    }
}

/** A finished envelope that is kept until its fate is known. */
data class Pending(val id: String, val bytes: List<Byte>, val parent: Id, val sequence: Long, val control: Boolean, val begun: Boolean)

/** Everything durable of one device. Replaced as a whole, as one transaction would do. */
data class State(
    val identity: Identity,
    val anchor: Anchor,
    val accepted: Id? = null,
    val keys: Set<EpochKey> = emptySet(),
    /** Every object ever verified here with its digest. The answer to a rollback. */
    val known: Map<String, Id> = emptyMap(),
    /** Statements that others or this device have named and that therefore must exist. */
    val expected: Set<Seen> = emptySet(),
    val own: Seen? = null,
    val pending: Pending? = null,
)

class Disk(var state: State, val fuse: Fuse = Fuse()) {
    fun save(next: State) = fuse.step { state = next }

    fun copy(fuse: Fuse = Fuse()) = Disk(state, fuse)
}

enum class Status {
    READY,
    NO_ANCHOR,
    CONTROL_INCOMPLETE,
    CONTROL_FORK,
    RECOVERY_CONFLICT,

    /** A recover record has removed control records that this device had accepted. The user has to look at it. */
    OVERRULED,

    /** There is an epoch without a slot for this device: removed, or the storage is incomplete. It cannot tell which. */
    LOCKED_OUT,
    REVOKED,

    /** An object that was here before is gone. */
    ROLLBACK,

    /** Two byte sequences under one name. */
    COLLISION,

    /** An object that does not open or is not signed as it claims. */
    TAMPERED,

    /** One device has signed two statements with one number. */
    EQUIVOCATION,

    /** Somebody has signed that they saw another statement under this number. */
    SPLIT_VIEW,

    /** A number, or a statement that somebody has seen, is missing. */
    HISTORY_INCOMPLETE,

    /** The storage has newer statements of this device than the device itself. */
    OWN_STATE_OLD,
}

enum class Refusal { OVERRULED_BRANCH, AFTER_CUTOFF, WRONG_EPOCH, BAD_BODY }

class Report(
    val status: Status,
    val resolution: Resolution? = null,
    /** Accepted changes by their statement. */
    val changes: Map<Id, Body.Change> = emptyMap(),
    /** Correctly signed, but not applied. Kept for the user. */
    val quarantine: Map<Id, Refusal> = emptyMap(),
    val last: Map<Id, Seen> = emptyMap(),
    val culprit: Id? = null,
) {
    val membership get() = resolution?.membership
    val texts get() = changes.values.map { it.content.decodeToString() }.toSet()
}

class Refused(val status: Status) : Exception(status.name)

/** The vault has moved on before the first upload. Nothing was sent, and the step has to be decided again. */
class Moved : Exception()

/**
 * One device. It can be thrown away and made again from [disk] at any point.
 * This is a model of the rules, with one full scan for each pull. It is not a design for the product.
 */
class Device(val crypto: Crypto, val disk: Disk, val transport: SyncTransport, private val suite: Suite) {
    val id get() = disk.state.identity.id
    private val binding = transport.binding

    private class Known(val opened: Opened, val at: Membership?)

    private fun place(id: String) = Place(binding.vault, binding.incarnation, id)

    /** Pull and verify. Only a [Status.READY] report moves the durable state. */
    fun sync(): Report {
        val state = disk.state
        val objects = linkedMapOf<String, ByteArray>()
        for (item in transport.read(null, emptyList()).objects) {
            val bytes = item.bytes()
            if (objects.putIfAbsent(item.id, bytes)?.contentEquals(bytes) == false) return Report(Status.COLLISION)
        }
        for ((name, digest) in state.known) {
            val bytes = objects[name] ?: return Report(Status.ROLLBACK)
            if (Id(sha256(bytes)) != digest) return Report(Status.COLLISION)
        }
        var damaged = false
        val envelopes = objects.mapNotNull { (name, bytes) ->
            try {
                Envelope.parse(place(name), bytes)
            } catch (_: Malformed) {
                damaged = true
                null
            }
        }
        val report = check(state, envelopes)
        if (damaged && report.status == Status.READY) return Report(Status.TAMPERED, report.resolution)
        if (report.status == Status.READY) remember(objects, report)
        return report
    }

    private fun check(state: State, envelopes: List<Envelope>): Report {
        val controls = envelopes.filter { it.form == Form.CONTROL }
        val opened = Chain.open(crypto, controls, state.identity.agreement, state.keys)
        val resolution = Chain.resolve(crypto, opened, state.anchor, state.accepted)
        val membership = resolution.membership
        fun end(status: Status) = Report(status, resolution)
        when (resolution.verdict) {
            Verdict.NO_ANCHOR -> return end(Status.NO_ANCHOR)
            Verdict.INCOMPLETE -> return end(Status.CONTROL_INCOMPLETE)
            Verdict.FORK -> return end(Status.CONTROL_FORK)
            Verdict.RECOVERY_CONFLICT -> return end(Status.RECOVERY_CONFLICT)
            Verdict.TRUSTED -> Unit
        }
        checkNotNull(membership)
        if (resolution.overruled) return end(Status.OVERRULED)
        if (id in membership.cutoffs) return end(Status.REVOKED)
        val readable = opened.map { it.envelope }.toSet()
        if (controls.any { it !in readable }) return end(Status.LOCKED_OUT)
        return contents(resolution, membership, envelopes.filter { it.form == Form.OBJECT })
    }

    /** Verifies the objects under [resolution]. Recovery also asks this for one branch of a fork. */
    fun contents(resolution: Resolution, membership: Membership, contents: List<Envelope>): Report {
        fun end(status: Status) = Report(status, resolution)
        val statements = mutableListOf<Known>()
        for (item in resolution.control) {
            // Records whose parent is not valid were made by a stranger or by a device without the right. They count for nothing.
            if (item.statement.digest in resolution.all) statements += Known(item, resolution.all[item.statement.control])
        }
        val keys = resolution.all.values.flatMap { it.keys.values }.toSet()
        for (envelope in contents) {
            val fitting = keys.filter { it.id == envelope.epoch }
            if (fitting.isEmpty()) return end(Status.LOCKED_OUT)
            val (key, statement) = fitting.firstNotNullOfOrNull { key -> envelope.open(crypto, key)?.let { key to it } }
                ?: return end(Status.TAMPERED)
            val at = resolution.all[statement.control] ?: return end(Status.CONTROL_INCOMPLETE)
            val signer = at.members[statement.author] ?: return end(Status.TAMPERED)
            if (!crypto.verify(signer.signing.bytes, statement.signed, statement.signature)) return end(Status.TAMPERED)
            statements += Known(Opened(envelope, key, statement), at)
        }
        return judge(resolution, membership, statements)
    }

    /** The histories of the devices: numbers, digests, frontiers, cutoffs. */
    private fun judge(resolution: Resolution, membership: Membership, statements: List<Known>): Report {
        val changes = linkedMapOf<Id, Body.Change>()
        val quarantine = linkedMapOf<Id, Refusal>()
        val histories = mutableMapOf<Id, MutableMap<Long, Seen>>()
        val named = disk.state.expected.toMutableSet()
        val previous = mutableMapOf<Id, Id>()
        fun end(status: Status, culprit: Id? = null) = Report(status, resolution, changes, quarantine, culprit = culprit)
        for (known in statements) {
            val statement = known.opened.statement
            if (statement.author.isZero) continue
            val body = Body.parseOrNull(statement.body)
            val at = checkNotNull(known.at)
            val cutoff = membership.cutoffs[statement.author]
            val refusal = when {
                body == null || (body is Body.Change) != (known.opened.envelope.form == Form.OBJECT) -> Refusal.BAD_BODY
                at.head !in resolution.path -> Refusal.OVERRULED_BRANCH
                cutoff != null && body.trace.sequence > cutoff.sequence -> Refusal.AFTER_CUTOFF
                body is Body.Change && known.opened.key != at.epoch -> Refusal.WRONG_EPOCH
                else -> null
            }
            if (refusal != null) quarantine[statement.digest] = refusal
            if (body == null) continue
            val seen = Seen(statement.author, body.trace.sequence, statement.digest)
            val history = histories.getOrPut(statement.author) { sortedMapOf() }
            val twin = history.put(seen.sequence, seen)
            if (twin != null && twin != seen) return end(Status.EQUIVOCATION, statement.author)
            previous[statement.digest] = body.trace.previous
            // What a quarantined statement claims to have seen binds nobody.
            if (refusal == null) named += body.trace.frontier
            if (refusal == null && body is Body.Change) changes[statement.digest] = body
        }
        named += membership.cutoffs.values.filter { it.sequence > 0 }
        for (history in histories.values) {
            var before = NO_DIGEST
            for ((index, seen) in history.values.withIndex()) {
                if (seen.sequence != index + 1L || previous[seen.digest] != before) return end(Status.HISTORY_INCOMPLETE)
                before = seen.digest
            }
        }
        for (seen in named) {
            val here = histories[seen.device]?.get(seen.sequence) ?: return end(Status.HISTORY_INCOMPLETE, seen.device)
            if (here != seen) return end(Status.SPLIT_VIEW, seen.device)
        }
        val mine = histories[id]?.values?.last()
        val own = disk.state.own
        val pending = disk.state.pending?.sequence
        if (mine != null && mine.sequence > (own?.sequence ?: 0) && mine.sequence != pending) return end(Status.OWN_STATE_OLD)
        val last = histories.mapValues { it.value.values.last() }
        return Report(Status.READY, resolution, changes, quarantine, last)
    }

    private fun remember(objects: Map<String, ByteArray>, report: Report) {
        val membership = checkNotNull(report.membership)
        val pending = disk.state.pending
        disk.save(
            disk.state.copy(
                accepted = membership.head,
                keys = disk.state.keys + membership.keys.values,
                known = objects.mapValues { Id(sha256(it.value)) },
                expected = report.last.values.toSet(),
                own = report.last[id] ?: disk.state.own,
                pending = pending?.takeIf { it.id !in objects },
            ),
        )
    }

    /** Puts the last statement of every device into a new one. A quarantined tail is left out. */
    private fun trace(report: Report): Trace {
        val own = disk.state.own
        val cutoffs = report.membership!!.cutoffs
        val others = report.last.values.filter { it.device != id && it.device !in cutoffs }.sortedBy { it.device }
        return Trace((own?.sequence ?: 0) + 1, own?.digest ?: NO_DIGEST, others)
    }

    fun write(text: String, note: Id = Id(randomBytes(16)), standing: Standing = Standing.LIVE): String {
        val report = ready()
        val membership = report.membership!!
        val body = Body.Change(trace(report), note, 0, standing, "note.md", text.encodeToByteArray())
        return send(membership, membership.epoch, body, null)
    }

    fun admit(member: Member): String {
        val report = ready()
        val membership = report.membership!!
        // Only the new device needs this key, all others have it.
        return send(membership, membership.epoch, Body.Admit(trace(report), member), listOf(member.agreement.bytes))
    }

    fun rotate(): String = start(null)

    fun revoke(target: Id): String = start(target)

    private fun start(removed: Id?): String {
        val report = ready()
        val membership = report.membership!!
        val key = EpochKey.fresh()
        val start = Start(membership.epoch, key.commitment(crypto))
        val body = if (removed == null) {
            Body.Rotate(trace(report), start)
        } else {
            Body.Revoke(trace(report), report.last[removed] ?: Seen(removed, 0, NO_DIGEST), start)
        }
        return send(membership, key, body, recipients(membership.active - setOfNotNull(removed), membership))
    }

    private fun recipients(devices: Set<Id>, membership: Membership) =
        devices.map { membership.members.getValue(it).agreement.bytes } + membership.genesis.agreement.bytes

    private fun ready(): Report {
        val report = sync()
        if (report.status != Status.READY) throw Refused(report.status)
        check(disk.state.pending == null) { "Settle the pending envelope first" }
        return report
    }

    private fun send(membership: Membership, key: EpochKey, body: Body, recipients: List<ByteArray>?): String {
        val identity = disk.state.identity
        val name = alias()
        val draft = Draft(identity.id, membership.head, body.bytes())
        val bytes = Envelope.seal(crypto, suite, place(name), key, identity.seed, draft, recipients)
        disk.save(
            disk.state.copy(
                pending = Pending(name, bytes.asList(), membership.head, body.trace.sequence, recipients != null, begun = false),
            ),
        )
        if (!settle()) throw Moved()
        return name
    }

    /**
     * Carries a pending envelope to its end, also after a restart. The same bytes are sent until the storage has confirmed them.
     * False when an envelope that was never sent has been dropped, because the vault has moved on.
     */
    fun settle(): Boolean {
        var pending = disk.state.pending ?: return true
        if (!pending.begun) {
            val report = sync()
            pending = disk.state.pending ?: return true
            if (report.status != Status.READY || report.membership!!.head != pending.parent) {
                disk.save(disk.state.copy(pending = null))
                return false
            }
            pending = pending.copy(begun = true)
            disk.save(disk.state.copy(pending = pending))
        }
        val item = SyncObject(binding, pending.id, pending.bytes.toByteArray())
        try {
            transport.publish(transport.prepare(item))
        } catch (failure: TransportException) {
            if (failure.failure != SyncFailure.UNKNOWN_PUBLICATION) throw failure
            transport.publish(transport.prepare(item))
        }
        // The new epoch is used only after this read-back.
        val report = sync()
        if (report.status != Status.READY) throw Refused(report.status)
        return true
    }
}
