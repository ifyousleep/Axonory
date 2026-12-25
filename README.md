# Axonory

Axonory is a local-first, native second brain for **Android** and **macOS** that brings together plain-text Markdown knowledge management, projects, tasks, and inbox triage around a shared **Kotlin Multiplatform** core.

> **Status:** Early active development. The shared KMP core, modern Android shell (Metro DI, Navigation 3, Compose Material 3, DataStore, Coroutines), and native macOS shell (Swift 6, SwiftUI, SwiftPM) are English-first with Russian localization included.

## Tech Stack

- **Shared Core:** Kotlin `2.5.0` Multiplatform (JVM + macOS ARM64), MVIKotlin `4.4.0` (encapsulated in `:core:presentation`)
- **Android:** Jetpack Compose + Material 3 (`1.5.0`), **Metro `1.6.1`** DI, **Jetpack Navigation 3 (`1.0.0`)**, **DataStore Preferences (`1.3.0`)**, **Coroutines (`1.11.0`)**, **Lifecycle `2.11.1`** (`ProcessLifecycleOwner`), **kotlinx.serialization (`1.13.0`)**
- **macOS:** **Swift 6** / SwiftUI / AppKit, SwiftPM (`macosApp/Package.swift`), `OSAllocatedUnfairLock`, `VaultCore.framework`
- **Build & Tooling:** Gradle Version Catalog (`gradle/libs.versions.toml`), compile-time `@RunsCommands` guard, automated `checkBoundaries` task, GitHub Actions CI
- **Localization:** English default with Russian (`values-ru/strings.xml`, `Resources/ru.lproj/Localizable.strings`)

## Design Goals

- **Plain Markdown files on disk:** Notes, tasks, and projects are stored as regular `.md` files with YAML frontmatter. Unknown YAML properties, comments, BOM, and line endings are preserved on save.
- **One task = one Markdown card:** Project backlogs are computed views over task cards rather than duplicated lists.
- **Native UI per platform:** Jetpack Compose + Material 3 on Android, SwiftUI + AppKit/TextKit on macOS — no Electron or WebView wrappers.
- **Local-first and private:** Works completely offline without an account or cloud subscription. End-to-end encrypted self-hosted sync is designed in [`docs/SYNC_DESIGN.md`](docs/SYNC_DESIGN.md).
- **Safe editing and conflict handling:** Drafts are checkpointed before navigation or mutations, external edits trigger explicit conflict resolution, and deletions go to a per-vault trash.

## Architecture

```
androidApp (Compose) ──┐
                       ├──► :shared (VaultCore.framework on macOS)
macosApp   (SwiftUI) ──┘       ├── :core:presentation (MVIKotlin stores)
                               ├── :core:data (Markdown/YAML, SBV registry, WorkingVault)
                               ├── :core:application (Commands, Workspace, Backlog, ports)
                               └── :core:domain (Models, rules, Unicode normalization)
```

See [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) for module responsibilities, unidirectional data flow, storage guarantees, and boundary checks.

## Repository Layout

| Path | Description |
| --- | --- |
| `core/domain` | Pure KMP domain models, paths, naming/title rules, knowledge index types |
| `core/application` | Use-case commands, `Workspace`, `BoardController`, `Backlog`, `NoteStore`/`Notes`/`Document` ports |
| `core/presentation` | Shared MVIKotlin screen stores (`WindowStore`, `InboxStore`, `CardStore`, `FormStore`, `TrashStore`) |
| `core/data` | `WorkingVault`, SBV registry, Markdown/YAML frontmatter parser, draft recovery, import/export |
| `core/contract` | Shared test contracts (`StoreContract`, `WriterContract`, `MemoryStore`, benchmarks) |
| `shared` | Aggregator module exporting `VaultCore.framework` for macOS and user-facing strings |
| `androidApp` | Native Android app (Kotlin, Jetpack Compose, Material 3) |
| `macosApp` | Native macOS app (SwiftUI, AppKit, SwiftPM manifest `Package.swift`, bundler `build.sh`) |
| `fixtures` | Sample Markdown notes bundled for demo mode |
| `docs` | Architecture and sync design documentation |

## Prerequisites

- **JDK 17** (or Android Studio's bundled JBR)
- **Android SDK** with Platform 37 (`ANDROID_HOME` or `sdk.dir` in `local.properties`)
- **macOS (Apple Silicon)** with Xcode (Swift 6, targeting macOS 14+) for Kotlin/Native and `macosApp`

## Build & Test

### Android & Shared Core

```sh
./gradlew --parallel checkBoundaries :shared:allTests :androidApp:testDebugUnitTest :androidApp:lintDebug :androidApp:assembleDebug
```

For a shrunk unsigned release APK:

```sh
./gradlew :androidApp:assembleRelease
```

### macOS

Build the app bundle and run the Swift adapter and editor contract tests:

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

## Roadmap

1. **Stage 1 (Done):** Standard `com/ifyou/axonory` package directories, Gradle Version Catalog (`gradle/libs.versions.toml`), SwiftPM manifest for `macosApp`, Apache-2.0 & English open-source hygiene.
2. **Stage 2 (Done):** Modern runtime & architecture — Metro DI, Kotlin Coroutines, Jetpack Navigation 3, Jetpack DataStore, `ProcessLifecycleOwner`, `LocalClipboard`, `@Serializable` snapshots, macOS lifecycle/lock cleanup, engineering symbol names, and full EN/RU localization.
3. **Stage 3 (Done):** 5-tier Material 3 design system, redesigned Welcome/Inbox/Projects/TaskCard/Notes/Trash screens, Markdown syntax highlighting & formatting toolbar on Android, and native SwiftUI `TaskCard`/badge/Welcome polish on macOS.
4. **Stage 4 (Planned):** End-to-end encrypted self-hosted sync server (Ktor + SQLite, Docker Compose) and AI command integration.

## Contributing

Contributions are welcome! Please read [`CONTRIBUTING.md`](CONTRIBUTING.md) and our [`CODE_OF_CONDUCT.md`](CODE_OF_CONDUCT.md) before opening a pull request.

## License

Axonory is licensed under the [Apache License 2.0](LICENSE).
