package com.ifyou.axonory.e2ee

enum class Status {
    READY,
    NO_ANCHOR,
    CONTROL_INCOMPLETE,
    RECOVERY_CONFLICT,

    /** The person has used the recovery key and gone on without this device, or never admitted it. It has to be paired again. */
    LEFT_OUT,

    /** The storage has accepted an own envelope and does not show it. It has to be treated as not published. */
    UNCONFIRMED,

    /** An object that was here before is gone. */
    ROLLBACK,

    /** Two byte sequences under one name. */
    COLLISION,

    /** One device has signed two statements with one number. */
    EQUIVOCATION,

    /** Somebody has signed that they saw another statement under this number. */
    SPLIT_VIEW,

    /** A number, or a statement that somebody has seen, is missing. */
    HISTORY_INCOMPLETE,

    /** The storage has newer statements of this device than the device itself. */
    OWN_STATE_OLD,
}

class Report(
    val status: Status,
    val current: Epoch? = null,
    val members: Map<Id, Member> = emptyMap(),
    /** Accepted changes by their statement. */
    val changes: Map<Id, Body.Change> = emptyMap(),
    /**
     * Correctly signed and not applied, because the recovery key has closed the epoch without it.
     * The person can look at it and write it again.
     */
    val held: Map<Id, Body.Said> = emptyMap(),
    /** Names of objects that prove nothing. They are shown as a warning and stop nobody. */
    val strange: Set<String> = emptySet(),
    /** For each device the last statement that counts. With a problem this is the part before it. */
    val last: Map<Id, Seen> = emptyMap(),
    /** Names of the objects that count. */
    val counted: Set<String> = emptySet(),
    val culprit: Id? = null,
) {
    val texts get() = changes.values.map { it.content.decodeToString() }.toSet()
}

/** What a device knows about itself and others before it looks at the storage. */
class Memory(val expected: Set<Seen> = emptySet(), val self: Id? = null, val own: Seen? = null, val pending: Long? = null)

