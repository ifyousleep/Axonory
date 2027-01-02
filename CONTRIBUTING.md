# Contributing to Axonory

Thank you for your interest in contributing to Axonory!

## Prerequisites

- JDK 21 (or Android Studio bundled JBR)
- Android SDK Platform 37.1 (`ANDROID_HOME` or `sdk.dir` in `local.properties`)
- macOS on Apple Silicon with full Xcode selected via `xcode-select` (required for `macosArm64` KMP targets and `macosApp`)
- Optional Drive Stage 1 Client ID overrides in untracked `oauth.properties` (see [SYNC_DESIGN](docs/SYNC_DESIGN.md)). Never commit a client secret.

## Project Layout

All Kotlin source and test directories follow the standard package hierarchy `src/<sourceSet>/kotlin/com/ifyou/axonory/...`:

- `:core:domain` — Pure domain models and rules (no platform or UI dependencies).
- `:core:application` — Commands, workflow orchestration, view computation, and storage ports.
- `:feature:editor` — Draft and save rules of the editor. Depends only on `:core:application`.
- `:feature:inbox` — The inbox with its store. Depends on `:core:presentation` through the `FeatureWindow` port.
- `:core:presentation` — Shared MVIKotlin stores. MVIKotlin types remain internal to this module.
- `:core:data` — `WorkingVault`, SBV registry, YAML frontmatter parsing/patching, drafts, import/export.
- `:core:contract` — Shared contract tests run against in-memory, Android, and macOS storage adapters.
- `:shared` — Single entry point for apps; exports `VaultCore.framework` for Swift.
- `:android:designsystem` — Compose theme, tokens, shapes, and layout blocks (`com.ifyou.axonory.designsystem`, `explicitApi()`).
- `:android:storage` — Android private and demo file adapters (`com.ifyou.axonory.android.storage`, `explicitApi()`).
- `androidApp` — Jetpack Compose UI, DI, navigation, preferences, and SAF folder adapters (`.../files/`).
- `macosApp` — SwiftUI/AppKit UI and macOS file adapters (`macosApp/Sources/Axonory/files/`).

Dependencies are managed centrally in `gradle/libs.versions.toml`.

## Architecture Rules

Axonory enforces module and layer boundaries via the Gradle task `checkBoundaries` (part of `check`):

- Dependencies point from features to the core. Presentation and data use application ports and name no feature. Features cannot depend on each other or on MVIKotlin.
- Core modules (`:core:domain`, `:core:application`, `:core:presentation`) must remain platform-independent and free of hardcoded user-facing strings (the only platform-specific code in `:core:domain` is Unicode normalization).
- Platform disk access (`FileManager`, `ContentResolver`, `java.io`, `WorkingVault`, etc.) stays strictly inside the `files/` directory of each app.
- On Android a `…Screen` function reads the window and hands plain state and actions to a stateless page. Give a new page a preview in `androidApp/src/screenshotTest`.
- Screen code interacts with stores through intents and controllers rather than calling mutating core commands directly (`@RunsCommands` enforces this at compile time).

## Adding a Feature or Command

1. Add domain models and pure rules in `:core:domain`.
2. Add commands, typed results, and orchestration in `:core:application` (no user-facing text).
3. If storage behavior changes, update `NoteStore`, implement it in `:core:data`, and add coverage to `StoreContract` in `:core:contract`.
4. Test feature behavior in its own module. Add or update unit tests in `:core:application` / `:core:presentation` / `:core:data`.
5. Wire intents and state in `:core:presentation` and update both `androidApp` and `macosApp` controllers/views.

## Running Checks Before a PR

Run `./scripts/check.sh` for the local verification suite with JDK 21 or the Android Studio JBR. It runs JVM coverage, Android checks and unsigned release packaging on all hosts. On Apple Silicon it also checks the domain, editor and inbox ABIs, Kotlin/Native tests, the pictures of the Android pages, localization tables, both Swift test suites and the exchange of encrypted objects between Tink and CryptoKit. See [ADR 0001](docs/adr/0001-editor-and-boundaries.md) before changing save or conflict handling.

