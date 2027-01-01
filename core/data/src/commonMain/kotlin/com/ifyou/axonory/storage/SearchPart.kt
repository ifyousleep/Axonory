package com.ifyou.axonory.storage

private const val SEARCH_FORMAT = "SBS3"
private const val HASH_START = -2128831035
private const val HASH_STEP = 16777619

/** One file of the search index. A note always belongs to the same part, so its words lie in this file and in no other,
 * and to erase them only this file is written again. */
internal object SearchPart {
    /** FNV-1a of the note ID. Written out here, because the files outlive the version of Kotlin that has made them. */
    fun of(id: String): Int {
        val hash = id.fold(HASH_START) { sum, sign -> (sum xor sign.code) * HASH_STEP }
        return (hash xor (hash ushr 16)).mod(VaultFolder.SEARCH_PARTS)
    }

    fun encode(vault: String, part: Int, digest: (String) -> String, docs: Collection<IndexedDoc>, words: SearchWords): String {
        val body = StringBuilder().apply {
            fun text(value: String) {
                append(value.length).append(':').append(value)
            }
            fun number(value: Int) {
                append(value).append(':')
            }
            text(SEARCH_FORMAT)
            text(vault)
            number(part)
            for (doc in docs) {
                text(doc.id)
                text(doc.hash)
                number(doc.words.size)
                for (word in doc.words) text(words.text(word))
            }
        }.toString()
        return digest(body) + "\n" + body
    }

    /** Hash and words of every note in the file. Null when it is damaged or comes from another vault, part or format. */
    fun decode(vault: String, part: Int, digest: (String) -> String, data: String): Map<String, Pair<String, List<String>>>? = runCatching {
        val nl = data.indexOf('\n')
        require(nl > 0)
        val body = data.substring(nl + 1)
        require(data.substring(0, nl) == digest(body))
        var pos = 0
        fun number(): Int {
            val end = body.indexOf(':', pos)
            return body.substring(pos, end).toInt().also { pos = end + 1 }
        }
        fun text(): String {
            val size = number()
            return body.substring(pos, pos + size).also { pos += size }
        }
        require(text() == SEARCH_FORMAT && text() == vault && number() == part)
        buildMap {
            while (pos < body.length) {
                val id = text()
                val hash = text()
                val count = number()
                put(id, hash to List(count) { text() })
            }
        }
    }.getOrNull()
}
