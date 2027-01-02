package com.ifyou.axonory

import com.ifyou.axonory.SyncKeyRing.Held
import com.ifyou.axonory.SyncKeyRing.Kept
import com.ifyou.axonory.crypto.BlobHeader
import com.ifyou.axonory.crypto.EnvelopeHeader
import com.ifyou.axonory.crypto.FoundObject
import com.ifyou.axonory.crypto.OpenedObject
import com.ifyou.axonory.crypto.RecoveryKey
import com.ifyou.axonory.crypto.SyncCipher
import com.ifyou.axonory.crypto.SyncCryptoException
import com.ifyou.axonory.crypto.SyncFormat
import com.ifyou.axonory.crypto.SyncHeader
import com.ifyou.axonory.crypto.SyncRefusal
import com.ifyou.axonory.crypto.UnlockedVault
import com.ifyou.axonory.crypto.VaultKey
import com.ifyou.axonory.crypto.WrapCheck
import com.ifyou.axonory.crypto.WrapSelection
import com.ifyou.axonory.crypto.WrappedKeys
import com.ifyou.axonory.drive.DriveRoundTripResult
import com.ifyou.axonory.drive.DriveRoundTripStatus
import com.ifyou.axonory.drive.STAGE2_TEST_VAULT
import com.ifyou.axonory.drive.Stage2Cloud
import com.ifyou.axonory.drive.Stage2File
import com.ifyou.axonory.drive.Stage2Snapshot
import com.ifyou.axonory.drive.decodeStage1TestNote
import com.ifyou.axonory.drive.encodeStage1TestNote
import com.ifyou.axonory.sync.Publication
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncObject
import com.ifyou.axonory.sync.TransportException

/** Ends an operation with a code for the person. */
private class Stage2Stop(val code: String, val dropsPending: Boolean = false) : Exception(code)

private fun stop(code: String): Nothing = throw Stage2Stop(code)

private fun SyncCryptoException.code() = when (refusal) {
    SyncRefusal.LIBRARY -> "crypto_failed"
    SyncRefusal.TOO_LARGE -> "LIMIT"
    else -> "corrupted_object"
}

internal sealed interface Stage2Move {
    /** Keep these bytes before they are uploaded. */
    class Seal(val incarnation: String, val objectId: String, val bytes: ByteArray) : Stage2Move

    /** Upload the pending bytes as they are, or confirm that they already arrived. */
    class Publish(val confirmed: () -> Unit = {}) : Stage2Move

    /** The pending object will never be needed. */
    data object Drop : Stage2Move

    class Done(val code: String, val dropsPending: Boolean = false) : Stage2Move
}

/** Opens a connection for one step. */
internal typealias Stage2Run = ((Stage2Cloud) -> DriveStepResult<Stage2Snapshot>) -> DriveStepResult<Stage2Snapshot>

/**
 * One operation on the encrypted synthetic store. It looks at the cloud, makes one move and looks again, so after any
 * interruption the same operation with the same recovery key goes on from what it finds. Every upload was persisted first.
 */
