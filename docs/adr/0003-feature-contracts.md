# ADR 0003 — Feature contracts and window coordination

Accepted on 2026-12-26.

## Decision

Keep reusable decisions in small KMP modules. Separate a feature when it can be exercised against a snapshot or an application port without a window. Compose the stores once per window. Both native shells use the same implementations through `:shared`.

| Area | Entry and state | Responsibility and dependencies |
| --- | --- | --- |
| Vault | Native picker and session, `WindowIntent`, `WindowState` | Select a browser and supply the document and board ports. The session owns the worker and access grants. |
| Inbox | `InboxStore`, `InboxIntent`, `InboxState`, `InboxLabel` | `:feature:inbox` owns its store, validates a `Triage` against `WindowState` and sends capture and filing through `FeatureWindow`. |
| Projects and tasks | `CardStore`, `FormStore` | Edit cards through application commands. A form asks for the project of the last record through a function and knows no feature. |
| Editor and knowledge | `EditorState`, `EditorWrites`, `Document` | `:feature:editor` tracks drafts and successor revisions. Knowledge types and validation stay in domain. Native adapters own selection, focus and IME. |
| Unsaved text | `DraftStore`, `WindowState.drafts` | Save or discard a draft from its card under the rules of the editor. A conflict opens the text. The editor saves on the way out and before a property of its card changes (`Leaving`), so a draft remains after a conflict, a refused write, unfinished properties or the end of the process. |
| Search | `SearchStore`, `SearchState`, `SearchQuery` | Shared query, filters, sorting and quick switching, scoped to the current vault. Core metadata and body index supply answers; selecting a hit verifies its identity/revision before opening. |
| Trash | `TrashStore` | Confirm a particular removal, restore or purge through the active window. |
| Navigation | `WindowStore`, `Place`, `WindowState` | Project the current route onto native navigation. A card opened from a file returns to that file. Android previews the last in-memory text without opening a second document. |

Projects, forms, trash and navigation still share window lifetime and command ordering. Extracting a second coordinator would duplicate these responsibilities. They cannot open a vault or construct a separate writer.

## Direction of dependencies

Presentation first implemented the inbox contract and so depended on `:feature:inbox`. A core module that names a feature has to change with every new one, so the direction is reversed:

- `:core:presentation` hosts the window-coupled workspace stores (`Window`, `Card`, `Form`, `Trash`, `Draft`, `Search`) and offers `FeatureWindow`, a port with the state of the window, its writer queue, command order, and thought-capture hooks.
- `:feature:inbox` depends on `:core:presentation` and builds `InboxStore` on that port. MVIKotlin does not appear in its API or its dependencies.
- `:feature:editor` needs no window and depends on `:core:application` only.
- `FeatureModule` is an opt-in marker of level ERROR. Screens cannot use the port, and `checkBoundaries` refuses it in both apps.

A new feature adds a module and a line to the allow-list of `checkBoundaries`. The core stays as it is.
A future multi-window design must share write ownership per vault before allowing two sessions to mutate it.

## Portability

Production targets remain JVM and macOS ARM64. Run `./gradlew -p tools/ios-smoke linkDebugFrameworkIosSimulatorArm64` with Xcode to compile the common sources together for the ARM64 iOS simulator. This probe reuses the Foundation Unicode actual and the repository version catalog. It checks compilation and framework linkage only. Production module boundaries and Swift names are tested separately by the macOS framework and contract harness.

A Windows JVM shell needs filesystem and permission adapters, native UI and a serialized worker. A browser target would also need a Unicode actual, JS or Wasm-compatible dependencies and a storage adapter reconciling asynchronous permission handles with the document port. No additional application or sync transport is introduced.

After linking the probe, check that Swift can consume its public types.

```sh
xcrun --sdk iphonesimulator swiftc -swift-version 6 -target arm64-apple-ios17.0-simulator \
    -typecheck -F tools/ios-smoke/build/bin/iosSimulatorArm64/debugFramework tools/ios-smoke/Probe.swift
```
