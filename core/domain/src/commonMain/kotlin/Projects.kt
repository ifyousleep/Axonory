package com.ifyou.axonory.knowledge

import com.ifyou.axonory.vault.*
import kotlin.native.HiddenFromObjC

/** One line of text that a property of a note can hold. */
@HiddenFromObjC
fun validLabel(value: String) = value.isNotBlank() && value == value.trim() &&
    value.length <= 1024 && value.encodeToByteArray().decodeToString() == value &&
    value.none { it.isISOControl() || it in "\u2028\u2029\uFEFF\uFFFE\uFFFF" }

@HiddenFromObjC
fun projectKey(name: String) = nfc(name).lowercase()

/** Descriptions whose keys differ only in case or Unicode form collide. */
@HiddenFromObjC
fun KnowledgeIndex.projects(name: String): List<KnowledgeNote> {
    val normalized = projectKey(name)
    return query(NoteQuery(type = "project")).filter { it.project?.let(::projectKey) == normalized }
}

/** Tasks and notes that name the project, without its description. */
@HiddenFromObjC
fun KnowledgeIndex.cards(project: String) = query(NoteQuery(project)).filter { it.type != "project" }

@HiddenFromObjC
fun validProject(name: String) = validLabel(name) && Paths.validName(name)

/** The only rule for a project that commands accept. Views use it to offer the same projects. */
@HiddenFromObjC
fun KnowledgeIndex.projectName(version: Version): String? {
    val note = get(version.noteId) ?: return null
    return note.project?.takeIf { note.version == version && validProject(it) &&
        projects(it).singleOrNull()?.version == version }
}