internal abstract class Stage2Operation(account: String, private val ring: SyncKeyRing, private val withCloud: Stage2Run) :
    DriveStep<Stage2Snapshot> {
    protected val keys = ring.session(account)
    protected val cipher = SyncCipher(ring.primitives)

    /** A listing may lag behind an upload that was read back. Without these the store would look empty once more. */
    private val confirmed = mutableListOf<SyncObject>()

    protected abstract fun decide(cloud: Stage2Cloud, pending: Publication?): Stage2Move

    final override fun run(snapshot: Stage2Snapshot): DriveStepResult<Stage2Snapshot> = try {
        withCloud { cloud -> move(snapshot, cloud) }
    } catch (stop: Stage2Stop) {
        end(if (stop.dropsPending) snapshot.with(null) else snapshot, stop.code, DriveRoundTripStatus.FAILED)
    } catch (error: SyncCryptoException) {
        end(snapshot, error.code(), DriveRoundTripStatus.FAILED)
    } catch (error: TransportException) {
        val refused = error.failure == SyncFailure.AUTHORIZATION
        end(snapshot, error.failure.name, if (refused) DriveRoundTripStatus.AUTHORIZATION else DriveRoundTripStatus.FAILED)
    }

    private fun end(snapshot: Stage2Snapshot, code: String, status: DriveRoundTripStatus) =
        DriveStepResult(snapshot, DriveRoundTripResult(status, code))

    private fun move(snapshot: Stage2Snapshot, cloud: Stage2Cloud): DriveStepResult<Stage2Snapshot> {
        val pending = snapshot.pendingPublication
        return when (val move = decide(cloud, pending)) {
            is Stage2Move.Done -> end(if (move.dropsPending) snapshot.with(null) else snapshot, move.code, DriveRoundTripStatus.OK)

            is Stage2Move.Seal -> {
                check(pending == null)
                goOn(snapshot.with(cloud.prepare(move.incarnation, move.objectId, move.bytes)), commitOnTimeout = false)
            }

            is Stage2Move.Publish -> {
                val publication = checkNotNull(pending)
                cloud.publish(publication)
                confirmed += publication.item
                move.confirmed()
                goOn(snapshot.with(null))
            }

            is Stage2Move.Drop -> goOn(snapshot.with(null))
        }
    }

    private fun goOn(snapshot: Stage2Snapshot, commitOnTimeout: Boolean = true) = DriveStepResult(
        snapshot,
        DriveRoundTripResult(DriveRoundTripStatus.OK, ""),
        next = this,
        persistOnly = true,
        commitOnTimeout = commitOnTimeout,
    )

    /** An opaque name that says nothing about what it stands for. */
    @OptIn(ExperimentalStdlibApi::class)
    protected fun newId(): String =
        "o_" + (ring.primitives.randomBytes(ID_BYTES)?.takeIf { it.size == ID_BYTES } ?: stop("crypto_failed")).toHexString()

    protected fun newVaultKey() = VaultKey.generate(ring.primitives)

    protected fun incarnations(files: List<Stage2File>): Set<String> =
        files.map(Stage2File::incarnation).toSet() + confirmed.map { it.binding.incarnation }

    protected fun objects(cloud: Stage2Cloud, incarnation: String): List<FoundObject> =
        (cloud.pull(incarnation) + confirmed.filter { it.binding.incarnation == incarnation })
            .distinctBy(SyncObject::id)
            .map { FoundObject(it.id, it.bytes()) }

    protected fun wraps(objects: List<FoundObject>, incarnation: String) = WrappedKeys.among(objects, STAGE2_TEST_VAULT, incarnation)

    protected fun held(): Map<String, UnlockedVault> = when (val held = keys.held()) {
        is Held.Keys -> held.vaults
        Held.Locked -> stop("device_locked")
        Held.Forgotten -> stop("signed_out")
    }

    protected fun Kept.orStop(): Kept = if (this == Kept.FORGOTTEN) stop("signed_out") else this

    /** The pending object as a wrap that this recovery key opens, or null. */
    protected fun Publication.wrapFor(recovery: RecoveryKey): UnlockedVault? = try {
        val incarnation = item.binding.incarnation
        val selection = wraps(listOf(FoundObject(item.id, item.bytes())), incarnation).select(cipher, recovery)
        (selection as? WrapSelection.Opened)?.vault
    } catch (_: SyncCryptoException) {
        null
    }

    /** The pending object as a note under one of the [vaults], or null. */
    protected fun Publication.contentFor(vaults: Collection<UnlockedVault>): OpenedObject? {
        val vault = vaults.firstOrNull { it.incarnation == item.binding.incarnation } ?: return null
        return try {
            open(vault, FoundObject(item.id, item.bytes()))
        } catch (_: SyncCryptoException) {
            null
        }
    }

    protected fun Publication.isWrap() = isWrap(FoundObject(item.id, item.bytes()))

    /** An unsent note goes first. One that no key here opens can never be sent, so the person hears of it once. */
    protected fun settle(pending: Publication, vaults: Collection<UnlockedVault>): Stage2Move = when {
        pending.isWrap() -> Stage2Move.Drop
        pending.contentFor(vaults) != null -> Stage2Move.Publish()
        else -> throw Stage2Stop("pending_stale", dropsPending = true)
    }

    protected fun open(vault: UnlockedVault, found: FoundObject): OpenedObject =
        cipher.open(vault.key, STAGE2_TEST_VAULT, vault.incarnation, found.objectId, found.bytes)

    /** Every note and attachment. One that does not open stops everything that wanted to act on all of them. */
    protected fun contents(vault: UnlockedVault, objects: List<FoundObject>): List<OpenedObject> =
        objects.filterNot(::isWrap).map { open(vault, it) }

    private fun isWrap(found: FoundObject): Boolean = WrappedKeys.looksWrapped(found.bytes)

    protected class Store(val vault: UnlockedVault, val objects: List<FoundObject>)

    /** The only store there is, if this device may go on with the key that it holds. */
    protected fun current(cloud: Stage2Cloud): Store {
        val incarnation = only(incarnations(cloud.files()))
        val vault = held()[incarnation] ?: stop("key_needed")
        val objects = objects(cloud, incarnation)
        requireCurrent(wraps(objects, incarnation), vault)
        return Store(vault, objects)
    }

    protected fun requireCurrent(wraps: WrappedKeys, vault: UnlockedVault) = when (wraps.check(vault)) {
        WrapCheck.CURRENT -> Unit
        WrapCheck.RECOVERY_KEY_NEEDED -> stop("key_needed")
        WrapCheck.NO_WRAPS, WrapCheck.CHANGED, WrapCheck.INCOMPLETE -> stop("store_damaged")
    }

    protected fun only(incarnations: Set<String>): String = when (incarnations.size) {
        0 -> stop("no_store")
        1 -> incarnations.single()
        else -> stop("several_stores")
    }

    protected fun opened(selection: WrapSelection): WrapSelection.Opened = when (selection) {
        is WrapSelection.Opened -> selection
        WrapSelection.NoWraps -> stop("store_damaged")
        WrapSelection.CannotOpen -> stop("key_refused")
        WrapSelection.Ambiguous -> stop("key_conflict")
    }

    /** The highest generation has just opened, so the wraps of older ones are of no use but to an old recovery key. */
    protected fun deleteLeftovers(cloud: Stage2Cloud, files: List<Stage2File>, incarnation: String, leftovers: Set<String>): Boolean {
        if (leftovers.isEmpty()) return true
        return try {
            cloud.delete(files.filter { it.incarnation == incarnation && it.objectId in leftovers })
            true
        } catch (error: TransportException) {
            if (error.failure == SyncFailure.AUTHORIZATION) throw error
            false
        }
    }

    /** An incarnation has one vault key for good. Another one may not take the place of the key that opens the notes. */
    protected fun requireSameKey(vault: UnlockedVault) {
        if (held()[vault.incarnation]?.key?.sameAs(vault.key) == false) stop("key_conflict")
    }

    protected fun ready(cloud: Stage2Cloud, files: List<Stage2File>, selection: WrapSelection.Opened): Stage2Move {
        requireSameKey(selection.vault)
        val kept = keys.replaceAll(listOf(selection.vault)).orStop()
        if (!deleteLeftovers(cloud, files, selection.vault.incarnation, selection.leftovers)) return Stage2Move.Done("old_key_left")
        return Stage2Move.Done(if (kept == Kept.CACHED) "key_ready:cached" else "key_ready:memory")
    }

    private companion object {
        const val ID_BYTES = 16
    }
}

