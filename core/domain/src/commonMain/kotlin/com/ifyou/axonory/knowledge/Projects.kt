package com.ifyou.axonory.knowledge

import com.ifyou.axonory.vault.*
import kotlin.native.HiddenFromObjC

/** These break a line of YAML or disappear from it. */
@HiddenFromObjC
const val UNSUPPORTED = "\u2028\u2029\uFEFF\uFFFE\uFFFF"

enum class TitleFlaw { BLANK, LONG, SEVERAL_LINES, BAD_SYMBOL, SEPARATOR, BAD_NAME, PROJECT_EXISTS }

/** Why a trimmed title cannot be used. A project also has to suit as a name of a file. */
@HiddenFromObjC
fun labelFlaw(value: String, project: Boolean = false): TitleFlaw? = when {
    value.isBlank() -> TitleFlaw.BLANK
    value.length > 1024 -> TitleFlaw.LONG
    value.any { it.isISOControl() || it in "\u2028\u2029" } -> TitleFlaw.SEVERAL_LINES
    value.any { it in UNSUPPORTED } || value.encodeToByteArray().decodeToString() != value -> TitleFlaw.BAD_SYMBOL
    project && value.any { it in "/\\" } -> TitleFlaw.SEPARATOR
    project && !Paths.validName(value) -> TitleFlaw.BAD_NAME
    else -> null
}

/** One line of text that a property of a note can hold. */
@HiddenFromObjC
fun validLabel(value: String) = value == value.trim() && labelFlaw(value) == null

@HiddenFromObjC
class ProjectKey private constructor(private val normalized: String) {
    override fun equals(other: Any?) = other is ProjectKey && normalized == other.normalized
    override fun hashCode() = normalized.hashCode()

    companion object {
        internal fun of(name: String) = ProjectKey(nfc(name).lowercase())
    }
}

@HiddenFromObjC
fun projectKey(name: String) = ProjectKey.of(name)

/** Descriptions whose keys differ only in case or Unicode form collide. */
@HiddenFromObjC
fun KnowledgeIndex.projects(name: String): List<KnowledgeNote> {
    val normalized = projectKey(name)
    return query(NoteQuery(type = "project")).filter { it.project?.let(::projectKey) == normalized }
}

/** Tasks and notes that name the project, without its description. */
@HiddenFromObjC
fun KnowledgeIndex.cards(project: String) = query(NoteQuery(project)).filter { it.kind != NoteKind.PROJECT }

@HiddenFromObjC
fun validProject(name: String) = validLabel(name) && Paths.validName(name)

/** The only rule for a project that commands accept. Views use it to offer the same projects. */
@HiddenFromObjC
fun KnowledgeIndex.projectName(version: Version): String? {
    val note = get(version.noteId) ?: return null
    return note.project?.takeIf { note.version == version && validProject(it) &&
        projects(it).singleOrNull()?.version == version }
}
