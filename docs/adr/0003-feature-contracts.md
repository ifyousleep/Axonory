# ADR 0003 — Feature contracts and window coordination

Accepted on 2026-12-26.

## Decision

Keep reusable decisions in small KMP modules. Separate a feature when it can be exercised against a snapshot or an application port without a window. Compose the stores once per window. Both native shells use the same implementations through `:shared`.

| Area | Entry and state | Responsibility and dependencies |
| --- | --- | --- |
| Vault | Native picker and session, `WindowIntent`, `WindowState` | Select a browser and supply the document and board ports. The session owns the worker and access grants. |
| Inbox | `InboxIntent`, `InboxState`, `InboxLabel` | `:feature:inbox` takes an `InboxContext` and validates a `Triage`. `InboxStore` dispatches capture and filing through the window. |
| Projects and tasks | `CardStore`, `FormStore` | Edit cards through application commands. Forms coordinate cards and inbox reviews in presentation. |
| Editor and knowledge | `EditorState`, `EditorWrites`, `Document` | `:feature:editor` tracks drafts and successor revisions. Knowledge types and validation stay in domain. Native adapters own selection, focus and IME. |
| Trash | `TrashStore` | Confirm a particular removal, restore or purge through the active window. |
| Navigation | `WindowStore`, `Place`, `WindowState` | Project the current route onto native navigation. A card opened from a file returns to that file. Android previews the last in-memory text without opening a second document. |

Projects, forms, trash and navigation still share window lifetime and command ordering. Extracting a second coordinator would duplicate these responsibilities. Feature libraries can depend only on application. They cannot open a vault or construct a separate writer. A future multi-window design must share write ownership per vault before allowing two sessions to mutate it.

## Portability

Production targets remain JVM and macOS ARM64. Run `./gradlew -p tools/ios-smoke linkDebugFrameworkIosSimulatorArm64` with Xcode to compile the common sources together for the ARM64 iOS simulator. This probe reuses the Foundation Unicode actual and the repository version catalog. It checks compilation and framework linkage only. Production module boundaries and Swift names are tested separately by the macOS framework and contract harness.

A Windows JVM shell needs filesystem and permission adapters, native UI and a serialized worker. A browser target would also need a Unicode actual, JS or Wasm-compatible dependencies and a storage adapter reconciling asynchronous permission handles with the document port. No additional application or sync transport is introduced.

After linking the probe, check that Swift can consume its public types.

```sh
xcrun --sdk iphonesimulator swiftc -swift-version 6 -target arm64-apple-ios17.0-simulator \
    -typecheck -F tools/ios-smoke/build/bin/iosSimulatorArm64/debugFramework tools/ios-smoke/Probe.swift
```