/** The first wrapped key. Two devices that create at the same time give two stores, and then neither goes on by itself. */
internal class CreateStore(account: String, ring: SyncKeyRing, run: Stage2Run, private val recovery: RecoveryKey) :
    Stage2Operation(account, ring, run) {
    override fun decide(cloud: Stage2Cloud, pending: Publication?): Stage2Move {
        val files = cloud.files()
        val found = incarnations(files)
        if (pending != null) {
            val mine = pending.wrapFor(recovery)
            if (mine != null && (found - mine.incarnation).isEmpty()) return Stage2Move.Publish()
            // Without a store nothing else can be waiting. With one, its notes are not for this operation to judge.
            if (found.isEmpty()) return Stage2Move.Drop
        }
        if (found.isEmpty()) {
            val incarnation = newId()
            val id = newId()
            return Stage2Move.Seal(
                incarnation,
                id,
                cipher.wrap(newVaultKey(), recovery, STAGE2_TEST_VAULT, incarnation, id, FIRST_GENERATION),
            )
        }
        val incarnation = only(found)
        return when (val selection = wraps(objects(cloud, incarnation), incarnation).select(cipher, recovery)) {
            is WrapSelection.Opened -> ready(cloud, files, selection)
            else -> stop("key_exists")
        }
    }
}

