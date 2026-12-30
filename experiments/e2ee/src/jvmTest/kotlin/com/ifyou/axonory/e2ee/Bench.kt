package com.ifyou.axonory.e2ee

import org.conscrypt.Conscrypt
import java.security.Security

/** Both real implementations. The Swift side is required: without it the tests fail and are not skipped. */
object Bench {
    init {
        if (System.getProperty("conscrypt").toBoolean()) Security.insertProviderAt(Conscrypt.newProvider(), 1)
        println("RAN with ${Security.getProviders().first()} as the first provider")
    }

    val swift by lazy { SwiftCrypto(System.getProperty("bridge")) }
    val cryptos: List<Crypto> by lazy { listOf(TinkCrypto, swift) }

    /**
     * Both distributions of the libraries over the devices: first, second, and third or recovering device.
     * They run side by side, each with a bridge of its own.
     */
    fun everywhere(action: World.() -> Unit) {
        listOf(true, false).parallelStream().forEach { tinkFirst ->
            SwiftCrypto(System.getProperty("bridge")).use { swift ->
                World(if (tinkFirst) listOf(TinkCrypto, swift, TinkCrypto) else listOf(swift, TinkCrypto, swift)).action()
            }
        }
    }

    /** One line for the report of what has really run. */
    fun ran(what: String) = println("RAN $what")
}

/** One vault with its storage and as many devices as a scenario needs. */
class World(val fleet: List<Crypto>) {
    val server = Server()
    val vault = Vault(server)
    val paper = randomBytes(KEY_SIZE)
    val secret = RecoverySecret(fleet[0], paper)
    val laptop = vault.create(fleet[0], secret, "laptop")
    val incarnation get() = secret.incarnation
    val names = fleet.map { it.name }

    fun pair(host: Device, crypto: Crypto, name: String): Device {
        val code = Host.show(host, 0)
        val guest = Guest(crypto, Identity.fresh(crypto, name), code, channel(code))
        guest.request(1)
        val owner = Host(host, code, channel(code))
        val (member, shown) = owner.request(2)
        check(shown == guest.checkCode(2))
        owner.confirm(member, 3)
        return guest.join(vault)
    }

    fun channel(code: Code, fuse: Fuse = Fuse()) = Hostile(server, vault.binding(code.vault, code.incarnation), fuse)

    /** The same device after its process has ended. */
    fun restart(device: Device, disk: Disk = device.disk.copy()) = vault.device(device.crypto, disk, device.transport.binding)

    /** Paper on a new device. */
    fun recovering(name: String = "new laptop", crypto: Crypto = fleet[2]) = vault.Recovering(crypto, RecoverySecret(crypto, paper), name)

    /** Paper on a device that goes on. */
    fun recovering(device: Device) = vault.Recovering(device.crypto, RecoverySecret(device.crypto, paper), "again", device)

    /** How a device is removed: this one goes on alone, the others are paired again. */
    fun keepOnly(device: Device, despite: Status = Status.READY) = recovering(device).recover(despite = despite)

    fun put(id: String, bytes: ByteArray) {
        server.objects[incarnation to id] = bytes
    }

    fun bytes(id: String) = server.objects.getValue(incarnation to id)

    fun ids() = server.ids(incarnation)

    fun envelope(id: String, crypto: Crypto = fleet[0]) =
        Envelope.read(crypto, Place(secret.vault, incarnation, id), bytes(id), secret.signingPublic)

    fun records() = ids().filter { envelope(it) is Envelope.Recovery }

    /** Any statement at all, sealed with [key]. The keys of a stolen device are enough for this. */
    fun forge(crypto: Crypto, author: Identity, key: EpochKey, body: Body, id: String = alias(), claimed: Id = author.id): String {
        put(id, Envelope.seal(crypto, Place(secret.vault, incarnation, id), key, author.seed, claimed, body.bytes()))
        return id
    }
}

val Device.view get() = transport as Hostile
val Device.identity get() = disk.state.identity

fun note(sequence: Long, previous: Id, text: String, frontier: List<Seen> = emptyList()) =
    Body.Change(Trace(sequence, previous, frontier), Id(randomBytes(16)), 0, Standing.LIVE, "note.md", text.encodeToByteArray())