/** Reads the objects of all devices as they count under [current]. */
class History(
    private val crypto: Crypto,
    private val all: Map<Id, Epoch>,
    private val current: Epoch,
    private val objects: List<Envelope.Object>,
    private val memory: Memory,
) {
    private class Statement(val name: String, val epoch: Epoch, val digest: Id, val author: Id, val body: Body.Said) {
        val sequence get() = body.trace.sequence
        val previous get() = body.trace.previous
        val seen get() = Seen(author, sequence, digest)
    }

    private val strange = mutableSetOf<String>()
    private val members = all.values.associateWith { mutableMapOf(it.body.member.id to it.body.member) }

    /**
     * An admission makes further signatures checkable, so this goes on until nothing new follows.
     * Within an epoch members are only added. The order of arrival makes no difference.
     */
    private fun verified(): List<Statement> {
        val epochs = all.values.associateBy { it.key.id }
        val waiting = objects.mapNotNull { item ->
            epochs[item.epoch]?.let { epoch -> item.open(crypto, epoch.key)?.let { Triple(item.place.id, epoch, it) } }
                .also { if (it == null) strange += item.place.id }
        }.toMutableList()
        val done = mutableListOf<Statement>()
        do {
            val before = done.size
            val ready = waiting.filter { (_, epoch, claim) -> claim.author in members.getValue(epoch) }
            waiting -= ready.toSet()
            for ((name, epoch, claim) in ready) {
                val signer = members.getValue(epoch).getValue(claim.author)
                val signed = claim.verify(crypto, signer.signing)
                val body = signed?.let(Body::parseOrNull) as? Body.Said
                if (body == null) strange += name else done += Statement(name, epoch, signed.digest, claim.author, body)
            }
            for (statement in done.drop(before)) {
                val member = (statement.body as? Body.Admit)?.member ?: continue
                // Somebody who was cut off does not come back under the same key.
                if (member.id !in statement.epoch.cutoffs) members.getValue(statement.epoch).putIfAbsent(member.id, member)
            }
        } while (done.size > before)
        waiting.mapTo(strange) { it.first }
        return done.distinctBy { it.digest }
    }

    fun read(): Report {
        val statements = verified().groupBy { it.author }
        val active = members.getValue(current)
        val counted = linkedMapOf<Id, Statement>()
        val held = linkedMapOf<Id, Body.Said>()
        val last = mutableMapOf<Id, Seen>()
        val problems = mutableListOf<Pair<Status, Id>>()

        for ((author, own) in statements) {
            if (author !in active && author !in current.cutoffs) {
                // Admitted by somebody behind the back of the person who closed the epoch.
                own.forEach { held[it.digest] = it.body }
            }
        }
        for (cutoff in current.cutoffs.values) {
            val own = statements[cutoff.device].orEmpty()
            val line = line(own, cutoff)
            last[cutoff.device] = if (line == null) Seen(cutoff.device, 0, NO_DIGEST) else cutoff
            if (line == null) problems += Status.HISTORY_INCOMPLETE to cutoff.device
            line?.associateByTo(counted) { it.digest }
            // Whatever else it signed: later numbers, gaps, or a second statement under an old number.
            own.filter { it.digest !in counted }.forEach { held[it.digest] = it.body }
        }
        for (author in active.keys) {
            val (own, elsewhere) = statements[author].orEmpty().sortedBy { it.sequence }.partition { it.epoch in current.path }
            elsewhere.forEach { held[it.digest] = it.body }
            if (own.zipWithNext().any { (a, b) -> a.sequence == b.sequence }) problems += Status.EQUIVOCATION to author
            val good = prefix(own, memory.expected.find { it.device == author })
            if (good.size < own.size) problems += Status.HISTORY_INCOMPLETE to author
            good.lastOrNull()?.let { last[author] = it.seen }
            own.associateByTo(counted) { it.digest }
        }
        // What was seen in closed epochs is settled by the cutoffs.
        val named =
            memory.expected + listOfNotNull(memory.own) + counted.values.filter { it.epoch === current }.flatMap { it.body.trace.frontier }
        for (seen in named) {
            val own = statements[seen.device].orEmpty()
            if (seen.device in current.cutoffs || own.any { it.seen == seen }) continue
            problems += (if (own.any { it.sequence == seen.sequence }) Status.SPLIT_VIEW else Status.HISTORY_INCOMPLETE) to seen.device
        }
        memory.self?.let { self ->
            if (self !in active) problems += Status.LEFT_OUT to self
            val mine = statements[self].orEmpty().maxOfOrNull { it.sequence } ?: 0
            if (mine > (memory.own?.sequence ?: 0) && mine != memory.pending) problems += Status.OWN_STATE_OLD to self
        }
        val problem = problems.minByOrNull { it.first }
        return Report(
            problem?.first ?: Status.READY,
            current,
            active,
            counted.mapNotNull { (digest, statement) -> (statement.body as? Body.Change)?.let { digest to it } }.toMap(),
            held,
            strange,
            last,
            counted.values.map { it.name }.toSet(),
            problem?.second,
        )
    }

    /** From [end] back to the first statement, or null if one is missing. */
    private fun line(own: List<Statement>, end: Seen): List<Statement>? {
        val byDigest = own.associateBy { it.digest }
        var digest = end.digest
        val line = (end.sequence downTo 1).map { number ->
            val statement = byDigest[digest]?.takeIf { it.sequence == number } ?: return null
            digest = statement.previous
            statement
        }
        return line.takeIf { digest == NO_DIGEST }
    }

    /** As far as the numbers have no gap and no twin. What this device has accepted before decides between twins. */
    private fun prefix(own: List<Statement>, remembered: Seen?): List<Statement> {
        val sure = remembered?.let { line(own, it) }.orEmpty().associateBy { it.sequence }
        val good = mutableListOf<Statement>()
        while (true) {
            val number = good.size + 1L
            val next = sure[number] ?: own.filter { it.sequence == number }.singleOrNull() ?: return good
            if (next.previous != (good.lastOrNull()?.digest ?: NO_DIGEST)) return good
            good += next
        }
    }
}