internal class Unlock(account: String, ring: SyncKeyRing, run: Stage2Run, private val recovery: RecoveryKey) :
    Stage2Operation(account, ring, run) {
    override fun decide(cloud: Stage2Cloud, pending: Publication?): Stage2Move {
        val files = cloud.files()
        val found = incarnations(files)
        if (found.size > 1) {
            // The keys of each are needed to put them together again.
            val selections = found.map { wraps(objects(cloud, it), it).select(cipher, recovery) }
            val opened = selections.filterIsInstance<WrapSelection.Opened>()
            opened.forEach { requireSameKey(it.vault) }
            opened.forEach { keys.add(it.vault).orStop() }
            stop(if (opened.isEmpty()) "key_refused" else "several_stores")
        }
        val incarnation = only(found)
        return ready(cloud, files, opened(wraps(objects(cloud, incarnation), incarnation).select(cipher, recovery)))
    }
}

internal class LeaveNote(account: String, ring: SyncKeyRing, run: Stage2Run, private val platform: String, private val timestamp: Long) :
    Stage2Operation(account, ring, run) {
    private var left: String? = null

    override fun decide(cloud: Stage2Cloud, pending: Publication?): Stage2Move {
        left?.let { return Stage2Move.Done("sealed_left:$it") }
        val vault = current(cloud).vault
        if (pending != null) {
            val note = pending.contentFor(listOf(vault))?.let { decodeStage1TestNote(it.plain) } ?: return settle(pending, listOf(vault))
            return Stage2Move.Publish { left = "${note.platform}:${note.timestamp}" }
        }
        val id = newId()
        val header = EnvelopeHeader(STAGE2_TEST_VAULT, vault.incarnation, id, publicationId = newId(), parents = emptyList())
        return Stage2Move.Seal(vault.incarnation, id, cipher.seal(vault.key, header, encodeStage1TestNote(platform, timestamp)))
    }
}

internal class ReadOtherNote(account: String, ring: SyncKeyRing, run: Stage2Run, private val platform: String) :
    Stage2Operation(account, ring, run) {
    override fun decide(cloud: Stage2Cloud, pending: Publication?): Stage2Move {
        val store = current(cloud)
        val newest = contents(store.vault, store.objects)
            .mapNotNull { decodeStage1TestNote(it.plain) }
            .filter { it.platform != platform }
            .maxByOrNull { it.timestamp }
            ?: stop("none")
        return Stage2Move.Done("sealed_read:${newest.platform}:${newest.timestamp}")
    }
}

/**
 * A new secret for the same vault key, when the old one did not leak. The next generation is published and read back
 * before the old wrap goes, so at every moment at least one recovery key that the person has opens the store.
 */
