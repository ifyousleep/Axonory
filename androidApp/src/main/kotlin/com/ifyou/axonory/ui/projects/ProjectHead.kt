package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.key
import androidx.compose.ui.res.stringResource
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.texts.destinationHint
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.PageTitle
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.views.Backlog

/** The name of the project and the choice between its two lists. The choice stays in sight. */
@OptIn(ExperimentalMaterial3Api::class)
internal fun LazyListScope.projectHead(board: Backlog, project: String, notes: Boolean, enabled: Boolean, actions: ProjectActions) {
    item(key = "/title") { PageTitle(project) }
    stickyHeader(key = "/tabs") {
        SecondaryTabRow(if (notes) 1 else 0, containerColor = MaterialTheme.colorScheme.surface) {
            Tab(
                !notes,
                { actions.prefer(project, false) },
                text = { Text(stringResource(R.string.projects_tab_backlog, board.openTasks.size)) },
            )
            Tab(
                notes,
                { actions.prefer(project, true) },
                text = { Text(stringResource(R.string.projects_tab_notes, board.filedCount)) },
            )
        }
    }
    if (board.destination == null) {
        item(key = "/hint") {
            Column(inset.padding(top = Space.s), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Notice(board.destinationHint.orEmpty())
                if (!board.hasDescription(project)) {
                    TextButton(
                        { actions.propose(FormKind.Project, project) },
                        enabled = enabled,
                    ) { Text(stringResource(R.string.projects_create_description)) }
                }
            }
        }
    }
}
