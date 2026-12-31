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
            return Identity(seed, crypto.agreementSecret(), Member(Id(crypto.signingPublic(seed)), name))
        }
    }
}

/** A finished envelope that is kept until the storage has shown it. */
data class Pending(
    val id: String,
    val bytes: List<Byte>,
    /** The epoch in which it was decided. */
    val epoch: Id,
    /** Null for a record of the recovery key. */
    val sequence: Long?,
    val begun: Boolean,
)

/** Everything durable of one device. Replaced as a whole, as one transaction would do. */
data class State(
    val identity: Identity,
    /** Public signing key of the recovery secret. The only root of trust, and it never comes from the storage. */
    val recovery: Id,
    /** A record of the recovery key that must exist. */
    val accepted: Id? = null,
    val keys: Set<EpochKey> = emptySet(),
    /** Every object that ever counted here, with the digest of its bytes. The answer to a rollback. */
    val known: Map<String, Id> = emptyMap(),
    /** Statements that this device has seen or was told about when pairing. */
    val expected: Set<Seen> = emptySet(),
    val own: Seen? = null,
    val pending: Pending? = null,
)

class Disk(var state: State, val fuse: Fuse = Fuse()) {
    fun save(next: State) = fuse.step { state = next }

    fun copy(fuse: Fuse = Fuse()) = Disk(state, fuse)
}

class Refused(val status: Status) : Exception(status.name)

/** The vault has moved on before the first upload. Nothing was sent, and the step has to be decided again. */
class Moved : Exception()

/**
 * One device. It can be thrown away and made again from [disk] at any point.
 * This is a model of the rules, with one full scan for each pull. It is not a design for the product.
 */
class Device(val crypto: Crypto, val disk: Disk, val transport: SyncTransport) {
    val id get() = disk.state.identity.id
    private val binding = transport.binding

    /** What the storage shows, after a comparison with what this device remembers. */
    fun download(): Map<String, ByteArray> {
        val objects = linkedMapOf<String, ByteArray>()
        for (item in transport.read(null, emptyList()).objects) {
            val bytes = item.bytes()
            if (objects.putIfAbsent(item.id, bytes)?.contentEquals(bytes) == false) throw Refused(Status.COLLISION)
        }
        for ((name, digest) in disk.state.known) {
            val bytes = objects[name] ?: throw Refused(Status.ROLLBACK)
            if (Id(sha256(bytes)) != digest) throw Refused(Status.COLLISION)
        }
        return objects
    }

    /** Pull and verify. Only a [Status.READY] report moves the durable state. */
    fun sync(): Report {
        val objects = try {
            download()
        } catch (refused: Refused) {
            return Report(refused.status)
        }
        val state = disk.state
        val envelopes = objects.map { (name, bytes) -> name to envelope(name, bytes, state.recovery) }
        val records = envelopes.mapNotNull { it.second as? Envelope.Recovery }
        val junk = envelopes.filter { it.second == null }.map { it.first }.toSet()
        val resolution = Chain.resolve(crypto, records, state.identity.agreement, state.keys)
        val current = when (resolution.verdict) {
            Verdict.NO_ANCHOR -> return Report(Status.NO_ANCHOR, strange = junk)
            Verdict.LEFT_OUT -> return Report(Status.LEFT_OUT, strange = junk)
            Verdict.INCOMPLETE -> return Report(Status.CONTROL_INCOMPLETE, strange = junk)
            Verdict.RECOVERY_CONFLICT -> return Report(Status.RECOVERY_CONFLICT, strange = junk)
            Verdict.TRUSTED -> checkNotNull(resolution.current)
        }
        if (state.accepted != null && state.accepted !in resolution.all) return Report(Status.CONTROL_INCOMPLETE, strange = junk)
        val memory = Memory(state.expected, id, state.own, state.pending?.sequence)
        val said = envelopes.mapNotNull { it.second as? Envelope.Object }
        val read = History(crypto, resolution.all, current, said, memory).read()
        val report = Report(
            read.status,
            current,
            read.members,
            read.changes,
            read.held,
            read.strange + junk,
            read.last,
            read.counted + records.map { it.place.id },
            read.culprit,
        )
        if (report.status == Status.READY) remember(objects, report, resolution)
        return report
    }

    fun envelope(name: String, bytes: ByteArray, recovery: Id) =
        Envelope.read(crypto, Place(binding.vault, binding.incarnation, name), bytes, recovery)

    private fun remember(objects: Map<String, ByteArray>, report: Report, resolution: Resolution) {
        disk.save(
            disk.state.copy(
                accepted = report.current!!.digest,
                keys = resolution.all.values.map { it.key }.toSet(),
                known = objects.filterKeys { it in report.counted }.mapValues { Id(sha256(it.value)) },
                expected = report.last.values.filter { it.device in report.members }.toSet(),
                own = report.last[id] ?: disk.state.own,
                pending = disk.state.pending?.takeIf { it.id !in report.counted },
            ),
        )
    }

    /** Puts the last statement of every other member into a new one. */
    private fun trace(report: Report): Trace {
        val own = disk.state.own
        val others = report.last.values.filter { it.device != id && it.device in report.members }.sortedBy { it.device }
        return Trace((own?.sequence ?: 0) + 1, own?.digest ?: NO_DIGEST, others)
    }

    fun write(text: String, note: Id = Id(randomBytes(16)), standing: Standing = Standing.LIVE): String =
        say { Body.Change(it, note, 0, standing, "note.md", text.encodeToByteArray()) }

    fun admit(member: Member): String = say { Body.Admit(it, member) }

    private fun say(body: (Trace) -> Body.Said): String {
        val report = sync()
        if (report.status != Status.READY) throw Refused(report.status)
        if (disk.state.pending != null) throw Refused(Status.UNCONFIRMED)
        val epoch = report.current!!
        val said = body(trace(report))
        val name = alias()
        val place = Place(binding.vault, binding.incarnation, name)
        val bytes = Envelope.seal(crypto, place, epoch.key, disk.state.identity.seed, id, said.bytes())
        disk.save(disk.state.copy(pending = Pending(name, bytes.asList(), epoch.digest, said.trace.sequence, begun = false)))
        if (!settle()) throw Moved()
        return name
    }

    /**
     * Carries a pending envelope to its end, also after a restart. The same bytes are sent until the storage shows them.
     * It returns only after this device has read the envelope back and it counts. An accepted upload alone proves nothing.
     * False when an envelope that was never sent has been dropped, because the vault has moved on.
     */
    fun settle(): Boolean {
        var pending = disk.state.pending ?: return true
        if (!pending.begun) {
            val report = sync()
            pending = disk.state.pending ?: return true
            if (report.status != Status.READY || report.current!!.digest != pending.epoch) {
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
        val report = sync()
        // A new device can open nothing before its own record is shown.
        val alone = pending.sequence == null && report.status == Status.NO_ANCHOR
        if (report.status != Status.READY && !alone) throw Refused(report.status)
        if (pending.id !in report.counted) throw Refused(Status.UNCONFIRMED)
        return true
    }
}