For a Linux/Codex cloud environment, run `./scripts/check.sh android`; the full native check requires Apple Silicon and Xcode. Use `./scripts/check.sh mac` for that half of the gate. Do not treat skipped native checks as a pass.

For a faster debug build, use the commands below.

```sh
# Gradle boundaries, Detekt, KMP JVM tests, Android tests, lint, and debug build
./gradlew --parallel spotlessCheck checkBoundaries :detekt :detektTyped :shared:jvmTest :android:storage:testDebugUnitTest :android:designsystem:testDebugUnitTest :androidApp:testDebugUnitTest :androidApp:lintDebug :androidApp:assembleDebug

# macOS app build (Swift 6) + Swift adapter and editor contract tests
./macosApp/build.sh test
```

## Pictures of the Android pages

Every preview in `androidApp/src/screenshotTest` is a test. It is drawn in the light theme, in the dark one and in large letters, then compared with `androidApp/src/screenshotTestDefaultDebug/reference`. After an intended change record the pictures again on Apple Silicon and look through the difference before committing it.

```sh
./gradlew :androidApp:testDebugScreenshotTestDefaultTestSuite   # compare
./gradlew :androidApp:updateDebugScreenshotTestDefaultTestSuite # record
```

## Pull Requests

- Keep changes focused and well-tested. Update README and CHANGELOG for user-visible changes, the relevant ADR for changed architectural decisions, and the design system or performance measurements when those contracts change. Distinguish implemented features from planned work.
- Follow the [Pull Request Template](.github/PULL_REQUEST_TEMPLATE.md).
- Be respectful and follow our [Code of Conduct](CODE_OF_CONDUCT.md).

## Source hygiene and JVM coverage

Run `python3 scripts/format.py` from the repository root to check trailing whitespace and final newlines in tracked Kotlin and Swift files. Use `--write` to normalize them and review the diff, especially multiline literals.

Run `./gradlew --continue :detekt :detektTyped` for static analysis or `./gradlew :core:domain:detektCompilation` for one module. Apply `axonory.kmp.library`, `axonory.android.library` or `axonory.android.application` to each new module and register its boundary policy. Check [ADR 0004](docs/adr/0004-verification.md#detekt-and-kotlin-compilations) for source coverage, reports, existing exceptions and the negative test. New source sets must be covered by an analysis task.

Kotlin and Gradle scripts are formatted with Spotless + ktlint (`1.8.0`, configured via `axonory.spotless` and `.editorconfig`): run `./gradlew spotlessApply` to format and `./gradlew spotlessCheck` to verify. Swift sources are formatted with Apple `swift-format` (`.swift-format`): run `swift format --configuration .swift-format -i -r macosApp/Sources macosApp/Tests` to format and `swift format lint --strict --configuration .swift-format -r macosApp/Sources macosApp/Tests` to verify. Detekt (`config/detekt/detekt.yml`) enforces `naming` (ignoring `@Composable` functions), `WildcardImport`, `BracesOnIfStatements`, `LongMethod`, and `LargeClass` alongside complexity and bug checks.

Run `./gradlew -Pcoverage verifyCoreCoverage` to enforce the [per-module line coverage floors](docs/adr/0004-verification.md) and produce per-module JaCoCo HTML and XML under `build/reports/jacoco/coreCoverage/` (configured via `axonory.coverage` in `build-logic/`). CI uploads these reports. Each report counts only the module's own JVM tests. It excludes coverage from downstream modules, native tests and Android tests.

## Domain and feature API review

Domain, editor and inbox use strict Kotlin explicit API mode. On Apple Silicon run `./gradlew :core:domain:checkKotlinAbi :feature:editor:checkKotlinAbi :feature:inbox:checkKotlinAbi` to compare JVM and Kotlin/Native signatures with each module’s `api/` directory. For intentional public changes run the affected module’s update task, such as `./gradlew :feature:editor:updateKotlinAbi`, review both generated diffs and include them with the change. The macOS CI job checks both targets.
