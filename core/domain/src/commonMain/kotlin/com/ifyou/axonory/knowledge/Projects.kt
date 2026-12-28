package com.ifyou.axonory.knowledge

import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.vault.nfc
import kotlin.native.HiddenFromObjC

/** These break a line of YAML or disappear from it. */
@HiddenFromObjC
public const val UNSUPPORTED: String = "\u2028\u2029\uFEFF\uFFFE\uFFFF"

public enum class TitleFlaw { BLANK, LONG, SEVERAL_LINES, BAD_SYMBOL, SEPARATOR, BAD_NAME, PROJECT_EXISTS }

/** Why a trimmed title cannot be used. A project also has to suit as a name of a file. */
@HiddenFromObjC
public fun labelFlaw(value: String, project: Boolean = false): TitleFlaw? = when {
    value.isBlank() -> TitleFlaw.BLANK
    value.length > 1024 -> TitleFlaw.LONG
    value.any { it == '\n' || it == '\r' || it in "\u2028\u2029" } -> TitleFlaw.SEVERAL_LINES
    value.any { it.isISOControl() || it in UNSUPPORTED } || value.encodeToByteArray().decodeToString() != value -> TitleFlaw.BAD_SYMBOL
    project && value.any { it in "/\\" } -> TitleFlaw.SEPARATOR
    project && !Paths.validName(value) -> TitleFlaw.BAD_NAME
    else -> null
}

/** One line of text that a property of a note can hold. */
@HiddenFromObjC
public fun validLabel(value: String): Boolean = value == value.trim() && labelFlaw(value) == null

@HiddenFromObjC
public class ProjectKey internal constructor(private val normalized: String) {
    override fun equals(other: Any?): Boolean = other is ProjectKey && normalized == other.normalized
    override fun hashCode(): Int = normalized.hashCode()
}

@HiddenFromObjC
public fun projectKey(name: String): ProjectKey = ProjectKey(nfc(name).lowercase())

/** Descriptions whose keys differ only in case or Unicode form collide. */
@HiddenFromObjC
public fun KnowledgeIndex.projects(name: String): List<KnowledgeNote> {
    val normalized = projectKey(name)
    return query(NoteQuery(type = "project")).filter { it.project?.let(::projectKey) == normalized }
}

/** Tasks and notes that name the project, without its description. */
@HiddenFromObjC
public fun KnowledgeIndex.cards(project: String): List<KnowledgeNote> {
    val normalized = projectKey(project)
    return query().filter { it.kind != NoteKind.PROJECT && it.project?.let(::projectKey) == normalized }
}

@HiddenFromObjC
public fun validProject(name: String): Boolean = validLabel(name) && Paths.validName(name)

/** The only rule for a project that commands accept. Views use it to offer the same projects. */
@HiddenFromObjC
public fun KnowledgeIndex.projectName(version: Version): String? {
    val note = get(version.noteId) ?: return null
    return note.project?.takeIf {
        note.version == version && validProject(it) &&
            projects(it).singleOrNull()?.version == version
    }
}