internal class ChangeRecoveryKey(account: String, ring: SyncKeyRing, run: Stage2Run, private val recovery: RecoveryKey) :
    Stage2Operation(account, ring, run) {
    override fun decide(cloud: Stage2Cloud, pending: Publication?): Stage2Move {
        val files = cloud.files()
        val incarnation = only(incarnations(files))
        val objects = objects(cloud, incarnation)
        val wraps = wraps(objects, incarnation)
        val known = held()[incarnation]
        if (pending != null) {
            val mine = pending.wrapFor(recovery) ?: return settle(pending, listOfNotNull(known))
            val arrived = objects.any { it.objectId == pending.item.id }
            val next = known != null && wraps.check(known) == WrapCheck.CURRENT && mine.generation == known.generation + 1
            return if (mine.incarnation == incarnation && (arrived || next)) Stage2Move.Publish() else Stage2Move.Drop
        }
        val selection = wraps.select(cipher, recovery)
        if (selection is WrapSelection.Opened) {
            return if (ready(cloud, files, selection).isOldKeyLeft()) Stage2Move.Done("old_key_left") else Stage2Move.Done("key_changed")
        }
        val vault = known ?: stop("key_needed")
        requireCurrent(wraps, vault)
        if (vault.generation == SyncFormat.MAX_GENERATION) stop("LIMIT")
        val id = newId()
        return Stage2Move.Seal(
            incarnation,
            id,
            cipher.wrap(vault.key, recovery, STAGE2_TEST_VAULT, incarnation, id, vault.generation + 1),
        )
    }

    private fun Stage2Move.isOldKeyLeft() = this is Stage2Move.Done && code == "old_key_left"
}

/**
 * The repair after a leak or a lost device: another vault key and another recovery key in a new incarnation. Everything
 * is sealed anew and verified there before the old incarnations go. It also joins the stores of a simultaneous creation,
 * once this device holds the key of each.
 */
