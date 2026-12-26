# Axonory

[![CI](https://github.com/ifyousleep/Axonory/actions/workflows/check.yml/badge.svg)](https://github.com/ifyousleep/Axonory/actions/workflows/check.yml)
[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-7F52FF?logo=kotlin&logoColor=white)
![Swift](https://img.shields.io/badge/Swift-6-F05138?logo=swift&logoColor=white)
![Android](https://img.shields.io/badge/Android-API_26%E2%80%9337-3DDC84?logo=android&logoColor=white)
![macOS](https://img.shields.io/badge/macOS-14%2B-000000?logo=apple&logoColor=white)

Axonory is a local-first, native second brain for **Android** and **macOS** that brings together plain-text Markdown knowledge management, projects, tasks, and inbox triage around a shared **Kotlin Multiplatform** core.

> **Status:** Early active development. The shared KMP core, modern Android shell (Metro DI, Navigation 3 with `TwoPaneScene`, Predictive Back, Material 3, DataStore, Appearance Settings), and native macOS shell (Swift 6 strict concurrency, SwiftUI, SwiftPM) are English-first with complete Russian localization included.

## Tech Stack

- **Shared Core:** Kotlin `2.5.0` Multiplatform (JVM + macOS ARM64), MVIKotlin `4.4.0` (encapsulated in `:core:presentation`), localized `TextBundle` (`EN` / `RU`)
- **Android:** Jetpack Compose (BOM `2026.12.00`) + Material 3 (`1.5.0`) + Adaptive (`WindowSizeClass`), **Metro `1.6.1`** DI (`AppGraph`, `Editor.Factory`, injected coroutine scopes), **Jetpack Navigation 3 (`1.2.2`)** (`entryDecorators`, typed keys, `TwoPaneSceneStrategy`), **Predictive Back (`androidx.navigationevent:1.2.0`)**, state-based **`BasicTextField(TextFieldState)`** + cached `MarkdownOutputTransformation`, **Compose stability config + `@Preview`s**, **DataStore Preferences (`1.3.0`)** (reactive `AppearancePreferences` via `StateFlow` and worker-serialized `VaultPreferences`), **Coroutines (`1.11.0`)**, **Lifecycle `2.11.1`** (`ProcessLifecycleOwner`), **kotlinx.serialization (`1.13.0`)**
- **macOS:** **Swift 6** strict concurrency (`-swift-version 6`), SwiftUI / AppKit (`#Preview`s), standard SwiftPM layout (`macosApp/Sources/Axonory`, `macosApp/Tests/AxonoryTests`), Swift Testing, `OSAllocatedUnfairLock`, `VaultCore.framework`
- **Build & Quality:** Gradle Configuration Cache, `build-logic` convention plugins (`axonory.kmp.library`, `axonory.android.library`, `axonory.android.compose`, `axonory.boundaries`, `axonory.coverage`, `axonory.spotless`), Version Catalog (`gradle/libs.versions.toml`), `explicitApi()` on `:core:domain`, `:feature:editor`, `:feature:inbox`, `:android:designsystem`, and `:android:storage`, Spotless + ktlint (`1.8.0`), Apple `swift-format` (`.swift-format`), strict Detekt `2.x` (`naming`, `WildcardImport`, `BracesOnIfStatements`, `LongMethod`, `LargeClass`), `.editorconfig`, automated `checkBoundaries` task, Dependabot, GitHub Actions CI/Release (JDK 21+)
- **Localization:** English default with Russian across KMP core (`AxonoryTexts`), Android (`values-ru/strings.xml` + Metro-injected `AppStringResolver`), and macOS (`Sources/Axonory/Resources/ru.lproj/Localizable.strings`)

## Design Goals

- **Plain Markdown files on disk:** Notes, tasks, and projects are stored as regular `.md` files with YAML frontmatter. Unknown YAML properties, comments, BOM, and line endings are preserved on save.
- **One task = one Markdown card:** Project backlogs are computed views over task cards rather than duplicated lists.
- **Native UI per platform:** Jetpack Compose + Material 3 on Android, SwiftUI + AppKit/TextKit on macOS — no Electron or WebView wrappers.
- **Local-first and private:** Works completely offline without an account or cloud subscription. End-to-end encrypted self-hosted sync is designed in [`docs/SYNC_DESIGN.md`](docs/SYNC_DESIGN.md).
- **Safe editing and conflict handling:** Drafts are checkpointed before navigation or mutations, external edits trigger explicit conflict resolution, and deletions go to a per-vault trash.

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
    Presentation --> Inbox
    Editor --> Application
    Inbox --> Application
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
| `feature/inbox` | Capture and review contracts, project selection and filing validation |
| `core/presentation` | Shared MVIKotlin screen stores (`WindowStore`, `InboxStore`, `CardStore`, `FormStore`, `TrashStore`) |
| `core/data` | `WorkingVault`, SBV registry, Markdown/YAML frontmatter parser, draft recovery, import/export |
| `core/contract` | Shared test contracts (`StoreContract`, `WriterContract`, `MemoryStore`, benchmarks) |
| `shared` | Aggregator module exporting `VaultCore.framework` for macOS and localized `TextBundle` (`EN` / `RU`) |
| `android:designsystem` | Compose theme, typography, shapes, tokens, and insets (`com.ifyou.axonory.designsystem`, `explicitApi()`) |
| `android:storage` | Private and demo file adapters (`com.ifyou.axonory.android.storage`, `explicitApi()`) |
| `androidApp` | Native Android app (Kotlin, Jetpack Compose, Material 3, Metro DI, Nav3, Predictive Back) |
| `macosApp` | Native macOS app (Swift 6, SwiftUI, AppKit, SwiftPM manifest `Package.swift`, bundler `build.sh`) |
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
./gradlew --parallel checkBoundaries :detekt :shared:allTests :androidApp:testDebugUnitTest :androidApp:lintDebug :androidApp:assembleDebug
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

See the architecture decisions ([ADR 0001](docs/adr/0001-editor-and-boundaries.md), [ADR 0002](docs/adr/0002-platform-architecture-and-concurrency.md)), [design system & previews](docs/design/design-system/README.md), [contributor workflow](CONTRIBUTING.md), and [changelog](CHANGELOG.md). Tagged builds run both platform checks before packaging and publish SHA-256 checksums. The APK is unsigned and requires signing before installation. The macOS archive is ad-hoc signed without notarization.

## Roadmap

### Implemented

- **KMP Core & Contracts:** Pure domain rules (`explicitApi()` + ABI checks), typed application commands and ports, MVIKotlin screen stores, SBV3 write-ahead registry, lossless YAML/Markdown frontmatter parser, SB1/SB2 draft recovery, and shared `StoreContract` / `WriterContract` suites.
- **Native Android & macOS Shells:** Metro DI, Navigation 3 (`entryDecorators`, typed keys, `TwoPaneSceneStrategy`), Predictive Back, state-based `BasicTextField(TextFieldState)` Markdown editor, DataStore preferences, Swift 6 strict concurrency, standard SwiftPM layout with Swift Testing, and full EN/RU localization.
- **Design System & Tooling:** 5-tier Material 3 semantic tokens with contrast tests, Light/Dark `@Preview` and `#Preview` coverage, `build-logic` convention plugins (Android, Compose, boundaries, JaCoCo), non-split Android library packages, Detekt 2.x, Configuration Cache, Dependabot, `SECURITY.md`, and GitHub Actions CI/Release.

### Planned

- End-to-end encrypted self-hosted sync server (Ktor + SQLite, Docker Compose; see [`docs/SYNC_DESIGN.md`](docs/SYNC_DESIGN.md)).
- SKIE integration once Kotlin `2.5.0` compiler support is released.
- Optional AI-assisted command workflows.

## Security & Contributing

- Security disclosures: see [`SECURITY.md`](SECURITY.md).
- Contributions: please read [`CONTRIBUTING.md`](CONTRIBUTING.md) and [`CODE_OF_CONDUCT.md`](CODE_OF_CONDUCT.md) before opening a pull request.

## License

Axonory is licensed under the [Apache License 2.0](LICENSE).
