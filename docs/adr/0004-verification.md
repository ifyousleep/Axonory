# ADR 0004 — Verification of feature contracts

Accepted on 2026-12-26.

## Decision

Use the same script for local verification and both CI jobs. Each leaf module needs a dependency policy. The allowed project graph must be acyclic even before every permitted dependency is used. Common code cannot import platform packages. Domain, editor and inbox publish explicit Kotlin APIs with JVM and native ABI dumps. The macOS harness compiles Swift against both the production and test frameworks.

## JVM coverage

JaCoCo counts each module's own JVM tests. The initial limits round measured line coverage down to whole percentage points. A large module cannot compensate for a smaller one. Review changes to limits alongside changes in behavior and tests.

| Module | Covered lines | Minimum |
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
- The vault menu and the bottom sheets have no pictures. Behavior is covered by the screen tests on Robolectric.

## Swift boundary

The serial queue orders saves, draft checkpoints and shutdown flushing. The Kotlin/ObjC bridge lacks Swift Sendable guarantees. The following exceptions are deliberately local.

- `UncheckedBox` transfers values across the bridge. The pending draft slot is protected by `OSAllocatedUnfairLock`. `SerialWrites` asserts queue ownership before exposing Kotlin writer state.
- `WindowDesk.post` hands the callback to the main queue. Background reads are constructed outside main actor isolation and deliver their result back to the UI.
- `Rows.swift` captures the observable target and key path for SwiftUI bindings. Deferred selection changes must remain on the main queue.
- `PrivateFiles.fetchTogether` requires a callback safe for concurrent independent reads. Its result dictionary is protected by a lock.

A new exception needs a concrete owner and a test of its execution context. Changes to save order must also pass the shutdown and recovery contracts. Each macOS contract run gets a unique preferences domain and temporary home.
