package com.ifyou.axonory.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Replays, gaps, rollbacks and different views, with a storage that never reports an error by itself. */
class HistoryTest {
    /** A history with a removal, a second branch, late work, twins and junk. */
    private fun World.eventful(): Device {
        val phone = pair(laptop, fleet[1], "phone")
        phone.write("phone")
        laptop.write("laptop")
        val key = phone.disk.state.keys.single()
        val own = phone.disk.state.own!!
        val rival = recovering("rival").let { it.prepare(it.look(), it.look().tips.single()) }
        keepOnly(laptop)
        val tablet = pair(laptop, fleet[2], "tablet")
        tablet.write("tablet")
        repeat(2) { forge(phone.crypto, phone.identity, key, note(own.sequence + 1, own.digest, "twin $it")) }
        put("junk", randomBytes(5000))
        assertFailsWith<Refused> { rival.settle() }
        val again = recovering(laptop)
        val view = again.look()
        again.recover(view, view.tips.single { "tablet" in again.inspect(view, it).texts })
        laptop.write("end")
        return pair(laptop, fleet[2], "reader")
    }

    /** What a device ends with depends on the set of objects, not on the way there. */
    @Test
    fun everyOrderEndsTheSame() = Bench.everywhere {
        val device = eventful()
        val expected = device.sync()
        assertEquals(Status.READY, expected.status)
        assertEquals(setOf("phone", "laptop", "tablet", "end"), expected.texts)
        assertEquals(2, expected.held.size)
        assertEquals(setOf("junk"), expected.strange)
        val blank = device.disk.state.copy(accepted = null, known = emptyMap(), expected = emptySet())
        val random = java.util.Random(1)
        var steps = 0
        repeat(40) { round ->
            val order = ids().shuffled(random)
            val copy = restart(device, Disk(blank))
            copy.view.arrange = { (it + it.shuffled(random)).asReversed() }
            for (count in 1..order.size) {
                copy.view.hidden = order.drop(count).toSet()
                val report = copy.sync()
                // On the way it may wait, but it never shows something that will not count in the end.
                if (report.status == Status.READY && report.current!!.digest == expected.current!!.digest) {
                    assertTrue(expected.changes.keys.containsAll(report.changes.keys))
                }
                steps++
            }
            val report = copy.sync()
            assertEquals(Status.READY, report.status, "$round")
            assertEquals(expected.changes.keys, report.changes.keys)
            assertEquals(expected.held.keys, report.held.keys)
            assertEquals(expected.members, report.members)
            assertEquals(expected.last, report.last)
            assertEquals(expected.current!!.digest, report.current!!.digest)
        }
        Bench.ran("40 orders of arrival with a pull after each of $steps arrivals and repeated objects: one result, $names")
    }

    @Test
    fun aWarmDeviceNoticesEveryMissingObject() = Bench.everywhere {
        eventful()
        val before = laptop.disk.state
        val counted = laptop.sync().counted
        for (id in counted) {
            laptop.view.hidden = setOf(id)
            assertEquals(Status.ROLLBACK, laptop.sync().status)
            assertFailsWith<Refused> { laptop.write("no") }
            assertEquals(Status.ROLLBACK, assertFailsWith<Refused> { recovering(laptop).look() }.status)
        }
        assertEquals(before, laptop.disk.state)
        // What never counted may come and go.
        laptop.view.hidden = ids().toSet() - counted
        assertEquals(Status.READY, laptop.sync().status)
        Bench.ran("each of ${counted.size} withheld objects noticed by a device that knew it, $names")
    }

