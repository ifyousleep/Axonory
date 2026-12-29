@file:Suppress("MatchingDeclarationName")

package com.ifyou.axonory.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.search.SearchHit
import com.ifyou.axonory.search.SearchKind
import com.ifyou.axonory.search.SearchSort
import com.ifyou.axonory.search.SearchState
import com.ifyou.axonory.texts.UNTITLED
import com.ifyou.axonory.texts.label
import com.ifyou.axonory.texts.searchPartialHint
import com.ifyou.axonory.texts.searchResultCount
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.common.Banner
import com.ifyou.axonory.ui.common.ChoicePill
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.Pill
import com.ifyou.axonory.ui.common.PriorityBadge
import com.ifyou.axonory.ui.common.ProjectPlate
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.common.spokenRes

@Immutable
internal class SearchActions(
    val close: () -> Unit = {},
    val type: (String) -> Unit = {},
    val kind: (SearchKind?) -> Unit = {},
    val project: (String?) -> Unit = {},
    val openOnly: (Boolean) -> Unit = {},
    val sort: (SearchSort) -> Unit = {},
    val clear: () -> Unit = {},
    val select: (SearchHit) -> Unit = {},
)

@Composable
internal fun SearchScreen(editor: Editor) {
    val search = editor.search
    val actions = remember(search) {
        SearchActions(
            close = search::close,
            type = search::type,
            kind = search::kind,
            project = search::project,
            openOnly = search::openOnly,
            sort = search::sort,
            clear = search::clear,
            select = search::select,
        )
    }
    SearchPage(search.state, search.notice, !LocalVisualBusy.current, actions)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchPage(state: SearchState, notice: String?, enabled: Boolean, actions: SearchActions) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        try {
            focus.requestFocus()
        } catch (_: IllegalStateException) {
        }
    }
    Column(Modifier.fillMaxSize()) {
        SearchBar(state.query, enabled, focus, actions)
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.working) {
            SearchFilters(state, enabled, actions)
        }
        if (notice != null) {
            Banner(notice, inset.padding(top = Space.s), tone = Tone.ATTENTION)
        }
        if (state.partial && state.working) {
            Text(
                searchPartialHint(state.indexed, state.count),
                inset.padding(top = Space.s).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val hits = state.hits
        if (hits.isNotEmpty() || state.query.isNotEmpty() || state.hasFilters) {
            Text(
                searchResultCount(hits.size, state.total),
                inset.padding(top = Space.s, bottom = Space.xs).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (hits.isEmpty()) {
            EmptyState(
                R.drawable.search,
                stringResource(
                    if (state.query.isEmpty() &&
                        !state.hasFilters
                    ) {
                        R.string.search_empty_initial
                    } else {
                        R.string.search_empty_matches
                    },
                ),
                Modifier.weight(1f),
            )
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = Space.l, end = Space.l, top = Space.xs, bottom = Space.xl),
                verticalArrangement = Arrangement.spacedBy(Space.joint),
            ) {
                itemsIndexed(hits, key = { _, hit -> hit.version.noteId }) { index, hit ->
                    BlockRow(
                        index = index,
                        count = hits.size,
                        onClick = { actions.select(hit) },
                        enabled = enabled,
                    ) {
                        SearchHitContent(hit)
                    }
                }
            }
        }
        Box(Modifier.aboveBar())
    }
}

