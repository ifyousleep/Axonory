# Changelog

## Unreleased

- Notes with unsaved changes are marked in every list and pointed out after a restart. A task card or an Inbox entry offers to continue, save or discard them, and the editor can discard them too.
- Android: fixed a crash when a task moves to another project.
- Android: a page is opaque and follows the finger during the predictive back gesture, and keeps its content until it has left the screen.
- Android: typing in a long note highlights only the changed line.
- Android: the pages are compared with reference pictures in both themes and in large letters.
- Moved `InboxStore` to `:feature:inbox`. The core no longer depends on a feature.
- Shared the editor's draft targeting and conflict decisions across Android and macOS.
- Added domain classification for Markdown notes and normalized project lookup keys. The vault format stays unchanged.
- Replaced `TaskRow.label` with `TaskRow.note` and moved `NoteKind` from `workflow` to `knowledge`.
- Split Android file adapters and theming into libraries and added SwiftPM navigation tests.
- Added JVM coverage reports, domain ABI checks and generated frontmatter regression cases.
- Required platform checks before release packaging and added SHA-256 checksums.
