package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.vault.Version
import kotlin.time.Instant

// What the tests ask of a vault directly. The apps go through the scenarios.

internal fun WorkingVault.scan(visit: (KnowledgeNote) -> Unit) = store.scan(visit = visit)
internal fun WorkingVault.trash(visit: (Version, Long, KnowledgeNote?) -> Unit) = store.trash(visit)
internal fun WorkingVault.createCommitted(id: String, path: String, text: String) = revisions.create(id, path, text)

/** A vault whose clock has stopped. A note that says so already keeps its bytes when it is saved, which tests of other things need. */
internal const val NOON = "2027-01-01T12:00:00Z"
internal fun vaultOn(files: WorkingFiles) = WorkingVault(files) { Instant.parse(NOON) }

/** A note as another program would have left it, without dates of ours. */
internal fun WorkingVault.seed(path: String, text: String) = revisions.create(uuid(), path, text)

/** What that clock adds to a text that the user has written or changed. The newest line comes first. */
internal fun authored(text: String) = edited(text, "created: '$NOON'", "updated: '$NOON'")
internal fun edited(text: String, vararg lines: String = arrayOf("updated: '$NOON'")): String {
    val newline = if (text.substringBefore('\n').endsWith('\r')) "\r\n" else "\n"
    val block = lines.joinToString("") { it + newline }
    val mark = "\uFEFF".takeIf(text::startsWith).orEmpty()
    val rest = text.removePrefix(mark)
    return mark + if (rest.startsWith("---$newline")) rest.replaceFirst(newline, newline + block) else "---$newline$block---$newline$rest"
}
