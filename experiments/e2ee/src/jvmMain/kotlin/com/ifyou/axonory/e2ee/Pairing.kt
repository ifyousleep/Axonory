package com.ifyou.axonory.e2ee

import com.ifyou.axonory.sync.SyncObject
import com.ifyou.axonory.sync.SyncTransport

/** What the screen shows. It travels by light and never through the storage. */
class Code(
    val vault: String,
    val incarnation: String,
    val secret: ByteArray,
    val expires: Long,
    /** The public recovery key, set when a device of the vault shows the code. */
    val recovery: Id? = null,
    /** Set when the new device shows the code. */
    val guest: Request? = null,
) {
    init {
        require((recovery == null) != (guest == null))
    }

    val session get() = joined("pairing-session", vault.encodeToByteArray(), incarnation.encodeToByteArray())
}

/** Public keys of the device that wants to join. */
class Request(val member: Member, val agreement: Id)

class Aborted(message: String) : Exception(message)

private const val LIFETIME = 5 * 60 * 1000L

fun checkCode(code: Code, recovery: Id, guest: Request): String =
    shortCode(sha256(joined("check-code", code.session, recovery.bytes, guest.member.signing.bytes, guest.agreement.bytes)))

private fun keyContext(code: Code, epoch: Id) = joined("pairing-key", code.session, epoch.bytes)

/** The exchange beside the vault. All messages are HPKE to a key pair that only the two screens know. */
private class Channel(val crypto: Crypto, val code: Code, val transport: SyncTransport) {
    private val secret = crypto.hkdfSha256(code.secret, ByteArray(0), joined("pairing-secret", code.session), KEY_SIZE)

    private fun info(kind: String) = joined("pairing-$kind", code.session)

    fun signed(kind: String, content: ByteArray) = joined("pairing-signature", info(kind), content)

    fun post(kind: String, content: ByteArray, signature: ByteArray) {
        val sealed = crypto.hpkeSeal(crypto.agreementPublic(secret), info(kind), signature + content)
        transport.publish(transport.prepare(SyncObject(transport.binding, alias(), sealed)))
    }

    /** Everything of one kind that opens, as content and signature. */
    fun take(kind: String): List<Pair<ByteArray, ByteArray>> = transport.read(null, emptyList()).objects.mapNotNull { item ->
        crypto.hpkeOpen(secret, info(kind), item.bytes())?.takeIf { it.size >= SIGNATURE_SIZE }?.let {
            it.copyOfRange(SIGNATURE_SIZE, it.size) to it.copyOf(SIGNATURE_SIZE)
        }
    }

    /** Every content begins with the signing key. */
    private fun signer(message: Pair<ByteArray, ByteArray>): Id {
        if (message.first.size < KEY_SIZE) throw Aborted("signer")
        return Id(message.first.copyOf(KEY_SIZE))
    }

    fun checked(kind: String, message: Pair<ByteArray, ByteArray>): Reader {
        if (!crypto.verify(signer(message).bytes, signed(kind, message.first), message.second)) throw Aborted("signature")
        return Reader(message.first)
    }

    fun live(now: Long) {
        if (now > code.expires) throw Aborted("expired")
    }
}

/** The side that already belongs to the vault and decides. */
class Host(private val device: Device, private val code: Code, transport: SyncTransport) {
    private val crypto = device.crypto
    private val channel = Channel(crypto, code, transport)
    private val identity = device.disk.state.identity
    private val recovery = device.disk.state.recovery
    private var used = false

    /** Sent when the new device has shown the code. It still has to learn which vault this is. */
    fun offer(now: Long) {
        channel.live(now)
        val content = Writer().raw(identity.member.signing).raw(recovery).bytes()
        channel.post("offer", content, crypto.sign(identity.seed, channel.signed("offer", content)))
    }

    /** The new device and the code to compare. */
    fun request(now: Long): Pair<Request, String> {
        channel.live(now)
        val guest = code.guest ?: run {
            val requests = channel.take("request")
            if (requests.isEmpty()) throw Aborted("no request")
            if (requests.size > 1) throw Aborted("second request")
            val reader = channel.checked("request", requests.single())
            Request(Member(reader.id(KEY_SIZE), reader.text()), reader.id(KEY_SIZE)).also { reader.end() }
        }
        return guest to checkCode(code, recovery, guest)
    }

