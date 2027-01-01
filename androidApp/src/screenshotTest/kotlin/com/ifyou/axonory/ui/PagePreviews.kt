package com.ifyou.axonory.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.android.tools.screenshot.PreviewTest
import com.ifyou.axonory.R
import com.ifyou.axonory.ResourceAppStrings
import com.ifyou.axonory.cards.Level
import com.ifyou.axonory.cards.PendingCard
import com.ifyou.axonory.designsystem.Field
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.files.AppearancePreferences
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.inbox.Review
import com.ifyou.axonory.inbox.Thought
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.presentation.markdown
import com.ifyou.axonory.search.MatchSource
import com.ifyou.axonory.search.SearchHit
import com.ifyou.axonory.search.SearchKind
import com.ifyou.axonory.search.SearchState
import com.ifyou.axonory.texts.fileRows
import com.ifyou.axonory.texts.filedText
import com.ifyou.axonory.trash.Removing
import com.ifyou.axonory.ui.common.Banner
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.MarkdownPart
import com.ifyou.axonory.ui.common.PageTitle
import com.ifyou.axonory.ui.common.PriorityBadge
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.common.StatusPill
import com.ifyou.axonory.ui.common.TextLinks
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.common.gapBefore
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.drafts.UnsavedNotice
import com.ifyou.axonory.ui.forms.CreationPage
import com.ifyou.axonory.ui.forms.FormActions
import com.ifyou.axonory.ui.forms.NewFolderPage
import com.ifyou.axonory.ui.forms.PathPage
import com.ifyou.axonory.ui.inbox.CaptureActions
import com.ifyou.axonory.ui.inbox.CapturePage
import com.ifyou.axonory.ui.inbox.FiledSnackbar
import com.ifyou.axonory.ui.inbox.ReviewActions
import com.ifyou.axonory.ui.inbox.ReviewPage
import com.ifyou.axonory.ui.inbox.ReviewState
import com.ifyou.axonory.ui.notes.CardFrame
import com.ifyou.axonory.ui.notes.FilesPage
import com.ifyou.axonory.ui.notes.FolderActions
import com.ifyou.axonory.ui.notes.FolderPage
import com.ifyou.axonory.ui.notes.FolderState
import com.ifyou.axonory.ui.notes.NoteActions
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.ui.notes.NoteEditor
import com.ifyou.axonory.ui.notes.OpenNote
import com.ifyou.axonory.ui.projects.AlteredSnackbar
import com.ifyou.axonory.ui.projects.BacklogPage
import com.ifyou.axonory.ui.projects.LoosePage
import com.ifyou.axonory.ui.projects.NotesPage
import com.ifyou.axonory.ui.projects.ProjectActions
import com.ifyou.axonory.ui.projects.ProjectFolderPage
import com.ifyou.axonory.ui.projects.TaskActions
import com.ifyou.axonory.ui.projects.TaskCard
import com.ifyou.axonory.ui.projects.TaskProperties
import com.ifyou.axonory.ui.projects.alteredText
import com.ifyou.axonory.ui.search.SearchActions
import com.ifyou.axonory.ui.search.SearchPage
import com.ifyou.axonory.ui.trash.RemovalDialog
import com.ifyou.axonory.ui.trash.TrashList
import com.ifyou.axonory.ui.vault.AboutState
import com.ifyou.axonory.ui.vault.AboutVaultPage
import com.ifyou.axonory.ui.vault.AppearanceSection
import com.ifyou.axonory.ui.vault.AreaAction
import com.ifyou.axonory.ui.vault.AreaActions
import com.ifyou.axonory.ui.vault.AreaBar
import com.ifyou.axonory.ui.vault.BackupActions
import com.ifyou.axonory.ui.vault.BackupPage
import com.ifyou.axonory.ui.vault.BackupPageState
import com.ifyou.axonory.ui.vault.CopiesActions
import com.ifyou.axonory.ui.vault.CopiesPage
import com.ifyou.axonory.ui.vault.CopiesState
import com.ifyou.axonory.ui.vault.DemoActions
import com.ifyou.axonory.ui.vault.HomeBar
import com.ifyou.axonory.ui.vault.HubActions
import com.ifyou.axonory.ui.vault.HubPage
import com.ifyou.axonory.ui.vault.InboxPage
import com.ifyou.axonory.ui.vault.KnownVault
import com.ifyou.axonory.ui.vault.NewVaultScreen
import com.ifyou.axonory.ui.vault.ProjectsPage
import com.ifyou.axonory.ui.vault.SettingsActions
import com.ifyou.axonory.ui.vault.SettingsPage
import com.ifyou.axonory.ui.vault.SettingsState
import com.ifyou.axonory.ui.vault.Welcome
import com.ifyou.axonory.ui.vault.WelcomeActions
import com.ifyou.axonory.ui.vault.areaBarForm
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.window.Altered
import com.ifyou.axonory.window.Area
import com.ifyou.axonory.window.Details
import com.ifyou.axonory.window.Hindrance
import com.ifyou.axonory.window.Page
import com.ifyou.axonory.workflow.Trashed
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf

