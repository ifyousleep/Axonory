package com.ifyou.axonory.e2ee

import com.ifyou.axonory.sync.SyncBinding

/** Everything that needs the recovery secret: the first sync, removing a device, recovery. */
class Vault(val server: Server) {
    fun binding(vault: String, incarnation: String) = SyncBinding("synthetic", "account", vault, incarnation)

    private fun transport(secret: RecoverySecret, fuse: Fuse) = Hostile(server, binding(secret.vault, secret.incarnation), fuse)

    fun device(crypto: Crypto, disk: Disk, binding: SyncBinding) = Device(crypto, disk, Hostile(server, binding, disk.fuse))

    /**
     * Makes genesis. The secret itself is not kept by the device. [Device.settle] publishes the record, and after a failure
     * the same device tries again: a second genesis under one secret would be a contradiction that nothing can settle.
     */
    fun prepare(crypto: Crypto, secret: RecoverySecret, name: String): Device {
        val fuse = Fuse()
        val transport = transport(secret, fuse)
        check(transport.read(null, emptyList()).objects.isEmpty()) { "The secret already belongs to a vault" }
        val identity = Identity.fresh(crypto, name)
        val key = EpochKey.fresh()
        val body = Body.Genesis(Id(randomBytes(16)), identity.member, key.commitment(crypto))
        val pending = start(crypto, secret, identity, key, body, NO_DIGEST)
        return Device(crypto, Disk(State(identity, secret.signingPublic, pending = pending), fuse), transport)
    }

    fun create(crypto: Crypto, secret: RecoverySecret, name: String): Device = prepare(crypto, secret, name).also { check(it.settle()) }

    private fun start(crypto: Crypto, secret: RecoverySecret, identity: Identity, key: EpochKey, body: Body.Start, parent: Id): Pending {
        val place = Place(secret.vault, secret.incarnation, alias())
        val device = crypto.agreementPublic(identity.agreement)
        val bytes = Envelope.sealRecovery(crypto, place, key, secret.seed, device, secret.agreementPublic.bytes, body.bytes())
        return Pending(place.id, bytes.asList(), parent, null, begun = true)
    }

    /**
     * A person uses the recovery secret: on a new device after a loss, or on [warm], a device that goes on and removes the others.
     * Both are the same record. It keeps one device, and every other one is paired again. A list of devices to keep would come
     * from the storage, which may have hidden that one of them was removed.
     */
    inner class Recovering(
        private val crypto: Crypto,
        private val secret: RecoverySecret,
        private val name: String,
        private val warm: Device? = null,
        val transport: Hostile = warm?.transport as Hostile? ?: transport(secret, Fuse()),
    ) {
        val device = warm ?: Device(crypto, Disk(State(Identity.fresh(crypto, name), secret.signingPublic)), transport)

        init {
            require(device.disk.state.recovery == secret.signingPublic) { "The secret of another vault" }
        }

        private fun envelopes() = device.download().mapNotNull { (id, bytes) -> device.envelope(id, bytes, secret.signingPublic) }

        /**
         * [mark] is the code that the person has written down at the last use of the secret. With it the storage cannot hide that use.
         * Without it an old state cannot be told from the newest one.
         */
        fun look(mark: String? = null): Resolution {
            val resolution = Chain.resolve(crypto, envelopes().filterIsInstance<Envelope.Recovery>(), secret.agreement, emptyList())
            val accepted = device.disk.state.accepted
            val unmarked = mark != null && resolution.all.values.none { it.mark == mark }
            val forgotten = accepted != null && accepted !in resolution.all
            if (unmarked || forgotten || resolution.verdict == Verdict.INCOMPLETE) throw Refused(Status.CONTROL_INCOMPLETE)
            return resolution
        }

        /** Notes and devices as they are under one of the [Resolution.tips], with the problem that the person has to see. */
        fun inspect(resolution: Resolution, head: Id): Report {
            val said = envelopes().filterIsInstance<Envelope.Object>()
            return History(crypto, resolution.all, resolution.all.getValue(head), said, Memory(device.disk.state.expected)).read()
        }

        /**
         * One record that keeps this device alone and settles all branches in favour of [head]. [Device.settle] publishes it.
         * If the history has a gap or a contradiction, the person has to accept exactly this by naming it as [despite].
         * Then each device counts up to the problem. The rest stays readable beside the notes.
         *
         * A record that was begun and not confirmed is taken up again, whatever is asked for now. It may still appear, and a new
         * one that does not name it would contradict it.
         */
        fun prepare(resolution: Resolution, head: Id, despite: Status = Status.READY): Device {
            val state = device.disk.state
            if (unfinished(resolution, despite)) return device
            val views = resolution.all.keys.associateWith { inspect(resolution, it) }
            val view = views.getValue(head)
            if (view.status != Status.READY && view.status != despite) throw Refused(view.status)
            // A device that goes on keeps its identity only if nothing about its own history is in doubt.
            val sound =
                warm != null && state.identity.id in view.members && state.pending == null && view.last[state.identity.id] == state.own
            val identity = if (sound || warm == null) state.identity else Identity.fresh(crypto, name)
            val others = views.values.flatMap { it.members.keys + it.last.keys }.toSet() - identity.id
            val cutoffs = others.sorted().map { view.last[it] ?: Seen(it, 0, NO_DIGEST) }
            val key = EpochKey.fresh()
            val body = Body.Recover(
                head,
                (resolution.tips - head).sorted(),
                identity.member,
                cutoffs,
                resolution.all.values.map { it.key }.distinct(),
                key.commitment(crypto),
            )
            val pending = start(crypto, secret, identity, key, body, head)
            val own = state.own.takeIf { sound }
            device.disk.save(state.copy(identity = identity, own = own, expected = emptySet(), pending = pending))
            return device
        }

        /** False as soon as a new record would build on the begun one or settle it, because the storage shows it. */
        private fun unfinished(resolution: Resolution, despite: Status): Boolean {
            val pending = device.disk.state.pending?.takeIf { it.sequence == null } ?: return false
            val begun = checkNotNull(device.envelope(pending.id, pending.bytes.toByteArray(), secret.signingPublic) as? Envelope.Recovery)
            if (begun.digest !in resolution.all) return true
            // Shown and in force: only the confirmation is missing, unless the person has just accepted a new problem.
            return begun.digest == resolution.current?.digest && despite == Status.READY
        }

        /** Returns only when the storage has shown the record. Until then nobody may be told that a device is removed. */
        fun recover(resolution: Resolution = look(), head: Id = resolution.tips.single(), despite: Status = Status.READY): Device =
            prepare(resolution, head, despite).also { check(it.settle()) }
    }
}
