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
        laptop.rotate()
        phone.write("two")
        val recovering = recovering()
        val resolution = recovering.look()
        assertEquals(Verdict.TRUSTED, resolution.verdict)
        val head = resolution.membership!!.head
        assertEquals(setOf("one", "two"), recovering.inspect(resolution, head).texts)
        val fresh = recovering.recover(resolution, head, resolution.membership.active)
        assertTrue(fresh.settle())
        fresh.write("three")
        val report = fresh.sync()
        assertEquals(setOf("one", "two", "three"), report.texts)
        assertEquals(setOf(fresh.id), report.membership!!.active)
        // The devices that were left out notice it and cannot read on.
        assertEquals(Status.LOCKED_OUT, phone.sync().status)
        // Paper still works after a recovery.
        assertEquals(Verdict.TRUSTED, recovering().look().verdict)
        Bench.ran("recovery from the secret alone, $suite, ${fleet.map { it.name }}")
    }

    @Test
    fun aWrongSecretFindsNothing() = Bench.everywhere {
        val wrong = paper.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        val other = RecoverySecret(fleet[2], wrong)
        assertNotEquals(incarnation, other.incarnation)
        assertEquals(Verdict.NO_ANCHOR, vault.Recovering(fleet[2], other, "x").look().verdict)
        // Even if somebody points it at the right objects.
        val transport = Hostile(server, vault.binding(secret.vault, secret.incarnation))
        assertEquals(Verdict.NO_ANCHOR, vault.Recovering(fleet[2], other, "x", transport).look().verdict)
        Bench.ran("wrong recovery secret, $suite")
    }

    @Test
    fun aThiefHasRevokedTheOwner() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        laptop.write("mine")
        phone.revoke(laptop.id)
        phone.write("thief")
        assertEquals(Status.LOCKED_OUT, laptop.sync().status)
        val recovering = recovering()
        val resolution = recovering.look()
        // The owner goes back to the record before the revocation.
        val head = resolution.path[resolution.path.size - 2]
        val fresh = recovering.recover(resolution, head, setOf(phone.id)).also { assertTrue(it.settle()) }
        fresh.write("back")
        val report = laptop.sync()
        assertEquals(Status.READY, report.status)
        assertEquals(setOf("mine", "back"), report.texts)
        assertEquals(listOf(Refusal.OVERRULED_BRANCH), report.quarantine.filterKeys { it !in report.resolution!!.all }.values.toList())
        assertTrue(phone.sync().status != Status.READY)
        assertFailsWith<Refused> { phone.write("more") }
        Bench.ran("owner regains control from a thief who revoked it, $suite")
    }

    /**
     * The known limit: with paper alone nobody can tell that the storage shows an old state.
     * What follows is worse than old notes. The storage has hidden a revocation, and recovery gives the thief the new key.
     */
    @Test
    fun anOldStateIsAcceptedAndRevivesARevokedDevice() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        laptop.write("old")
        val before = ids().toSet()
        laptop.revoke(phone.id)
        laptop.write("new")
        val hidden = ids().toSet() - before

        val recovering = recovering()
        recovering.transport.hidden = hidden
        val resolution = recovering.look()
        assertEquals(Verdict.TRUSTED, resolution.verdict, "No sign of the cut")
        val head = resolution.membership!!.head
        assertEquals(setOf("old"), recovering.inspect(resolution, head).texts)
        assertTrue(phone.id in resolution.membership.active)

        // The user keeps the devices that the screen shows.
        val fresh = recovering.recover(resolution, head).also { assertTrue(it.settle()) }
        fresh.write("after recovery")
        phone.view.hidden = hidden
        assertTrue("after recovery" in phone.sync().texts, "The thief reads what comes after")
        // Only a device that remembers can say so.
        assertEquals(Status.OVERRULED, laptop.sync().status)
        Bench.ran("LIMIT cold recovery accepts a rolled back state and revives a revoked device, $suite")
    }

    /** The simple rule against it: recovery keeps nobody, and every other device pairs again. */
    @Test
    fun recoveryThatKeepsNobodyRevivesNobody() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        laptop.write("old")
        val before = ids().toSet()
        laptop.revoke(phone.id)
        val hidden = ids().toSet() - before
        val recovering = recovering()
        recovering.transport.hidden = hidden
        val resolution = recovering.look()
        val fresh = recovering.recover(resolution, resolution.membership!!.head, resolution.membership.active)
        assertTrue(fresh.settle())
        fresh.write("after recovery")
        phone.view.hidden = hidden
        assertEquals(Status.LOCKED_OUT, phone.sync().status)
        // Old notes are still old: this closes the access and not the rollback.
        assertEquals(setOf("old", "after recovery"), fresh.sync().texts)
        // As soon as the storage shows the rest, the new device sees a rival branch and what was on it.
        fresh.view.hidden = emptySet()
        assertEquals(Status.LOCKED_OUT, fresh.sync().status)
        val again = recovering("third")
        val full = again.look()
        assertEquals(2, full.tips.size)
        Bench.ran("recovery that keeps no other device, $suite")
    }

    @Test
    fun twoRecoveriesAtOnce() = Bench.everywhere {
        val one = recovering("one")
        val two = recovering("two")
        val view = one.look()
        val same = two.look()
        val first = one.recover(view, view.membership!!.head)
        val second = two.recover(same, same.membership!!.head)
        assertTrue(first.settle())
        // Each new device has no slot in the record of the other and cannot tell what has happened.
        assertEquals(Status.LOCKED_OUT, assertFailsWith<Refused> { second.settle() }.status)
        assertEquals(Verdict.RECOVERY_CONFLICT, recovering().look().verdict)
        // The laptop has a slot in both.
        assertEquals(Status.RECOVERY_CONFLICT, laptop.sync().status)
        Bench.ran("two recoveries on different branches end the incarnation, $suite")
    }
}