/** A tab with its bar, as the window shows it. */
@Composable
private fun TabPage(title: String, demo: DemoActions? = null, content: @Composable BoxScope.() -> Unit) = Column {
    HomeBar(title, enabled = true, search = {}, demo)
    Box(Modifier.weight(1f), content = content)
}

@PreviewTest
@ThemePreviews
@Composable
fun WelcomePreview() = PreviewPage { Welcome("", emptyMap(), mapOf("sample" to "Sample vault"), WelcomeActions()) }

@PreviewTest
@ThemePreviews
@Composable
fun NewVaultPreview() = PreviewPage { NewVaultScreen("Garden: spring", copy = false, busy = false, change = {}, close = {}, choose = {}) }

@PreviewTest
@ThemePreviews
@Composable
fun FirstStepPreview() = PreviewPage {
    TabPage(stringResource(R.string.area_inbox)) { InboxPage(Samples.empty, null, enabled = true, AreaActions()) }
}

@PreviewTest
@ThemePreviews
@Composable
fun InboxPreview() = PreviewPage {
    TabPage(stringResource(R.string.area_inbox)) {
        InboxPage(Samples.forest, null, enabled = true, AreaActions())
        AreaBar(Area.INBOX, Samples.forest.inbox.size, enabled = true, areaBarForm(411.dp, LocalDensity.current.fontScale), {
        }, AreaAction("Write", R.drawable.capture) {})
    }
}

@PreviewTest
@ThemePreviews
@Composable
fun ProjectsPreview() = PreviewPage {
    TabPage(stringResource(R.string.area_projects)) {
        ProjectsPage(Samples.forest, enabled = true, AreaActions())
        AreaBar(Area.PROJECTS, Samples.forest.inbox.size, enabled = true, areaBarForm(411.dp, LocalDensity.current.fontScale), {
        }, AreaAction("Project", R.drawable.plus) {})
    }
}

@PreviewTest
@ThemePreviews
@Composable
fun FilesPreview() = PreviewPage {
    val rows = fileRows(
        listOf(
            Item("Archive", directory = true),
            Item("Plan.md", directory = false, note = Samples.plan),
            Item("Reading.md", directory = false, hasDraft = true),
        ),
    )
    FilesPage(
        FolderState("Forest", rows, listed = true, demo = false, working = true, open = null, changed = false, Returning()),
        enabled = true,
        live = true,
        FolderActions(),
    )
}

@PreviewTest
@ThemePreviews
@Composable
fun DemoPreview() = PreviewPage {
    val rows = fileRows(listOf(Item("Garden", directory = true), Item("Plan.md", directory = false, note = Samples.plan)))
    TabPage(stringResource(R.string.area_files), DemoActions()) {
        FolderPage(
            FolderState("", rows, listed = true, demo = true, working = false, open = null, changed = false, Returning()),
            enabled = true,
            FolderActions(),
        )
    }
}

