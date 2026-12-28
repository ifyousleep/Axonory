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
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/macos-editor-dark.png">
    <img src="docs/images/macos-editor.png" width="49%" alt="The same task in the Markdown editor on macOS">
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
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/android-task-dark.png">
    <img src="docs/images/android-task.png" width="24%" alt="Card of a task with its status, priority and project">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/android-editor-dark.png">
    <img src="docs/images/android-editor.png" width="24%" alt="Markdown editor with highlighted syntax">
  </picture>
</p>

> **Status:** early development. The formats on disk are versioned, but keep a copy of notes you care about. English and Russian are complete.

## Design Goals

- **Plain Markdown files on disk:** Notes, tasks, and projects are stored as regular `.md` files with YAML frontmatter. Unknown YAML properties, comments, BOM, and line endings are preserved on save.
- **One task = one Markdown card:** Project backlogs are computed views over task cards rather than duplicated lists.
- **Native UI per platform:** Jetpack Compose + Material 3 on Android, SwiftUI + AppKit/TextKit on macOS — no Electron or WebView wrappers.
- **Local-first and private:** Works completely offline without an account or cloud subscription. End-to-end encrypted self-hosted sync is designed in [`docs/SYNC_DESIGN.md`](docs/SYNC_DESIGN.md).
- **Safe editing and conflict handling:** Drafts are checkpointed before navigation or mutations, leaving the editor saves its text, external edits trigger explicit conflict resolution, and deletions go to a per-vault trash.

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
| `core/presentation` | Shared MVIKotlin screen stores (`WindowStore`, `CardStore`, `FormStore`, `TrashStore`, `DraftStore`) and the window port for features |
| `core/data` | `WorkingVault`, SBV registry, Markdown/YAML frontmatter parser, draft recovery, import/export |
| `core/contract` | Shared test contracts (`StoreContract`, `WriterContract`, `MemoryStore`, benchmarks) |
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

```sh
./gradlew --parallel checkBoundaries :detekt :detektTyped :shared:allTests :androidApp:testDebugUnitTest :androidApp:lintDebug :androidApp:assembleDebug
```

For a shrunk unsigned release APK:

```sh
./gradlew :androidApp:assembleRelease
```

### macOS

Build the app bundle (Swift 6 strict concurrency) and run the Swift adapter and editor contract tests:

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

See the architecture decisions ([ADR 0001](docs/adr/0001-editor-and-boundaries.md), [ADR 0002](docs/adr/0002-platform-architecture-and-concurrency.md), [ADR 0003](docs/adr/0003-feature-contracts.md), [ADR 0004](docs/adr/0004-verification.md), [ADR 0005](docs/adr/0005-knowledge-contracts.md)), [design system](docs/design/design-system/README.md), [contributor workflow](CONTRIBUTING.md), and [changelog](CHANGELOG.md). Tagged builds run both platform checks before packaging and publish SHA-256 checksums. The APK is unsigned and requires signing before installation. The macOS archive is ad-hoc signed without notarization.

## Roadmap

- End-to-end encrypted self-hosted sync server (Ktor + SQLite, Docker Compose; see [`docs/SYNC_DESIGN.md`](docs/SYNC_DESIGN.md)).
- SKIE integration once Kotlin `2.5.0` compiler support is released.
- Optional AI-assisted command workflows.

## Security & Contributing

- Security disclosures: see [`SECURITY.md`](SECURITY.md).
- Contributions: please read [`CONTRIBUTING.md`](CONTRIBUTING.md) and [`CODE_OF_CONDUCT.md`](CODE_OF_CONDUCT.md) before opening a pull request.

## License

Axonory is licensed under the [Apache License 2.0](LICENSE).
