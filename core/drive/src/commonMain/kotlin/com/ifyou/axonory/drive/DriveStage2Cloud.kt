package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.Publication
import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncObject
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
const val STAGE2_TEST_VAULT = "stage2test"

/** Partitions the state of a device by account only. The cloud never sees it, because an incarnation of Stage 2 is random. */
private const val ANY_INCARNATION = "any"

@HiddenFromObjC
fun stage2Binding(account: String, project: String = AXONORY_GOOGLE_PROJECT): SyncBinding =
    SyncBinding(project, account, STAGE2_TEST_VAULT, ANY_INCARNATION)

/** The one sealed object that waits for a confirmed upload. It goes on into whatever incarnation it was sealed for. */
@HiddenFromObjC
class Stage2Snapshot(override val binding: SyncBinding, override val pendingPublication: Publication? = null) :
    DriveExchangeSnapshot<Stage2Snapshot> {
    override fun copy() = with(pendingPublication?.detached())

    fun with(pending: Publication?) = Stage2Snapshot(binding, pending)
}

@HiddenFromObjC
class Stage2ExchangeRegistry : DriveExchangeRegistry<Stage2Snapshot>(Stage2Codec)

private object Stage2Codec : DriveExchangeCodec<Stage2Snapshot> {
    override fun empty(binding: SyncBinding) = Stage2Snapshot(binding)

    override fun encode(snapshots: Collection<Stage2Snapshot>) =
        encodeExchangeState(snapshots.mapNotNull { it.pendingPublication }.map { ExchangeEntry(it.item.binding, it, freeze = null) })

    override fun decode(raw: String): Map<SyncBinding, Stage2Snapshot>? {
        val entries = decodeExchangeState(raw) { it.vault == STAGE2_TEST_VAULT && opaque.matches(it.incarnation) } ?: return null
        if (entries.any { it.pending == null || it.freeze != null }) return null
        val snapshots = entries.map { Stage2Snapshot(stage2Binding(it.binding.account, it.binding.provider), it.pending) }
        return snapshots.associateBy(Stage2Snapshot::binding).takeIf { it.size == snapshots.size }
    }
}

/** A file of the encrypted test store. Its name is only a hint. */
@HiddenFromObjC
class Stage2File internal constructor(internal val file: DriveNamedFile, val incarnation: String, val objectId: String)

/**
 * The encrypted synthetic store in `ax1.`, in all its incarnations. It carries bytes that it cannot read,
 * and never lists, reads or deletes an `ax1p.` object. Failures are thrown as TransportException.
 */
@HiddenFromObjC
class Stage2Cloud(
    private val binding: SyncBinding,
    private val http: DriveHttp,
    private val authorization: DriveAuthorization,
    private val wait: DriveWait,
) {
    private val session = DriveSession(binding, http, authorization, wait)
    private val prefix = "${DriveObjectNamespace.ENCRYPTED.prefix}${binding.vault}."

    fun files(): List<Stage2File> {
        session.verifyGrant()
        return session.filesNamed(prefix).mapNotNull { file ->
            val parts = file.name.removePrefix(prefix).split('.')
            if (parts.size == 2 && parts.all(opaque::matches)) Stage2File(file, parts[0], parts[1]) else null
        }
    }

    /** Full every time. The synthetic store is small, and nothing here may act on an incomplete list. */
    fun pull(incarnation: String): Collection<SyncObject> = transport(incarnation).pullAll()

    fun prepare(incarnation: String, objectId: String, bytes: ByteArray): Publication =
        transport(incarnation).prepare(SyncObject(binding.copy(incarnation = incarnation), objectId, bytes))

    /** Returns after the bytes were read back. */
    fun publish(publication: Publication) = transport(publication.item.binding.incarnation).publish(publication)

    fun delete(files: Collection<Stage2File>): Int = session.delete(files.map(Stage2File::file))

    private fun transport(incarnation: String) = DriveTransport(
        binding = binding.copy(incarnation = incarnation),
        http = http,
        authorization = authorization,
        staging = InMemoryDriveScanStaging(),
        wait = wait,
        namespace = DriveObjectNamespace.ENCRYPTED,
    )
}
