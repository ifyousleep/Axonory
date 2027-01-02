# Axonory

[![CI](https://github.com/ifyousleep/Axonory/actions/workflows/check.yml/badge.svg)](https://github.com/ifyousleep/Axonory/actions/workflows/check.yml)
[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-7F52FF?logo=kotlin&logoColor=white)
![Swift](https://img.shields.io/badge/Swift-6-F05138?logo=swift&logoColor=white)
![Android](https://img.shields.io/badge/Android-API_26%E2%80%9337-3DDC84?logo=android&logoColor=white)
![macOS](https://img.shields.io/badge/macOS-14%2B-000000?logo=apple&logoColor=white)

Axonory is a second brain that keeps your notes, projects and tasks in plain Markdown files. It works offline, needs no account and has a native app for each platform: Jetpack Compose on **Android**, SwiftUI and AppKit on **macOS**. Both share one **Kotlin Multiplatform** core.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/macos-task-dark.png">
    <img src="docs/images/macos-task.png" width="49%" alt="Backlog of a project and the card of a task on macOS">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/macos-inbox-dark.png">
    <img src="docs/images/macos-inbox.png" width="49%" alt="Inbox on macOS with a thought being organized into a project task">
  </picture>
</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/android-inbox-dark.png">
    <img src="docs/images/android-inbox.png" width="24%" alt="Inbox on Android with entries to sort out">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/android-project-dark.png">
    <img src="docs/images/android-project.png" width="24%" alt="Backlog of a project with open and done tasks">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/android-editor-dark.png">
    <img src="docs/images/android-editor.png" width="24%" alt="Markdown task editor with Live Preview, status, priority and project">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/android-vault-dark.png">
    <img src="docs/images/android-vault.png" width="24%" alt="Vault tab with files, trash, backups and app settings">
  </picture>
</p>

> **Status:** early development. No first release has been tagged yet. The formats on disk are versioned, but keep a copy of notes you care about. The apps are localized in English and Russian. The macOS task screenshot illustrates the design as of 2026-12-30; the macOS Inbox and the other Android screenshots were captured on 2026-12-31, the Android Inbox and Vault ones on 2027-01-01. The changelog describes newer features.

## Design Goals

- **Plain Markdown files on disk:** Notes, tasks, and projects are stored as regular `.md` files with YAML frontmatter. Unknown YAML properties, comments, BOM, and line endings are preserved on save.
- **One task = one Markdown card:** Project backlogs are computed views over task cards rather than duplicated lists.
- **Native UI per platform:** Jetpack Compose + Material 3 on Android, SwiftUI + AppKit/TextKit on macOS — no Electron or WebView wrappers.
- **Local-first and private:** Works completely offline without an account or cloud subscription. Optional encrypted sync is planned, with Google Drive first and a self-hosted provider second. App settings can sign in to Drive on a test account and exchange synthetic test notes, unencrypted or with the proposed, unreviewed encryption; vault sync is not connected. See [sync design](docs/SYNC_DESIGN.md), [ADR 0009](docs/adr/0009-simplified-sync-encryption.md) and [ADR 0010](docs/adr/0010-mvp-sync-cryptographic-scheme.md). The earlier [E2EE experiment](experiments/e2ee/REPORT.md) is historical.
- **Safe editing and conflict handling:** Drafts are checkpointed before navigation or mutations, leaving the editor saves its text, external edits trigger explicit conflict resolution, and deletions go to a per-vault trash.

## What works today

- Capture a thought in Inbox, then file it as a task or note in an existing or newly created project. Undo a filing without overwriting newer edits.
- See creation and modification dates on Android and macOS. New notes, tasks and Inbox thoughts get `created` and `updated` in Markdown. Editing an undated imported note adds only `updated`. Both apps use `AXC1` to recover document drafts and interrupted editor saves.
- View tasks by project, filter the backlog by status and priority (including P0 and no priority), and collapse the done group. Both platforms share the filter and grouping rules.
- Search the current vault by title, path, properties, tags and body, with type/project/open-only filters and relevance/title/path sorting. The index is local and rebuildable; its shared SBS3 cache is split into 32 parts and keeps a compact word dictionary. On macOS open the quick switcher with ⌘K; Android has vault search and find-in-note. Search does not include other vaults or connect to a server.
- Work on a task in one place: its status, priority and project stay above its description, which is read and edited in the card. The whole Markdown file and its path are in the menu.
- Read notes as formatted pages and follow links from notes or task descriptions. Click or tap the label of an HTTP or HTTPS Markdown link in reading mode or Live Preview to open it in your default browser. Switch between reading and native Markdown editing at the same place in the text (⌘E on macOS, Ctrl+E or the editor controls on Android). Both editors are a Live Preview: Markdown looks as on the page while you type, its signs appear only at the cursor, and a click or tap ticks a task. The file keeps every character you wrote. Bold, italic and checklist commands follow the same rules on both platforms. Very large or densely marked-up notes may use plain editing.
- Keep drafts and preserve native cursor, selection, and undo. Android adapts to wider windows with a list beside its detail pane.
- Create projects and tasks with a simple form; advanced controls expose the path and file name. An unassigned priority is valid.

## Choose a vault

On the first launch, **Create local vault** creates a folder for saved Markdown files. **Open existing** opens a folder already initialized by Axonory; it does not register arbitrary Markdown files. **Import folder copy** imports a separate in-app copy of an existing collection and does not change the original. **Try a sample** creates an isolated sample vault in app storage. Existing vaults are available from the vault list.

Saved notes in a user-selected folder outlive the app. In-app samples and imported copies are app-local; use **Save copy to folder** to keep them independently. Drafts are app-local, and export to an empty folder does not include them. Keep a separate backup before relying on the app for important data.

Before installing a development build over another, settle pending writes, save or export unsent text in the producing build, verify a complete AXB1 backup and check your vault selection in the current formats. The switch to `AXC1` leaves the `SBV3` registry and the `AXB1` container unchanged. The new reader rejects the entire archive, even a complete one, if it contains any `SB1` or `SB2` draft. Archives without those drafts are unaffected by this change. Development builds may discard incompatible window state. See the [pre-release compatibility audit](docs/PRERELEASE_AUDIT.md).

The AXB1 ZIP is **unencrypted**. It includes registered files, revisions, trash and previous versions. Register other Markdown files first. Each note, attachment and previous version must fit in 4 MiB.

- On Android, use **Vault → Copies and transfer → Create backup** and choose a folder on primary storage. Drafts and the unsent thought are included by default. Restore from the same page or the welcome screen.
- On macOS, use **File → [Create Backup…](docs/images/macos-backup.png)** or the vault menu in the sidebar. Select the checkbox to include private drafts and the unsent thought. Choose a folder for a new ZIP. Use **File → [Restore Backup…](docs/images/macos-restore.png)** even if no vault is open. Choose the ZIP and, for a folder vault, the parent of the new folder. Private vaults return to Application Support. Your current vault stays selected.

If a registered note, attachment, previous version or trash payload is missing, backup creation stops for an explicit choice. You can repair the vault or explicitly save an incomplete ZIP, named `Axonory-incomplete-…zip`, with a readable omission report. Restoration requires separate consent; the missing payloads remain absent, surviving notes and eligible drafts are retained. Corrupt or unreadable data is not silently omitted. The omission report does not change the format of complete archives. Builds before PR 58 cannot read the incomplete variant and may report it as damaged.

A fork gets a new vault ID. Clear the fork option only to recover a missing original whose ID and drafts are free. Folder backups need a parent for a new child folder. Open the restored vault from the vault list. See [recovery after interruption](docs/adr/0006-vault-backup.md#7-backups-of-an-open-vault).

## Tech Stack

- **Shared core:** Kotlin Multiplatform (JVM and macOS ARM64), MVIKotlin behind the project's own store API.
- **Android:** Jetpack Compose, Material 3, Navigation 3 with predictive back, Metro DI, DataStore.
- **macOS:** Swift 6 with strict concurrency, SwiftUI, AppKit and TextKit, Swift Testing.
- **Quality:** Convention plugins, module boundary checks, ABI dumps, coverage floors, detekt, ktlint, swift-format, warnings as errors.

Versions live in [`gradle/libs.versions.toml`](gradle/libs.versions.toml).

## Architecture

```mermaid
flowchart TD
    Android["androidApp (Compose + M3 + Nav3)"] --> Shared
    Android --> DesignSystem[":android:designsystem (Theme + tokens)"]
    Android --> AndroidStorage[":android:storage (Private + demo files)"]
    Mac["macosApp (Swift 6 + SwiftUI)"] --> Shared
    AndroidStorage --> Data
    Shared[":shared (VaultCore.framework + TextBundle)"] --> Presentation[":core:presentation (MVIKotlin stores)"]
    Shared --> Data[":core:data (Markdown/YAML + WorkingVault)"]
    Shared --> Editor[":feature:editor"]
    Shared --> Inbox[":feature:inbox"]
    Inbox --> Presentation
    Editor --> Application
    Presentation --> Application[":core:application (Commands + ports)"]
    Data --> Application
    Application --> Domain[":core:domain (Models + rules)"]
```

See [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) for module responsibilities, unidirectional data flow, storage guarantees, and boundary checks.

## Repository Layout

| Path | Description |
| --- | --- |
| `build-logic` | Gradle convention plugins (`axonory.kmp.library`, `axonory.android.library`, `axonory.android.compose`, `axonory.boundaries`, `axonory.coverage`) |
| `core/domain` | Pure KMP domain models, paths, naming/title rules, knowledge index types |
| `core/application` | Use-case commands, `Workspace`, `BoardController`, `Backlog`, `NoteStore`/`Notes`/`Document` ports |
| `feature/editor` | Editor state transitions and serial writes against the document port |
| `feature/inbox` | `InboxStore`: capture, review, project selection and filing validation |
| `core/presentation` | Shared MVIKotlin screen stores (`WindowStore`, `CardStore`, `FormStore`, `TrashStore`, `DraftStore`, `SearchStore`) and the window port for features |
| `core/data` | `WorkingVault`, SBV registry, Markdown/YAML frontmatter parser, draft recovery, import/export |
| `core/contract` | Shared test contracts (`StoreContract`, `WriterContract`, `FolderContract`, `MemoryStore`, benchmarks) |
| `shared` | Aggregator module exporting `VaultCore.framework` for macOS and localized `TextBundle` (`EN` / `RU`) |
| `android/designsystem` | Compose theme, typography, shapes, tokens, and insets (`com.ifyou.axonory.designsystem`, `explicitApi()`) |
| `android/storage` | Private and demo file adapters (`com.ifyou.axonory.android.storage`, `explicitApi()`) |
| `androidApp` | Native Android app (Kotlin, Jetpack Compose, Material 3, Metro DI, Nav3, Predictive Back) |
| `macosApp` | Native macOS app (Swift 6, SwiftUI, AppKit, SwiftPM manifest `Package.swift`, bundler `build.sh`) |
| `tools/ios-smoke` | Standalone compile-only probe checking that common KMP sources link for `iosSimulatorArm64` and type-check in Swift 6 |
| `config/detekt` | Detekt 2.x static analysis configuration |
| `fixtures` | Sample Markdown notes bundled for demo mode |
| `docs` | Architecture, sync design, design system and brand documentation |

## Prerequisites

- **JDK 21** (or Android Studio's bundled JBR) — required by Metro `1.6.1`
- **Android SDK** with Platform 37.1 (`ANDROID_HOME` or `sdk.dir` in `local.properties`)
- **macOS (Apple Silicon)** with Xcode (Swift 6, targeting macOS 14+) for Kotlin/Native and `macosApp`

## Build & Test

Run `./scripts/check.sh` before submitting a change. CI runs the same checks in two jobs, `./scripts/check.sh android` and `./scripts/check.sh mac`. See [verification policy](docs/adr/0004-verification.md) for coverage floors and ABI checks.

### Android & Shared Core

The complete Android/JVM gate runs on Linux or macOS:

```sh
./scripts/check.sh android
```

For a faster debug build without the full CI gate:

```sh
./gradlew --parallel checkBoundaries :shared:jvmTest :android:storage:testDebugUnitTest :android:designsystem:testDebugUnitTest :androidApp:testDebugUnitTest :androidApp:lintDebug :androidApp:assembleDebug
```

For a shrunk unsigned release APK:

```sh
./gradlew :androidApp:assembleRelease
```

### macOS

Run the full native gate (Kotlin/Native tests and ABI, Android screenshot comparisons, Swift checks and contracts) on Apple Silicon with Xcode:

```sh
./scripts/check.sh mac
```

For the isolated Swift adapter and window/editor contract tests:

```sh
./macosApp/build.sh test
```

Build the release `.app` bundle at `macosApp/build/Axonory.app`:

```sh
./macosApp/build.sh
open macosApp/build/Axonory.app
```

You can also open `macosApp/Package.swift` in Xcode after linking the debug `VaultCore.framework`:

```sh
./gradlew :shared:linkDebugFrameworkMacosArm64
open macosApp/Package.swift
```

## Engineering and releases

See the architecture decisions ([ADR 0001](docs/adr/0001-editor-and-boundaries.md), [ADR 0002](docs/adr/0002-platform-architecture-and-concurrency.md), [ADR 0003](docs/adr/0003-feature-contracts.md), [ADR 0004](docs/adr/0004-verification.md), [ADR 0005](docs/adr/0005-knowledge-contracts.md), [ADR 0006](docs/adr/0006-vault-backup.md), [ADR 0007](docs/adr/0007-vault-owner.md), [ADR 0008](docs/adr/0008-markdown-dates.md), [ADR 0009](docs/adr/0009-simplified-sync-encryption.md), [ADR 0010](docs/adr/0010-mvp-sync-cryptographic-scheme.md)), [design system](docs/design/design-system/README.md), [contributor workflow](CONTRIBUTING.md), and [changelog](CHANGELOG.md). Tagged builds run both platform checks before packaging and publish SHA-256 checksums. The APK is unsigned and requires signing before installation. The macOS archive is ad-hoc signed without notarization.

## Roadmap

- Optional encrypted sync: Google Drive first, self-hosted Ktor + SQLite server second. The provider contract and resumable Drive transport are experimental. [ADR 0009](docs/adr/0009-simplified-sync-encryption.md) proposes a simplified MVP encryption model and [ADR 0010](docs/adr/0010-mvp-sync-cryptographic-scheme.md) proposes the cryptographic scheme. Stage 1 Drive OAuth, a test-account round trip and a synthetic encrypted exchange exist; vault integration and independent cryptographic review remain open. See [sync design](docs/SYNC_DESIGN.md).
- SKIE integration once Kotlin `2.5.0` compiler support is released.
- Optional AI-assisted workflows and a future MCP interface. Neither an MCP server nor remote AI access is implemented.

## Security & Contributing

- Security disclosures: see [`SECURITY.md`](SECURITY.md).
- Contributions: please read [`CONTRIBUTING.md`](CONTRIBUTING.md) and [`CODE_OF_CONDUCT.md`](CODE_OF_CONDUCT.md) before opening a pull request.

## License

Axonory is licensed under the [Apache License 2.0](LICENSE).
