# ADR 0002 — Platform architecture, DI scopes, and concurrency boundaries

Accepted 2026-12-26

## Context

Axonory shares domain rules, workflow orchestration, storage, and MVIKotlin screen stores across native Android (Jetpack Compose) and macOS (SwiftUI/AppKit) applications. Earlier iterations left several practical trade-offs implicit:

1. Android duplicated EN/RU runtime strings in a mutable `AppStrings` singleton alongside `strings.xml`, wired most controllers manually inside `Editor`, and used deprecated `BasicTextField(TextFieldValue)` with manual `BoxWithConstraints` breakpoints.
2. `DataStoreVaultPreferences` blocks the dedicated writer worker thread via a latch while `AppearancePreferences` exposes a reactive `StateFlow`.
3. macOS used non-standard SwiftPM source paths, scattered `nonisolated(unsafe)` transfers across `Writer.swift`, and a serial `DispatchQueue` rather than pure Swift Concurrency actors.

## Decision

1. **Coroutines-free shared `:core:presentation` with thin platform schedulers.**
   `:core:presentation` and `:feature:inbox` remain pure Kotlin Multiplatform without `kotlinx.coroutines`; MVIKotlin powers the stores inside presentation. Both platforms keep thin native `Writer` schedulers and controllers over shared stores (`WindowStore`, `InboxStore`, `CardStore`, `FormStore`, `TrashStore`, `DraftStore`, `SearchStore`), preserving identical sequencing guarantees tested by `WriterContract`.

2. **Metro DI graph and injected coroutine scopes on Android.**
   `AppGraph` owns and provides `@AppCoroutineScope`, `@VaultPrefsScope`, `@WriterDispatcher`, `@WriterScope`, `AppStringResolver` (`ResourceAppStrings`), `VaultPreferences`, `AppearancePreferences`, `Vaults`, and `Editor.Factory` (`@AssistedInject`). Preference classes no longer construct hidden `CoroutineScope`s internally.

3. **`DataStoreVaultPreferences` synchronous worker-thread barrier.**
   Because `:core:presentation`'s `Door.open()` and `Vaults` ports execute synchronously on the single writer worker thread, `DataStoreVaultPreferences` waits via a latch on that background worker thread until initial load or durable `DataStore.edit` finishes. It must never be called on the main thread. Crash/cancellation durability is verified by `VaultPreferencesTest` and `VaultsDurabilityTest`. UI appearance preferences (`AppearancePreferences`) are strictly reactive via `StateFlow`.

4. **Android UI modernization.**
   - `AppStrings.kt` is replaced by `AppStringResolver` backed by Android `strings.xml` / `values-ru/strings.xml`. Pure JVM unit tests use `TestAppStrings`.
   - Navigation 3 uses `rememberSaveableStateHolderNavEntryDecorator`, typed argument keys, and a multi-level `buildBackStack` preserving `ScreenKey.Project` under child screens, paired with `currentWindowAdaptiveInfoV2().windowSizeClass`.
   - Compose stability is configured via `androidApp/compose-stability.conf` and `@Stable` annotations on window controllers/holders. Design system and shared UI components carry Light/Dark `@Preview` coverage.
   - `NoteEditor` uses state-based `BasicTextField(TextFieldState)` with a `MarkdownOutputTransformation`. Cursor movement and recompositions reuse computed spans, and typing runs the regular expressions on the changed line only.
   - `TwoPaneScene` puts a list and its note side by side. It is a small `SceneStrategy` of our own instead of `ListDetailSceneStrategy` from Material adaptive: the window has exactly two panes with a fixed list width, and the pairing depends only on the metadata of two entries. Reconsider it when a third pane or a draggable divider is needed.
   - Pages are drawn on an opaque surface and keep their last state while they leave the screen, because Navigation 3 composes two entries during a transition and a predictive back gesture.
   - `:core:presentation` has no single-pane Vault hub route (`Route.Vault` was removed). Android manages the Vault hub and its pages (`ScreenKey.Tool`) in an Android-only `VaultRouter` (`rememberSaveable`), keeping the shared KMP window model and `Area.FILES` clean. A folder opened without an origin anchors on the hub in Android single-pane mode.
   - Every open folder is an entry of the back stack (`ScreenKey.Files`), so a step up is a pop and has the same motion and preview as any other. `WindowState.folders` has the rows of all folders under the place and comes with it in one step, so the gesture shows the folder above also when it has never been on the screen: after "Show in Files", a restart or under the trash. Missing ancestor folders are fetched in one batch through the optional `FolderBatch` capability interface (`WorkingVault` / `Catalog.listAll`) without adding methods to `Notes` (preserving Swift `PlainNotes` interop). Saving a note re-reads only the affected folder(s), and capturing a thought re-reads only the root `""`.
   - The pages about the vault and the app (`ScreenKey.Tool`) are state of the UI and not of the window: they change no place, belong to one vault and go when the window moves elsewhere or a note opens.
   - A sheet is no entry. `Sheet` runs the action of a row once the sheet is out of sight (`SheetExit`), which needs no second mechanism of navigation next to Navigation 3. `SheetExit` disables rows, Back, and scrim dismiss during exit, retries `hide()` if interrupted by a gesture, and invokes `onDismiss` centrally.
   - `AxonoryTexts.current` is process-wide. The language belongs to the process on both platforms, and each app sets it before the first window. Android sets it again when the system language changes.
   - The build sets no JVM toolchain. JDK 21 or the JBR of Android Studio runs Gradle, and CI pins the same version, so a contributor never downloads a second JDK.

5. **macOS Swift 6 concurrency boundary and SwiftPM layout (updated 2026-12-29).**
   - `macosApp` follows the standard SwiftPM structure (`Sources/Axonory/`, `Tests/AxonoryTests/`) with Swift Testing suites covering navigation, contrast, `DemoFile`, and `LocalVault`.
   - `Writer.swift` retains its serial `DispatchQueue` and a single bounded `UncheckedBox<T>: @unchecked Sendable` wrapper strictly for: (a) ordered durable writes on the writer queue (including `Writer.leave` during asynchronous termination), (b) deterministic `WriterBench` queue stepping in contract tests, and (c) crossing the Kotlin/ObjC non-Sendable framework boundary until SKIE supports Kotlin `2.5.0`. `NSLock` mixing and `MainActor.assumeIsolated` are gone. `nonisolated(unsafe)` remains only where a value crosses an API that asks for a sendable closure (`Binding`, the main queue, `concurrentPerform`), and each place says why it is safe; slow-operation timers use cancellable Swift Concurrency `Task`s.

   - `AppDelegate.applicationShouldTerminate` returns `.terminateLater`. `Termination` finishes native composition, waits for pending writes, snapshots the Inbox text and editor generation, and uses `Writer.leave` with an asynchronous completion. A changed snapshot is retried; an unsuccessful durable write cancels termination and shows the window. Synchronous `drain`/`flush` helpers are not the application termination path.

## Consequences

- Android production strings flow exclusively through standard XML resources with full lint validation.
- All Android scopes and top-level graphs are testable via explicit injection without hidden background threads.
- SwiftPM tooling, Xcode previews, and Swift Testing work natively on the standard layout while preserving hardened POSIX file checks and `WriterContract` determinism.
- Re-evaluating the Kotlin/Swift boundary (and migrating `VaultPreferences` to `suspend` if `:core:presentation` adopts async ports) remains straightforward once SKIE supports Kotlin `2.5.0`.
