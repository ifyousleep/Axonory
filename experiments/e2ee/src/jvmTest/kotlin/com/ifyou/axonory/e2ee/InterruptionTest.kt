package com.ifyou.axonory.e2ee

import com.ifyou.axonory.sync.TransportException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentSkipListMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A key change is stopped before and after every durable step and every request. */
class InterruptionTest {
    private fun World.controls() = ids().filter {
        Envelope.parse(Place(secret.vault, incarnation, it), server.objects.getValue(incarnation to it)).form == Form.CONTROL
    }

    /** Runs [action] on a copy of the laptop that ends at step [stop]. Returns the disk it leaves, or null if it was not stopped. */
    private fun World.interrupted(stop: Int, prepare: (Hostile) -> Unit = {}, action: (Device) -> Unit): Disk? {
        val disk = laptop.disk.copy(Fuse(stop))
        val device = restart(laptop, disk)
        prepare(device.view)
        return try {
            action(device)
            null
        } catch (_: Crash) {
            Disk(disk.state)
        }
    }

    /**
     * Every stop begins from the same vault. [check] gets the phone, the tablet and what is left on the disk of the laptop.
     * Returns the number of stops, which is the same for all suites and libraries.
     */
    private fun stops(prepare: (Hostile) -> Unit = {}, check: World.(Device, Device, Disk) -> Unit): Int {
        val counts = ConcurrentHashMap.newKeySet<Int>()
        Bench.everywhere {
            val phone = pair(laptop, fleet[1], "phone")
            val tablet = pair(laptop, fleet[2], "tablet")
            val storage = server.objects.toMap()
            var stop = 0
            while (true) {
                server.objects.clear()
                server.objects.putAll(storage)
                val disk = interrupted(stop, prepare) { it.revoke(phone.id) } ?: break
                check(restart(phone), restart(tablet), disk)
                stop++
            }
            counts += stop
        }
        return counts.single()
    }

    /** Takes the interrupted step up again and compares every view with the storage. */
    private fun World.settled(phone: Device, tablet: Device, disk: Disk) {
        val base = 3
        val old = laptop.disk.state.keys
        val device = restart(laptop, disk)
        assertTrue(device.settle())
        val now = controls().size
        val revoked = phone.id in device.sync().membership!!.cutoffs
        // All or nothing: a new record always means the revocation and a new epoch, and the other way round.
        assertEquals(if (revoked) base + 1 else base, now)
        for (member in listOf(device, tablet)) {
            val report = member.sync()
            assertEquals(Status.READY, report.status)
            assertEquals(revoked, phone.id in report.membership!!.cutoffs)
            assertEquals(revoked, report.membership!!.epoch !in old)
        }
        // A second attempt is a new step only if nothing of the first one is there.
        if (!revoked) device.revoke(phone.id)
        assertEquals(base + 1, controls().size)
        assertEquals(null, device.disk.state.pending)
        device.write("done")
        assertEquals(setOf("done"), tablet.sync().texts)
        assertEquals(Status.LOCKED_OUT, phone.sync().status)
    }

    @Test
    fun everyStopLeavesOneEpoch() {
        val count = stops { phone, tablet, disk -> settled(phone, tablet, disk) }
        assertTrue(count > 10, "$count")
        Bench.ran("revocation stopped at $count points and taken up again, for each suite and fleet")
    }

    @Test
    fun everyStopWithALostReply() {
        val count = stops({ it.loseReplies = 1 }) { phone, tablet, disk -> settled(phone, tablet, disk) }
        assertTrue(count > 10, "$count")
        Bench.ran("revocation with a lost reply stopped at $count points, for each suite and fleet")
    }