@PreviewTest
@ThemePreviews
@Composable
fun VaultPreview() = PreviewPage {
    TabPage(stringResource(R.string.vault_page_title)) {
        HubPage("Notes about the garden and the forest", enabled = true, HubActions())
        AreaBar(Area.FILES, Samples.forest.inbox.size, enabled = true, areaBarForm(411.dp, LocalDensity.current.fontScale), {
        }, AreaAction("Write", R.drawable.capture) {})
    }
}

@PreviewTest
@ThemePreviews
@Composable
fun CopiesPreview() = PreviewPage { CopiesPage(CopiesState(working = true, private = true), enabled = true, CopiesActions()) }

@PreviewTest
@ThemePreviews
@Composable
fun AboutVaultPreview() = PreviewPage {
    val id = "0d5c7f6e-2b1a-4c3d-9e8f-7a6b5c4d3e2f"
    val garden = KnownVault(id, "Garden", "Documents/Garden", linked = true)
    val other = KnownVault("b", "Sample vault", "Inside the app", linked = false)
    AboutVaultPage(AboutState(garden, garden.place, listOf(other)), enabled = true, {}, {})
}

private const val SMALL = "spec:width=360dp,height=800dp,dpi=160"
private const val WIDE = "spec:width=900dp,height=900dp,dpi=160"

@PreviewTest
@Preview(name = "Ru", device = SMALL, locale = "ru")
@Preview(name = "En", device = SMALL, locale = "en")
@Preview(name = "RuDark", device = SMALL, locale = "ru", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "EnLargeDark", device = SMALL, locale = "en", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "RuLarge", device = SMALL, locale = "ru", fontScale = 2f)
@Preview(name = "EnDark", device = SMALL, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "RuLargeDark", device = SMALL, locale = "ru", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "EnLarge", device = SMALL, locale = "en", fontScale = 2f)
@Preview(name = "Wide", device = WIDE, locale = "ru")
@Composable
fun LongAboutVaultPreview() = PreviewPage {
    val id = "0d5c7f6e-2b1a-4c3d-9e8f-7a6b5c4d3e2f"
    val path = "Внутренняя память/Audiobooks/ПроектыДлинноеИмяБезПробелов/2027/Axonory-$id"
    val vault = KnownVault(id, "Архив проектов и рабочих материалов за 2027 год", path, linked = true)
    val message = stringResource(R.string.vault_disconnected, path)
    AboutVaultPage(AboutState(vault, path, message = message), enabled = true, {}, {})
}

@PreviewTest
@ThemePreviews
@Composable
fun SettingsPreview() = PreviewPage {
    val scope = rememberCoroutineScope()
    val appearance = remember { AppearancePreferences(DefaultPreferences, scope) }
    SettingsPage(SettingsState(demo = false), enabled = true, SettingsActions()) {
        AppearanceSection(appearance)
    }
}

@PreviewTest
@ThemePreviews
@Composable
fun BackupPreview() = PreviewPage {
    BackupPage(BackupPageState(creating = true, R.string.backup_create, drafts = 2), enabled = true, BackupActions())
}

@PreviewTest
@ThemePreviews
@Composable
fun RestoredPreview() = PreviewPage {
    BackupPage(BackupPageState(creating = false, R.string.backup_restored, restored = true), enabled = true, BackupActions())
}

@PreviewTest
@ThemePreviews
@Composable
fun CapturePreview() = PreviewPage {
    CapturePage(Thought(open = true), TextFieldState("Call the nursery"), "Garden", null, emptyList(), enabled = true, CaptureActions())
}

@PreviewTest
@ThemePreviews
@Composable
fun UnsentThoughtPreview() = PreviewPage {
    CapturePage(
        Thought(open = true),
        TextFieldState("Call the nursery"),
        "Garden",
        "The folder is not available.",
        emptyList(),
        enabled = true,
        CaptureActions(),
    )
}