internal class ReplaceKeys(account: String, ring: SyncKeyRing, run: Stage2Run, private val recovery: RecoveryKey) :
    Stage2Operation(account, ring, run) {
    private class Look(val files: List<Stage2File>, val objects: Map<String, List<FoundObject>>)

    private var look: Look? = null
    private val copied = mutableListOf<FoundObject>()

    override fun decide(cloud: Stage2Cloud, pending: Publication?): Stage2Move {
        val fresh = look == null
        val seen = look ?: look(cloud).also { look = it }
        if (seen.objects.isEmpty()) stop("no_store")
        val target = seen.objects.firstNotNullOfOrNull { (incarnation, objects) ->
            (wraps(objects, incarnation).select(cipher, recovery) as? WrapSelection.Opened)?.vault
        }
        if (pending != null) return pendingMove(pending, seen, target)
        val sources = sources(seen, target)
        val wanted = byIdentity(sources.flatMap { contents(it, seen.objects.getValue(it.incarnation)) })
        if (target == null) {
            look = null
            val incarnation = newId()
            val id = newId()
            return Stage2Move.Seal(
                incarnation,
                id,
                cipher.wrap(newVaultKey(), recovery, STAGE2_TEST_VAULT, incarnation, id, FIRST_GENERATION),
            )
        }
        // The key that opens the only store is in use, or an earlier attempt has finished after all.
        if (sources.isEmpty()) stop("key_in_use")
        requireSameKey(target)
        keys.add(target).orStop()
        val present = byIdentity(contents(target, seen.objects.getValue(target.incarnation) + copied))
        // Together they show that every copy is whole, and not only that something has its ID.
        byIdentity(wanted.values + present.values)
        val missing = wanted.entries.firstOrNull { it.key !in present }?.value
        if (missing != null) {
            val id = newId()
            return Stage2Move.Seal(
                target.incarnation,
                id,
                cipher.seal(target.key, moved(missing.header, target.incarnation, id), missing.plain),
            )
        }
        if (!fresh) {
            // Nothing is deleted on the word of an old list: another device may have written since.
            look = null
            copied.clear()
            return decide(cloud, pending = null)
        }
        val old = seen.files.filter { it.incarnation != target.incarnation }
        val wrapIds = sources.flatMap { source ->
            seen.objects.getValue(source.incarnation).filter { WrappedKeys.looksWrapped(it.bytes) }.map { it.objectId }
        }.toSet()
        // Wraps go last. Until then the old recovery key still opens whatever is left.
        cloud.delete(old.sortedBy { it.objectId in wrapIds })
        keys.replaceAll(listOf(target)).orStop()
        return Stage2Move.Done("rotated:${present.size}")
    }

    private fun look(cloud: Stage2Cloud): Look {
        // The files come first: whatever arrives after them is copied or stays, and is never deleted unseen.
        val files = cloud.files()
        return Look(files, incarnations(files).associateWith { objects(cloud, it) })
    }

    private fun pendingMove(pending: Publication, seen: Look, target: UnlockedVault?): Stage2Move {
        val item = pending.item
        val there = seen.objects[item.binding.incarnation]
        if (pending.wrapFor(recovery) != null) {
            // A wrap for a store that is already there belongs to a change of the recovery key, not to this operation.
            if (there != null && there.none { it.objectId == item.id }) return Stage2Move.Drop
            return Stage2Move.Publish { look = null }
        }
        // A note whose store is gone must not bring it back without a wrapped key.
        val vaults = if (there == null) emptyList() else held().values + listOfNotNull(target)
        val move = settle(pending, vaults)
        if (move !is Stage2Move.Publish) return move
        return Stage2Move.Publish {
            // A copy is only remembered. An unsent note of an old store has to be seen there and copied like the others.
            if (item.binding.incarnation == target?.incarnation) copied += FoundObject(item.id, item.bytes()) else look = null
        }
    }

    private fun sources(seen: Look, target: UnlockedVault?): List<UnlockedVault> {
        val held = held()
        val old = seen.objects.keys - setOfNotNull(target?.incarnation)
        return old.map { held[it] ?: stop(if (old.size == 1 && target == null) "key_needed" else "several_stores") }
    }

    /** One ID stands for one content. Where it does not, nobody may pick one of the two, and nothing is deleted. */
    private fun byIdentity(objects: List<OpenedObject>): Map<Pair<String, String>, OpenedObject> {
        val found = mutableMapOf<Pair<String, String>, OpenedObject>()
        for (item in objects) {
            val known = found.getOrPut(identity(item.header)) { item }
            if (parents(known) != parents(item) || !known.plain.contentEquals(item.plain)) stop("note_conflict")
        }
        return found
    }

    private fun parents(item: OpenedObject) = (item.header as? EnvelopeHeader)?.parents

    private fun identity(header: SyncHeader): Pair<String, String> = when (header) {
        is EnvelopeHeader -> "envelope" to header.publicationId
        is BlobHeader -> "blob" to header.blobId
        else -> stop("corrupted_object")
    }

    /** Only the place changes. Later history refers to publications and attachments by the IDs that stay. */
    private fun moved(header: SyncHeader, incarnation: String, id: String): SyncHeader = when (header) {
        is EnvelopeHeader -> EnvelopeHeader(header.vault, incarnation, id, header.publicationId, header.parents)
        is BlobHeader -> BlobHeader(header.vault, incarnation, id, header.blobId)
        else -> stop("corrupted_object")
    }
}

internal class DeleteStore(account: String, ring: SyncKeyRing, run: Stage2Run) : Stage2Operation(account, ring, run) {
    override fun decide(cloud: Stage2Cloud, pending: Publication?): Stage2Move {
        val deleted = cloud.delete(cloud.files())
        keys.replaceAll(emptyList()).orStop()
        return Stage2Move.Done("sealed_deleted:$deleted", dropsPending = true)
    }
}

private const val FIRST_GENERATION = 1L