    /** The tablet starts an epoch while the laptop is down. */
    @Test
    fun anotherRecordArrivesMeanwhile() {
        val outcomes = ConcurrentSkipListMap<String, Int>()
        val count = stops { phone, tablet, disk ->
            val sent = controls().size == 4
            tablet.rotate()
            val pending = disk.state.pending
            val device = restart(laptop, disk)
            val result = try {
                if (device.settle()) "went on" else "dropped before sending"
            } catch (refused: Refused) {
                "stopped with ${refused.status}"
            }
            val expected = when {
                // The tablet had seen the revocation and followed it, or there was nothing to take up.
                sent || pending == null -> "went on"

                pending.begun -> "stopped with CONTROL_FORK"

                else -> "dropped before sending"
            }
            assertEquals(expected, result)
            // The rotation always counts, the revocation only if it was sent before or now.
            assertEquals(if (sent || pending?.begun == true) 5 else 4, controls().size)
            if (expected != "stopped with CONTROL_FORK") {
                assertEquals(device.sync().membership!!.head, tablet.sync().membership!!.head)
                assertEquals(sent, phone.id in device.sync().membership!!.cutoffs)
            }
            outcomes.merge(result, 1, Int::plus)
        }
        Bench.ran("another record in between at $count points, all worlds: $outcomes")
    }

    @Test
    fun theUploadNeverArrives() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        laptop.view.dropRequests = 1
        assertFailsWith<TransportException> { laptop.revoke(phone.id) }
        // Not confirmed means not revoked, and nothing new is written under either key.
        val pending = laptop.disk.state.pending!!
        assertTrue(laptop.sync().membership!!.cutoffs.isEmpty())
        assertFailsWith<IllegalStateException> { laptop.write("no") }
        val after = restart(laptop)
        assertTrue(after.settle())
        assertEquals(listOf(pending.id), controls().takeLast(1))
        assertEquals(pending.bytes, server.objects.getValue(incarnation to pending.id).asList())
        assertEquals(setOf(phone.id), after.sync().membership!!.cutoffs.keys)
        Bench.ran("dropped upload: the same bytes again after a restart, $suite")
    }

    @Test
    fun aTruncatedCopyCountsForNothing() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val name = laptop.rotate()
        val bytes = server.objects.getValue(incarnation to name)
        for (size in listOf(0, HEADER_SIZE, HEADER_SIZE + SLOTS * SLOT_SIZE, bytes.size - 1)) {
            put(name, bytes.copyOf(size))
            val report = phone.sync()
            assertTrue(report.status == Status.TAMPERED || report.status == Status.LOCKED_OUT, "$size ${report.status}")
            assertEquals(1, phone.disk.state.keys.size)
        }
        put(name, bytes)
        assertEquals(Status.READY, phone.sync().status)
        Bench.ran("truncated control record, $suite")
    }

    @Test
    fun recoveryIsOneStepToo() = Bench.everywhere {
        val recovering = recovering()
        val view = recovering.look()
        val fresh = recovering.recover(view, view.membership!!.head)
        // Lost reply and a restart before anything was read back.
        recovering.transport.loseReplies = 2
        assertFailsWith<TransportException> { fresh.settle() }
        val again = restart(fresh)
        assertTrue(again.settle())
        assertEquals(2, controls().size)
        again.write("recovered")
        assertEquals(setOf("recovered"), laptop.sync().texts)
        // The new device is lost before its keys were stored: the secret is entered again and removes the ghost.
        val second = recovering("second")
        val after = second.look()
        val last = second.recover(after, after.membership!!.head, setOf(fresh.id)).also { assertTrue(it.settle()) }
        assertEquals(setOf("recovered"), last.sync().texts)
        assertTrue(fresh.id !in last.sync().membership!!.active)
        Bench.ran("interrupted recovery, $suite")
    }

    /** A known limit: a device that has not pulled writes under the old epoch, which the revoked one can read. */
    @Test
    fun aWriterThatDidNotKnowOfTheRevocation() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val tablet = pair(laptop, fleet[2], "tablet")
        tablet.view.beforePublish = { laptop.revoke(phone.id) }
        val name = tablet.write("under the old key")
        assertEquals(setOf("under the old key"), laptop.sync().texts)
        val envelope = Envelope.parse(Place(secret.vault, incarnation, name), server.objects.getValue(incarnation to name))
        assertTrue(phone.disk.state.keys.any { envelope.open(phone.crypto, it) != null })
        Bench.ran("LIMIT a change prepared before the revocation is readable for the revoked device, $suite")
    }
}
