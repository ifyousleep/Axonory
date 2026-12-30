package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.outdented
import com.ifyou.axonory.designsystem.project
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.texts.destinationHint
import com.ifyou.axonory.texts.progressText
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.Options
import com.ifyou.axonory.ui.common.ProjectPlate
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.views.Backlog

/** The name of the project and the choice between its two lists. The choice stays in sight. */
internal fun LazyListScope.projectHead(board: Backlog, project: String, notes: Boolean, enabled: Boolean, actions: ProjectActions) {
    item(key = "/title") { ProjectTitle(board, project) }
    stickyHeader(key = "/tabs") {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Box(inset.padding(vertical = Space.s)) {
                val labels = listOf(
                    stringResource(R.string.projects_tab_backlog, board.openTasks.size),
                    stringResource(R.string.projects_tab_notes, board.filedCount),
                )
                Options(labels, if (notes) 1 else 0, enabled = true, Role.Tab) { actions.prefer(project, it == 1) }
            }
        }
    }
    if (board.destination == null) {
        item(key = "/hint") {
            Column(inset.padding(top = Space.s), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Notice(board.destinationHint.orEmpty(), Modifier)
                if (!board.hasDescription(project)) {
                    TextButton(
                        { actions.propose(FormKind.Project, project) },
                        Modifier.outdented(),
                        enabled = enabled,
                    ) { Text(stringResource(R.string.projects_create_description)) }
                }
            }
        }
    }
}

/** Tells when the title of a page, the first item of its list, scrolls away and comes back. */
@Composable
internal fun TitleWatch(list: LazyListState, tell: (Boolean) -> Unit) {
    val latest by rememberUpdatedState(tell)
    LaunchedEffect(list) {
        snapshotFlow { list.firstVisibleItemIndex > 0 }.collect { latest(it) }
    }
}

/** The name of the project and how far it has come. */
@Composable
private fun ProjectTitle(board: Backlog, project: String) {
    val done = board.doneTasks.size
    val total = board.totalTasks
    Column(inset.padding(top = Space.xs, bottom = Space.s), Arrangement.spacedBy(Space.l)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            ProjectPlate(project, 56.dp)
            Column {
                Text(project, Modifier.semantics { heading() }, style = MaterialTheme.typography.project)
                Text(board.progressText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (total > 0) {
            // The line above says the same in words.
            LinearProgressIndicator(
                { done.toFloat() / total },
                Modifier.fillMaxWidth().height(6.dp).clearAndSetSemantics {},
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
        }
    }
}
