# Architecture Overview

Axonory is structured as a modular monolith powered by a **Kotlin Multiplatform (KMP)** core shared by native **Android** (Jetpack Compose) and **macOS** (SwiftUI + AppKit) shells.

## Module Layers

```
androidApp, macosApp ──► :shared ──► :core:data ─────────► :core:application ──► :core:domain
                            ├──────► :feature:editor ────────┤
                            ├──────► :feature:inbox ──► :core:presentation
                            └──────► :core:presentation ─────┘
```

| Module | Responsibilities | Depends on |
| --- | --- | --- |
| `:core:domain` | `DocumentId`, `Version`, `Paths`, `Status`, `Problem`, `KnowledgeNote`, `KnowledgeIndex`, `LinkIndex`, `TaskStatus`, `Priority`, title and filename rules, Unicode NFC normalization | — |
| `:core:application` | Commands, `Workspace`, `BoardController` (including `search`, `indexSearch`, `verify`), `Backlog`, `BacklogFilter`, `BacklogRows`, `SearchSnapshot`, `SavedView`, `CardRules`, ports `SyncPublisher`, `SyncTransport`, `ResumableSyncTransport`, `NoteStore`, `Notes`, `Document`, `@RunsCommands` guard | `:core:domain` |
| `:feature:editor` | `EditorState` transitions, `EditorWrites` revision tracking and `TextChange`, which keeps the cursor when a save dates the source | `:core:application` |
| `:feature:inbox` | `InboxStore`: capture state, intents, labels, receiver selection and triage validation. Reaches the window only through the `FeatureWindow` port | `:core:presentation` |
| `:core:presentation` | The window and its unidirectional stores (`WindowStore`, `CardStore`, `FormStore`, `TrashStore`, `DraftStore`, `SearchStore`), `FeatureWindow` port, `ProjectShade` (`projectShade`, `projectInitial`), and read-only `Markdown` (`markdown`, `MarkdownBlock`, `MarkdownRun`), whose links come from `textLinks` of `:core:application`. MVIKotlin stays encapsulated inside this module | `:core:application` |
| `:core:crypto` | Proposed [encrypted object format](SYNC_OBJECT_FORMAT.md), recovery key and wrapped keys behind the `SyncPrimitives` port. Tink on JVM/Android; CryptoKit implements the port in the macOS app. Synthetic data only until the review | Tink on the JVM only |
| `:core:drive` | Experimental [Drive v3 transport](SYNC_DESIGN.md). Common adapter, Ktor HTTP executor (OkHttp on JVM/Android, Darwin on macOS), OAuth helpers, the Stage 1 round trip and the Stage 2 object store | `:core:application`, kotlinx-serialization-json, kotlinx-coroutines, Ktor client |
| `:core:data` | `WorkingVault`, SBV registry, Markdown/YAML frontmatter parser and patcher, document dates, AXC1 draft recovery, import/export, sample vault generator | `:core:application`, `:core:domain` |
| `:shared` | Aggregates core layers and features, exports `VaultCore.framework` for Swift, holds localized string mappings, the Stage 1 Drive bridge, `Stage1DriveCoordinator` / `Stage1OwnerPort`, and `Stage2DriveCoordinator` with `SyncKeyRing` | core and feature modules, `:core:crypto`, `:core:drive` |
| `:core:contract` | Test-only contracts (`StoreContract`, `WriterContract`, `Stage1OwnerContract`, `Stage2OwnerContract`, `SyncCryptoContract`, `FolderContract`, `MemoryStore`, `VaultBenchmark`) | `:core:application`, `:shared` |

All Kotlin sources follow the standard directory structure `src/<sourceSet>/kotlin/com/ifyou/axonory/<package>/`.

## Core Contracts

### `NoteStore` and `Notes`

