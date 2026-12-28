package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.LinkForm
import com.ifyou.axonory.knowledge.NoteLink
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version

/** What a file said when it was read last. Without a stamp a check reads it again. The version inside the note is that of the reading, not of the registry. */
internal class Known(val hash: String, val stamp: String?, val note: KnowledgeNote)

/** Descriptions of notes that need not be read again while their files keep the stamps. Derived from the notes, kept on
 * this device and worth nothing without them: a damaged, foreign or older copy is ignored, and the files are read. */
internal object NoteCache {
    /** Raise the number when describe finds something else in the same text. */
    private const val FORMAT = "SBK5"

    fun encode(vault: String, digest: (String) -> String, notes: Map<String, Known>): String {
        val body = Packer().apply {
            text(FORMAT)
            text(vault)
            for ((id, known) in notes) {
                text(id)
                text(known.hash)
                text(known.stamp)
                note(known.note)
            }
        }.toString()
        return digest(body) + "\n" + body
    }

    fun decode(vault: String, digest: (String) -> String, data: String): Map<String, Known>? = runCatching {
        val body = data.substringAfter('\n')
        require(data.substringBefore('\n') == digest(body))
        val from = Unpacker(body)
        require(from.text() == FORMAT && from.text() == vault)
        buildMap {
            while (from.more) {
                val id = from.requiredText()
                val hash = from.requiredText()
                val stamp = from.text()
                put(id, Known(hash, stamp, from.note(vault, id)))
            }
        }
    }.getOrNull()

    /** Every text goes with its length, so nothing in it has to be escaped. */
    private class Packer {
        private val out = StringBuilder()
        fun text(value: String?) {
            if (value == null) out.append('-') else out.append(value.length).append(':').append(value)
        }
        private fun number(value: Int) {
            out.append(value).append(':')
        }
        private fun property(value: Property) {
            when (value) {
                Property.Missing, Property.Invalid -> out.append('!')

                is Property.Scalar -> {
                    out.append('s')
                    text(value.value)
                }

                is Property.Sequence -> {
                    out.append('q')
                    number(value.values.size)
                    value.values.forEach(::text)
                }

                is Property.Mapping -> {
                    out.append('m')
                    properties(value.values)
                }
            }
        }
        private fun properties(values: Map<String, Property>) {
            number(values.size)
            for ((key, value) in values) {
                text(key)
                property(value)
            }
        }
        fun note(note: KnowledgeNote) {
            text(note.path)
            out.append(if (note.invalidHeader) '!' else '.')
            properties(note.properties)
            number(note.links.size)
            for (link in note.links) {
                text(link.target)
                text(link.alias)
                out.append(if (link.form == LinkForm.WIKI) 'w' else 'm').append(if (link.embed) '!' else '.')
            }
            text(note.inboxPreview)
            text(note.lead)
        }
        override fun toString() = out.toString()
    }

    private class Unpacker(private val data: String) {
        private var pos = 0
        val more get() = pos < data.length
        private fun number(): Int {
            val end = data.indexOf(':', pos)
            return data.substring(pos, end).toInt().also { pos = end + 1 }
        }
        fun text(): String? {
            if (data[pos] == '-') {
                pos++
                return null
            }
            val size = number()
            return data.substring(pos, pos + size).also { pos += size }
        }
        fun requiredText() = requireNotNull(text())
        private fun property(): Property = when (data[pos++]) {
            '!' -> Property.Invalid
            's' -> Property.Scalar(requiredText())
            'q' -> Property.Sequence(List(number()) { requiredText() })
            'm' -> Property.Mapping(properties())
            else -> error("unknown property")
        }
        private fun properties() = buildMap { repeat(number()) { put(requiredText(), property()) } }
        private fun form() = when (data[pos++]) {
            'w' -> LinkForm.WIKI
            'm' -> LinkForm.MARKDOWN
            else -> error("unknown link")
        }
        fun note(vault: String, id: String): KnowledgeNote {
            val path = requireNotNull(Paths.document(vault, requiredText()))
            val invalid = data[pos++] == '!'
            val properties = properties()
            val links = List(number()) { NoteLink(requiredText(), text(), form(), data[pos++] == '!') }
            return KnowledgeNote(Version(path, id, ""), properties, invalid, links, text(), text())
        }
    }
}
