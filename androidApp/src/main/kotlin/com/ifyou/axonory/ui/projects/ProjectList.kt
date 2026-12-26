package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.IconPlate
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.texts.notesCount
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.Heading
import com.ifyou.axonory.ui.common.RowText
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.common.tint
import com.ifyou.axonory.views.Backlog

internal class ProjectList(val notes: Map<String?, List<KnowledgeNote>>, val described: List<String>, val legacy: List<String>)

@Composable
internal fun rememberProjectGroups(board: Backlog): ProjectList = remember(board) {
    val notes = board.projectNotes.groupBy { it.project }
    val (described, legacy) = board.projects.partition { board.hasDescription(it) }
    ProjectList(notes, described, legacy)
}

internal fun LazyListScope.projects(board: Backlog, groups: ProjectList, enabled: Boolean, open: (String) -> Unit, openLoose: () -> Unit) {
    val notes = groups.notes
    val described = groups.described
    val legacy = groups.legacy
    if (board.projects.isEmpty()) {
        item(key = "/empty", contentType = "empty") {
            EmptyState(R.drawable.projects, stringResource(R.string.projects_empty))
        }
    }
    fun rows(names: List<String>) {
        itemsIndexed(names, key = { _, name -> name }, contentType = { _, _ -> "project" }) { index, name ->
            val descriptions = notes[name].orEmpty()
            val prefix = when (descriptions.size) {
                0 -> stringResource(
                    if (board.hasDescription(name)) R.string.projects_check_name else R.string.projects_no_description,
                ) + " · "

                1 -> ""

                else -> stringResource(R.string.projects_multiple_descriptions)
            }
            val extent = board.extent(name).text
            val subtitle = prefix + if (prefix.isEmpty()) extent else extent.replaceFirstChar(Char::lowercase)
            BlockRow(index, names.size, inset, { open(name) }, enabled) {
                IconPlate(accent = descriptions.isNotEmpty()) {
                    AppIcon(if (descriptions.isEmpty()) R.drawable.folder else R.drawable.projects)
                }
                RowText(name, subtitle)
                AppIcon(R.drawable.next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    rows(described)
    if (legacy.isNotEmpty() || board.loose.isNotEmpty()) {
        item(key = "/attention", contentType = "heading") { Heading(stringResource(R.string.projects_attention_heading)) }
    }
    rows(legacy)
    if (board.loose.isNotEmpty()) {
        item(key = "/loose", contentType = "loose") {
            // A way to other notes and not one more project, so it stands apart from the rows above.
            BlockRow(0, 1, inset.padding(top = if (legacy.isEmpty()) 0.dp else Space.s), openLoose, enabled) {
                IconPlate(accent = false) { AppIcon(R.drawable.file) }
                RowText(stringResource(R.string.projects_loose_title), notesCount(board.loose.size))
                AppIcon(R.drawable.next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
