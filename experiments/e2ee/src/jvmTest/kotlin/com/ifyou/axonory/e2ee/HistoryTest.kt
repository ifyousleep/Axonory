package com.ifyou.axonory.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Replays, gaps, rollbacks and different views, with a storage that never reports an error by itself. */
class HistoryTest {
    @Test
    fun orderAndRepetitionDoNotMatter() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        laptop.write("one")
        laptop.rotate()
        phone.write("two")
        val expected = laptop.sync()
        val fresh = laptop.disk.state.copy(known = emptyMap(), keys = emptySet())
        for (seed in 0 until 5) {
            val device = restart(laptop, Disk(fresh))
            device.view.arrange = { (it + it.shuffled(java.util.Random(seed.toLong()))).asReversed() }
            repeat(2) {
                val report = device.sync()
                assertEquals(Status.READY, report.status)
                assertEquals(expected.changes.keys, report.changes.keys)
                assertEquals(expected.membership!!.head, report.membership!!.head)
            }
        }
        Bench.ran("reordered and repeated delivery, $suite")
    }

    @Test
    fun aWarmDeviceNoticesEveryMissingObject() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        laptop.write("one")
        laptop.rotate()
        phone.write("two")
        assertEquals(Status.READY, laptop.sync().status)
        val before = laptop.disk.state
        for (id in ids()) {
            laptop.view.hidden = setOf(id)
            assertEquals(Status.ROLLBACK, laptop.sync().status)
            assertFailsWith<Refused> { laptop.write("no") }
        }
        assertEquals(before.accepted, laptop.disk.state.accepted)
        laptop.view.hidden = emptySet()
        assertEquals(Status.READY, laptop.sync().status)
        Bench.ran("every single withheld object noticed by a device that knew it, $suite")
    }

    @Test
    fun aGapStopsADeviceThatNeverSawIt() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val first = laptop.write("one")
        laptop.write("two")
        // A number is missing.
        phone.view.hidden = setOf(first)
        assertEquals(Status.HISTORY_INCOMPLETE, phone.sync().status)
        // A control record in the middle is missing, the later ones are there.
        val middle = laptop.rotate()
        laptop.rotate()
        phone.view.hidden = setOf(middle)
        assertEquals(Status.CONTROL_INCOMPLETE, phone.sync().status)
        assertFailsWith<Refused> { phone.write("no") }
        phone.view.hidden = emptySet()
        assertEquals(setOf("one", "two"), phone.sync().texts)
        Bench.ran("gaps in changes and in the control chain, $suite")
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
        Bench.ran("withheld tail hidden until another device names it, $suite")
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
        Bench.ran("split view unnoticed while apart, noticed at the first crossing, $suite")
    }

    @Test
    fun otherBytesUnderAKnownName() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val name = laptop.write("one")
        val other = laptop.write("two")
        assertEquals(Status.READY, phone.sync().status)
        put(name, server.objects.getValue(incarnation to other))
        assertEquals(Status.COLLISION, phone.sync().status)
        // A device that never saw the first version: the object does not open under this name.
        val fresh = restart(laptop, Disk(laptop.disk.state.copy(known = emptyMap())))
        assertEquals(Status.TAMPERED, fresh.sync().status)
        Bench.ran("swapped objects, $suite")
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
        Bench.ran("equivocation, $suite")
    }

    /** A member encrypts the statement of another one again under a new name. It is no second statement. */
    @Test
    fun aMemberCannotFrameAnother() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val name = laptop.write("mine")
        val bytes = server.objects.getValue(incarnation to name)
        val epoch = laptop.sync().membership!!.epoch
        val place = Place(secret.vault, incarnation, name)
        val statement = Envelope.parse(place, bytes).open(fleet[1], epoch)!!
        // Under the same name with the same signature: only the encryption is new. The seal checks nothing, so the signature is kept.
        val again = object : Crypto by fleet[1] {
            override fun sign(seed: ByteArray, message: ByteArray) = statement.signature
        }
        val copy = Envelope.seal(again, suite, place, epoch, ByteArray(32), Draft(statement.author, statement.control, statement.body))
        put(name, copy)
        // Those who had the first bytes stop because of the bytes, and nobody is accused.
        val warm = laptop.sync()
        assertEquals(Status.COLLISION, warm.status)
        assertEquals(null, warm.culprit)
        // Those who had not cannot tell the difference, and there is none in what was said.
        assertEquals(setOf("mine"), phone.sync().texts)
        // Under another name the signature does not fit.
        put(name, bytes)
        put("copy", copy)
        assertEquals(Status.TAMPERED, restart(phone, Disk(phone.disk.state.copy(known = emptyMap()))).sync().status)
        Bench.ran("encrypting a foreign statement again accuses nobody, $suite")
    }

    /** The phone has every key of the epoch and writes a change in the name of the laptop. Only the signature is wrong. */
    @Test
    fun aMemberCannotWriteForAnother() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val report = laptop.sync()
        val own = laptop.disk.state.own!!
        val body = Body.Change(
            Trace(own.sequence + 1, own.digest, emptyList()),
            Id(randomBytes(16)),
            0,
            Standing.PURGED,
            "note.md",
            ByteArray(0),
        )
        val draft = Draft(laptop.id, report.membership!!.head, body.bytes())
        fun upload(id: String, seed: ByteArray) =
            put(id, Envelope.seal(fleet[1], suite, Place(secret.vault, incarnation, id), report.membership!!.epoch, seed, draft))
        upload("forged", phone.disk.state.identity.seed)
        val fresh = restart(phone)
        assertEquals(Status.TAMPERED, fresh.sync().status)
        assertTrue(fresh.sync().changes.isEmpty())
        // The same content with the right signature is accepted.
        server.objects.remove(incarnation to "forged")
        upload("true", laptop.disk.state.identity.seed)
        assertEquals(Status.READY, fresh.sync().status)
        assertEquals(1, fresh.sync().changes.size)
        Bench.ran("deletion forged in the name of another device refused, $suite")
    }

    @Test
    fun anOldImageOfTheDeviceStops() = Bench.everywhere {
        val image = laptop.disk.copy()
        laptop.write("newer")
        val old = restart(laptop, image)
        assertEquals(Status.OWN_STATE_OLD, old.sync().status)
        assertFailsWith<Refused> { old.write("no") }
        Bench.ran("restored image of a device refuses to publish, $suite")
    }

    @Test
    fun junkIsNotNotes() = Bench.everywhere {
        put("junk", randomBytes(5000))
        assertEquals(Status.TAMPERED, laptop.sync().status)
        // Correct form, but no key fits. This costs availability: whoever can write to the storage can cause it.
        server.objects.remove(incarnation to "junk")
        val key = EpochKey.fresh()
        put(
            "junk",
            Envelope.seal(
                fleet[1],
                suite,
                Place(secret.vault, incarnation, "junk"),
                key,
                randomBytes(32),
                Draft(laptop.id, NO_DIGEST, ByteArray(0)),
            ),
        )
        assertEquals(Status.LOCKED_OUT, laptop.sync().status)
        assertTrue(laptop.sync().changes.isEmpty())
        Bench.ran("junk stops publication and is never shown, $suite")
    }
}
