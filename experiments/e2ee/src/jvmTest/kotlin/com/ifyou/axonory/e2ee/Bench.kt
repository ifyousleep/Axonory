package com.ifyou.axonory.e2ee

/** Both real implementations. The Swift side is required: without it the tests fail and are not skipped. */
object Bench {
    val swift by lazy { SwiftCrypto(System.getProperty("bridge")) }
    val cryptos: List<Crypto> by lazy { listOf(TinkCrypto, swift) }

    /**
     * Every suite with both distributions of the libraries over the devices: first, second, and third or recovering device.
     * The four run side by side, each with a bridge of its own.
     */
    fun everywhere(action: World.() -> Unit) {
        val cases = Suite.entries.flatMap { listOf(it to true, it to false) }
        cases.parallelStream().forEach { (suite, tinkFirst) ->
            SwiftCrypto(System.getProperty("bridge")).use { swift ->
                World(suite, if (tinkFirst) listOf(TinkCrypto, swift, TinkCrypto) else listOf(swift, TinkCrypto, swift)).action()
            }
        }
    }

    /** One line for the report of what has really run. */
    fun ran(what: String) = println("RAN $what")
}

/** One vault with its storage and as many devices as a scenario needs. */
class World(val suite: Suite, val fleet: List<Crypto>) {
    val server = Server()
    val vault = Vault(server, suite)
    val paper = randomBytes(KEY_SIZE)
    val secret = RecoverySecret(fleet[0], paper)
    val laptop = vault.create(fleet[0], secret, "laptop")
    val incarnation get() = secret.incarnation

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

    fun recovering(name: String = "new laptop", crypto: Crypto = fleet[2]) = vault.Recovering(crypto, RecoverySecret(crypto, paper), name)

    fun put(id: String, bytes: ByteArray) {
        server.objects[incarnation to id] = bytes
    }

    fun ids() = server.ids(incarnation)
}

val Device.view get() = transport as Hostile
