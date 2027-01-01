# ADR 0005 — Contracts of knowledge, links, attachments and views

Accepted on 2026-12-28.

## Context

Markdown files with YAML properties are the only source of truth. Search, backlinks, attachments, boards, a calendar, custom fields, AI tools and synchronization will all read the same files. They need one answer to the same questions: what a note is, where a link leads, what a property means and what may be thrown away.

This record fixes these answers. Each section says what works today and what is only agreed. The initial decision distinguishes implemented contracts from deferred work. This status table and section 5 reflect global search (PR #19); section 2 also reflects formatted note reading (PR #21), both merged on 2026-12-29.

| Part | Works now | Agreed, not built |
| --- | --- | --- |
| Identity, links, rename with links | Core, tests and following links in task cards and note pages | UI for the rename-with-links plan and undo |
| Properties | Reading, patching, unknown keys | Custom statuses, dates as a type |
| Link index, views and search | Link/view computations in memory, pages; local metadata and full-text search in both apps | A graph, relative filters |
| Attachments | Registry rows, links, backlinks | Import from the app, deletion, preview, streaming |

## 1. Identity and address

- The **ID** of a note is the UUID of its registry row. It survives a rename, a move, the trash and a restore. Commands, drafts and indexes name a note by it.
- The **path** is the address. It may change and may be used again by another note.
- The **title** and the heading are for people. Several notes may share them. They are neither an identity nor the target of a link.
- A `Version` is the ID, the path and the revision that a person has seen. A command for another version is refused.

The ID is not written into the file. A copied file would bring a second note with the same ID, and other programs would show it as a property. If the registry is lost, notes get new IDs, but every link still works, because links name files and never IDs.

## 2. Links

`KnowledgeNote.links` lists the links of the text in their order, exactly as written, without the part after `#`. `LinkIndex` tells where they lead. Names are compared after NFC and in lower case, as everywhere in the vault.

| Written | Leads to |
| --- | --- |
| `[[Name]]` | The note `Name.md` in any folder |
| `[[Folder/Name]]`, `[[/Name]]` | A path from the root of the vault |
| `[[./Name]]`, `[[../Name]]` | A path from the folder of the note |
| `[text](Name.md)`, `[text](../Name.md)` | A path from the folder of the note |
| `[text](/Folder/Name.md)` | A path from the root of the vault |
| `![[picture.png]]`, `![](picture.png)` | The same rules, shown in place |

- A wiki link may leave out `.md`. An attachment always needs its ending. A Markdown link always gives the whole name.
- Markdown targets may be in `<…>`, may have a title and are decoded (`%20`, `\)`). A target with a scheme or `//`, and a link to a heading of the same note, do not lead to a file of the vault.
- An **alias** (`[[Name|alias]]`, `[alias](…)`) is only shown. Names in a property `aliases` do not take part yet.
- **Literal text** has no links: inline code, blocks of code between fences or with an indent, HTML comments, and brackets behind a backslash (`\[[Name]]`, `\[text](Name.md)`). An indent counts from the quote or the list item around it and never makes code of the line that goes on with a paragraph. A comment that opens a block and is not closed goes on to the end of its quote, item or text. What stands behind `-->` in the same line is text again.
- A link that is not closed in its line is only text, too.
- **Missing**: no file has the name, or the path leaves the vault. **Ambiguous**: several files fit. Both are results, not errors. All candidates are returned in the order of their paths, and nobody chooses for the user, not even the file next door.

### Following a link

Links can be followed in the description of a task card and on a formatted note page. In Live Preview, a collapsed web link also responds to a click on its label. A multiline link shares one selection range. Each line activates only the part of its label on that line. A line containing just delimiters or the destination has no hit target. Following a web link does not require write access. Checkbox changes still do. A selection over a label, an active input method composition or whole-file source mode prevents activation. On macOS modified clicks, multiple clicks and drags go to the text view for selection. Reading and source highlighting share the same Markdown reader, and source/display offset maps keep the reading position when the user switches modes. Reading does not write the file; draft text is used when present. Both native editors now provide Live Preview, preserving Markdown source and mapping selection and cursor offsets; very large or densely marked-up notes may use plain editing.

- `textLinks` finds the links for the index and for the page alike, and `LinkIndex` is the only one that resolves them. The ways are worked out together with the text of the card, on the worker. A tap reads nothing and writes nothing.
- **One note** opens where its list has it: a task as a card, a note as a page or in the editor, an entry in triage. A note that no list has opens in its folder. The demo has no lists, so its links are resolved by the paths of its files.
- **Web links** use the absolute HTTP or HTTPS Markdown destination, including query and fragment. KMP checks the raw target before any path decoding. It preserves Unicode hostnames and existing percent escapes and percent-encodes raw pipes, carets, braces, double quotes, backticks and angle brackets after the authority. Native parsing failures use the unsupported-link message. A missing or unavailable browser has a separate message. The native shell parses the URL on activation and hands only that URL to the browser. Rendering, indexing and highlighting perform no requests. If opening fails, the current page or draft stays in place and the app explains the failure.
- **Missing, ambiguous, attachment or unsupported** links open nothing. This includes other schemes, scheme-relative URLs, addresses with credentials and remote embeds. A path that escapes the vault cannot become a web link.
- **A heading** is looked up among the headings of the target, compared like names. A card and a page show this part. When the heading is not there, names a paragraph (`#^id`) or belongs to a note in the editor, the target opens at its beginning and the window says so.
- **The way back** is kept in `Place.from`, at most 32 places. It leads through every card and page, also when one comes twice. `Place.page` marks a page behind a link, so that it is not taken for another kind of `from`. A deleted or filed target returns to the text with the link. On Android the way survives a restart, on macOS only the open place does.

Not read as links: `[[…]]` in properties, reference links (`[text][label]`), autolinks and HTML. A rename neither changes nor counts them.

## 3. Rename and move

The rename in the forms stays as it is and does not touch other files. A rename that keeps the links is a command of its own, in two steps.

1. `Workspace.plan(version, path)` writes nothing. It returns every link that would change, with the version of its note.
2. `Workspace.execute(plan)` carries out exactly this plan or refuses before the first write.

The rule: **every link that leads to exactly one file before still leads to it afterwards**. This covers links to the note, its own relative links, and links of others that a new namesake would make ambiguous. It is checked again before the first write. Missing and ambiguous links stay as they are.

- Only the targets change. The alias, the heading after `#`, the title, properties, comments, BOM and line endings stay byte for byte. After each edit the text is read again, and any other difference refuses it.
- A target stays in its form and as short as it was, if that is enough. Own links that would break get a path from the root, because it is right in both folders.
- The plan is refused if a version differs, a touched note has a draft, the path is taken, a note cannot be read (it could have links to anything), or a link could not say the new name (`C#` in a wiki link).
- Links to files that the registry does not know, or that are gone, look like any broken link. The preview lists those of the moved note that would say another path (`strays`). They are not rewritten, because `f[0](x)` in a text looks the same.

A vault has no transaction across files. Every note goes through the usual intent, publish, commit, so each file is always whole. Links are written first and the move is last. A stop in between leaves some links with a new target and the note at its old path. A refusal returns the undo for what was written, and the same rename can be planned again and does the rest.

The undo is another plan with the versions after the rename. It is refused if somebody has edited one of these notes since. A link that was missing or ambiguous before and found its file through the rename may lose it again, and a link that somebody has written since may not. The undo lives in memory, like that of triage.

## 4. Properties

The date rules below come from [ADR 0008](0008-markdown-dates.md).

There is no schema. A property is what the file says: a scalar, a list, a mapping, or something that cannot be read. The five states are never mixed up.

| State | Meaning | In a view |
| --- | --- | --- |
| Missing | No key, `[]` or an empty text in quotes | Last. Matches an empty filter |
| Value | One text or a list of texts | Compared |
| Unknown value | `status: waiting` | Kept as it is. Has a group of its own |
| Invalid value | A mapping, a block text or nothing at all (`due:`, `due: null`) | Last. Matches no filter |
| Invalid header | YAML that cannot be read | Every property is invalid. Nothing is written into it |

A key without a value is not the same as no key: somebody has begun to write it. Commands refuse to guess, and the lists point it out for system properties. Whether an empty property of the user should count as missing in views is left to the first editor of properties.

**System properties** are `type`, `title`, `project`, `status`, `priority`, `tags`, `created` and `updated`. Keys are lower case and compared exactly. Two keys that differ only in case make the header invalid. Reserved for later, with their usual meaning: `aliases`, `due`, `scheduled`, `completed`. For notes of the type `view`: `filter`, `sort`, `group`. Every other key belongs to the user. The app never removes, renames, reorders or reformats it, and commands patch only the lines of the keys that they change.

**Document dates.** For notes and tasks, including Inbox thoughts, first publication sets both fields to the same UTC instant. Triage keeps the original creation time. A real user edit sets `updated` even if it was absent. Only creation can generate `created`. A missing creation time stays unknown. Technical link repair, moving a file, importing Obsidian Markdown, reading and restoring saved bytes preserve both fields. No marker or separate ownership state is needed.

Generated values use `YYYY-MM-DDTHH:MM:SSZ`. Preserve imported days, local times and offsets on read. Only an absent key or a supported instant is eligible for automatic writing of `updated`. An existing empty key, day, local time, unsupported value or ambiguous header is never silently converted or replaced. Explicit source edits take precedence. [ADR 0008](0008-markdown-dates.md) defines the write and Undo rules.

**Types** come from the value and are not declared. Quotes do not matter, so `'5'` and `5` are the same number to a view.

| Type | Form |
| --- | --- |
| Number | `-?digits(.digits)?`, always with a point |
| Date | `YYYY-MM-DD`. A day without a time zone, the same day everywhere |
| Local time | `YYYY-MM-DDTHH:MM[:SS]`. The clock on the wall, wherever the user is |
| Instant | The same with `Z` or `±HH:MM`. The only one that is converted for display |
| Anything else | Text |

The app will write moments with an offset and days without one. A day never becomes midnight of some zone. Dates and local times already sort correctly as text. Instants with different offsets do not, so the calendar has to bring a comparison of its own.

**Order.** Known statuses go in the order of the work, then numbers, then texts by lower case NFC. Ties are settled by the path. No locale takes part, so every device shows the same order. An editor of properties shows system keys first and the others in the order of the file.

**Localization.** Files contain tokens (`in-progress`, `P1`), never translated words. Labels come from the tables of the apps. A key or a value of the user is shown as written.

### Custom workflows later

`status` and `priority` already keep unknown values, and views filter and group by them. What a custom status lacks is its meaning for the lists: whether the task is open. The smallest addition is a mapping in the note of the project:

```yaml
statuses:
  waiting: blocked
  review: in-progress
```

Each name stands for one of the four built-in statuses, so `Backlog`, progress and older versions need no other rules. An app without this feature shows `waiting` as it does today: the task is listed as one that needs repair, and its file stays as it is. The priority stays a fixed scale, `P0` to `P3`. A finer one is a property of the user, which a view can sort by. There will be no conditions, transitions or typed schemas.

## 5. Derived index

Everything computed is **derived**: it can be deleted at any time and comes back from Markdown and the registry. It never answers something that the files do not say, and no command relies on it without checking the file again.

| Layer | Where | Key |
| --- | --- | --- |
| `KnowledgeIndex`: properties, links, first line | Memory | Note ID |
| `NoteCache` | Private storage of the device, never in the vault | ID, content hash, file stamp |
| `LinkIndex`, `ViewRows`, `SearchSnapshot` | Memory, on request or reused for the same immutable snapshot | One `KnowledgeIndex` |
| `SearchCache` | Device-private `search.cache*` (SBS3), recoverable inverted index in 32 parts | Note ID, content hash, terms |

- **Freshness.** A `KnowledgeIndex` is an immutable state of the vault. Links and views belong to one state and cannot go stale. `Workspace` makes the next state after its own writes, and a check compares stamps and reads only changed files.
- **Rebuild.** A damaged, foreign or older cache is ignored and the files are read. A new description of the same text raises the format number (`SBK5` came with this record).
- **Cancellation.** A scan reports its progress and stops when the caller says so. What has been read stays valid. Links and views of 10,000 notes take tens of milliseconds, run on the worker and are not interrupted.
- **Pages.** `ViewRows.page(from, size)` gives up to 500 rows of one state. Pages of one answer fit together. After a change the caller asks again, so no cursor can point into a vault that no longer exists.
- **Memory.** The metadata index holds references to its notes, not complete bodies. The search cache keeps a bounded LRU of body text for result snippets (128 entries, capped at 64 Ki UTF-16 code units per entry). It is not authoritative storage.
- **Words of a removed note.** They leave the device with the note. The note ID alone decides which of the 32 files holds a note (FNV-1a, written out in `SearchPart`), so a deletion writes one file again and not the whole index. A file stays due for the next check until the device confirms that the new text is in place, also when the old one could not be removed. An unreadable file or one of an older format is ignored and written again at the next check, because it may hold words of notes removed since. Another number of parts needs another format number.

**Full text (implemented).** `SearchSnapshot` prepares searchable metadata from the current `KnowledgeIndex`. `SearchCache` builds a separate body-token inverted index in app-private storage beside `NoteCache`. Both use normalized text; the cache records note IDs and hashes, is filled incrementally, and can be dropped and rebuilt after corruption or a format change. A body match is checked against the current content hash, and an incomplete answer reports index progress. Search provides snippets, type/project/open-only filters, and relevance/title/path sorting. `SearchStore` cancels obsolete queries and re-verifies current results before navigation. Empty queries support recent and project-context ordering. The UI never reads the index as a source of note contents or properties. Search is local to the current vault, uses no network, and is excluded from user-file exports. A future encrypted vault needs an encrypted index or none.

See [performance measurements](../PERFORMANCE.md#global-search).

**A graph later** is `LinkIndex` drawn: files are nodes, found links are edges, missing and ambiguous ones are marked. It needs no storage.

## 6. Saved views

A view is a note, so it can be renamed, linked, edited by hand and synchronized like any other, and it brings no new format or file. Its rows are never stored.

```yaml
---
type: view
title: In the garden
filter:
  type: task
  project: [Forest, Garden]
  status: [open, in-progress, blocked]
  due: []
sort: [priority, -created]
group: status
---
```

- `filter`: every key has to match, and one of its values is enough. `[]` finds notes without the property. A property with several values matches by any of them.
- `sort`: keys in their order, `-` for descending. Notes without a value are last in both directions. A list sorts by its first value.
- `group`: a note stands in the group of each of its values. Notes without one come last.
- `high` and `P1` are the same priority. `P0` stands above them and has no word: `urgent` stays an unknown value. Projects are compared like names.
- Other keys, such as a layout or colors, belong to the user or to a later version and stay untouched.

Keys that begin with `file.` and values that begin with `<`, `>`, `=`, `!` or `~` are **reserved** for properties of files and for comparisons (`due: "<= today"`). A version that does not know them refuses the whole view. A wrong list that looks right is worse than none.

## 7. Attachments

- **Identity and metadata.** An attachment is a registry row with an ID, a relative path and a hash. Size and media type come from the file and its ending and are not stored twice. There are no sidecar files. A description belongs into the note that shows the picture.
- **Links** follow section 2. `LinkIndex.backlinks(id)` works for attachments. A registered file that was deleted past the app keeps its row, but a link to it is missing until the file is back. A look into the folder tells that, and no attachment is read for it. A file that cannot be looked at does not count as gone.
- **Import** will copy into the folder that the user chooses, by default `Attachments` next to the notes. The stages are the usual ones: copy to a private place while counting bytes and computing the hash, check it, publish without overwriting, commit the row, then write the link. A name that is taken gets a number. The same content under the same path is not copied again. Symbolic links, paths out of the vault, reserved names and names that the system would change are refused, as for notes. A failure before the commit leaves nothing visible.
- **Deletion** will go through the trash only, by version, with the notes that still link to the file shown first. The trash cannot keep attachments yet, therefore there is no command for it. Nothing removes files without links on its own: a link may be in a property, in a draft, in HTML or in a note that cannot be read.
- **Preview** will decode raster images only, with bounds on the pixels before the bitmap is allocated. SVG, HTML and PDF are shown as a file with a name and a size and are opened by another app on request. No script runs and no HTML of a note is rendered. An image with a remote address is shown as a link. The network is used only after the user asks for this one address.
- **Limits.** Notes keep 4 MiB, the registry 16 MiB. The current port moves whole files as base64 and is only good for import. The app will need a separate port that reads chunks with a known length, a limit and a way to stop. The hash is computed while reading. A file over the limit stays in the vault and is only not opened.
- **Backup and synchronization** need an ID, a path, a hash and a size for each row, and they have them. Content can be copied by its hash later. A file whose hash differs from the row counts as changed, not as damaged. This record adds no blob store, upload or remote identity.

## Pilot

The pilot changes the shared core and gives the adapters of the apps one question that reads no file: which of these files are gone (`ListedFiles`). The writer, the registry and the visible files keep their format.

- `NoteStore` got `vacant`, `relink` and `attachments`. `StoreContract` checks them against the real store and the one in memory.
- `RenameTest` renames, moves, undoes, stops at every single write, edits from outside, deletes an attachment, mixes links with literal text, and compares the texts byte for byte, in a private vault and in a folder of the user.
- `SavedViewTest` reads views over unknown properties, reopens the vault and compares a view with `Backlog`.
- `LinkIndexTest`, `TextLinkTest` and `LinkSpansTest` cover Cyrillic, NFC and NFD, namesakes, broken and foreign links.
- `KnowledgeScaleTest` counts the files that a rename touches among 10,000 notes. Times are in [PERFORMANCE.md](../PERFORMANCE.md#links-and-views).

## Alternatives

- **IDs in the front matter or in links.** Stable without a registry, but copies clash, links become unreadable and other programs do not follow them.
- **The nearest of several namesakes.** Convenient until a new file silently takes the links of another one.
- **Updating links on every rename.** The user would not see which files change. It also turns one write into many without a plan or a way back.
- **A log of renames in the registry.** It would make the whole rename atomic, but changes the storage format for a case that a second plan already finishes.
- **A database for cards or views.** A second source of truth that has to be repaired. In memory 10,000 notes are fast enough.
- **Obsidian `.base` or JSON for views.** `.base` has formulas, which need an expression engine, and it would tie the app to a foreign format. JSON would be a new kind of file next to the notes.
- **A schema of types.** It has to be migrated, and files edited elsewhere would break it.

## Markdown added outside the app

When a visible vault opens or the app returns to the foreground, the window asks its existing interruptible idle check to look for new Markdown. Discovery lists the root and follows only exact, unambiguous directory entries already in the registry. It skips nonportable, hidden, temporary and conflict names, unsupported entries, ambiguous NFC/lowercase keys, unreadable files, invalid UTF-8 and notes over 4 MiB. It keeps paths and digests in memory. **Later** dismisses the offer until the next check on open or return.

**Add** runs on the window writer. It checks the registry, listings and offered bytes again. Only unchanged, still unclaimed paths get fresh IDs and revisions in one registry commit. The files are never written. A retry skips committed paths. An external move leaves the missing row in place and the new path needs confirmation as a separate note, even with identical bytes. External programs can still change a file after its last read. The usual revision checks apply.

## Folders of a project

A project stays a logical group: only the `project` property makes a note a part of it. Folders sort its notes and never add one, so moving a note to a folder changes no project, and no folder is made or moved on its own.

- **Place.** New folders are proposed next to the only valid description of the project. If the description lies in the root of the vault, or descriptions of several projects share its folder, a folder with the portable name of the project is proposed there instead. Two projects never get one place: a folder that a project already lives in, or an equal portable name such as that of `A:B` and `A?B`, gives the other one a number. The description whose file has the name keeps it, then the order of the paths decides. The form always shows the full path. It is made together with the first folder in it, and the form says so beforehand. The user may choose any other folder of the vault.
- **What is shown.** The notes of a project are one complete list. Above it stand the folders right below the place of the project, also empty ones, and those elsewhere that hold its notes, by their whole path. An empty folder names no project, so one that lies apart is seen in Files only until it gets a note; the form tells that too. Empty folders at the place of another project inside this one belong to that project. The backlog has no folders.
- **Command.** `Notes.createFolder(path, parents)` runs on the window writer. It checks the portable names, the depth, the parent and collisions of NFC and lower case against the registry, and a name on the disk that the registry does not know. All of that refuses before the first write. Then a visible vault makes a directory `.<row id>.axonory` next to the place and an empty directory with the same name in it, the mark. It writes the intent, renames the outer directory without overwriting, commits the `dir` row and removes the mark. The mark is there before the intent and goes wherever the storage takes the directory, so it is the only proof after any stop: a folder at the path with the mark is ours and is registered, one without it is somebody else's, and the intent is dropped. The mark is removed only after the registry has confirmed the row. So a conflict stays a conflict whatever else fails, also when the provider gives the directory another name, nothing can be undone and the vault is opened again. If a parent or the folder cannot be looked at, the intent waits.
- **Limits.** Parents made before a later one fails stay, as registered empty folders. A stop before the intent leaves the hidden stage, one between the last write and the cleaning leaves the empty hidden mark, and nothing refers to them. The provider of Android has no exclusive rename: it is asked for a listing first, and a folder that still got another name is renamed back or removed. If the provider refuses that too, an empty folder such as `Name (1)` stays on the disk, unknown to the vault. When a project is deleted or added, the place of another one with an equal portable name may change; its notes stay in the project, its empty folders are then seen in Files. Builds before this one refuse a registry with a pending `dir` intent. Renaming, moving and deleting folders need a design of their own.

## Deferred

- The forms still use the plain rename. A window for the plan, its list of notes and the undo needs a design and an intent in `FormStore`.
- Links in properties and reference links, the property `aliases`.
- Following links from the text of a note, and links to paragraphs.
- An undo that survives a restart.
- Views in the apps, comparisons, properties of files, instants with offsets.
- Custom statuses, the graph, and every command for attachments.
- Discovery of new directories and attachments, and reconciliation of external moves.
