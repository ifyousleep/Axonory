package com.ifyou.axonory.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** A person compares two screens. The storage carries the messages and may do anything with them. */
class PairingTest {
    private fun World.session(crypto: Crypto = fleet[1]): Session {
        val code = Host.show(laptop, 0)
        return Session(this, code, Guest(crypto, Identity.fresh(crypto, "phone"), code, channel(code)), Host(laptop, code, channel(code)))
    }

    private class Session(val world: World, val code: Code, val guest: Guest, val host: Host) {
        val names get() = world.server.ids(code.incarnation)

        fun remove(name: String) = world.server.objects.remove(code.incarnation to name)
    }

    @Test
    fun theNewDeviceShowsTheCode() = Bench.everywhere {
        val identity = Identity.fresh(fleet[1], "phone")
        val code = Code(alias(), alias(), randomBytes(32), 1000, guest = Guest.keys(fleet[1], identity))
        val guest = Guest(fleet[1], identity, code, channel(code))
        val host = Host(laptop, code, channel(code))
        host.offer(1)
        val (member, shown) = host.request(1)
        assertEquals(guest.checkCode(1), shown)
        assertTrue(Regex("([a-z2-7]{4}-){3}[a-z2-7]{4}").matches(shown))
        host.confirm(member, 2)
        val phone = guest.join(vault)
        phone.write("joined")
        assertEquals(setOf("joined"), laptop.sync().texts)
        Bench.ran("pairing, code on the new device, $names")
    }

    @Test
    fun theHostShowsTheCode() = Bench.everywhere {
        laptop.write("older")
        val phone = pair(laptop, fleet[1], "phone")
        assertEquals(setOf("older"), phone.sync().texts)
        Bench.ran("pairing, code on the old device, $names")
    }

    /** Somebody has photographed the code and is faster. */
    @Test
    fun aPhotographedCode() = Bench.everywhere {
        val session = session()
        val thief = Guest(fleet[2], Identity.fresh(fleet[2], "phone"), session.code, channel(session.code))
        // Both requests arrive.
        session.guest.request(1)
        val honest = session.names.single()
        thief.request(1)
        assertFailsWith<Aborted> { session.host.request(2) }
        // The storage helps the thief and drops the honest one. Now only the comparison is left.
        session.remove(honest)
        val (member, shown) = session.host.request(2)
        assertEquals("phone", member.member.name)
        assertNotEquals(session.guest.checkCode(2), shown)
        assertEquals(1, laptop.sync().members.size)
        Bench.ran("photographed code: second request aborts, single foreign request shows another check code, $names")
    }

    /** The one who has photographed the code of a new device tries to pull it into another vault. */
    @Test
    fun anotherVaultIsOffered() = Bench.everywhere {
        val identity = Identity.fresh(fleet[1], "phone")
        val code = Code(alias(), alias(), randomBytes(32), 1000, guest = Guest.keys(fleet[1], identity))
        val guest = Guest(fleet[1], identity, code, channel(code))
        val host = Host(laptop, code, channel(code))
        val other = World(fleet)
        Host(other.laptop, code, channel(code)).offer(1)
        assertNotEquals(guest.checkCode(1), host.request(1).second)
        Bench.ran("foreign vault offered: other check code, $names")
    }

    @Test
    fun lateAndRepeatedCodes() = Bench.everywhere {
        val session = session()
        val late = session.code.expires + 1
        assertFailsWith<Aborted> { session.guest.request(late) }
        session.guest.request(1)
        assertFailsWith<Aborted> { session.host.request(late) }
        val (member, _) = session.host.request(2)
        assertFailsWith<Aborted> { session.host.confirm(member, late) }
        session.host.confirm(member, 3)
        assertFailsWith<Aborted> { session.host.confirm(member, 4) }
        Bench.ran("expired and reused codes, $names")
    }

    @Test
    fun theStorageChangesTheWelcome() = Bench.everywhere {
        val session = session()
        session.guest.request(1)
        val request = session.names.single()
        val (member, _) = session.host.request(2)
        session.host.confirm(member, 3)
        val welcome = session.names.last()
        val bytes = session.remove(welcome)!!
        assertFailsWith<Aborted> { session.guest.join(vault) }
        val key = session.code.incarnation to welcome
        server.objects[key] = bytes.copyOf().also { it[50] = (it[50] + 1).toByte() }
        assertFailsWith<Aborted> { session.guest.join(vault) }
        // The request put in the place of the welcome is of another kind and does not open.
        server.objects[key] = server.objects.getValue(session.code.incarnation to request)
        assertFailsWith<Aborted> { session.guest.join(vault) }
        // A true welcome, but the admission is held back: the head that was named is not there.
        server.objects[key] = bytes
        val admission = ids().last()
        val held = server.objects.remove(incarnation to admission)!!
        assertFailsWith<Refused> { session.guest.join(vault) }
        put(admission, held)
        assertEquals(Status.READY, session.guest.join(vault).sync().status)
        Bench.ran("welcome removed, damaged, replaced, admission withheld, $names")
    }

    /** The secret of the code gives nothing but the right to talk. */
    @Test
    fun theCodeOpensNoNotes() = Bench.everywhere {
        laptop.write("private")
        val session = session()
        val records = records().map { envelope(it) as Envelope.Recovery }
        assertTrue(records.all { it.key(fleet[1], session.code.secret) == null })
        // An unconfirmed device is not a member and gets no slot.
        session.guest.request(1)
        session.host.request(2)
        assertFalse(session.guest.identity.id in laptop.sync().members)
        assertFailsWith<Aborted> { session.guest.join(vault) }
        Bench.ran("code without confirmation gives no access, $names")
    }

    /** Somebody has photographed the code and reads the whole exchange. The key goes to the confirmed device only. */
    @Test
    fun theWelcomeKeepsTheKeyFromThePhotographer() = Bench.everywhere {
        val session = session()
        session.guest.request(1)
        session.host.confirm(session.host.request(2).first, 3)
        val thief = Guest(fleet[2], Identity.fresh(fleet[2], "thief"), session.code, channel(session.code))
        assertEquals("key", assertFailsWith<Aborted> { thief.join(vault) }.message)
        assertEquals(Status.READY, session.guest.join(vault).sync().status)
        Bench.ran("welcome opened with a photographed code gives no key, $names")
    }
}