- `NoteStore` operates on committed notes using typed content and properties (`create`, `change`, `move`, `relink`, `delete`, `restore`, `purge`, `scan`, `trash`). YAML formatting remains encapsulated in `:core:data`.
- `Notes` serves folder listing, reading, raw source reading, creation, and renaming for the editor and file browser. `Notes.createFolder` makes one empty folder, and its missing parents only when asked to.
- `ProjectFolders` (behind `Backlog.folderRows`, `filedIn` and `folderRoot`) tells which folders a project shows. Only the `project` property makes a note a part of a project, see [ADR 0005](adr/0005-knowledge-contracts.md#folders-of-a-project).
- `Document` is an interface with separate implementations for managed working vaults (`WorkingDocument`) and demo files (`StoredDocument`).
- Operations return typed outcomes (`BoardReply`, `SaveReply`, `RemovalOutcome`, `Reason`) rather than relying on message text to determine success.

### Links and views

`LinkIndex` and `ViewRows` are worked out from one immutable `KnowledgeIndex` on request and stored nowhere. `Workspace.plan(version, path)` shows which links a rename would change, and `Workspace.execute(plan)` writes exactly these or refuses. Its result has the plan that takes everything back. The windows use `LinkIndex` to follow the links of a task card or a page (`WindowIntent.Follow`, `LinkWays`). For external Markdown links, `MarkdownLink.webUrl` in `:core:application` identifies absolute HTTP(S) targets. The shared reader carries the destination separately from the visible label in page runs and Live Preview marks. Only a native click handler can send it to the browser. Android uses a browsable `ACTION_VIEW` intent with a browser selector. macOS uses `NSWorkspace` with the default browser. Neither path queues a writer command, replaces the editor buffer or pushes a place onto the navigation stack.

The windows do not plan renames yet: the rename in the forms moves only the note itself.

### `WorkingVault` Internals

Inside `:core:data`, `WorkingVault` coordinates focused internal components sharing a single registry and reading cache:

- `RowFiles` — file paths by registry row, verified reads/writes.
- `Ledger` — registry rules and write-ahead intent → file publish → commit protocol.
- `Settlement` — completes or rolls back interrupted operations on reopen.
- `Names` — valid and collision-free path generation (Unicode NFC, case-insensitive).
- `Revisions` — open, create, save, rename, draft checkpoints, conflict detection.
- `Trash` — soft-delete, restore, and permanent purge.
- `Transfer` — vault initialization, import, and export.
- `Backup` — checks a backup (`AXB1`) and restores it into new files that no vault is opened on. `StagingFiles` shows that they are empty. Both platforms use BackupStore and VaultSession.snapshot on the existing Writer, then FrozenBackup.pack on a background worker. Missing registered payloads trigger an explicit omission review; only accepted incomplete archives are packaged. Restore asks for separate consent, verifies the manifest and registry, preserves absent payloads, and publishes the registry last. Android Vaults and macOS VaultFiles reserve the destination through restoreChecked and publication. On macOS, Archive owns unlinked scratch files and FolderFiles keeps scoped access for the lifetime of the adapter.
- `Folders` — makes empty folders. Every name is checked before the first one appears. In a visible vault the intent, the directory and the registry row follow the protocol of `Ledger`; in a private vault a folder is only a row.
- `Readings` & `Scanner` & `Catalog` — cached metadata, incremental/full scans, folder listings.
- `SearchCache` — incremental, recoverable device-local full-text inverted index backed by `SearchFiles`, with bounded body LRU cache and compaction. `SearchWords` keeps every word once and refers to it by number. `SearchPart` is the format of one of the 32 files (`search.cache`, `search.cache.1` … `search.cache.31`, format `SBS3`, length-prefixed with SHA-256 verification). `VaultFolder.derived` names everything that goes when a vault is forgotten.

### Search and backlog projections

`BacklogRows` derives filtered open/done groups and counts from a confirmed `Backlog` snapshot; collapsing a group does not change the matching count. Native menus do not duplicate this policy. `BoardController.search` combines a prepared metadata snapshot with body matches from the local cache. `SearchStore` owns query/filter/sort state, generation-based cancellation, partial-index progress and recent/context ordering within a vault. Only hits from the current answer can open; the window rechecks the note before navigating. Switching vaults resets the search context.

## Unidirectional Presentation Flow

The editor owns draft and save transitions. Each platform owns its text buffer and serializes calls to `EditorWrites` on a worker. The inbox owns its store. It reads the `WindowState` snapshot, builds a triage command and hands it to the window through `FeatureWindow`, which keeps the order of commands. Neither feature depends on MVIKotlin, file adapters or the other feature, and the core knows no feature.

Triage starts from proposals. `suggestedTitle` takes the heading of the entry, `WindowState.recent` holds the project that was actually opened last, and a typed value always wins over a proposal. A project form that is opened for an entry keeps the window at that entry and answers with `WindowLabel.Founded`, from which `InboxStore` chooses the project and leaves the other fields alone. After an entry has been filed `FeatureWindow.after` names the next one, and the previous one after the last.

`InboxIntent.Undo` takes the last triage back. `InboxStore` keeps one `Filed` with the `UndoTriage` command and the form, and offers it only while the window shows the notice (`Relocated`) of that very filing. The command names the revision that the triage has left. For this revision the backup slot holds the text from before the triage, so `NoteStore.unfile` publishes those bytes instead of working out the properties. It refuses a draft, a taken name, and a backup that is no Inbox entry or differs in more than the fields of `NoteField`. All of this is checked before the first write. The text goes back first and the name second: if the rename fails, the entry is already in the Inbox under its later name, and the notice says so. After a refusal the notice returns with its action, also when another note keeps the lists from being read. An entry that is known to have changed loses it.

`CardStore` keeps the choices for several tasks in `CardState.pending` and writes them one after another, so rows closed in a row do not wait for the disk. Each waiting choice remembers the revision that the user has seen, and a file that has changed since is refused. A refusal drops the choices behind it, which keeps its message on the screen. After a confirmed status or priority `WindowState.altered` holds the note before and after the change, unless its card is open. `CardIntent.Undo` writes the former value against the saved revision, so it never covers a newer one. The offer ends with the route, with the next change or when the lists show another revision. `ChangePriority` with a null target removes the `priority` line and touches no other byte. A comment beside the value stays on a line of its own. A priority set right after that, by the undo or by hand, brings the former line back in its place with the comment. No other property can be removed this way.

The native interfaces observe the stores in `:core:presentation` and `:feature:inbox`.

```
Screen ──► Controller ──► Intent ──► Steps ──► Queue (draft checkpoint, then core command)
                           │
                           ├── Message ──► Reducer ──► State ──► Screen
                           └── Label ──► One-off event (notice, focus)
```

| Store | Responsibility |
| --- | --- |
| `WindowStore` | Open vault metadata, navigation `Place` and back path, lists, active folder, open card, trash, background checks |
| `InboxStore` (`:feature:inbox`) | Quick capture thoughts, retry keys, and inbox triage forms |
| `CardStore` | Task status, priority, project assignment, undo of the last status or priority, and project picker prompt |
| `FormStore` | Creating tasks, projects, notes, and moving/renaming files |
| `TrashStore` | Deletion confirmation prompts, soft-delete, restore, and purge |
| `DraftStore` | Saving or discarding the unsaved text behind a card, with a confirmation prompt |
| `SearchStore` | Global search and quick-switcher state, generation-based cancellation, context memory, demo search, kind/project/open-only filters, sorting, and stale-result re-verification on open |

### Key Guarantees

- **Vault isolation:** Stores for forms, prompts, and inbox triage inherit `VaultSteps` and clear state when switching or closing a vault (only if the new vault opens cleanly).
- **Vault ownership** — A managed vault admits one serial `Writer` through [VaultSession](adr/0007-vault-owner.md). Both its UUID and physical root are reserved. A competing window is refused. The owner checkpoints the open draft before mutations or transitions through `Queue` and `Desk`.
- **Saving on the way out:** A step that takes the open text away (`Go`, `Enter`, a new record) runs `Leaving` after the checkpoint and before it reads the next place. `Document.finished` decides what may be saved without a question: no known conflict, and no property that has lost its meaning in this edit. Whatever is not saved stays as a draft and the step goes on. If the step fails after the save, the editor continues with the saved revision. Steps that keep the note open, the end of the process and plain files only write a draft.
- **Discarding keeps a copy:** `RowFiles.giveUp` moves the draft to `<id>.spare.draft`, compares the file again and only then removes the copy. While the spare copy is the only one, it is read as the draft, so a refused write or a crash brings the text back.
- **Explicit confirmation:** Destructive actions like `TrashIntent.Purge` only act on the item currently held in an active confirmation prompt.
- **Editor text stays native:** Raw editing state, cursor, selection, IME composition, and undo remain in native `TextFieldState` (Android) and `NSTextView` (macOS).
- **Swift boundary:** `:shared` re-exports core and feature modules so Swift sees clean type names (`Version`, not `DomainVersion`). Internal helpers are hidden with `@HiddenFromObjC`. Adopting **SKIE** for richer Swift enum/async interop is deferred until SKIE supports Kotlin `2.5.0` compiler APIs.
- **Reading a note:** `WindowState.page` holds the open note as a page to read. Without it the note is in the editor. Only a window with `pages` has them, as both apps do. A page shows the text of the editor with its draft and writes nothing. A new or empty note, a text longer than `PAGE_LIMIT`, a conflict about a text of the user and the whole file with its header open in the editor. `MarkdownBlock.sourceOf` and `shownOf` map displayed UTF-16 offsets to exact source offsets and back, preserving the position across aliases, escapes, and multiline blocks when modes change. `WindowState.behind` keeps the texts under the open note, so that a back gesture on Android shows them before they are read again.
- **The text of a task card:** `Place.source` of a card in a project means that its description is edited in the card, and `WindowIntent.Flip` changes between the two. There is one text: the session of the Markdown file. `Fitting` wraps it so that the first heading with the words of the title is not shown a second time. These lines go back in front of the text byte by byte with every draft, save and copy. A draft with another title than the file is shown whole. `Details.text` is the same text for reading; one longer than `PAGE_LIMIT` sets `Details.tooLong` and is seen in the editor only.
- **A property next to unsaved text:** `Leaving.before` saves the text of an open card first and gives its new revision to the command. If the text cannot be saved, the command keeps the old revision, the core refuses it and the draft stays. When the text on the screen goes on unchanged, the window calls `Desk.refresh`, so the native field keeps its cursor, input method and undo. This is for cards only: a note is saved by the user before its project changes.
- **Live Preview:** The text and its offsets are never changed, only the looks. A `MarkdownMark` of a sign knows the range that it belongs to (`from`, `to`), and `hidden(first, last)` says whether a selection leaves it out of sight. A field without the keyboard hides every sign, and the text of a whole file hides none. Android gives a hidden sign a thousandth of a letter as its size: taking it out in the `OutputTransformation` would make a tap at the edge of a word ambiguous. macOS gives its glyphs no advance (`LiveLayout`); null glyphs would belong to the line above. `Modifier.live` and `LiveLayout` draw bullets, checks, rules, bars and grounds. When signs come or go above the cursor, its line stays at the same place of the screen. `markdownCheck` decides what a click on a check and the checklist command change in the source.
- **Markup in the macOS editor:** `markdownMarks` finds the marks with the reader of the page, `Highlighter` makes looks of them, and `Painter` changes the attributes of the text storage only where a look is new. That is no edit, so undo, the cursor and the binding do not notice it. Up to 20,000 characters this happens between two keys, up to `PAGE_LIMIT` on a thread behind, and a longer text stays plain. `markdownToggle` in the core decides what bold and italic change in the source and returns `null` above `PAGE_LIMIT`. Shared edit parsing can skip source-map allocation when it only needs marks, spans or visible runs.
- **Markup in the Android editor:** `MarkdownHighlighter` makes looks of the same `markdownMarks`, and an `OutputTransformation` shows them without a change of the text. The bold and italic buttons and `Ctrl+B`/`Ctrl+I` use `markdownToggle`. Up to 10,000 characters are read between two keys. A longer text opens plain and reads on a thread behind before keeping its looks aligned with edits. Android goes through every span of the field with each key, so looks are merged into runs that never overlap, and a text with more than 2,000 runs or longer than `PAGE_LIMIT` stays plain.
- **Localization:** `:shared` exposes a runtime-switchable `TextBundle` (`AxonoryTexts`, English default + Russian) driven by Android `Configuration` and macOS `Locale.preferredLanguages`. Platform UI strings live in Android `values`/`values-ru/strings.xml` (accessed in non-Composable code through Metro-injected `AppStringResolver`) and macOS `Sources/Axonory/Resources/en.lproj`/`ru.lproj/Localizable.strings` (via SwiftUI `LocalizedStringKey` and `localized(_:)`).
- **Android navigation, DI & runtime:** `AppGraph` (Metro DI) provides `@AppCoroutineScope`, `@VaultPrefsScope`, `@WriterDispatcher`, `@WriterScope`, `AppStringResolver`, `VaultPreferences`, `AppearancePreferences`, `Vaults`, and `Editor.Factory` (`@AssistedInject`). Navigation 3 (`NavDisplay`) uses `rememberSaveableStateHolderNavEntryDecorator`, typed argument keys, a multi-level back stack, `TwoPaneSceneStrategy` on wide screens (`WindowSizeClass`), and `androidx.navigationevent` (`NavigationBackHandler` + `enableOnBackInvokedCallback="true"`) for Predictive Back. Android's single-pane Vault hub and `ScreenKey.Tool` pages live in `VaultRouter` (`rememberSaveable`), keeping `:core:presentation` free of Android-only routes; missing ancestor folder listings share one registry read and note survey via optional `FolderBatch` (`Catalog.listAll`) without changing `Notes` for Swift. Every page is opaque and follows the finger during the gesture, and `Lasting` keeps its last state until it has left the screen. A `…Screen` function reads the window and passes plain state and actions to a stateless page, which can be previewed. `compose-stability.conf` names the immutable snapshots of the shared code one by one. The editor uses `BasicTextField(TextFieldState)`. DataStore-backed `VaultPreferences` synchronizes durable writes on the dedicated writer worker thread (see [ADR 0002](adr/0002-platform-architecture-and-concurrency.md)), while `AppearancePreferences` drives theme, Material You dynamic color, and editor text scale reactively via `StateFlow`.
- **Termination on macOS:** `AppDelegate` returns `.terminateLater`; `Termination` asynchronously finishes pending editor and Inbox writes via `Writer.leave`, retries if the captured text changes, and replies only after the durable result. Failed writes cancel termination.
- **macOS concurrency & layout:** `macosApp` follows the standard SwiftPM layout (`Sources/Axonory/`, `Tests/AxonoryTests/`) with Swift Testing suites, building under `-swift-version 6` strict concurrency with `@MainActor` UI entry points, `OSAllocatedUnfairLock` for lock-protected draft/flag state, cancellable `Task` timers, and a bounded `UncheckedBox<T>` FFI boundary wrapper (see [ADR 0002](adr/0002-platform-architecture-and-concurrency.md)).

## Boundary Enforcement

The Gradle `checkBoundaries` task (Configuration-Cache-safe `CheckBoundariesTask` defined in `build-logic`'s `axonory.boundaries` plugin, wired into `check` and `macosApp/build.sh`) enforces:

1. Exact allowed module dependencies across `:core:*`, `:feature:*` and `:shared`.
2. `:androidApp` may depend on `:shared`, `:android:designsystem` (Compose theme and insets) and `:android:storage` (private and demo file adapters).
3. Zero platform imports in core common code (except Unicode normalization in `:core:domain`). `:core:drive` may hold only `DriveHttpEngine.*` OkHttp and Darwin adapters and `DriveSecureRandom.*` CSPRNG adapters. `:core:crypto` may hold only the Tink adapter.
4. No duplicate Kotlin class/file names across modules within the same package.
5. No user-facing string literals, in any language, in `:core:domain`, `:core:application`, `:core:presentation` or `:feature:*`.
6. Platform disk APIs (`FileManager`, `ContentResolver`, `java.io`, `WorkingVault`, etc.) stay inside `**/files/**` in both apps.
7. Only designated writers own background write queues.
8. `@RunsCommands` prevents apps from executing core commands outside shared stores (verified by the Kotlin compiler and hidden from Swift).

## Contract Tests

- `StoreContract` runs identical scenarios across the in-memory store, SBV registry tests, and real Android/macOS file adapters.
- `FolderContract` makes, refuses and interrupts new folders on the real Android and macOS adapters, in private vaults and in folders of the user. `androidApp/folders.sh` runs it on the document provider of an emulator.
- `BackupContract` restores an invented vault on any adapter and compares all of it. `BackupWriter` writes backups for tests only.
- `WriterContract` verifies both platform `Writer` queues paired with `WindowStore` across named edge cases and randomized sequences (typing, saving, external edits, conflicts, disk errors, restarts).
- `Stage1OwnerContract` verifies that Stage 1 synthetic `ax1p.` Drive operations run through both platform `Writer` queues with draft-first ordering, non-blocking detached I/O, busy/draft failure refusal, lost-reply retry, auth-expiry account isolation, and `ax1.` namespace isolation.
- `SyncCryptoContract` holds the vectors, refusals and size limits of the encrypted format for Tink and CryptoKit. `Stage2OwnerContract` runs the encrypted synthetic exchange through both platform `Writer` queues.

## Platform adapters

The Android app composes the platform modules (`axonory.android.library` and `axonory.android.compose` convention plugins in `build-logic/`). The `:android:designsystem` library (`com.ifyou.axonory.designsystem`, `explicitApi()`) has no project dependencies. Its roles, shared in meaning with macOS, are described in [`design/design-system`](design/design-system/README.md). The `:android:storage` library (`com.ifyou.axonory.android.storage`, `explicitApi()`) implements the demo and private file ports using `:core:data`. Android SAF permissions, folder selection and preferences stay in the application module. Components with app-specific resources remain there as well.

The macOS SwiftPM package follows standard `Sources/Axonory` and `Tests/AxonoryTests` layout and includes localized resources. Run `./gradlew :shared:linkDebugFrameworkMacosArm64` followed by `swift test --package-path macosApp` for the Swift Testing suite (navigation, contrast, `DemoFile`, `LocalVault`). Use `macosApp/build.sh test` to package the application with demo resources and run the isolated file and editor contracts.

## Domain & Architecture Glossary

| Term | Meaning in Axonory |
| --- | --- |
| `Door` | Interface representing the entry transition into a vault (`open`, `leaving`, `entered`, `failed`). Opening a new vault ends work begun in the previous one. |
| `Desk` | Platform contract (`WindowDesk` on Android, writer adapter on macOS) pairing the single background writer queue with the open native editor text and screen messaging. |
| `Stranger` | Contract-test helper simulating another window or device modifying the same vault behind the app's back to verify conflict and reload handling. |
| `Blame` | Record tying a refused operation (`Problem`) to the specific note or card ID (`Seen.Blamed`) so the UI shows the reason right on that item. |
| `Loose` | `Route.Loose` — view listing plain notes that belong to no project and have no structural header error. |
| `Parting` | Vault-switch isolation guarantee (verified by `PartingTest`): pending forms, prompts, and inbox triage state never leak across vaults. |
| `Keeping` | Preserving user-entered text, drafts, and unknown YAML fields, comments, BOM, and line endings across saves, errors, and conflicts. |
| `Ledger` | Write-ahead registry coordinator in `:core:data` enforcing row rules and the intent → file publish → commit protocol. |
| `Settlement` | Recovery step run by `Ledger` on vault reopen to finish or roll back any interrupted write-ahead operation. |
| `SBV / AXC / SBT / SBS3 / AXB` | On-disk format headers: `AXB1` identifies a backup; `SBV3` identifies the vault registry/log format; `AXC1` identifies an unsaved document: its note, base, editor input and, during a save, the finished text with its revision; `SBT1` identifies the unsent thought; `SBS3` identifies a part of the device-local length-prefixed SHA-256 full-text search index (`search.cache*`). |

See [ADR 0005](adr/0005-knowledge-contracts.md) for identity, links, properties, derived indexes, saved views and attachments.

See [ADR 0008](adr/0008-markdown-dates.md) for `created` and `updated` and for how a dated save is repeated after an interruption.

See [ADR 0006](adr/0006-vault-backup.md) for what a vault consists of, the compatibility of its format, and backups, and [ADR 0007](adr/0007-vault-owner.md) for vault ownership.

On both platforms, opening or disconnecting a vault under its reservation now attempts to remove stale regular files left by interrupted writes in app-private storage; draft files stay. macOS does not sweep a linked folder's own `.axonory` staging area or demo draft staging, where the local vault lock cannot establish exclusive ownership. A detached vault is not proactively scanned; cleanup is not secure erasure.

See [ADR 0003](adr/0003-feature-contracts.md) for the feature map, ownership and portability constraints.

See [ADR 0009](adr/0009-simplified-sync-encryption.md) for the proposed MVP sync encryption model and the guarantees it keeps or drops, and [ADR 0010](adr/0010-mvp-sync-cryptographic-scheme.md) for the proposed cryptographic scheme. Neither record is cryptographic approval. The earlier E2EE experiment is historical.

[ADR 0011](adr/0011-local-mcp.md) (**Proposed**) describes a read-only
macOS MCP client connection to one open vault through its existing owner.
The local transport is unresolved. The [implementation plan](LOCAL_MCP_PLAN.md)
requires mutual peer verification and a real local client test before vault
integration. Cloud Codex gets no automatic access to the local vault.
