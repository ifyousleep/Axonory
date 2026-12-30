package com.ifyou.axonory.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Genesis, admission, revocation and new epochs, with members on different libraries. */
class ControlTest {
    @Test
    fun threeDevicesReadEachOther() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val tablet = pair(phone, fleet[2], "tablet")
        val devices = listOf(laptop, phone, tablet)
        devices.forEachIndexed { index, device -> device.write("text $index") }
        val texts = setOf("text 0", "text 1", "text 2")
        for (device in devices) {
            val report = device.sync()
            assertEquals(Status.READY, report.status)
            assertEquals(texts, report.texts)
            assertEquals(3, report.membership!!.active.size)
        }
        Bench.ran("three devices, $suite, ${fleet.map { it.name }}")
    }

    @Test
    fun aRevokedDeviceReadsNothingNew() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val tablet = pair(laptop, fleet[2], "tablet")
        phone.write("before")
        val stolen = phone.disk.copy()
        laptop.revoke(phone.id)
        laptop.write("after")
        assertEquals(setOf("before", "after"), tablet.sync().texts)

        val thief = restart(phone, stolen)
        val report = thief.sync()
        assertEquals(Status.LOCKED_OUT, report.status)
        // Whatever the thief tries with its keys: none of them opens the new control record or the new note.
        val envelopes = server.objects.filterKeys { it.first == incarnation }
            .map { (key, bytes) -> Envelope.parse(Place(secret.vault, incarnation, key.second), bytes) }
        val opened = Chain.open(
            phone.crypto,
            envelopes.filter {
                it.form == Form.CONTROL
            },
            stolen.state.identity.agreement,
            stolen.state.keys,
        )
        val keys = opened.map { it.key }.toSet() + stolen.state.keys
        assertFalse(laptop.sync().membership!!.epoch in keys)
        val current = envelopes.filter { it.epoch == laptop.disk.state.let { _ -> laptop.sync().membership!!.epoch.id } }
        assertEquals(2, current.size)
        for (envelope in current) for (key in keys) assertEquals(null, envelope.open(phone.crypto, key))
        // The old epoch stays readable to it. No scheme takes back a copy.
        assertTrue(envelopes.any { envelope -> envelope.form == Form.OBJECT && keys.any { envelope.open(phone.crypto, it) != null } })
        Bench.ran("revocation, $suite, ${fleet.map { it.name }}")
    }

    @Test
    fun whatARevokedDeviceWritesIsQuarantined() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        phone.write("seen")
        val thief = restart(phone)
        thief.view.beforePublish = { laptop.revoke(phone.id) }
        // The upload arrives after the revocation, written by a device that did not know of it.
        assertFailsWith<Refused> { thief.write("late") }
        val report = laptop.sync()
        assertEquals(Status.READY, report.status)
        assertEquals(setOf("seen"), report.texts)
        assertEquals(listOf(Refusal.AFTER_CUTOFF), report.quarantine.values.toList())
        // The vault is not blocked by it.
        laptop.write("next")
        Bench.ran("late change of a revoked device quarantined, $suite")
    }

    @Test
    fun aDeviceThatWasAwayForSeveralEpochsCatchesUp() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        repeat(4) {
            laptop.rotate()
            laptop.write("epoch $it")
        }
        // Only the slot of the newest record is readable: the older ones have lost theirs.
        val newest = ids().last { id ->
            Envelope.parse(Place(secret.vault, incarnation, id), server.objects.getValue(incarnation to id)).form ==
                Form.CONTROL
        }
        val opened = server.objects.filterKeys { it.second == newest }.map { (key, bytes) ->
            Envelope.parse(Place(secret.vault, incarnation, key.second), bytes)
        }
        assertEquals(1, opened.single().candidates(phone.crypto, phone.disk.state.identity.agreement).size)
        val report = phone.sync()
        assertEquals(Status.READY, report.status)
        assertEquals((0..3).map { "epoch $it" }.toSet(), report.texts)
        assertEquals(5, report.membership!!.keys.size)
        Bench.ran("catching up over four epochs, $suite")
    }

    /** The proposal: one readable slot is enough, because each new epoch hands over the key before it. */
    @Test
    fun oneSlotOpensTheWholeChain() = Bench.everywhere {
        repeat(3) { laptop.rotate() }
        val envelopes = ids().map { Envelope.parse(Place(secret.vault, incarnation, it), server.objects.getValue(incarnation to it)) }
        val last = envelopes.last().candidates(fleet[1], RecoverySecret(fleet[1], paper).agreement).single()
        val opened = Chain.open(fleet[1], envelopes, fleet[1].agreementSecret(), listOf(last))
        assertEquals(4, opened.map { it.envelope }.toSet().size)
        Bench.ran("whole chain from the newest key, $suite")
    }

    @Test
    fun twoDevicesManageAtOnce() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val tablet = pair(laptop, fleet[2], "tablet")
        phone.view.beforePublish = { laptop.rotate() }
        assertEquals(Status.CONTROL_FORK, assertFailsWith<Refused> { phone.rotate() }.status)
        for (device in listOf(laptop, phone, tablet)) {
            assertEquals(Status.CONTROL_FORK, device.sync().status)
            assertFailsWith<Refused> { device.write("no") }
        }
        // Nobody guesses a winner. The recovery key decides, and everybody follows.
        val recovering = recovering()
        val resolution = recovering.look()
        assertEquals(Verdict.FORK, resolution.verdict)
        assertEquals(2, resolution.tips.size)
        val chosen = laptop.disk.state.accepted!!
        assertTrue(chosen in resolution.tips)
        val fresh = recovering.recover(resolution, chosen).also { assertTrue(it.settle()) }
        fresh.write("again")
        assertEquals(setOf("again"), laptop.sync().texts)
        assertEquals(setOf("again"), tablet.sync().texts)
        assertEquals(Status.READY, phone.sync().status)
        Bench.ran("concurrent rotation freezes, recovery settles, $suite")
    }

    /** The view depends on the order of arrival. This is a property of the proposal and an open question. */
    @Test
    fun aLateSiblingOfARevokedDeviceFreezesOnlyThoseWhoDidNotKnow() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val tablet = pair(laptop, fleet[2], "tablet")
        val thief = restart(phone)
        thief.view.beforePublish = { laptop.revoke(phone.id) }
        assertFailsWith<Refused> { thief.rotate() }
        // The laptop had accepted the revocation before, so the rival is only put aside.
        assertEquals(Status.READY, laptop.sync().status)
        laptop.write("goes on")
        // The tablet sees both for the first time and cannot know.
        assertEquals(Status.CONTROL_FORK, tablet.sync().status)
        Bench.ran("sibling of a revoked device: first witness goes on, late one freezes, $suite")
    }

    /**
     * The proposal wants to put such a sibling aside as well. It cannot: the record has no slot for the laptop, so the laptop
     * cannot read who has made it. A thief stops the owner's devices until somebody uses the recovery key.
     */
    @Test
    fun aRevokedDeviceCanStillLockOutItsRevoker() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val thief = restart(phone)
        thief.view.beforePublish = { laptop.revoke(phone.id) }
        assertFailsWith<Refused> { thief.revoke(laptop.id) }
        assertEquals(Status.LOCKED_OUT, laptop.sync().status)
        assertFailsWith<Refused> { laptop.write("no") }
        val recovering = recovering()
        val resolution = recovering.look()
        assertEquals(Verdict.FORK, resolution.verdict)
        val fresh = recovering.recover(resolution, laptop.disk.state.accepted!!).also { assertTrue(it.settle()) }
        fresh.write("back")
        // The recover record holds the keys of both branches. Now the laptop can read the rival and see that it is settled.
        assertEquals(Status.READY, laptop.sync().status)
        assertEquals(setOf("back"), laptop.sync().texts)
        Bench.ran("rival revocation locks out its revoker until recovery, $suite")
    }

    @Test
    fun aDeviceWithoutTheRightCannotManage() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        laptop.revoke(phone.id)
        val membership = laptop.sync().membership!!
        val stranger = Identity.fresh(fleet[1], "stranger")
        // All of them have the current key and correct encryption. Only the author or the content is wrong.
        val key = EpochKey.fresh()
        val good = Start(membership.epoch, key.commitment(fleet[1]))
        val trace = Trace(1, NO_DIGEST, emptyList())
        val own = laptop.disk.state.identity
        val next = Trace(laptop.disk.state.own!!.sequence + 1, laptop.disk.state.own!!.digest, emptyList())
        // This one signs with another key and names the owner as the author.
        val forger = Identity(stranger.seed, own.agreement, own.member)
        val attempts = listOf(
            Triple(forger, key, Body.Rotate(next, good)),
            Triple(stranger, key, Body.Rotate(trace, good)),
            Triple(phone.disk.state.identity, key, Body.Rotate(trace, good)),
            Triple(own, key, Body.Rotate(next, Start(EpochKey(membership.epoch.id, randomBytes(32)), good.commitment))),
            Triple(own, key, Body.Rotate(next, Start(membership.epoch, NO_DIGEST))),
            Triple(own, key, Body.Revoke(next, Seen(own.id, 0, NO_DIGEST), good)),
            Triple(own, key, Body.Revoke(next, Seen(stranger.id, 0, NO_DIGEST), good)),
            Triple(own, membership.epoch, Body.Admit(next, phone.disk.state.identity.member)),
        )
        val snapshot = server.objects.toMap()
        fun head(author: Identity, sealing: EpochKey, body: Body): Id {
            val place = Place(secret.vault, incarnation, alias())
            val recipients = listOf(own.member.agreement.bytes)
            val draft = Draft(author.id, membership.head, body.bytes())
            put(place.id, Envelope.seal(fleet[1], suite, place, sealing, author.seed, draft, recipients))
            val head = laptop.sync().membership!!.head
            server.objects.clear()
            server.objects.putAll(snapshot)
            // The history of what was seen contains the rejected object, so begin again from before.
            laptop.disk.state = laptop.disk.state.copy(
                known = snapshot.keys.filter { it.first == incarnation }
                    .associate { it.second to Id(sha256(snapshot.getValue(it))) },
            )
            return head
        }
        for ((author, sealing, body) in attempts) assertEquals(membership.head, head(author, sealing, body), body::class.simpleName)
        // The same way with the right author and content does move the head.
        assertNotEquals(membership.head, head(own, key, Body.Rotate(next, good)))
        Bench.ran("${attempts.size} control records without right or with a wrong key change ignored, $suite")
    }

    /** Someone with the storage knows no secret, but may know a public key. */
    @Test
    fun aKeyOfTheOperatorIsNeverUsed() = Bench.everywhere {
        val operator = RecoverySecret(fleet[1], randomBytes(32))
        val identity = Identity.fresh(fleet[1], "operator")
        val key = EpochKey.fresh()
        val body = Body.Genesis(
            Id(randomBytes(16)),
            operator.signingPublic,
            operator.agreementPublic,
            identity.member,
            key.commitment(fleet[1]),
        )
        val place = Place(secret.vault, incarnation, alias())
        val victims = listOf(laptop.disk.state.identity.member.agreement.bytes, secret.agreementPublic.bytes)
        put(place.id, Envelope.seal(fleet[1], suite, place, key, operator.seed, Draft(NO_DEVICE, NO_DIGEST, body.bytes()), victims))
        val before = laptop.sync()
        assertEquals(Status.READY, before.status)
        assertNotEquals(key, before.membership!!.epoch)
        assertFalse(key in laptop.disk.state.keys)
        val seen = recovering().look()
        assertEquals(Verdict.TRUSTED, seen.verdict)
        assertEquals(before.membership!!.head, seen.membership!!.head)
        // Without the true genesis nothing is trusted at all.
        server.objects.keys.filter { it.second != place.id }.forEach(server.objects::remove)
        assertEquals(Verdict.NO_ANCHOR, recovering().look().verdict)
        Bench.ran("genesis and slot of the operator opened and not trusted, $suite")
    }

    @Test
    fun aChangedSlotStopsTheRecord() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        laptop.view.beforePublish = {}
        val name = laptop.rotate()
        val bytes = server.objects.getValue(incarnation to name)
        // The operator puts slots with its own key into the record. It knows the public key of the phone.
        val context = joined(
            "slot",
            bytes.copyOf(HEADER_SIZE),
            secret.vault.encodeToByteArray(),
            incarnation.encodeToByteArray(),
            name.encodeToByteArray(),
            ByteArray(0),
        )
        val slot = fleet[1].hpkeSeal(phone.disk.state.identity.member.agreement.bytes, context, randomBytes(32))
        val changed = bytes.copyOf()
        repeat(SLOTS) { slot.copyInto(changed, HEADER_SIZE + it * SLOT_SIZE) }
        put(name, changed)
        val report = phone.sync()
        assertEquals(Status.LOCKED_OUT, report.status)
        assertFailsWith<Refused> { phone.write("no") }
        put(name, bytes)
        assertEquals(Status.READY, phone.sync().status)
        Bench.ran("replaced key slots refused, $suite")
    }
}