@PreviewTest
@ThemePreviews
@Composable
fun ReviewPreview() = PreviewPage {
    val review = Review(project = "Garden", title = "Call the nursery", priority = Priority.HIGH)
    val state = ReviewState(
        Samples.forest.inbox.first(),
        review,
        Samples.projects,
        name = "Call the nursery",
        flaw = null,
        filled = true,
        complete = true,
        message = "",
        left = 2,
    )
    ReviewPage(state, enabled = true, ReviewActions()) {}
}

@PreviewTest
@ThemePreviews
@Composable
fun BacklogPreview() = PreviewPage { BacklogPage(Samples.forest, "Forest", enabled = true, ProjectActions()) }

@PreviewTest
@ThemePreviews
@Composable
fun ProjectNotesPreview() = PreviewPage { NotesPage(Samples.forest, "Forest", enabled = true, Returning(), ProjectActions()) }

@PreviewTest
@ThemePreviews
@Composable
fun ProjectFolderPreview() = PreviewPage {
    Column {
        ScreenTopBar("", enabled = true, back = {})
        ProjectFolderPage(Samples.forest, "Forest", "Forest/Notes", enabled = true, Returning(), ProjectActions())
    }
}

@PreviewTest
@ThemePreviews
@Composable
fun EmptyProjectFolderPreview() = PreviewPage {
    Column {
        ScreenTopBar("", enabled = true, back = {})
        ProjectFolderPage(Samples.forest, "Forest", "Forest/Design", enabled = true, Returning(), ProjectActions())
    }
}

@PreviewTest
@ThemePreviews
@Composable
fun LooseNotesPreview() = PreviewPage { LoosePage(Samples.loose, enabled = true, Returning(), ProjectActions()) }

@PreviewTest
@ThemePreviews
@Composable
fun TaskCardPreview() = PreviewPage {
    TaskCard(
        requireNotNull(Samples.plan.projectTask),
        Samples.projects,
        Details(Samples.plan.version.noteId, Samples.text.substringAfter("\n\n"), null, Samples.ways),
        pending = null,
        enabled = true,
        TaskActions(),
    )
}

/** The same card while its text is edited. */
@PreviewTest
@ThemePreviews
@Composable
fun EditedTaskPreview() = PreviewPage {
    val (notes, note) = sampleNote(Samples.text.substringAfter("\n\n"), pageable = false)
    val card = CardFrame("Plant cedar", done = {}) {
        val task = requireNotNull(Samples.plan.projectTask)
        TaskProperties(task, Samples.projects, pending = null, editable = true, TaskActions(), slim = true)
    }
    NoteEditor(notes, note, enabled = true, writable = true, beside = false, NoteActions(), card)
}

/** A link to a note and all links that open nothing. */
@PreviewTest
@ThemePreviews
@Composable
fun LinkedCardPreview() = PreviewPage {
    Column(Modifier.padding(Space.l)) {
        val links = TextLinks({ Samples.way(it.note?.target ?: "https") }, {})
        val blocks = markdown(Samples.links)
        blocks.forEachIndexed { i, block ->
            MarkdownPart(block, links, Modifier.padding(top = gapBefore(blocks.getOrNull(i - 1), block)))
        }
    }
}

/** One task is being closed, another one loses its priority. */
@PreviewTest
@ThemePreviews
@Composable
fun PendingBacklogPreview() = PreviewPage {
    val (first, second) = Samples.forest.openTasks.map { it.note.version.noteId }
    val pending = listOf(PendingCard(first, status = TaskStatus.DONE), PendingCard(second, priority = Level(null)))
    BacklogPage(Samples.forest, "Forest", enabled = true, ProjectActions(), pending = pending.associateBy { it.id })
}

