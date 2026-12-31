package com.ifyou.axonory.ui

import android.os.Bundle
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val snapshotJson = Json { ignoreUnknownKeys = true }

@Serializable
private sealed interface RouteDto {
    // Decode-only migration for snapshots written before the Android hub moved out of KMP.
    @Serializable
    @SerialName("vault")
    data object LegacyVault : RouteDto

    @Serializable
    @SerialName("inbox")
    data object Inbox : RouteDto

    @Serializable
    @SerialName("problems")
    data object Problems : RouteDto

    @Serializable
    @SerialName("trash")
    data object Trash : RouteDto

    @Serializable
    @SerialName("projects")
    data object Projects : RouteDto

    @Serializable
    @SerialName("project")
    data class Project(val name: String) : RouteDto

    @Serializable
    @SerialName("notes")
    data class Notes(val name: String) : RouteDto

    @Serializable
    @SerialName("loose")
    data object Loose : RouteDto

    @Serializable
    @SerialName("folder")
    data class Folder(val path: String) : RouteDto
}

@Serializable
private sealed interface PickDto {
    @Serializable
    @SerialName("card")
    data class Card(val id: String) : PickDto

    @Serializable
    @SerialName("note")
    data class Note(val path: String) : PickDto
}

@Serializable
private data class PlaceDto(
    val route: RouteDto,
    val pick: PickDto? = null,
    val source: Boolean = false,
    val from: PlaceDto? = null,
    val page: Boolean = false,
)

@Serializable
private data class WindowSnapshotDto(
    val vault: String? = null,
    val place: PlaceDto? = null,
    val folder: String = "",
    val atNotes: Set<String> = emptySet(),
    val whole: Boolean = false,
    val start: Int = 0,
    val end: Int = 0,
    val anchor: Int = 0,
    val edited: Boolean = false,
    val legacyHub: Boolean = false,
)

/** Restores the current window location after process death. Note text comes back from drafts, never from here. */
internal data class WindowSnapshot(
    val vault: String?,
    val place: Place?,
    /** The last folder of the files section. */
    val folder: String = "",
    val atNotes: Set<String> = emptySet(),
    /** Whether the open note shows its raw frontmatter header. */
    val whole: Boolean = false,
    val start: Int = 0,
    val end: Int = 0,
    val anchor: Int = 0,
    /** The open note was in the editor and not read as a page. */
    val edited: Boolean = false,
    val legacyHub: Boolean = false,
) {
    fun bundle() = Bundle().apply {
        val dto = WindowSnapshotDto(vault, place?.toDto(), folder, atNotes, whole, start, end, anchor, edited, legacyHub)
        putString(KEY_JSON, snapshotJson.encodeToString(dto))
    }

    companion object {
        private const val KEY_JSON = "json"

        /** Returns null for snapshots from incompatible versions so the window falls back to first launch. */
        fun from(data: Bundle?): WindowSnapshot? {
            val raw = data?.getString(KEY_JSON) ?: return null
            val dto = runCatching { snapshotJson.decodeFromString<WindowSnapshotDto>(raw) }.getOrNull() ?: return null
            val saved = dto.place ?: return null
            val place = saved.toPlace() ?: Place(Route.Inbox)
            val legacyHub = dto.legacyHub || generateSequence(saved) { it.from }.any { it.route == RouteDto.LegacyVault }
            return WindowSnapshot(
                dto.vault, place, dto.folder, dto.atNotes, dto.whole, dto.start, dto.end, dto.anchor, dto.edited, legacyHub,
            )
        }
    }
}

private fun Place.toDto(): PlaceDto = PlaceDto(
    route = when (val r = route) {
        Route.Inbox -> RouteDto.Inbox
        Route.Problems -> RouteDto.Problems
        Route.Trash -> RouteDto.Trash
        Route.Projects -> RouteDto.Projects
        is Route.Project -> RouteDto.Project(r.name)
        is Route.Notes -> RouteDto.Notes(r.name)
        Route.Loose -> RouteDto.Loose
        is Route.Folder -> RouteDto.Folder(r.path)
    },
    pick = when (val p = pick) {
        is Pick.Card -> PickDto.Card(p.id)
        is Pick.Note -> PickDto.Note(p.path)
        else -> null
    },
    source = source,
    from = from?.toDto(),
    page = page,
)

private fun PlaceDto.toPlace(): Place? {
    val mapped = when (val r = route) {
        RouteDto.LegacyVault -> return from?.toPlace()
        RouteDto.Inbox -> Route.Inbox
        RouteDto.Problems -> Route.Problems
        RouteDto.Trash -> Route.Trash
        RouteDto.Projects -> Route.Projects
        is RouteDto.Project -> Route.Project(r.name)
        is RouteDto.Notes -> Route.Notes(r.name)
        RouteDto.Loose -> Route.Loose
        is RouteDto.Folder -> Route.Folder(r.path)
    }
    return Place(
        route = mapped,
        pick = when (val p = pick) {
            is PickDto.Card -> Pick.Card(p.id)
            is PickDto.Note -> Pick.Note(p.path)
            null -> null
        },
        source = source,
        from = from?.toPlace(),
        page = page,
    )
}