@Composable
private fun SearchBar(query: String, enabled: Boolean, focus: FocusRequester, actions: SearchActions) {
    val searchCd = stringResource(R.string.search_vault_cd)
    val keyboard = LocalSoftwareKeyboardController.current
    val fieldState = rememberTextFieldState(initialText = query)
    var lastTyped by remember { mutableStateOf(query) }
    val latestQuery by rememberUpdatedState(query)
    val latestActions by rememberUpdatedState(actions)
    LaunchedEffect(query) {
        if (query != lastTyped && fieldState.text.toString() != query) {
            lastTyped = query
            fieldState.setTextAndPlaceCursorAtEnd(query)
        }
    }
    LaunchedEffect(fieldState) {
        snapshotFlow { fieldState.text.toString() }.collect { text ->
            if (text != latestQuery) {
                lastTyped = text
                latestActions.type(text)
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Space.xs, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        IconButton(actions.close, enabled = enabled) {
            Icon(painterResource(R.drawable.back), stringResource(R.string.action_back))
        }
        Surface(
            Modifier.weight(1f).heightIn(min = 48.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = Space.m, end = Space.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                Icon(
                    painterResource(R.drawable.search),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            stringResource(R.string.search_placeholder),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        state = fieldState,
                        enabled = enabled,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = searchCd },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        onKeyboardAction = { keyboard?.hide() },
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton({ actions.type("") }, enabled = enabled) {
                        Icon(painterResource(R.drawable.close), stringResource(R.string.search_clear_cd))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchFilters(state: SearchState, enabled: Boolean, actions: SearchActions) {
    var projectMenu by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    FlowRow(
        inset.fillMaxWidth().padding(top = Space.xs),
        horizontalArrangement = Arrangement.spacedBy(Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        ChoicePill(stringResource(R.string.search_all), state.filter.kind == null, { if (enabled) actions.kind(null) })
        ChoicePill(stringResource(R.string.search_projects), state.filter.kind == SearchKind.PROJECT, {
            if (enabled) actions.kind(SearchKind.PROJECT)
        })
        ChoicePill(stringResource(R.string.search_tasks), state.filter.kind == SearchKind.TASK, {
            if (enabled) actions.kind(SearchKind.TASK)
        })
        ChoicePill(stringResource(R.string.search_notes), state.filter.kind == SearchKind.NOTE, {
            if (enabled) actions.kind(SearchKind.NOTE)
        })
        ChoicePill(stringResource(R.string.search_inbox), state.filter.kind == SearchKind.INBOX, {
            if (enabled) actions.kind(SearchKind.INBOX)
        })
        Box {
            ChoicePill(
                state.filter.project ?: stringResource(R.string.search_all_projects),
                state.filter.project != null,
                { if (enabled) projectMenu = true },
                trailing = R.drawable.expand,
            )
            DropdownMenu(projectMenu, { projectMenu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.search_all_projects)) },
                    onClick = {
                        projectMenu = false
                        actions.project(null)
                    },
                )
                for (name in state.projects) {
                    DropdownMenuItem(
                        text = { Text(name) },
                        onClick = {
                            projectMenu = false
                            actions.project(name)
                        },
                    )
                }
            }
        }
        ChoicePill(
            stringResource(R.string.search_open_only),
            state.filter.openOnly,
            { if (enabled) actions.openOnly(!state.filter.openOnly) },
        )
        Box {
            Pill(
                sortLabel(state.sort),
                onClick = { if (enabled) sortMenu = true },
                enabled = enabled,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                trailing = R.drawable.expand,
            )
            DropdownMenu(sortMenu, { sortMenu = false }) {
                for (option in SearchSort.entries) {
                    DropdownMenuItem(
                        text = { Text(sortLabel(option)) },
                        onClick = {
                            sortMenu = false
                            actions.sort(option)
                        },
                    )
                }
            }
        }
        if (state.hasFilters || state.query.isNotEmpty()) {
            TextButton(actions.clear, enabled = enabled) {
                Text(stringResource(R.string.search_reset))
            }
        }
    }
}

@Composable
private fun sortLabel(sort: SearchSort) = stringResource(
    when (sort) {
        SearchSort.RELEVANCE -> R.string.search_sort_relevance
        SearchSort.TITLE -> R.string.search_sort_title
        SearchSort.PATH -> R.string.search_sort_path
    },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchHitContent(hit: SearchHit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = Space.m, vertical = Space.m),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalAlignment = Alignment.Top,
    ) {
        SearchLeadingIcon(hit)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.s),
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                Text(
                    hit.title ?: UNTITLED,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (hit.status ==
                        TaskStatus.DONE
                    ) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                hit.priority?.let { priority ->
                    PriorityBadge(priority, stringResource(priority.spokenRes))
                }
                if (hit.invalid) {
                    Icon(
                        painterResource(R.drawable.warning),
                        contentDescription = stringResource(R.string.search_invalid_cd),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.attention.color,
                    )
                }
            }
            val meta = listOfNotNull(hit.kind.label, hit.project, hit.path.replace("/", " / ")).joinToString(" · ")
            Text(
                meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!hit.snippet.isNullOrEmpty()) {
                Text(
                    hit.snippet.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SearchLeadingIcon(hit: SearchHit) {
    when (hit.kind) {
        SearchKind.PROJECT -> ProjectPlate(hit.project ?: hit.title ?: "?", size = 32.dp)

        SearchKind.TASK -> {
            val (icon, tint) = when (hit.status) {
                TaskStatus.ACTIVE -> R.drawable.active to MaterialTheme.colorScheme.primary
                TaskStatus.BLOCKED -> R.drawable.blocked to MaterialTheme.attention.color
                TaskStatus.DONE -> R.drawable.done to MaterialTheme.colorScheme.onSurfaceVariant
                else -> R.drawable.circle to MaterialTheme.colorScheme.outline
            }
            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp), tint = tint)
            }
        }

        SearchKind.INBOX -> Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(R.drawable.inbox),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SearchKind.NOTE -> Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(R.drawable.file),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
