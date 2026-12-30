package com.ifyou.axonory.e2ee

import com.ifyou.axonory.sync.TransportException
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A key change is stopped before and after every durable step and every request. */
class InterruptionTest {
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
     * Returns the number of stops, which is the same for both fleets.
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
                val disk = interrupted(stop, prepare) {
                    try {
                        keepOnly(it)
                    } catch (refused: Refused) {
                        if (refused.status != Status.UNCONFIRMED || !it.view.swallow) throw refused
                    }
                } ?: break
                check(restart(phone), restart(tablet), disk)
                stop++
            }
            counts += stop
        }
        return counts.single()
    }

    /** Takes the interrupted step up again and compares every view with the storage. */
    private fun World.settled(phone: Device, tablet: Device, disk: Disk) {
        val device = restart(laptop, disk)
        assertTrue(device.settle())
        // All or nothing: one record more always means a new epoch with this device alone, and the other way round.
        val removed = records().size == 2
        val report = device.sync()
        assertEquals(Status.READY, report.status)
        assertEquals(removed, report.members.keys == setOf(device.id))
        assertEquals(removed, report.current!!.key !in laptop.disk.state.keys)
        assertEquals(if (removed) Status.LEFT_OUT else Status.READY, tablet.sync().status)
        // A second attempt is a new step only if nothing of the first one is there.
        if (!removed) keepOnly(device)
        assertEquals(2, records().size)
        assertEquals(null, device.disk.state.pending)
        device.write("done")
        assertEquals(setOf("done"), device.sync().texts)
        assertEquals(Status.LEFT_OUT, phone.sync().status)
        assertEquals(Status.LEFT_OUT, tablet.sync().status)
    }

    @Test
    fun everyStopLeavesOneEpoch() {
        val count = stops { phone, tablet, disk -> settled(phone, tablet, disk) }
        assertTrue(count > 10, "$count")
        Bench.ran("revocation stopped at $count points and taken up again, for each fleet")
    }

    @Test
    fun everyStopWithALostReply() {
        val count = stops({ it.loseReplies = 1 }) { phone, tablet, disk -> settled(phone, tablet, disk) }
        assertTrue(count > 10, "$count")
        Bench.ran("revocation with a lost reply stopped at $count points, for each fleet")
    }

    /** The storage shows nothing of the removal until the device was started again. */
    @Test
    fun everyStopWithAHiddenRecord() {
        val count = stops({ it.swallow = true }) { phone, _, disk ->
            val device = restart(laptop, disk)
            val pending = disk.state.pending
            device.view.hidden = ids().toSet() - laptop.disk.state.known.keys
            if (pending != null) {
                assertEquals(Status.UNCONFIRMED, assertFailsWith<Refused> { device.write("no") }.status)
                device.view.swallow = true
                assertEquals(Status.UNCONFIRMED, assertFailsWith<Refused> { device.settle() }.status)
                device.view.swallow = false
                device.view.hidden = emptySet()
                assertTrue(device.settle())
                assertEquals(setOf(device.id), device.sync().members.keys)
                assertEquals(2, records().size)
                assertEquals(Status.LEFT_OUT, phone.sync().status)
            } else {
                assertEquals(1, records().size)
            }
        }
        assertTrue(count > 3, "$count")
        Bench.ran("removal hidden by the storage and stopped at $count points: never taken for done, for each fleet")
    }

    @Test
    fun theUploadNeverArrives() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        laptop.view.dropRequests = 1
        assertFailsWith<TransportException> { keepOnly(laptop) }
        // Not confirmed means not removed, and nothing new is written under either key.
        val pending = laptop.disk.state.pending!!
        assertTrue(phone.id in laptop.sync().members)
        assertFailsWith<Refused> { laptop.write("no") }
        val after = restart(laptop)
        assertTrue(after.settle())
        assertEquals(listOf(pending.id), records().takeLast(1))
        assertEquals(pending.bytes, bytes(pending.id).asList())
        assertEquals(setOf(after.id), after.sync().members.keys)
        Bench.ran("dropped upload: the same bytes again after a restart, $names")
    }

    /** An ordinary change: decided and not sent when the vault moves on. */
    @Test
    fun aChangeThatWasNotSentIsDecidedAgain() = Bench.everywhere {
        val tablet = pair(laptop, fleet[2], "tablet")
        val counts = mutableMapOf<String, Int>()
        val storage = server.objects.toMap()
        val state = laptop.disk.state
        var stop = 0
        while (true) {
            server.objects.clear()
            server.objects.putAll(storage)
            laptop.disk.state = state
            val disk = tablet.disk.copy(Fuse(stop++))
            try {
                restart(tablet, disk).write("note")
                break
            } catch (_: Crash) {
                keepOnly(laptop)
                val begun = disk.state.pending?.begun
                val sent = ids().any { it == disk.state.pending?.id }
                val result = try {
                    if (restart(tablet, Disk(disk.state)).settle()) "nothing to do" else "dropped"
                } catch (refused: Refused) {
                    refused.status.name
                }
                assertEquals(mapOf(null to "nothing to do", false to "dropped", true to "LEFT_OUT")[begun], result)
                val known = laptop.sync()
                assertEquals(Status.READY, known.status)
                if (begun == true && !sent) assertEquals(1, known.held.size)
                counts.merge(result, 1, Int::plus)
            }
        }
        Bench.ran("change interrupted while the vault moves on: $counts, $names")
    }

    @Test
    fun aTruncatedCopyCountsForNothing() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        keepOnly(laptop)
        val name = records().last()
        val bytes = bytes(name)
        for (size in listOf(0, HEADER_SIZE, HEADER_SIZE + SLOTS_SIZE, bytes.size - 1)) {
            put(name, bytes.copyOf(size))
            // Whoever had it notices. For the phone it is as if it had not arrived yet.
            assertEquals(Status.COLLISION, laptop.sync().status)
            assertEquals(setOf(name), phone.sync().strange)
        }
        put(name, bytes)
        assertEquals(Status.READY, laptop.sync().status)
        assertEquals(Status.LEFT_OUT, phone.sync().status)
        Bench.ran("truncated record, $names")
    }

    @Test
    fun recoveryIsOneStepToo() = Bench.everywhere {
        val recovering = recovering()
        val fresh = recovering.look().let { recovering.prepare(it, it.tips.single()) }
        // Lost reply and a restart before anything was read back.
        recovering.transport.loseReplies = 2
        assertFailsWith<TransportException> { fresh.settle() }
        val again = restart(fresh)
        assertTrue(again.settle())
        assertEquals(2, records().size)
        again.write("recovered")
        // The new device is lost before its keys were stored: the secret is entered again and removes the ghost.
        val last = recovering("second").recover()
        assertEquals(setOf("recovered"), last.sync().texts)
        assertEquals(setOf(last.id), last.sync().members.keys)
        Bench.ran("interrupted recovery, $names")
    }
}