    /** Called only after the person has compared the codes and the device has checked who is holding it. */
    fun confirm(guest: Request, now: Long) {
        channel.live(now)
        if (used) throw Aborted("used")
        used = true
        // Returns after the storage has shown the admission.
        device.admit(guest.member)
        val state = device.disk.state
        val epoch = device.sync().also { if (it.status != Status.READY) throw Refused(it.status) }.current!!
        // Not under the secret of the code alone: somebody may have photographed it.
        val slot = crypto.hpkeSeal(guest.agreement.bytes, keyContext(code, epoch.key.id), epoch.key.secret)
        val content = Writer().raw(identity.member.signing).raw(epoch.digest).raw(epoch.key.id).raw(slot)
            .text(device.transport.binding.vault).text(device.transport.binding.incarnation).u32(state.expected.size)
        with(Body) { state.expected.sortedBy { it.device }.forEach { content.seen(it) } }
        channel.post("welcome", content.bytes(), crypto.sign(identity.seed, channel.signed("welcome", content.bytes())))
    }

    companion object {
        fun show(device: Device, now: Long): Code {
            val report = device.sync()
            if (report.status != Status.READY) throw Refused(report.status)
            return Code(alias(), alias(), randomBytes(KEY_SIZE), now + LIFETIME, recovery = device.disk.state.recovery)
        }
    }
}

/** The side that wants to join. */
class Guest(private val crypto: Crypto, val identity: Identity, private val code: Code, transport: SyncTransport) {
    private val channel = Channel(crypto, code, transport)
    private val keys = keys(crypto, identity)

    /** From the screen when the host has shown the code, otherwise from the offer. */
    private var recovery = code.recovery

    fun request(now: Long) {
        channel.live(now)
        val content = Writer().raw(keys.member.signing).text(keys.member.name).raw(keys.agreement).bytes()
        channel.post("request", content, crypto.sign(identity.seed, channel.signed("request", content)))
    }

    /** The code to compare with the one on the other screen. */
    fun checkCode(now: Long): String {
        channel.live(now)
        val known = recovery ?: run {
            val offers = channel.take("offer")
            if (offers.size != 1) throw Aborted("offers")
            val reader = channel.checked("offer", offers.single())
            reader.raw(KEY_SIZE)
            reader.id(KEY_SIZE).also {
                reader.end()
                recovery = it
            }
        }
        return checkCode(code, known, keys)
    }

    /** Called only after the person has compared the codes. The state still proves nothing until its first pull is READY. */
    fun join(vault: Vault): Device {
        val welcomes = channel.take("welcome")
        if (welcomes.size != 1) throw Aborted("welcome")
        val reader = channel.checked("welcome", welcomes.single())
        val signer = reader.id(KEY_SIZE)
        val head = reader.id(32)
        val epoch = reader.id(EPOCH_ID_SIZE)
        val slot = reader.raw(SLOT_SIZE)
        val binding = vault.binding(reader.text(), reader.text())
        val expected = with(Body) { reader.list(Body.SEEN_SIZE) { seen() }.toSet() }
        reader.end()
        val secret = crypto.hpkeOpen(identity.agreement, keyContext(code, epoch), slot) ?: throw Aborted("key")
        if (secret.size != KEY_SIZE) throw Aborted("key")
        val state = State(identity, recovery!!, accepted = head, keys = setOf(EpochKey(epoch, secret)), expected = expected)
        val device = vault.device(crypto, Disk(state), binding)
        val report = device.sync()
        if (report.status != Status.READY) throw Refused(report.status)
        if (report.members.values.none { it.signing == signer }) throw Aborted("signer")
        return device
    }

    companion object {
        fun keys(crypto: Crypto, identity: Identity) = Request(identity.member, Id(crypto.agreementPublic(identity.agreement)))
    }
}
