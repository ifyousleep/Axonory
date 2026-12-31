package com.ifyou.axonory.e2ee

/** One use of the recovery key: genesis, a removal or a recovery. */
class Epoch(val digest: Id, val body: Body.Start, val key: EpochKey, val parent: Epoch?) {
    val path: List<Epoch> = parent?.path.orEmpty() + this
    val cutoffs = (body as? Body.Recover)?.cutoffs.orEmpty().associateBy { it.device }
    val settles = (body as? Body.Recover)?.settles.orEmpty()

    /** The person writes this beside the recovery secret. See [Vault.Recovering.look]. */
    val mark = shortCode(digest.bytes)
}

enum class Verdict {
    TRUSTED,

    /** No genesis of the recovery key opens. Nothing is shown. */
    NO_ANCHOR,

    /** A true record of the recovery key does not open: the person has gone on without this device. */
    LEFT_OUT,

    /** A record names another one that is not there. */
    INCOMPLETE,

    /** The recovery key was used twice without knowing. Using it once more settles this. */
    RECOVERY_CONFLICT,
}

class Resolution(val verdict: Verdict, val current: Epoch?, val all: Map<Id, Epoch>) {
    /** Records that no other one follows or settles. */
    val tips = all.keys - all.values.flatMap { below(it) }.toSet()

    private fun below(epoch: Epoch): Set<Id> = (listOfNotNull(epoch.parent) + epoch.settles.mapNotNull { all[it] })
        .flatMap { below(it) + it.digest }.toSet()
}

object Chain {
    /**
     * Only the recovery key moves the vault, so there is one signer and no contest between devices.
     * The result depends on the set of [records] alone and never on their order or on what this device saw first.
     */
    fun resolve(crypto: Crypto, records: List<Envelope.Recovery>, secret: ByteArray, known: Collection<EpochKey>): Resolution {
        val keys = known.toMutableSet()
        records.mapNotNullTo(keys) { it.key(crypto, secret) }
        val open = linkedMapOf<Envelope.Recovery, Pair<EpochKey, Body.Start>>()
        do {
            val before = open.size
            for (record in records - open.keys) {
                for (key in keys.filter { it.id == record.epoch }) {
                    val body = record.open(crypto, key)?.let(Body::parseOrNull) as? Body.Start ?: continue
                    if (body.commitment != key.commitment(crypto)) continue
                    open[record] = key to body
                    if (body is Body.Recover) keys += body.keys
                    break
                }
            }
        } while (open.size > before)

        val all = linkedMapOf<Id, Epoch>()
        for ((record, content) in open) {
            val (key, body) = content
            if (body is Body.Genesis) all[record.digest] = Epoch(record.digest, body, key, null)
        }
        if (all.isEmpty()) return Resolution(Verdict.NO_ANCHOR, null, all)
        if (all.size > 1) return Resolution(Verdict.RECOVERY_CONFLICT, null, all)
        do {
            val before = all.size
            for ((record, content) in open) {
                val (key, body) = content
                val parent = all[(body as? Body.Recover)?.parent] ?: continue
                all.putIfAbsent(record.digest, Epoch(record.digest, body, key, parent))
            }
        } while (all.size > before)

        val complete = open.keys.all { it.digest in all } && all.values.all { epoch -> epoch.settles.all { it in all } }
        val tips = Resolution(Verdict.TRUSTED, null, all).tips
        return when {
            open.size < records.size -> Resolution(Verdict.LEFT_OUT, null, all)
            !complete -> Resolution(Verdict.INCOMPLETE, null, all)
            tips.size > 1 -> Resolution(Verdict.RECOVERY_CONFLICT, null, all)
            else -> Resolution(Verdict.TRUSTED, all.getValue(tips.single()), all)
        }
    }
}
