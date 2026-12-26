# Changelog

## Unreleased

- Shared the editor's draft targeting and conflict decisions across Android and macOS.
- Added domain classification for Markdown notes and normalized project lookup keys. The vault format stays unchanged.
- Replaced `TaskRow.label` with `TaskRow.note` and moved `NoteKind` from `workflow` to `knowledge`.
- Split Android file adapters and theming into libraries and added SwiftPM navigation tests.
- Added JVM coverage reports, domain ABI checks and generated frontmatter regression cases.
- Required platform checks before release packaging and added SHA-256 checksums.
