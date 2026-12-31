package com.ifyou.axonory.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class RecoveryTest {
    /** All devices are gone. Paper and storage remain. */
    @Test
    fun fromPaperAlone() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        laptop.write("one")
        phone.write("two")
        keepOnly(laptop)
        laptop.write("three")
        val recovering = recovering()
        val view = recovering.look()
        assertEquals(Verdict.TRUSTED, view.verdict)
        assertEquals(setOf("one", "two", "three"), recovering.inspect(view, view.tips.single()).texts)
        val fresh = recovering.recover(view)
        fresh.write("four")
        val report = fresh.sync()
        assertEquals(setOf("one", "two", "three", "four"), report.texts)
        assertEquals(setOf(fresh.id), report.members.keys)
        assertEquals(Status.LEFT_OUT, laptop.sync().status)
        // Paper still works after a recovery.
        assertEquals(Verdict.TRUSTED, recovering().look().verdict)
        Bench.ran("recovery from the secret alone, $names")
    }

    @Test
    fun aWrongSecretFindsNothing() = Bench.everywhere {
        val wrong = paper.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        val other = RecoverySecret(fleet[2], wrong)
        assertNotEquals(incarnation, other.incarnation)
        assertEquals(Verdict.NO_ANCHOR, vault.Recovering(fleet[2], other, "x").look().verdict)
        // Even if somebody points it at the right objects.
        val transport = Hostile(server, vault.binding(secret.vault, secret.incarnation))
        assertEquals(Verdict.NO_ANCHOR, vault.Recovering(fleet[2], other, "x", transport = transport).look().verdict)
        assertFailsWith<IllegalArgumentException> { vault.Recovering(fleet[0], other, "x", laptop) }
        Bench.ran("wrong recovery secret, $names")
    }

    /**
     * The storage may hide any set of objects from a person who has only paper. For every such set of this history,
     * no device from before gets the new key, in whatever way the storage then shows the objects to it.
     */
    @Test
    fun noHiddenHistoryRevivesADevice() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        phone.write("phone")
        laptop.write("old")
        val stolen = phone.disk.copy()
        val stale = laptop.disk.copy()
        keepOnly(laptop)
        val tablet = pair(laptop, fleet[2], "tablet")
        tablet.write("new")
        keepOnly(laptop)
        val earlier = listOf(restart(phone, stolen), restart(laptop, stale), restart(tablet), restart(laptop))
        val disks = earlier.map { it.disk.state }
        val names = ids()
        val storage = server.objects.toMap()
        var recovered = 0
        var gaps = 0
        val refused = mutableMapOf<Any, Int>()
        for (set in 0 until (1 shl names.size)) {
            server.objects.clear()
            server.objects.putAll(storage)
            val hidden = names.filterIndexed { index, _ -> set and (1 shl index) != 0 }.toSet()
            val recovering = recovering()
            recovering.transport.hidden = hidden
            val view = try {
                recovering.look()
            } catch (failure: Refused) {
                refused.merge(failure.status, 1, Int::plus)
                continue
            }
            if (view.verdict != Verdict.TRUSTED) {
                refused.merge(view.verdict, 1, Int::plus)
                continue
            }
            val problem = recovering.inspect(view, view.tips.single()).status
            if (problem != Status.READY) {
                assertEquals(problem, assertFailsWith<Refused> { recovering.recover(view) }.status)
                gaps++
            }
            val fresh = recovering.recover(view, despite = problem)
            fresh.write("after")
            assertEquals(setOf(fresh.id), fresh.sync().members.keys)
            val key = fresh.sync().current!!.key
            for ((device, state) in earlier zip disks) {
                for (shown in listOf(hidden, emptySet())) {
                    device.disk.state = state
                    device.view.hidden = shown
                    val report = device.sync()
                    assertTrue(report.status != Status.READY, "$hidden ${report.status}")
                    assertTrue("after" !in report.texts)
                    val records = records().map { envelope(it, device.crypto) as Envelope.Recovery }
                    val opened = Chain.resolve(device.crypto, records, state.identity.agreement, state.keys)
                    assertTrue(opened.all.values.none { it.key == key })
                }
            }
            recovered++
        }
        assertEquals(1 shl names.size, recovered + refused.values.sum())
        assertTrue(recovered > 30, "$recovered")
        Bench.ran(
            "all ${1 shl names.size} ways to hide objects from a recovery: $recovered recovered, $gaps of them with a gap that had to be accepted, refused $refused, nobody revived, ${this.names}",
        )
    }

    /** A removal that the storage hides from the other device of the owner, which then removes somebody else. */
    @Test
    fun aStaleDeviceRevivesNobodyEither() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val tablet = pair(laptop, fleet[2], "tablet")
        val before = ids().toSet()
        keepOnly(laptop)
        val hidden = ids().toSet() - before
        tablet.view.hidden = hidden
        assertTrue(phone.id in tablet.sync().members)
        // With the code on the paper it does not even begin.
        val mark = laptop.sync().current!!.mark
        assertEquals(Status.CONTROL_INCOMPLETE, assertFailsWith<Refused> { recovering(tablet).look(mark) }.status)
        keepOnly(tablet)
        tablet.write("after")
        assertEquals(setOf(tablet.id), tablet.sync().members.keys)
        for (shown in listOf(hidden, emptySet())) {
            phone.view.hidden = shown
            assertEquals(Status.LEFT_OUT, phone.sync().status)
        }
        Bench.ran("removal hidden from a second device that uses paper: nobody revived, $names")
    }

    @Test
    fun theCodeOnThePaperShowsAHiddenRemoval() = Bench.everywhere {
        pair(laptop, fleet[1], "phone")
        val before = ids().toSet()
        val first = laptop.sync().current!!.mark
        keepOnly(laptop)
        val second = laptop.sync().current!!.mark
        assertTrue(Regex("([a-z2-7]{4}-){3}[a-z2-7]{4}").matches(second))
        val recovering = recovering()
        recovering.transport.hidden = ids().toSet() - before
        // LIMIT: without the code there is no sign of it.
        assertEquals(Verdict.TRUSTED, recovering.look().verdict)
        assertEquals(Verdict.TRUSTED, recovering.look(first).verdict)
        assertEquals(Status.CONTROL_INCOMPLETE, assertFailsWith<Refused> { recovering.look(second) }.status)
        recovering.transport.hidden = emptySet()
        assertEquals(Verdict.TRUSTED, recovering.look(second).verdict)
        Bench.ran("code on paper shows a hidden removal, $names")
    }

    /** Access is closed, but the content of an old state is old, and a thief can still have written into it. */
    @Test
    fun whatAColdRecoveryCannotSee() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        laptop.write("old")
        val before = ids().toSet()
        val key = phone.disk.state.keys.single()
        keepOnly(laptop)
        laptop.write("new")
        val hidden = ids().toSet() - before
        forge(phone.crypto, phone.identity, key, note(1, NO_DIGEST, "from the thief"))
        val recovering = recovering()
        recovering.transport.hidden = hidden
        val fresh = recovering.recover()
        assertEquals(setOf("old", "from the thief"), fresh.sync().texts)
        // As soon as the storage shows the rest, everybody stops, and paper settles it in favour of the true branch.
        fresh.view.hidden = emptySet()
        assertEquals(Status.LEFT_OUT, fresh.sync().status)
        assertEquals(Status.LEFT_OUT, laptop.sync().status)
        val again = recovering("third")
        val view = again.look()
        assertEquals(Verdict.RECOVERY_CONFLICT, view.verdict)
        val right = view.tips.single { "new" in again.inspect(view, it).texts }
        val last = again.recover(view, right)
        assertEquals(setOf("old", "new"), last.sync().texts)
        assertEquals(Status.READY, last.sync().status)
        Bench.ran("LIMIT cold recovery shows old notes and late ones of a thief, paper settles it later, $names")
    }

    /** The paper is used twice at once. This ends in no dead end. */
    @Test
    fun twoRecoveriesAtOnce() = Bench.everywhere {
        val one = recovering("one")
        val two = recovering("two")
        val first = one.look().let { one.prepare(it, it.tips.single()) }
        val second = two.look().let { two.prepare(it, it.tips.single()) }
        assertTrue(first.settle())
        first.write("first")
        // Each has no key for the record of the other, but sees that it is a true one.
        assertEquals(Status.LEFT_OUT, assertFailsWith<Refused> { second.settle() }.status)
        assertEquals(Status.LEFT_OUT, first.sync().status)
        val third = recovering("three")
        val view = third.look()
        assertEquals(Verdict.RECOVERY_CONFLICT, view.verdict)
        assertEquals(2, view.tips.size)
        val overruled = view.tips.single { "first" in third.inspect(view, it).texts }
        val device = third.recover(view, (view.tips - overruled).single())
        // Work on the other branch is not applied and can still be read.
        val report = device.sync()
        assertEquals(emptySet(), report.texts)
        assertEquals("first", (report.held.values.single() as Body.Change).content.decodeToString())
        assertEquals(1, recovering().look().tips.size)
        Bench.ran("two recoveries at once, settled by a third, $names")
    }

    /** A device whose record lost keeps nothing of its doubtful history when it uses the paper itself. */
    @Test
    fun aDeviceThatWasLeftOutUsesThePaper() = Bench.everywhere {
        val tablet = pair(laptop, fleet[2], "tablet")
        laptop.write("one")
        keepOnly(laptop)
        assertEquals(Status.LEFT_OUT, tablet.sync().status)
        val old = tablet.id
        keepOnly(tablet)
        assertNotEquals(old, tablet.id)
        assertEquals(setOf(tablet.id), tablet.sync().members.keys)
        tablet.write("two")
        assertEquals(setOf("one", "two"), tablet.sync().texts)
        assertEquals(Status.LEFT_OUT, laptop.sync().status)
        Bench.ran("left out device goes on with paper and new keys, $names")
    }
}
