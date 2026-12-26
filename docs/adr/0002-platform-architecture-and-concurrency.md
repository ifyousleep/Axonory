# ADR 0002 — Platform architecture, DI scopes, and concurrency boundaries

Accepted 2026-12-26

## Context

Axonory shares domain rules, workflow orchestration, storage, and MVIKotlin screen stores across native Android (Jetpack Compose) and macOS (SwiftUI/AppKit) applications. Earlier iterations left several practical trade-offs implicit:

1. Android duplicated EN/RU runtime strings in a mutable `AppStrings` singleton alongside `strings.xml`, wired most controllers manually inside `Editor`, and used deprecated `BasicTextField(TextFieldValue)` with manual `BoxWithConstraints` breakpoints.
2. `DataStoreVaultPreferences` blocks the dedicated writer worker thread via a latch while `AppearancePreferences` exposes a reactive `StateFlow`.
3. macOS used non-standard SwiftPM source paths, scattered `nonisolated(unsafe)` transfers across `Writer.swift`, and a serial `DispatchQueue` rather than pure Swift Concurrency actors.

## Decision

1. **Coroutines-free shared `:core:presentation` with thin platform schedulers.**
   `:core:presentation` remains pure Kotlin Multiplatform powered by MVIKotlin without `kotlinx.coroutines`. Both platforms keep thin native `Writer` schedulers and controllers over shared stores (`WindowStore`, `InboxStore`, `CardStore`, `FormStore`, `TrashStore`), preserving identical sequencing guarantees tested by `WriterContract`.

2. **Metro DI graph and injected coroutine scopes on Android.**
   `AppGraph` owns and provides `@AppCoroutineScope`, `@VaultPrefsScope`, `@WriterDispatcher`, `@WriterScope`, `AppStringResolver` (`ResourceAppStrings`), `VaultPreferences`, `AppearancePreferences`, `Vaults`, and `Editor.Factory` (`@AssistedInject`). Preference classes no longer construct hidden `CoroutineScope`s internally.

3. **`DataStoreVaultPreferences` synchronous worker-thread barrier.**
   Because `:core:presentation`'s `Door.open()` and `Vaults` ports execute synchronously on the single writer worker thread, `DataStoreVaultPreferences` waits via a latch on that background worker thread until initial load or durable `DataStore.edit` finishes. It must never be called on the main thread. Crash/cancellation durability is verified by `VaultPreferencesTest` and `VaultsDurabilityTest`. UI appearance preferences (`AppearancePreferences`) are strictly reactive via `StateFlow`.

4. **Android UI modernization.**
   - `AppStrings.kt` is replaced by `AppStringResolver` backed by Android `strings.xml` / `values-ru/strings.xml`. Pure JVM unit tests use `TestAppStrings`.
   - Navigation 3 uses `rememberSaveableStateHolderNavEntryDecorator`, typed argument keys, and a multi-level `buildBackStack` preserving `ScreenKey.Project` under child screens, paired with `currentWindowAdaptiveInfo().windowSizeClass`.
   - Compose stability is configured via `androidApp/compose-stability.conf` and `@Stable` annotations on window controllers/holders. Design system and shared UI components carry Light/Dark `@Preview` coverage.
   - `NoteEditor` uses state-based `BasicTextField(TextFieldState)` with a cached `MarkdownOutputTransformation` so cursor movement and recompositions reuse computed spans without re-running regular expressions.

5. **macOS Swift 6 concurrency boundary and SwiftPM layout.**
   - `macosApp` follows the standard SwiftPM structure (`Sources/Axonory/`, `Tests/AxonoryTests/`) with Swift Testing suites covering navigation, contrast, `DemoFile`, and `LocalVault`, alongside SwiftUI `#Preview`s.
   - `Writer.swift` retains its serial `DispatchQueue` and a single bounded `UncheckedBox<T>: @unchecked Sendable` wrapper strictly for: (a) synchronous `queue.sync` draft flushing during `applicationShouldTerminate`, (b) deterministic `WriterBench` queue stepping in contract tests, and (c) crossing the Kotlin/ObjC non-Sendable framework boundary until SKIE supports Kotlin `2.5.0`. Scattered `nonisolated(unsafe)` transfers, `NSLock` mixing, and redundant `MainActor.assumeIsolated` calls are removed; slow-operation timers use cancellable Swift Concurrency `Task`s.

## Consequences

- Android production strings flow exclusively through standard XML resources with full lint validation.
- All Android scopes and top-level graphs are testable via explicit injection without hidden background threads.
- SwiftPM tooling, Xcode previews, and Swift Testing work natively on the standard layout while preserving hardened POSIX file checks and `WriterContract` determinism.
- Re-evaluating the Kotlin/Swift boundary (and migrating `VaultPreferences` to `suspend` if `:core:presentation` adopts async ports) remains straightforward once SKIE supports Kotlin `2.5.0`.
