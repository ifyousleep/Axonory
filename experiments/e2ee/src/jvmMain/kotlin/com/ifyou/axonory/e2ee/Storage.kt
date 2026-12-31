package com.ifyou.axonory.e2ee

import com.ifyou.axonory.sync.Publication
import com.ifyou.axonory.sync.SyncBatch
import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncCheckpoint
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncObject
import com.ifyou.axonory.sync.SyncTransport
import com.ifyou.axonory.sync.TransportException

class Crash : Exception("crash")

/** Burns down with every durable step and every request, and stops the program at one of them. */
class Fuse(var left: Int = Int.MAX_VALUE) {
    var burnt = 0
        private set

    fun <T> step(action: () -> T): T {
        burnt++
        if (left-- == 0) throw Crash()
        val result = action()
        if (left-- == 0) throw Crash()
        return result
    }
}

/** What the operator has. Objects are kept in the order of arrival, but nobody promises it. */
class Server {
    val objects = linkedMapOf<Pair<String, String>, ByteArray>()

    fun ids(incarnation: String) = objects.keys.filter { it.first == incarnation }.map { it.second }
}

/**
 * The storage as one client sees it, behind the unchanged port of the application.
 * It never fails on purpose where the operator could lie instead: every check of history is left to the client.
 */
class Hostile(private val server: Server, override val binding: SyncBinding, private val fuse: Fuse = Fuse()) : SyncTransport {
    var hidden: Set<String> = emptySet()
    var arrange: (List<SyncObject>) -> List<SyncObject> = { it }
    var loseReplies = 0
    var dropRequests = 0

    /** Confirms every upload and never shows it to this client. */
    var swallow = false

    /** Runs between the pull of a client and its next upload. */
    var beforePublish: () -> Unit = {}

    override fun read(after: SyncCheckpoint?, known: Collection<SyncObject>): SyncBatch = fuse.step {
        val visible = server.objects.filterKeys { it.first == binding.incarnation && it.second !in hidden }
            .map { (key, bytes) -> SyncObject(binding, key.second, bytes) }
        SyncBatch(arrange(visible), SyncCheckpoint(binding, "scan"))
    }

    override fun prepare(item: SyncObject) = Publication(item, item.id)

    override fun publish(publication: Publication) {
        beforePublish.also { beforePublish = {} }()
        fuse.step {
            if (dropRequests-- > 0) throw TransportException(SyncFailure.TRANSIENT)
            val key = binding.incarnation to publication.item.id
            val present = server.objects.putIfAbsent(key, publication.item.bytes())
            if (swallow) hidden = hidden + publication.item.id
            if (loseReplies-- > 0) throw TransportException(SyncFailure.UNKNOWN_PUBLICATION)
            if (present != null && !present.contentEquals(publication.item.bytes())) throw TransportException(SyncFailure.COLLISION)
        }
    }
}
