# ADR 0004 — Verification of feature contracts

Accepted on 2026-12-26.

## Decision

Use the same script for local verification and both CI jobs. Each leaf module needs a dependency policy. The allowed project graph must be acyclic even before every permitted dependency is used. Common code cannot import platform packages. Domain, editor and inbox publish explicit Kotlin APIs with JVM and native ABI dumps. The macOS harness compiles Swift against both the production and test frameworks.

## JVM coverage

JaCoCo counts each module's own JVM tests. The initial measurements below are historical, not current coverage results. The minimum column remains the enforced policy in `build-logic/src/main/kotlin/axonory.coverage.gradle.kts`; CI publishes each run’s actual reports. The initial limits round measured line coverage down to whole percentage points. A large module cannot compensate for a smaller one. Review changes to limits alongside changes in behavior and tests.

| Module | Initial covered lines (2026-12-26) | Minimum |
| --- | ---: | ---: |
| Domain | 220 / 221 | 99% |
| Application | 511 / 614 | 83% |
| Data | 1475 / 1515 | 97% |
| Presentation | 1209 / 1278 | 94% |
| Editor | 61 / 75 | 81% |
| Inbox | 135 / 135 | 100% |
| Shared | 232 / 404 | 57% |

Coverage measures executed lines. The store contracts still exercise interrupted publication, recovery and conflicting writes. The feature tests cover revision selection and stale project choices. The Android writer tests reopen real files after coalesced edits. Native contracts exercise vault switching, cancellation and pending drafts. These platform tests run separately and do not inflate JVM coverage.

## Pictures of the Android pages

The previews of the stateless pages are compared with pictures in the repository. They use the screenshot test suite of the Android Gradle Plugin, so a preview in Android Studio and its test are the same function. The suite is experimental. If it is withdrawn, the previews stay and only the runner changes.

- The previews and their sample data live in `androidApp/src/screenshotTest`, outside the app. Samples do not depend on the clock, the disk or the language of the machine.
- One dp is one pixel, which keeps all pictures under 2 MB.
- The build fixes the language, country and time zone of the renderer. In a language with a decimal comma it misreads `strokeWidth="1.8"` and draws the lines of vector icons too thin.
- There is no tolerance. That difference was up to 0.35% of the pixels, while an arrow that points the wrong way changes only 0.12%.
- Only the macOS job compares them, because they are recorded on macOS. Other systems have not been tried.
- Screenshot coverage is defined by the current previews and their reference images under `androidApp/src/screenshotTestDefaultDebug/reference`. Not every menu or transient sheet has a golden image; Robolectric screen tests cover behavior.

## Swift boundary

The serial queue orders saves, draft checkpoints and shutdown flushing. The Kotlin/ObjC bridge lacks Swift Sendable guarantees. The following exceptions are deliberately local.

- `UncheckedBox` transfers values across the bridge. The pending draft slot is protected by `OSAllocatedUnfairLock`. `SerialWrites` asserts queue ownership before exposing Kotlin writer state.
- `WindowDesk.post` hands the callback to the main queue. Background reads are constructed outside main actor isolation and deliver their result back to the UI.
- `Rows.swift` captures the observable target and key path for SwiftUI bindings. Deferred selection changes must remain on the main queue.
- `PrivateFiles.fetchTogether` requires a callback safe for concurrent independent reads. Its result dictionary is protected by a lock.

A new exception needs a concrete owner and a test of its execution context. Changes to save order must also pass the shutdown and recovery contracts. Each macOS contract run gets a unique preferences domain and temporary home.

## Detekt and Kotlin compilations

Run `./gradlew --continue :detekt :detektTyped` with the same JDK as the build. The Android job runs both via `scripts/check.sh android`. Reports go to each project's `build/reports/detekt` (HTML, XML, Markdown and SARIF). A directory scan alone has no compilation classpath, so enabling a semantic rule in YAML alone cannot enforce it.

| Source | Check |
| --- | --- |
| core/{domain,application,data,presentation,contract}, feature/{editor,inbox}, shared | `detektMainJvm` and `detektTestJvm` include common code and JVM implementations. Contract has test helpers in main and no test sources. |
| androidApp, android/{designsystem,storage} | `detektDebug`, `detektDebugUnitTest`, `detektDebugAndroidTest`. The two libraries have JVM unit tests (`ThemeTest`, `DemoFileTest`), run by `scripts/check.sh android` together with their lint tasks. Debug covers all current production Kotlin. Release packaging and lint still run. |
| androidApp/src/screenshotTest | `detektDebugScreenshotTest` uses the real suite compiler's libraries, friend paths, JVM target, language/API options, opt-ins and free arguments. AGP exposes no nested variant for this suite and the stock source-set task found no files. The macOS job compares rendered images. |
| macosArm64Main (Unicode.macos.kt) | Root `:detekt` checks syntax. Kotlin/Native compiles the Foundation implementation with warnings as errors and runs native tests. JVM type resolution cannot model Foundation or validate unused native imports. |
| build-logic | Root `:detekt` checks the precompiled convention scripts. Gradle compiles them in its included build. Spotless checks Kotlin and Gradle scripts including settings and build files. There is no typed Detekt check of Kotlin DSL scripts. |