@PreviewTest
@ThemePreviews
@Composable
fun AlteredBacklogPreview() = PreviewPage {
    Box {
        BacklogPage(Samples.forest, "Forest", enabled = true, ProjectActions())
        val done = Samples.forest.doneTasks.first().note
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 84.dp)) {
            AlteredSnackbar(alteredText(Altered(done, before = Samples.plan))) {}
        }
    }
}

@PreviewTest
@ThemePreviews
@Composable
fun UnsavedBacklogPreview() = PreviewPage {
    Column {
        UnsavedNotice(listOf(Samples.plan), enabled = true) {}
        BacklogPage(Samples.forest, "Forest", enabled = true, ProjectActions(), drafts = setOf(Samples.plan.version.noteId))
    }
}

@PreviewTest
@ThemePreviews
@Composable
fun UnsavedInboxPreview() = PreviewPage {
    val row = Samples.forest.inbox.first()
    Column {
        HomeBar(stringResource(R.string.area_inbox), enabled = true, search = {})
        UnsavedNotice(listOf(Samples.plan, Samples.note("Reading.md")), enabled = true) {}
        InboxPage(Samples.forest, null, enabled = true, AreaActions(), drafts = setOf(row.expected.noteId))
    }
}

@PreviewTest
@ThemePreviews
@Composable
fun UnsavedTaskPreview() = PreviewPage {
    TaskCard(
        requireNotNull(Samples.plan.projectTask),
        Samples.projects,
        Details(Samples.plan.version.noteId, Samples.text.substringAfter("\n\n"), Hindrance.DRAFT, Samples.ways),
        pending = null,
        enabled = true,
        TaskActions(),
    )
}

@PreviewTest
@ThemePreviews
@Composable
fun FiledReviewPreview() = PreviewPage {
    val state = ReviewState(
        Samples.forest.inbox.first(),
        Review(project = "Garden", title = "Call the nursery"),
        Samples.projects,
        name = "Call the nursery",
        flaw = null,
        filled = false,
        complete = true,
        message = "",
    )
    val notice = @Composable { FiledSnackbar(filedText(task = true, "Garden: beds and paths"), undo = {}, open = {}) }
    ReviewPage(state, enabled = true, ReviewActions(), notice = notice) {}
}

@PreviewTest
@ThemePreviews
@Composable
fun UnsavedReviewPreview() = PreviewPage {
    val review = Review(project = "Garden", title = "Call the nursery")
    val state = ReviewState(
        Samples.forest.inbox.first(),
        review,
        Samples.projects,
        name = "Call the nursery",
        flaw = null,
        filled = true,
        complete = true,
        message = "",
        unsaved = true,
    )
    ReviewPage(state, enabled = true, ReviewActions()) {}
}

@PreviewTest
@ThemePreviews
@Composable
fun NewTaskPreview() = PreviewPage {
    CreationPage(Samples.form(FormKind.Task, "Plant cedar", "Forest"), Samples.projects, busy = false, FormActions())
}

@PreviewTest
@ThemePreviews
@Composable
fun NewFilePreview() = PreviewPage { PathPage(Samples.form(FormKind.Note, "Soil"), enabled = true, type = {}, FormActions()) }

@PreviewTest
@ThemePreviews
@Composable
fun NewFolderPreview() = PreviewPage { NewFolderPage(Samples.folderForm("Architecture", "Forest"), busy = false, FormActions()) }

@PreviewTest
@ThemePreviews
@Composable
fun NewFolderApartPreview() = PreviewPage {
    NewFolderPage(Samples.folderForm("Architecture", "Ideas/Later"), busy = false, FormActions())
}

@PreviewTest
@ThemePreviews
@Composable
fun NotePreview() = NotePreviewContent()

@PreviewTest
@ThemePreviews
@Composable
fun ReadNotePreview() = NotePreviewContent(Details(Samples.plan.version.noteId, Samples.text, null, Samples.ways))

@Composable
private fun NotePreviewContent(page: Details? = null) = PreviewPage {
    val (notes, note) = sampleNote(Samples.text, page)
    NoteEditor(notes, note, enabled = true, writable = true, beside = false, NoteActions())
}