    @Test
    fun aGapStopsADeviceThatNeverSawIt() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val first = laptop.write("one")
        laptop.write("two")
        phone.view.hidden = setOf(first)
        assertEquals(Status.HISTORY_INCOMPLETE, phone.sync().status)
        assertFailsWith<Refused> { phone.write("no") }
        phone.view.hidden = emptySet()
        assertEquals(setOf("one", "two"), phone.sync().texts)
        // A record of the recovery key in the middle, or a statement up to which a removed device counts.
        keepOnly(laptop)
        val middle = records().last()
        keepOnly(laptop)
        val tablet = pair(laptop, fleet[2], "tablet")
        val blank = tablet.disk.state.copy(known = emptyMap(), expected = emptySet())
        for (hidden in listOf(middle, first)) {
            val fresh = restart(tablet, Disk(blank)).also { it.view.hidden = setOf(hidden) }
            assertTrue(fresh.sync().status in listOf(Status.CONTROL_INCOMPLETE, Status.HISTORY_INCOMPLETE))
        }
        // The next recovery sees the missing record as well.
        val recovering = recovering().also { it.transport.hidden = setOf(middle) }
        assertEquals(Status.CONTROL_INCOMPLETE, assertFailsWith<Refused> { recovering.look() }.status)
        Bench.ran("gaps in changes and in the chain, $names")
    }

    /** A removal that the storage keeps from another member. */
    @Test
    fun aHiddenRemovalIsNoticedAtTheFirstCrossing() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val tablet = pair(laptop, fleet[2], "tablet")
        val before = ids().toSet()
        keepOnly(laptop)
        val hidden = ids().toSet() - before
        tablet.view.hidden = hidden
        // LIMIT: silence looks like this, and the removed phone reads along until the tablet is paired again.
        assertEquals(Status.READY, tablet.sync().status)
        tablet.write("not for the phone")
        phone.view.hidden = hidden
        assertTrue("not for the phone" in phone.sync().texts)
        // The laptop accepts nothing of it.
        assertEquals(Status.READY, laptop.sync().status)
        assertEquals(emptySet(), laptop.sync().texts)
        assertEquals(1, laptop.sync().held.size)
        // The record alone is enough to stop the tablet, although it cannot open it.
        tablet.view.hidden = emptySet()
        assertEquals(Status.LEFT_OUT, tablet.sync().status)
        Bench.ran("LIMIT removal withheld from a member, noticed when it is shown, $names")
    }

    /** The tail is not here, but somebody else has signed that they saw it. */
    @Test
    fun aFrontierShowsAWithheldTail() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val tablet = pair(laptop, fleet[2], "tablet")
        val tail = laptop.write("tail")
        tablet.view.hidden = setOf(tail)
        assertEquals(Status.READY, tablet.sync().status, "Silence looks like this")
        phone.write("I saw it")
        val report = tablet.sync()
        assertEquals(Status.HISTORY_INCOMPLETE, report.status)
        assertEquals(laptop.id, report.culprit)
        Bench.ran("withheld tail hidden until another device names it, $names")
    }

    @Test
    fun twoViewsMeetAtTheFirstObjectOfTheOther() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        // Both are kept apart. Nobody can notice.
        val ofLaptop = laptop.also { it.sync() }.write("laptop")
        phone.view.hidden = setOf(ofLaptop)
        phone.write("phone")
        val ofPhone = ids().last()
        laptop.view.hidden = setOf(ofPhone)
        laptop.write("laptop again")
        phone.view.hidden = ids().filter { it != ofPhone }.takeLast(1).toSet() + ofLaptop
        assertEquals(Status.READY, laptop.sync().status)
        assertEquals(Status.READY, phone.sync().status)
        // One later object crosses over.
        phone.view.hidden = setOf(ofLaptop)
        assertEquals(Status.HISTORY_INCOMPLETE, phone.sync().status)
        Bench.ran("split view unnoticed while apart, noticed at the first crossing, $names")
    }

    @Test
    fun otherBytesUnderAKnownName() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val name = laptop.write("one")
        val other = laptop.write("two")
        assertEquals(Status.READY, phone.sync().status)
        put(name, server.objects.getValue(incarnation to other))
        assertEquals(Status.COLLISION, phone.sync().status)
        // A device that never saw the first version: the object does not open under this name, so the number is missing.
        val fresh = restart(phone, Disk(phone.disk.state.copy(known = emptyMap(), expected = emptySet())))
        assertEquals(Status.HISTORY_INCOMPLETE, fresh.sync().status)
        assertEquals(setOf(name), fresh.sync().strange)
        Bench.ran("swapped objects, $names")
    }

    @Test
    fun twoStatementsWithOneNumber() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        // A copy of the phone goes its own way.
        val twin = restart(phone)
        val name = phone.write("one")
        twin.view.hidden = setOf(name)
        twin.write("other")
        val report = laptop.sync()
        assertEquals(Status.EQUIVOCATION, report.status)
        assertEquals(phone.id, report.culprit)
        Bench.ran("equivocation, $names")
    }

    /**
     * A member has the epoch key and encrypts the statement of another one again. The signature stays right.
     * This must never look like a second statement of the author.
     */
    @Test
    fun aMemberCannotFrameAnother() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val name = laptop.write("mine")
        val bytes = bytes(name)
        val key = phone.sync().current!!.key
        val claim = (envelope(name, phone.crypto) as Envelope.Object).open(phone.crypto, key)!!
        val statement = claim.verify(phone.crypto, laptop.identity.member.signing)!!
        // The signature is taken from the plaintext, as a member can.
        val plain = phone.crypto.hpkeOpen(key.objectSecret(phone.crypto), info(name, bytes), bytes.copyOfRange(HEADER_SIZE, bytes.size))!!
        val sealed = phone.crypto.hpkeSeal(phone.crypto.agreementPublic(key.objectSecret(phone.crypto)), info(name, bytes), plain)
        val copy = bytes.copyOf(HEADER_SIZE) + sealed
        assertFalse(copy.contentEquals(bytes))
        put(name, copy)
        // Those who had the first bytes stop because the storage has changed them, and nobody is accused.
        assertEquals(Status.COLLISION, phone.sync().status)
        assertEquals(null, phone.sync().culprit)
        // For everybody else it is the same statement, and what others have signed about it still fits.
        val tablet = restart(phone, Disk(phone.disk.state.copy(known = emptyMap())))
        assertEquals(Status.READY, tablet.sync().status)
        assertEquals(setOf(statement.digest), tablet.sync().changes.keys)
        // Under other names the signature does not fit. This proves nothing about the author and stops nobody.
        put(name, bytes)
        put("copy", bytes)
        val other = phone.crypto.hpkeSeal(phone.crypto.agreementPublic(key.objectSecret(phone.crypto)), info("again", bytes), plain)
        put("again", bytes.copyOf(HEADER_SIZE) + other)
        for (device in listOf(laptop, phone, tablet)) {
            device.disk.state = device.disk.state.copy(known = emptyMap())
            val report = device.sync()
            assertEquals(Status.READY, report.status)
            assertEquals(setOf("copy", "again"), report.strange)
            assertEquals(setOf("mine"), report.texts)
            assertEquals(null, report.culprit)
        }
        Bench.ran("a foreign statement encrypted again accuses nobody, $names")
    }

    private fun World.info(id: String, bytes: ByteArray) = joined(
        "body",
        bytes.copyOf(HEADER_SIZE),
        secret.vault.encodeToByteArray(),
        incarnation.encodeToByteArray(),
        id.encodeToByteArray(),
        ByteArray(0),
    )

    /** The phone has every key of the epoch and writes in the name of the laptop. Only the signature is wrong. */
    @Test
    fun aMemberCannotWriteForAnother() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val key = laptop.sync().current!!.key
        val own = laptop.disk.state.own!!
        val body = note(own.sequence + 1, own.digest, "in your name")
        val forged = forge(phone.crypto, phone.identity, key, body, claimed = laptop.id)
        for (device in listOf(phone, laptop)) {
            assertEquals(Status.READY, device.sync().status)
            assertEquals(emptySet(), device.sync().texts)
            assertEquals(setOf(forged), device.sync().strange)
        }
        // The same content with the right signature is accepted.
        forge(phone.crypto, laptop.identity, key, body)
        assertEquals(setOf("in your name"), phone.sync().texts)
        Bench.ran("change forged in the name of another device ignored, $names")
    }

    @Test
    fun anOldImageOfTheDeviceStops() = Bench.everywhere {
        val image = laptop.disk.copy()
        laptop.write("newer")
        val old = restart(laptop, image)
        assertEquals(Status.OWN_STATE_OLD, old.sync().status)
        assertFailsWith<Refused> { old.write("no") }
        // The other way round: the storage withholds what the device itself has said.
        val state = laptop.disk.state.copy(known = emptyMap(), expected = emptySet())
        val fresh = restart(laptop, Disk(state)).also { it.view.hidden = setOf(ids().last()) }
        assertEquals(Status.HISTORY_INCOMPLETE, fresh.sync().status)
        Bench.ran("restored image of a device refuses to publish, $names")
    }
}
