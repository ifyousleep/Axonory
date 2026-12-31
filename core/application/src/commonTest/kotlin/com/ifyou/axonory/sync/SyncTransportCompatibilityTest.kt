package com.ifyou.axonory.sync

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncTransportCompatibilityTest {
    private val binding = SyncBinding("provider", "account", "vault", "epoch")

    @Test fun sha256MatchesFipsVectorsAndValidatesDigest() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", syncSha256(byteArrayOf()))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", syncSha256("abc".encodeToByteArray()))
        val multiBlock = "a".repeat(120).encodeToByteArray()
        assertEquals("2f3d335432c70b580af0e8e1b3674a7c020d683aa5f73aaaedfdc55af904c21c", syncSha256(multiBlock))
        val binary = ByteArray(64) { it.toByte() }
        val item = SyncObject(binding, "bin", binary)
        val digest = item.digest()
        assertEquals(64, digest.size)
        assertEquals(syncSha256(binary), digest.sha256)
        assertFailsWith<IllegalArgumentException> { SyncDigest(-1, digest.sha256) }
        assertFailsWith<IllegalArgumentException> { SyncDigest(1, "short") }
        assertFailsWith<IllegalArgumentException> { SyncDigest(1, digest.sha256.uppercase()) }
        assertFailsWith<IllegalArgumentException> { SyncDigest(1, "g".repeat(64)) }
    }

    @Test fun scanBudgetAndProgressRejectNegativeOrZeroValues() {
        val defaultBudget = SyncScanBudget()
        assertEquals(64, defaultBudget.maxObjects)
        assertEquals(8 * 1024 * 1024, defaultBudget.maxBytes)
        assertEquals(8, defaultBudget.maxPages)
        assertFailsWith<IllegalArgumentException> { SyncScanBudget(maxObjects = 0) }
        assertFailsWith<IllegalArgumentException> { SyncScanBudget(maxBytes = 0) }
        assertFailsWith<IllegalArgumentException> { SyncScanBudget(maxPages = 0) }

        val progress = SyncScanProgress(1, 2, 1, 3, 4L, 2, 0)
        assertEquals(3, progress.totalObjects)
        assertFailsWith<IllegalArgumentException> { SyncScanProgress(-1, 0, 0, 0, 0L, 0, 0) }
        assertFailsWith<IllegalArgumentException> { SyncScanProgress(0, -1, 0, 0, 0L, 0, 0) }
        assertFailsWith<IllegalArgumentException> { SyncScanProgress(0, 0, -1, 0, 0L, 0, 0) }
        assertFailsWith<IllegalArgumentException> { SyncScanProgress(0, 0, 0, -1, 0L, 0, 0) }
        assertFailsWith<IllegalArgumentException> { SyncScanProgress(0, 0, 0, 0, -1L, 0, 0) }
        assertFailsWith<IllegalArgumentException> { SyncScanProgress(0, 0, 0, 0, 0L, -1, 0) }
        assertFailsWith<IllegalArgumentException> { SyncScanProgress(0, 0, 0, 0, 0L, 0, -1) }
    }

    @Test fun knownHistoryIsolatesBindingsCoalescesDuplicatesAndRejectsConflicts() {
        val empty = SyncKnownHistory.empty(binding)
        assertEquals(binding, empty.binding)
        assertNull(empty.digestOf("missing"))
        val emptyIds = mutableListOf<String>()
        empty.forEachId(emptyIds::add)
        assertTrue(emptyIds.isEmpty())

        val first = SyncObject(binding, "one", byteArrayOf(1, 2, 3))
        val copy = SyncObject(binding, "one", byteArrayOf(1, 2, 3))
        val conflict = SyncObject(binding, "one", byteArrayOf(1, 2, 4))
        val foreign = SyncObject(binding.copy(account = "other"), "two", byteArrayOf(9))
        val known = SyncKnownHistory.of(binding, listOf(first, copy))
        val ids = mutableListOf<String>()
        known.forEachId(ids::add)
        assertEquals(listOf("one"), ids)
        assertEquals(first.digest(), known.digestOf("one"))
        assertTrue(known.matches(copy, copy.digest()))
        assertFalse(known.matches(conflict, conflict.digest()))
        assertFalse(known.matches(conflict, first.digest()))
        assertFalse(known.matches(first.let { SyncObject(binding.copy(vault = "other"), it.id, it.bytes()) }, first.digest()))
        assertFalse(known.matches(SyncObject(binding, "missing", byteArrayOf(1)), SyncDigest.of(byteArrayOf(1))))
        assertFailsWith<IllegalArgumentException> { SyncKnownHistory.of(binding, listOf(first, conflict)) }
        assertFailsWith<IllegalArgumentException> { SyncKnownHistory.of(binding, listOf(foreign)) }

        val custom = object : SyncKnownHistory {
            override val binding: SyncBinding = this@SyncTransportCompatibilityTest.binding
            override fun digestOf(id: String): SyncDigest? = if (id == "one") first.digest() else null
            override fun forEachId(action: (String) -> Unit) = action("one")
        }
        assertTrue(custom.matches(copy, first.digest()))
        assertFalse(custom.matches(conflict, conflict.digest()))
        assertFalse(custom.matches(SyncObject(binding.copy(incarnation = "other"), "one", first.bytes()), first.digest()))
    }

    @Test fun plainSyncTransportRemainsCompatibleWithoutResumableInterface() {
        val stored = mutableListOf<SyncObject>()
        val transport: SyncTransport = object : SyncTransport {
            override val binding: SyncBinding = this@SyncTransportCompatibilityTest.binding
            override fun read(after: SyncCheckpoint?, known: Collection<SyncObject>): SyncBatch =
                SyncBatch(stored.toList(), SyncCheckpoint(binding, "cp-${stored.size}"))

            override fun prepare(item: SyncObject): Publication = Publication(item, "alloc-${stored.size}")
            override fun publish(publication: Publication) {
                stored += publication.item
            }
        }
        val item = SyncObject(binding, "note", byteArrayOf(42))
        transport.publish(transport.prepare(item))
        val batch = transport.read(null, emptyList())
        assertEquals(1, batch.objects.size)
        assertContentEquals(byteArrayOf(42), batch.objects.single().bytes())
        assertEquals("cp-1", batch.checkpoint.token)
        assertFalse(transport is ResumableSyncTransport)
    }

    @Test fun minimalResumableTransportFakeSupportsPortionCompleteAcknowledgeAndCancel() {
        var frozen = false
        var active: String? = null
        val item = SyncObject(binding, "a", byteArrayOf(7))
        val expectedCheckpoint = SyncCheckpoint(binding, "v2")
        val transport = object : ResumableSyncTransport {
            override val binding: SyncBinding = this@SyncTransportCompatibilityTest.binding
            override val isPublicationFrozen: Boolean get() = frozen
            override fun prepare(item: SyncObject): Publication = Publication(item, "alloc")
            override fun publish(publication: Publication) = Unit
            override fun scanStep(
                after: SyncCheckpoint?,
                known: SyncKnownHistory,
                budget: SyncScanBudget,
                dependencies: SyncDependencyExtractor,
                cancellation: SyncCancellation,
            ): SyncScanStep {
                if (cancellation.isCancelled()) throw TransportException(SyncFailure.CANCELLED)
                val progress = SyncScanProgress(1, 1, 1, 1, 1L, 1, 0)
                return if (active == null) {
                    active = "scan-1"
                    frozen = true
                    SyncScanStep.Portion("scan-1", progress)
                } else {
                    SyncScanStep.Complete("scan-1", expectedCheckpoint, progress)
                }
            }

            override fun readStagedBatch(scanId: String, afterLogicalId: String?, budget: SyncScanBudget): List<SyncObject> =
                if (scanId == active && afterLogicalId == null) listOf(item) else emptyList()

            override fun acknowledgeScan(scanId: String, checkpoint: SyncCheckpoint, applied: SyncKnownHistory) {
                require(applied.matches(item, item.digest()))
                require(scanId == active && checkpoint == expectedCheckpoint)
                active = null
                frozen = false
            }

            override fun abortScan() {
                active = null
            }
        }
        val cancelled = assertFailsWith<TransportException> {
            transport.scanStep(null, SyncKnownHistory.empty(binding), cancellation = { true })
        }
        assertEquals(SyncFailure.CANCELLED, cancelled.failure)
        val first = transport.scanStep(null, SyncKnownHistory.empty(binding))
        assertTrue(first is SyncScanStep.Portion)
        assertTrue(transport.isPublicationFrozen)
        val second = transport.scanStep(null, SyncKnownHistory.empty(binding))
        assertTrue(second is SyncScanStep.Complete)
        assertEquals(listOf("a"), transport.readStagedBatch(second.scanId).map { it.id })
        transport.acknowledgeScan(second.scanId, second.checkpoint, SyncKnownHistory.of(binding, listOf(item)))
        assertFalse(transport.isPublicationFrozen)
        transport.abortScan()
    }

    @Test fun dependencyExtractorSupportsOptionalDurableContextId() {
        val item = SyncObject(binding, "note", byteArrayOf(1))
        val anonymous = SyncDependencyExtractor { emptySet() }
        assertNull(anonymous.contextId)
        assertTrue(anonymous.dependenciesOf(item).isEmpty())
        assertEquals("none", SyncDependencyExtractor.NONE.contextId)
        assertTrue(SyncDependencyExtractor.NONE.dependenciesOf(item).isEmpty())
        val named = SyncDependencyExtractor.named("rules_v1") { setOf("p1") }
        assertEquals("rules_v1", named.contextId)
        assertEquals(setOf("p1"), named.dependenciesOf(item))
        for (bad in listOf("", "has space", "a/b", "a".repeat(129))) {
            assertFailsWith<IllegalArgumentException> {
                SyncDependencyExtractor.named(bad) { emptySet() }
            }
        }
    }
}
