@file:Suppress("MatchingDeclarationName")

package com.ifyou.axonory.ui.search

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Bar
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.IconPlate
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
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.BackButton
import com.ifyou.axonory.ui.common.Banner
import com.ifyou.axonory.ui.common.BarButton
import com.ifyou.axonory.ui.common.Chevron
import com.ifyou.axonory.ui.common.ChoicePill
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.Picker
import com.ifyou.axonory.ui.common.PriorityBadge
import com.ifyou.axonory.ui.common.ProjectPlate
import com.ifyou.axonory.ui.common.StatusGlyph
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
    val actions = remember(editor, search) {
        SearchActions(
            close = { if (!editor.busy && search.open) search.close() },
            type = { if (search.open) search.type(it) },
            kind = { if (search.open) search.kind(it) },
            project = { if (search.open) search.project(it) },
            openOnly = { if (search.open) search.openOnly(it) },
            sort = { if (search.open) search.sort(it) },
            clear = { if (search.open) search.clear() },
            select = { if (search.open) search.select(it) },
        )
    }
    SearchPage(search.state, search.notice, !LocalVisualBusy.current, actions)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchPage(state: SearchState, notice: String?, enabled: Boolean, actions: SearchActions) {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var autoFocused by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.open) {
        if (state.open && !autoFocused) {
            autoFocused = true
            try {
                focus.requestFocus()
            } catch (_: IllegalStateException) {
            }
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
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // The Search nav entry survives result navigation, including cancelled predictive Back.
        val listState = rememberSaveable(state.answered, saver = LazyListState.Saver) { LazyListState() }
        val hits = state.hits
        if (hits.isNotEmpty() || state.query.isNotEmpty() || state.hasFilters) {
            Row(
                inset.fillMaxWidth().padding(top = Space.m, bottom = Space.s),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                Text(
                    searchResultCount(hits.size, state.total),
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.hasFilters || state.query.isNotEmpty()) {
                    TextButton(actions.clear, enabled = enabled) { Text(stringResource(R.string.search_reset)) }
                }
            }
        }
        if (hits.isEmpty()) {
            EmptyState(
                R.drawable.search,
                stringResource(
                    if (state.query.isEmpty() && !state.hasFilters) R.string.search_empty_initial else R.string.search_empty_matches,
                ),
                Modifier.weight(1f),
            )
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(start = Space.l, end = Space.l, bottom = Space.xl),
                verticalArrangement = Arrangement.spacedBy(Space.joint),
            ) {
                itemsIndexed(hits, key = { _, hit -> hit.version.noteId }) { index, hit ->
                    BlockRow(
                        index = index,
                        count = hits.size,
                        onClick = {
                            focusManager.clearFocus()
                            keyboard?.hide()
                            actions.select(hit)
                        },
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
    Bar(leading = { BackButton(enabled, back = actions.close) }) {
        Surface(
            // The end of the field stands above the end of the rows.
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(end = Space.s),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = Space.l),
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
                    BarButton(R.drawable.close, stringResource(R.string.search_clear_cd), enabled) { actions.type("") }
                }
            }
        }
    }
}

/** What is looked for, and below it where and in which order. In large letters the choices wrap, as a row would hide most of them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchFilters(state: SearchState, enabled: Boolean, actions: SearchActions) {
    if (LocalDensity.current.fontScale > 1.3f) {
        FlowRow(inset.fillMaxWidth(), Arrangement.spacedBy(Space.s), Arrangement.spacedBy(Space.xs)) {
            KindPills(state.filter.kind, enabled, actions)
            PlacePills(state, enabled, actions)
        }
        return
    }
    Column(Modifier.padding(vertical = Space.xs), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        PillRow { KindPills(state.filter.kind, enabled, actions) }
        PillRow { PlacePills(state, enabled, actions) }
    }
}

/** The row runs to both edges of the window, and its first pill stands on the edge of the cards. */
@Composable
private fun PillRow(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.l),
    Arrangement.spacedBy(Space.s),
    Alignment.CenterVertically,
    content,
)

@Composable
private fun KindPills(chosen: SearchKind?, enabled: Boolean, actions: SearchActions) {
    val kinds = listOf(
        null to R.string.search_all,
        SearchKind.PROJECT to R.string.search_projects,
        SearchKind.TASK to R.string.search_tasks,
        SearchKind.NOTE to R.string.search_notes,
        SearchKind.INBOX to R.string.search_inbox,
    )
    for ((kind, label) in kinds) ChoicePill(stringResource(label), chosen == kind, { if (enabled) actions.kind(kind) })
}

@Composable
private fun PlacePills(state: SearchState, enabled: Boolean, actions: SearchActions) {
    var projects by remember { mutableStateOf(false) }
    var sorts by remember { mutableStateOf(false) }
    val all = stringResource(R.string.search_all_projects)
    if (projects) {
        Picker(
            stringResource(R.string.task_project_label),
            listOf<String?>(null) + state.projects,
            state.filter.project,
            { it ?: all },
            { projects = false },
            sign = {
                if (it == null) AppIcon(R.drawable.bullets, tint = MaterialTheme.colorScheme.onSurfaceVariant) else ProjectPlate(it, 28.dp)
            },
            choose = actions.project,
        )
    }
    if (sorts) {
        val labels = SearchSort.entries.associateWith { sortLabel(it) }
        Picker(
            stringResource(R.string.search_sort),
            SearchSort.entries,
            state.sort,
            { labels.getValue(it) },
            { sorts = false },
            choose = actions.sort,
        )
    }
    ChoicePill(
        state.filter.project ?: all,
        state.filter.project != null,
        { if (enabled) projects = true },
        trailing = R.drawable.expand,
    )
    ChoicePill(stringResource(R.string.search_open_only), state.filter.openOnly, {
        if (enabled) actions.openOnly(!state.filter.openOnly)
    })
    ChoicePill(sortLabel(state.sort), false, { if (enabled) sorts = true }, trailing = R.drawable.expand)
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
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalAlignment = Alignment.CenterVertically,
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
                    color = with(MaterialTheme.colorScheme) { if (hit.status == TaskStatus.DONE) onSurfaceVariant else onSurface },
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
                style = MaterialTheme.typography.bodyMedium,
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
        Chevron()
    }
}

/** The plate or the glyph that the thing has in its own list. All of them take the room of a plate, so the names stand below each other. */
@Composable
private fun SearchLeadingIcon(hit: SearchHit) = Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
    when (hit.kind) {
        SearchKind.PROJECT -> ProjectPlate(hit.project ?: hit.title ?: "?")
        SearchKind.TASK -> StatusGlyph(hit.status ?: TaskStatus.OPEN)
        SearchKind.INBOX -> IconPlate(accent = false) { AppIcon(R.drawable.inbox) }
        SearchKind.NOTE -> IconPlate(accent = false) { AppIcon(R.drawable.file) }
    }
}
