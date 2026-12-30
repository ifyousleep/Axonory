package com.ifyou.axonory.e2ee

import com.ifyou.axonory.sync.SyncObject
import com.ifyou.axonory.sync.SyncTransport

/** What the screen shows. It travels by light and never through the storage. */
class Code(
    val vault: String,
    val incarnation: String,
    val secret: ByteArray,
    val expires: Long,
    /** Set when a device of the vault shows the code. */
    val genesis: Id? = null,
    /** Set when the new device shows the code. */
    val member: Member? = null,
) {
    init {
        require((genesis == null) != (member == null))
    }

    val session get() = joined("pairing-session", vault.encodeToByteArray(), incarnation.encodeToByteArray())
}

class Aborted(message: String) : Exception(message)

private const val LIFETIME = 5 * 60 * 1000L

fun checkCode(code: Code, genesis: Id, member: Member): String {
    val digest = sha256(joined("check-code", code.session, genesis.bytes, member.signing.bytes, member.agreement.bytes))
    var bits = java.math.BigInteger(1, digest.copyOf(10))
    val letters = CharArray(16)
    for (index in letters.indices.reversed()) {
        letters[index] = "abcdefghijklmnopqrstuvwxyz234567"[bits.toInt() and 31]
        bits = bits shr 5
    }
    return letters.concatToString().chunked(4).joinToString("-")
}

/** The exchange beside the vault. All messages are HPKE to a key pair that only the two screens know. */
private class Channel(val crypto: Crypto, val code: Code, val transport: SyncTransport) {
    private val secret = crypto.hkdfSha256(code.secret, ByteArray(0), joined("pairing-secret", code.session), KEY_SIZE)

    private fun info(kind: String) = joined("pairing-$kind", code.session)

    fun signed(kind: String, content: ByteArray) = joined("pairing-signature", info(kind), content)

    fun post(kind: String, content: ByteArray, signature: ByteArray) {
        val sealed = crypto.hpkeSeal(crypto.agreementPublic(secret), info(kind), Writer().blob(content).raw(signature).bytes())
        transport.publish(transport.prepare(SyncObject(transport.binding, alias(), sealed)))
    }

    /** Everything of one kind that opens, as content and signature. */
    fun take(kind: String): List<Pair<ByteArray, ByteArray>> = transport.read(null, emptyList()).objects.mapNotNull { item ->
        crypto.hpkeOpen(secret, info(kind), item.bytes())?.let { plain ->
            val reader = Reader(plain)
            reader.blob() to reader.raw(SIGNATURE_SIZE).also { reader.end() }
        }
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
    private val genesis = genesisOf(device)
    private var used = false

    /** Sent when the new device has shown the code. It still has to learn which vault this is. */
    fun offer(now: Long) {
        channel.live(now)
        val content = Writer().raw(genesis).raw(identity.member.signing).bytes()
        channel.post("offer", content, crypto.sign(identity.seed, channel.signed("offer", content)))
    }

    /** The new device and the code to compare. */
    fun request(now: Long): Pair<Member, String> {
        channel.live(now)
        val member = code.member ?: run {
            val requests = channel.take("request")
            if (requests.isEmpty()) throw Aborted("no request")
            if (requests.size > 1) throw Aborted("second request")
            val (content, signature) = requests.single()
            val reader = Reader(content)
            val member = Member(reader.id(KEY_SIZE), reader.id(KEY_SIZE), reader.text()).also { reader.end() }
            if (!crypto.verify(member.signing.bytes, channel.signed("request", content), signature)) throw Aborted("signature")
            member
        }
        return member to checkCode(code, genesis, member)
    }

    /** Called only after the person has compared the codes and the device has checked who is holding it. */
    fun confirm(member: Member, now: Long) {
        channel.live(now)
        if (used) throw Aborted("used")
        used = true
        device.admit(member)
        val state = device.disk.state
        val content = Writer().raw(genesis).raw(state.accepted!!).text(device.transport.binding.vault)
            .text(device.transport.binding.incarnation).raw(identity.member.signing).u32(state.expected.size).bytes() +
            state.expected.sortedBy { it.device }.fold(ByteArray(0)) { all, it ->
                all + Writer().raw(it.device).u64(it.sequence).raw(it.digest).bytes()
            }
        channel.post("welcome", content, crypto.sign(identity.seed, channel.signed("welcome", content)))
    }

    companion object {
        fun show(device: Device, now: Long) = Code(alias(), alias(), randomBytes(KEY_SIZE), now + LIFETIME, genesis = genesisOf(device))

        private fun genesisOf(device: Device): Id {
            val report = device.sync()
            if (report.status != Status.READY) throw Refused(report.status)
            return report.resolution!!.path.first()
        }
    }
}

/** The side that wants to join. */
class Guest(private val crypto: Crypto, val identity: Identity, private val code: Code, transport: SyncTransport) {
    private val channel = Channel(crypto, code, transport)

    /** From the screen when the host has shown the code, otherwise from the offer. */
    private var genesis = code.genesis

    fun request(now: Long) {
        channel.live(now)
        val member = identity.member
        val content = Writer().raw(member.signing).raw(member.agreement).text(member.name).bytes()
        channel.post("request", content, crypto.sign(identity.seed, channel.signed("request", content)))
    }

    /** The code to compare with the one on the other screen. */
    fun checkCode(now: Long): String {
        channel.live(now)
        val known = genesis ?: run {
            val offers = channel.take("offer")
            if (offers.size != 1) throw Aborted("offers")
            val (content, signature) = offers.single()
            val reader = Reader(content)
            val offered = reader.id(32)
            val signer = reader.raw(KEY_SIZE)
            reader.end()
            if (!crypto.verify(signer, channel.signed("offer", content), signature)) throw Aborted("signature")
            offered.also { genesis = it }
        }
        return checkCode(code, known, identity.member)
    }

    /** Called only after the person has compared the codes. The state still proves nothing until its first pull is READY. */
    fun join(vault: Vault): Device {
        val welcomes = channel.take("welcome")
        if (welcomes.size != 1) throw Aborted("welcome")
        val (content, signature) = welcomes.single()
        val reader = Reader(content)
        if (reader.id(32) != genesis) throw Aborted("another vault")
        val head = reader.id(32)
        val binding = vault.binding(reader.text(), reader.text())
        val signer = reader.id(KEY_SIZE)
        val expected = reader.list(16 + 8 + 32) { Seen(id(16), u64(), id(32)) }.toSet()
        reader.end()
        if (!crypto.verify(signer.bytes, channel.signed("welcome", content), signature)) throw Aborted("signature")
        val state = State(identity, Anchor.Genesis(genesis!!), accepted = head, expected = expected)
        val device = vault.device(crypto, Disk(state), binding)
        val report = device.sync()
        if (report.status != Status.READY) throw Refused(report.status)
        if (report.membership!!.members.values.none { it.signing == signer }) throw Aborted("signer")
        return device
    }
}
