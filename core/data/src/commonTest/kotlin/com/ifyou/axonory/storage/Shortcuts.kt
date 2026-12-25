package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.vault.Version

// What the tests ask of a vault directly. The apps go through the scenarios.

internal fun WorkingVault.scan(visit: (KnowledgeNote) -> Unit) = store.scan(visit = visit)
internal fun WorkingVault.trash(visit: (Version, Long, KnowledgeNote?) -> Unit) = store.trash(visit)
internal fun WorkingVault.createCommitted(id: String, path: String, text: String) = revisions.create(id, path, text)
