package com.ifyou.axonory.e2ee

import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncObject

/** First sync, recovery and pairing. */
class Vault(val server: Server, val suite: Suite) {
    fun binding(vault: String, incarnation: String) = SyncBinding("synthetic", "account", vault, incarnation)

    private fun transport(secret: RecoverySecret, fuse: Fuse) = Hostile(server, binding(secret.vault, secret.incarnation), fuse)

    /** Makes genesis. The secret itself is not kept by the device. */
    fun create(crypto: Crypto, secret: RecoverySecret, name: String): Device {
        val identity = Identity.fresh(crypto, name)
        val fuse = Fuse()
        val transport = transport(secret, fuse)
        val key = EpochKey.fresh()
        val body = Body.Genesis(
            Id(randomBytes(16)),
            secret.signingPublic,
            secret.agreementPublic,
            identity.member,
            key.commitment(crypto),
        )
        val place = Place(secret.vault, secret.incarnation, alias())
        val recipients = listOf(identity.member.agreement.bytes, secret.agreementPublic.bytes)
        val bytes = Envelope.seal(crypto, suite, place, key, secret.seed, Draft(NO_DEVICE, NO_DIGEST, body.bytes()), recipients)
        transport.publish(transport.prepare(SyncObject(transport.binding, place.id, bytes)))
        val device = Device(crypto, Disk(State(identity, Anchor.Recovery(secret.signingPublic)), fuse), transport, suite)
        check(device.sync().status == Status.READY)
        return device
    }

    /** What a person with the secret sees before deciding. The device is not a member yet. */
    inner class Recovering(
        private val crypto: Crypto,
        private val secret: RecoverySecret,
        name: String,
        val transport: Hostile = transport(secret, Fuse()),
    ) {
        val identity = Identity.fresh(crypto, name)

        private fun envelopes() = transport.read(null, emptyList()).objects
            .map { Envelope.parse(Place(secret.vault, secret.incarnation, it.id), it.bytes()) }

        private fun device(state: State) = Device(crypto, Disk(state), transport, suite)

        fun look(): Resolution {
            val opened = Chain.open(crypto, envelopes().filter { it.form == Form.CONTROL }, secret.agreement, emptyList())
            return Chain.resolve(crypto, opened, Anchor.Recovery(secret.signingPublic), null)
        }

        /** Notes and the last statement of every device, as they are under one of the [Resolution.tips]. */
        fun inspect(resolution: Resolution, head: Id): Report {
            val chosen = resolution.at(head)
            return device(State(identity, Anchor.Recovery(secret.signingPublic)))
                .contents(chosen, chosen.membership!!, envelopes().filter { it.form == Form.OBJECT })
        }

        /**
         * One record: admits this device, removes [revoked] and settles every branch in favour of [head].
         * The result still has to be settled. Until then the envelope is pending on the new device.
         */
        fun recover(resolution: Resolution, head: Id, revoked: Set<Id> = emptySet()): Device {
            val chosen = resolution.all.getValue(head)
            val last = inspect(resolution, head).last
            val key = EpochKey.fresh()
            val keys = resolution.all.values.flatMap { it.keys.values }.distinct()
            val cutoffs = revoked.sorted().map { last[it] ?: Seen(it, 0, NO_DIGEST) }
            val body = Body.Recover(identity.member, cutoffs, keys, key.commitment(crypto))
            val recipients = (chosen.active - revoked).map { chosen.members.getValue(it).agreement.bytes } +
                identity.member.agreement.bytes + secret.agreementPublic.bytes
            val place = Place(secret.vault, secret.incarnation, alias())
            val bytes = Envelope.seal(crypto, suite, place, key, secret.seed, Draft(NO_DEVICE, head, body.bytes()), recipients)
            val pending = Pending(place.id, bytes.asList(), head, 0, control = true, begun = true)
            return device(State(identity, Anchor.Recovery(secret.signingPublic), pending = pending))
        }
    }

    fun device(crypto: Crypto, disk: Disk, binding: SyncBinding) = Device(crypto, disk, Hostile(server, binding, disk.fuse), suite)
}