@Composable
private fun sampleNote(
    text: String,
    page: Details? = null,
    pageable: Boolean = true,
    dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
): Pair<NoteController, OpenNote> {
    val scope = rememberCoroutineScope()
    val strings = ResourceAppStrings(LocalContext.current)
    val notes = remember {
        NoteController(Session(Writer(scope, dispatcher, scope, strings)))
            .apply { show(Page(SampleDocument(Samples.plan, text), Samples.plan), kept = false) }
    }
    val document = requireNotNull(notes.document)
    val status = notes.status
    return notes to OpenNote(document, notes.opened, notes.title, status, notes.textState, "", page, pageable, readable = pageable)
}

@PreviewTest
@ThemePreviews
@Composable
fun TrashPreview() = PreviewPage {
    val items = listOf(Trashed(Samples.plan.version, NOON, Samples.plan), Trashed(Samples.note("Forest/Lost.md").version, NOON, null))
    TrashList(items, purging = null, enabled = true, send = {})
}

@PreviewTest
@ThemePreviews
@Composable
fun RemovalPreview() = PreviewPage {
    val project = requireNotNull(Samples.forest.description("Forest"))
    RemovalDialog(Removing(project, Samples.forest.impact(project.version.noteId)), enabled = true, send = {})
}

@PreviewTest
@ThemePreviews
@Composable
fun AppearancePreview() = PreviewPage {
    val scope = rememberCoroutineScope()
    AppearanceSection(remember { AppearancePreferences(DefaultPreferences, scope) })
}

@PreviewTest
@ThemePreviews
@Composable
fun ComponentsPreview() = PreviewPage {
    Column(Modifier.padding(bottom = Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
        ScreenTopBar("Projects", enabled = true, back = {})
        PageTitle("Inbox", "3 entries wait for triage")
        Banner("File modified on disk", inset, tone = Tone.ATTENTION)
        Banner("Write failed", inset, tone = Tone.DANGER)
        Row(inset, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            PriorityBadge(Priority.URGENT, "urgent priority")
            PriorityBadge(Priority.HIGH, "high priority")
            PriorityBadge(Priority.MEDIUM, "medium priority")
            PriorityBadge(Priority.LOW, "low priority")
            PriorityBadge(null, "no priority")
            StatusPill("Draft saved", iconRes = R.drawable.write)
        }
        Field("Call: the nursery", {}, "File name", inset, hint = "The name has a symbol that files cannot have", isError = true)
        EmptyState(R.drawable.inbox, "Everything is triaged", subtitle = "Capture a new thought here.")
    }
}

@PreviewTest
@ThemePreviews
@Composable
fun SearchPreview() = PreviewPage {
    val hits = listOf(
        SearchHit(
            Samples.plan.version,
            SearchKind.TASK,
            Samples.plan.title,
            Samples.plan.path,
            Samples.plan.project,
            Samples.plan.status,
            Samples.plan.priority,
            "Buy cedar saplings from the nursery",
            MatchSource.TITLE,
            1000,
            invalid = false,
        ),
        SearchHit(
            Samples.note("Forest/Soil.md").version,
            SearchKind.NOTE,
            "Soil notes",
            "Forest/Soil.md",
            "Forest",
            null,
            null,
            "Rich loam and drainage notes",
            MatchSource.BODY,
            240,
            invalid = false,
        ),
    )
    SearchPage(
        SearchState(
            open = true,
            query = "cedar",
            hits = hits,
            total = hits.size,
            partial = true,
            indexed = 12,
            count = 40,
            projects = Samples.projects,
            working = true,
        ),
        notice = null,
        enabled = true,
        actions = SearchActions(),
    )
}

/** 15 April 2026 at noon in Greenwich: almost everywhere the same day. */
private const val NOON = 1_776_254_400_000

private object DefaultPreferences : DataStore<Preferences> {
    override val data = flowOf(emptyPreferences())
    override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(emptyPreferences())
}