The Android and KMP conventions apply `axonory.detekt`. Detekt derives the classpath, outputs, friend paths and compiler settings from Kotlin compilations, including generated Android classes. The suite uses its own task because the plugin lacks this wiring. Analyze each source once. The root aggregate requires `detektCompilation` in every leaf project. Each module checks its Kotlin files against the selected task sources. A new flavor, release-only file or test suite needs a corresponding task if debug and JVM do not cover it.

With 2.0.0-alpha.8, the standalone analyzer treats common and JVM code as one JVM module even with `-Xcommon-sources`. Debug logging identified 48 diagnostics about optional expectations (14 domain, 24 application, 5 presentation, 5 contract) and three about the expect/actual pair for `composed`. They remain visible and limit analysis around those declarations. The real Kotlin compilers validate the source-set boundaries. Investigate changed diagnostics with `debug = true` in the convention. Android, including Compose, should have none.

### Active rules requiring analysis

Inventory from the pinned rule classes implementing `RequiresAnalysisApi`, the bundled default configuration and project overrides.

- **coroutines** · `InjectDispatcher`, `RedundantSuspendModifier`, `SleepInsteadOfDelay`, `SuspendFunWithFlowReturnType`

- **exceptions** · `ErrorUsageWithThrowable`, `InstanceOfCheckForException`, `ObjectExtendsThrowable`, `ReturnFromFinally`

- **naming** · `MemberNameEqualsClassName`, `NoNameShadowing`

- **potential-bugs** · `AvoidReferentialEquality`, `HasPlatformType`, `IgnoredReturnValue`, `ImplicitDefaultLocale`, `MissingSuperCall`, `UnnecessaryNotNullOperator`, `UnnecessarySafeCall`, `UnreachableCatchBlock`, `UnreachableCode`, `UnsafeCallOnNullableType`, `UnsafeCast`, `UnusedUnaryOperator`

- **standard-library** · `ArrayPrimitive`, `CharArrayToStringCall`, `DoubleMutabilityForCollection`, `MapGetWithNotNullAssertionOperator`, `RedundantHigherOrderMapUsage`, `UnnecessaryApply`, `UnnecessaryFilter`, `UseAnyOrNoneInsteadOfFind`, `UseCheckNotNull`, `UseCheckOrError`, `UseEmptyCounterpart`, `UseIsNullOrEmpty`, `UseOrEmpty`, `UseRequire`, `UseRequireNotNull`, `UselessCallOnNotNull`

- **style** · `AbstractClassCanBeConcreteClass`, `AbstractClassCanBeInterface`, `ExplicitCollectionElementAccessMethod`, `ForbiddenVoid`, `ObjectLiteralToLambda`, `UnnecessaryBracesAroundTrailingLambda`, `UnnecessaryInnerClass`, `UnusedImport`, `UnusedParameter`, `UnusedPrivateFunction`, `UnusedPrivateProperty`, `UnusedVariable`, `VarCouldBeVal`

### Existing exceptions

The XML files in `config/detekt/exceptions/<module>/<task>.xml` pin specific findings from 2b8b278. Keep the scope per compilation and remove entries when the code changes. Never regenerate these from a failing check. Detekt matches signatures, so identical expressions in the same scope can share an ID.

- Keep `Property` a sealed class for the published JVM and Native ABI. `Feature` is an abstract base with protected construction for other modules. Making it concrete changes that contract.
- The Metro graph supplies IO dispatchers, and the two persistence tests exercise real IO queues. The three nullable mutable collections intentionally distinguish an absent cache or queue from an active empty one while accepting incremental updates.
- The newly covered tests and contract helpers contain 89 signatures for escaped fixtures. They encode exact Markdown, YAML, BOM, tabs, spaces and LF or CRLF boundaries. Keep those bytes visible. Nine size and complexity findings describe existing end-to-end scenarios and test classes. Splitting them solely to satisfy metrics risks changing setup and operation order.

No unused declaration or import is baselined. To verify the gate, add an unused `import kotlin.math.PI`, a private uncalled function with an unused argument and an unread private property in a temporary Kotlin file in the source set under test. Run both tasks with `--continue`, check the owning report for the four `Unused*` findings, remove the file and rerun. Use a forbidden TODO marker for the syntax-only paths.
