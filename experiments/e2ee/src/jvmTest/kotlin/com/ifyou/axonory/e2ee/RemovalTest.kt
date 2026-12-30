package com.ifyou.axonory.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Members, and what happens after one of them is removed with the recovery secret. */
class RemovalTest {
    @Test
    fun threeDevicesReadEachOther() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val tablet = pair(phone, fleet[2], "tablet")
        val devices = listOf(laptop, phone, tablet)
        devices.forEachIndexed { index, device -> device.write("text $index") }
        for (device in devices) {
            val report = device.sync()
            assertEquals(Status.READY, report.status)
            assertEquals(setOf("text 0", "text 1", "text 2"), report.texts)
            assertEquals(3, report.members.size)
        }
        Bench.ran("three devices, $names")
    }

    /** The only thing that devices manage by themselves. Two admissions at once are no conflict. */
    @Test
    fun twoDevicesAdmitAtOnce() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val one = Identity.fresh(fleet[1], "one")
        val two = Identity.fresh(fleet[2], "two")
        phone.view.beforePublish = { laptop.admit(one.member) }
        phone.admit(two.member)
        for (device in listOf(laptop, phone)) {
            val report = device.sync()
            assertEquals(Status.READY, report.status)
            assertEquals(setOf(laptop.id, phone.id, one.id, two.id), report.members.keys)
        }
        Bench.ran("two admissions at once both count, $names")
    }

    @Test
    fun aRemovedDeviceReadsNothingNew() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val tablet = pair(laptop, fleet[2], "tablet")
        phone.write("before")
        val before = ids().toSet()
        keepOnly(laptop)
        laptop.write("after")
        val again = pair(laptop, fleet[2], "tablet")
        assertEquals(setOf("before", "after"), again.sync().texts)
        assertEquals(setOf(laptop.id, again.id), again.sync().members.keys)

        for (removed in listOf(phone, tablet)) {
            assertEquals(Status.LEFT_OUT, removed.sync().status)
            assertFailsWith<Refused> { removed.write("no") }
            // Whatever it tries with its keys: none of them opens anything new.
            val keys = removed.disk.state.keys
            assertFalse(laptop.sync().current!!.key in keys)
            for (id in ids() - before) {
                when (val envelope = envelope(id)!!) {
                    is Envelope.Object -> for (key in keys) assertNull(envelope.open(removed.crypto, EpochKey(envelope.epoch, key.secret)))

                    is Envelope.Recovery -> {
                        assertNull(envelope.key(removed.crypto, removed.identity.agreement))
                        for (key in keys) assertNull(envelope.open(removed.crypto, EpochKey(envelope.epoch, key.secret)))
                    }
                }
            }
        }
        // The old epoch stays readable to it. No scheme takes back a copy.
        assertTrue(
            before.map {
                envelope(it)
            }.any { it is Envelope.Object && it.open(phone.crypto, phone.disk.state.keys.single()) != null },
        )
        Bench.ran("removed devices open nothing new, $names")
    }

    /**
     * Reported against the first round: the storage confirms the upload of the removal and does not show it.
     * The removal must not count as done, and nothing may be written under the old key that the removed device has.
     */
    @Test
    fun aRemovalThatIsConfirmedButHiddenIsNotDone() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        laptop.view.swallow = true
        assertEquals(Status.UNCONFIRMED, assertFailsWith<Refused> { keepOnly(laptop) }.status)
        val pending = laptop.disk.state.pending!!
        // It is not mistaken for an accepted state, also not after a restart or a further pull.
        val hidden = laptop.view.hidden
        val restarted = restart(laptop).also { it.view.hidden = hidden }
        for (device in listOf(laptop, restarted)) {
            assertEquals(setOf(laptop.id, phone.id), device.sync().members.keys)
            assertEquals(pending, device.disk.state.pending)
            assertEquals(Status.UNCONFIRMED, assertFailsWith<Refused> { device.write("secret") }.status)
            assertEquals(Status.UNCONFIRMED, assertFailsWith<Refused> { device.settle() }.status)
        }
        assertEquals(1, records().size - 1)
        // As soon as the storage shows it, the same record counts. There is no second one.
        restarted.view.hidden = emptySet()
        assertTrue(restarted.settle())
        assertNull(restarted.disk.state.pending)
        assertEquals(setOf(laptop.id), restarted.sync().members.keys)
        assertEquals(2, records().size)
        restarted.write("secret")
        assertEquals(Status.LEFT_OUT, phone.sync().status)
        // Shown once and hidden later is a rollback.
        restarted.view.hidden = hidden
        assertEquals(Status.ROLLBACK, restarted.sync().status)
        Bench.ran("removal confirmed by the storage and hidden: not reported as done, nothing written, $names")
    }

    /** The same for the other kinds of statements. */
    @Test
    fun nothingCountsBeforeItWasReadBack() = Bench.everywhere {
        laptop.view.swallow = true
        assertEquals(Status.UNCONFIRMED, assertFailsWith<Refused> { laptop.write("note") }.status)
        laptop.view.swallow = false
        laptop.view.hidden = emptySet()
        assertTrue(laptop.settle())
        // An admission that is not shown gives the new device no key.
        val code = Host.show(laptop, 0)
        val guest = Guest(fleet[1], Identity.fresh(fleet[1], "phone"), code, channel(code)).also { it.request(1) }
        val host = Host(laptop, code, channel(code))
        laptop.view.swallow = true
        assertEquals(Status.UNCONFIRMED, assertFailsWith<Refused> { host.confirm(host.request(1).first, 1) }.status)
        assertEquals(1, server.ids(code.incarnation).size)
        assertFailsWith<Aborted> { guest.join(vault) }
        Bench.ran("change and admission confirmed and hidden: not reported as done, $names")
    }

    /**
     * Reported against the first round: after its removal a device signs two statements with one number.
     * Both are put aside, and they must not stop anybody else.
     */
    @Test
    fun twinsOfARemovedDeviceStopNobody() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        phone.write("honest")
        laptop.sync()
        val key = phone.disk.state.keys.single()
        val own = phone.disk.state.own!!
        keepOnly(laptop)
        val tablet = pair(laptop, fleet[2], "tablet")
        forge(phone.crypto, phone.identity, key, note(own.sequence + 1, own.digest, "one"))
        forge(phone.crypto, phone.identity, key, note(own.sequence + 1, own.digest, "two"))
        for (device in listOf(laptop, tablet, pair(laptop, fleet[1], "late"))) {
            val report = device.sync()
            assertEquals(Status.READY, report.status)
            assertEquals(setOf("honest"), report.texts)
            assertEquals(setOf("one", "two"), report.held.values.map { (it as Body.Change).content.decodeToString() }.toSet())
            device.write("goes on").also { server.objects.remove(incarnation to it) }
            device.disk.state = device.disk.state.copy(own = null, known = emptyMap(), expected = emptySet())
        }
        Bench.ran("twins of a removed device put aside, everybody goes on, $names")
    }

    /** Everything that somebody can do who has all keys of a removed device and may write to the storage. */
    @Test
    fun aRemovedDeviceCannotStopItsRemover() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        val first = phone.write("honest")
        val mine = laptop.write("mine")
        val key = phone.disk.state.keys.single()
        val own = phone.disk.state.own!!
        val thief = phone.identity
        val friend = Identity.fresh(phone.crypto, "friend")
        keepOnly(laptop)
        val tablet = pair(laptop, fleet[2], "tablet")
        val record = records().last()
        val texts = laptop.sync().texts
        val place = { id: String -> Place(secret.vault, incarnation, id) }
        val public = phone.crypto.agreementPublic(thief.agreement)
        val fresh = EpochKey.fresh()
        fun next(text: String, sequence: Long = own.sequence + 1, previous: Id = own.digest) = note(sequence, previous, text)
        val attacks = mapOf<String, () -> Unit>(
            "late change" to { forge(phone.crypto, thief, key, next("late")) },
            "gap" to { forge(phone.crypto, thief, key, next("gap", own.sequence + 7)) },
            "twin of a statement that counts" to { forge(phone.crypto, thief, key, next("twin", 1, NO_DIGEST)) },
            "admission of a friend" to {
                forge(phone.crypto, thief, key, Body.Admit(Trace(own.sequence + 1, own.digest, emptyList()), friend.member))
                forge(phone.crypto, friend, key, note(1, NO_DIGEST, "friend"))
            },
            "claims about the remover" to {
                val lie = Seen(laptop.id, 99, Id(randomBytes(32)))
                forge(phone.crypto, thief, key, note(own.sequence + 1, own.digest, "lie", listOf(lie)))
            },
            "in the name of the remover" to { forge(phone.crypto, thief, key, next("forged"), claimed = laptop.id) },
            "in the name of the recovery key" to { forge(phone.crypto, thief, key, next("forged"), claimed = NO_DEVICE) },
            "a removal inside an object" to {
                val body = Body.Recover(
                    records().first().let { envelope(it) as Envelope.Recovery }.digest,
                    emptyList(),
                    thief.member,
                    listOf(Seen(laptop.id, 0, NO_DIGEST)),
                    listOf(key),
                    fresh.commitment(phone.crypto),
                )
                forge(phone.crypto, thief, key, body)
                forge(phone.crypto, thief, key, body, claimed = NO_DEVICE)
                val id = alias()
                put(id, Envelope.sealRecovery(phone.crypto, place(id), fresh, thief.seed, public, public, body.bytes()))
            },
            "an old removal under a new name" to { put(alias(), bytes(record)) },
            "the removal with other slots" to {
                put(
                    alias(),
                    bytes(record).copyOf().also {
                        bytes(records().first()).copyInto(
                            it,
                            HEADER_SIZE,
                            HEADER_SIZE,
                            HEADER_SIZE + SLOTS_SIZE,
                        )
                    },
                )
            },
            "a statement of the remover again" to {
                put(alias(), bytes(mine))
                put(alias(), bytes(first))
            },
            "an unknown epoch" to { forge(phone.crypto, thief, fresh, next("other")) },
            "the current epoch with another key" to {
                forge(phone.crypto, thief, EpochKey(laptop.sync().current!!.key.id, randomBytes(32)), next("other"))
            },
            "junk" to { repeat(3) { put(alias(), randomBytes(it * 3000)) } },
        )
        val report = laptop.sync()
        for ((name, attack) in attacks) {
            attack()
            for (device in listOf(laptop, tablet)) {
                val now = device.sync()
                assertEquals(Status.READY, now.status, name)
                assertEquals(texts, now.texts, name)
                assertEquals(report.current!!.digest, now.current!!.digest, name)
                assertEquals(setOf(laptop.id, tablet.id), now.members.keys, name)
            }
        }
        assertTrue(laptop.sync().strange.isNotEmpty())
        laptop.write("goes on")
        // The same for a device that sees all of it at once, and for the paper.
        assertEquals(texts + "goes on", pair(tablet, fleet[1], "late").sync().texts)
        assertEquals(Verdict.TRUSTED, recovering().look().verdict)
        assertEquals(texts + "goes on", recovering().recover().sync().texts)
        Bench.ran("${attacks.size} attacks with the keys of a removed device stop nobody, $names")
    }

    /** Before its removal it is a member. It can write nonsense and stop the others, but not remove anybody. */
    @Test
    fun anActiveThiefIsRemovedWithPaper() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        phone.write("honest")
        laptop.sync()
        val key = phone.disk.state.keys.single()
        val own = phone.disk.state.own!!
        val lie = Seen(laptop.id, 99, Id(randomBytes(32)))
        val attacks = mapOf<Status, () -> Unit>(
            Status.EQUIVOCATION to {
                forge(phone.crypto, phone.identity, key, note(1, NO_DIGEST, "other past"))
            },
            Status.HISTORY_INCOMPLETE to {
                forge(phone.crypto, phone.identity, key, note(own.sequence + 1, own.digest, "lie", listOf(lie)))
            },
        )
        val snapshot = server.objects.toMap()
        val state = laptop.disk.state
        for ((status, attack) in attacks) {
            server.objects.clear()
            server.objects.putAll(snapshot)
            val device = restart(laptop, Disk(state))
            attack()
            assertEquals(status, device.sync().status)
            assertFailsWith<Refused> { device.write("no") }
            // The person has to see what is wrong and accept it.
            assertEquals(status, assertFailsWith<Refused> { keepOnly(device) }.status)
            keepOnly(device, status)
            assertEquals(Status.READY, device.sync().status)
            // What the laptop had accepted before stays, whatever the thief has signed since then.
            assertTrue("honest" in device.sync().texts)
            assertFalse("other past" in device.sync().texts)
            assertEquals(Status.LEFT_OUT, restart(phone).sync().status)
        }
        Bench.ran("a member that stops the others is removed with paper, $names")
    }

    /** Honest work that nobody had seen before the removal. It is not applied and not lost. */
    @Test
    fun lateHonestWorkIsKeptAside() = Bench.everywhere {
        val tablet = pair(laptop, fleet[2], "tablet")
        tablet.view.beforePublish = { keepOnly(laptop) }
        assertEquals(Status.LEFT_OUT, assertFailsWith<Refused> { tablet.write("late") }.status)
        val report = laptop.sync()
        assertEquals(Status.READY, report.status)
        assertEquals(emptySet(), report.texts)
        assertEquals("late", (report.held.values.single() as Body.Change).content.decodeToString())
        // The tablet is paired again with new keys and writes it once more.
        val again = pair(laptop, fleet[2], "tablet")
        again.write("late")
        assertEquals(setOf("late"), laptop.sync().texts)
        // LIMIT: it was sealed under the old key, which every removed device has.
        Bench.ran("late honest change kept aside and written again, $names")
    }

    @Test
    fun aRemovedDeviceDoesNotComeBackUnderItsOldKey() = Bench.everywhere {
        val phone = pair(laptop, fleet[1], "phone")
        keepOnly(laptop)
        laptop.admit(phone.identity.member)
        assertEquals(setOf(laptop.id), laptop.sync().members.keys)
        Bench.ran("old identity not admitted again, $names")
    }

    /** AES-GCM does not commit to its key, so a record names it a second time. */
    @Test
    fun aRecordNamesItsKey() = Bench.everywhere {
        val key = EpochKey.fresh()
        fun record(commitment: Id): Status {
            val id = alias()
            val body = Body.Recover(
                records().map {
                    envelope(it) as Envelope.Recovery
                }.single().digest,
                emptyList(),
                laptop.identity.member,
                emptyList(),
                listOf(laptop.sync().current!!.key),
                commitment,
            )
            val device = fleet[1].agreementPublic(laptop.identity.agreement)
            val place = Place(secret.vault, incarnation, id)
            put(id, Envelope.sealRecovery(fleet[1], place, key, secret.seed, device, secret.agreementPublic.bytes, body.bytes()))
            val copy = restart(laptop).sync()
            server.objects.remove(incarnation to id)
            return copy.status
        }
        assertEquals(Status.LEFT_OUT, record(NO_DIGEST))
        assertEquals(Status.READY, record(key.commitment(fleet[1])))
        Bench.ran("record with a wrong key commitment not accepted, $names")
    }

    /** Someone with the storage knows no secret, but may know a public key. */
    @Test
    fun aKeyOfTheOperatorIsNeverUsed() = Bench.everywhere {
        val operator = RecoverySecret(fleet[1], randomBytes(32))
        val key = EpochKey.fresh()
        val body = Body.Genesis(Id(randomBytes(16)), Identity.fresh(fleet[1], "operator").member, key.commitment(fleet[1]))
        val id = alias()
        val victim = fleet[1].agreementPublic(laptop.identity.agreement)
        val place = Place(secret.vault, incarnation, id)
        put(id, Envelope.sealRecovery(fleet[1], place, key, operator.seed, victim, secret.agreementPublic.bytes, body.bytes()))
        assertEquals(Status.READY, laptop.sync().status)
        assertEquals(setOf(id), laptop.sync().strange)
        assertFalse(key in laptop.disk.state.keys)
        assertEquals(Verdict.TRUSTED, recovering().look().verdict)
        // Without the true genesis nothing is trusted at all.
        server.objects.keys.filter { it.second != id }.forEach(server.objects::remove)
        assertEquals(Verdict.NO_ANCHOR, recovering().look().verdict)
        Bench.ran("genesis of the operator refused before it was opened, $names")
    }
}
