# Changelog

## Unreleased

- First launch now separates creating or opening a local vault, trying an isolated sample and importing a separate copy of a folder. The interface explains which notes survive uninstall and how to save a durable copy. Both platforms distinguish private vaults from user-selected folders.
- Global vault search and quick switching on both platforms: title, path, properties, tags and body, type/project/open-only filters, sorting and recent/context ordering. Search uses a rebuildable device-local full-text index and never opens a stale result. Android also has find-in-note.
- Project backlog filters on both platforms use the same shared rules for status, priority, counts and collapsed done groups.
- Android: wider windows show a list and matching detail side by side, with a rail and compact list controls. Narrow windows retain single-pane navigation and Back behavior.
- Project/task forms hide advanced path and file-name controls by default. New tasks may have no priority; the absent field is omitted from new Markdown files. Android focuses the title, announces the current vault and gives editor actions accessible labels and touch targets.
- macOS completes draft and Inbox writes asynchronously before allowing the app to quit, without blocking the main thread. A refused write keeps the app and data available.
- Android: returning from Files or Trash returns to the originating area; quick capture and its Back path preserve project context.

- New look on both platforms: softer shapes, a plate with a letter and a colour for every project, and the progress of a project above its tasks. The status word stands only next to blocked tasks and tasks in progress.
- Android: Inbox and Projects are switched in a floating bar within reach of a thumb, with the main action next to it. The appearance settings have a button of their own. Fields and choices are filled and have no borders, the icons are rounder, and the Markdown tools float above the text.
- The description of a task is shown as formatted text on both platforms: headings, lists, checkboxes, quotes and code.
- Links in the description of a task open the note that they name, on both platforms: a task as a card, a note as a formatted page (or its editor where appropriate), an entry in triage. Back returns through every card to the line that was left. A link to a heading shows this part of a card. A link that is missing, fits several files, names an attachment or leads out of the vault has a sign and says why it opens nothing. Following a link writes nothing and uses no network.
- macOS: a note opens as a formatted page to read, with links that work as in a task and a way back. ⌘E or the switch above it changes between reading and editing at the same place of the text, and undo survives it. A new or empty note opens in the editor, and so does one of more than 300,000 characters. Reading writes nothing.
- Android: a note opens as a formatted page to read, too. The pencil in its bar leads to the editor and the book back, at the same place of the text, and Ctrl+E does the same. Links work as in a task, and the back gesture shows the page below as it was left. Search in a note looks through the words of the page. After a restart a note is read or edited as before. The size of the editor text is now the size of the note text in both modes.
- macOS: the editor shows the markup. Headings, bold, italic, struck letters, code and the names of links look as on the page, and their signs step back. ⌘B and ⌘I in the new Format menu make the selected words or the word at the cursor bold or italic, and plain again. Every line of a selection gets its own signs, links and code stay whole, and one undo takes it all back. A note of more than 300,000 characters stays plain.
- Android: the editor shows the same markup as the page: blocks of code, quotes, numbers, struck letters, `_italic_` and Markdown links, too. Headings are larger than the text, and the signs step back. The bold and italic buttons follow the rules of macOS: they take the word at the cursor, and a second tap makes it plain again. A very long note or a note with more than 2,000 styled runs stays plain in the editor to bound the work done on each key. Both editors keep the source markers visible; Live Preview is not part of this release.
- Android: a long note with many list items no longer holds up the lists for half a minute.
- Triage says how many entries wait besides the open one and shows the future file name right under the title on Android.
- Android: a task is closed, reopened and given another priority from the list, without opening its card. A notice takes the last change back, unless the file has changed since. A task with unsaved text says why it stays. The list keeps its place and the focus when a row moves to another group.
- A priority can be taken away: "No priority" stands next to P0–P3 on both platforms. A comment beside it stays in the file, and the undo restores the line as it was.
- P0 is a priority of its own above P1 on both platforms: in the lists, the filter, the cards and the forms. Notes with `priority: P0` are no longer listed as unrecognized. No file is changed for that, and a word such as `urgent` stays unknown.
- Inbox triage proposes a title from the first line of the thought and a file name from the title. The file name is shown when it needs attention or on request. The project that was opened last is proposed, and nothing is guessed when no project has been opened.
- Triage can be undone from the notice about the filed entry. The entry returns to Inbox with its former text, properties, file name and place, and its form keeps what was entered. A file that has changed since, or a former name that is taken, stops the undo and nothing is changed. A project created during triage stays.
- A project can be created during triage, also in a vault without projects. The entry stays open with everything that has been entered, and the new project is chosen.
- Android: filing an entry opens the next one, as on macOS, with a link to the created record. The project stands next to the button that files the entry, in both orientations. The second tap of a double tap does not file the next entry.
- Wiki links inside code, HTML comments or behind a backslash do not count as links. A block of code may also have an indent or be closed by a longer run of backticks, and inline code may go on in the next line. The notes are read once more after the update.
- The core also knows Markdown links and embedded files, resolves relative paths and identifies notes with incoming links. A rename can be planned, shown, carried out with all links and taken back, and a note of the type `view` can keep a filter, an order and groups. The apps use it to follow links only: a rename there still leaves links as they are. The notes are read once more after the update.
- Notes with unsaved changes are marked in every list and pointed out after a restart. A task card or an Inbox entry offers to continue, save or discard them, and the editor can discard them too.
- The editor saves its text when you leave it for another note, card, list or vault. A conflict, a refused write or unfinished properties leave the text as an unsaved change. Quitting the app keeps a draft.
- Discarding changes keeps a copy on disk until the file has been compared again. An external edit, a full disk or a crash in between no longer loses the text.
- Android: fixed a crash when a task moves to another project.
- Android: a page is opaque and follows the finger during the predictive back gesture, and keeps its content until it has left the screen.
- Android: the pages are compared with reference pictures in both themes and in large letters.
- Moved `InboxStore` to `:feature:inbox`. The core no longer depends on a feature.
- Shared the editor's draft targeting and conflict decisions across Android and macOS.
- Added domain classification for Markdown notes and normalized project lookup keys. The vault format stays unchanged.
- Replaced `TaskRow.label` with `TaskRow.note` and moved `NoteKind` from `workflow` to `knowledge`.
- Split Android file adapters and theming into libraries and added SwiftPM navigation tests.
- Added JVM coverage reports, domain ABI checks and generated frontmatter regression cases.
- Required platform checks before release packaging and added SHA-256 checksums.
