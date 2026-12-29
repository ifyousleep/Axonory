# Security Policy

## Supported Versions

Axonory is currently in active early development (`0.1.x`). No first release has been published. Security fixes are applied to the latest commit on `main`; after releases are tagged, the latest supported release will receive fixes.

## Privacy & Threat Model

- **Local-first by design:** Axonory does not send notes, metadata, or telemetry to any remote service.
- **File boundaries:** Notes stay inside the vault folder you select. Drafts remain private to the app container on Android and macOS.
- **Safe writes:** Path validation, symlink rejection (`O_NOFOLLOW`), and revision checks prevent accidental path traversal or silent overwrites from external editors.

## Reporting a Vulnerability

Please **do not** open a public GitHub issue for security vulnerabilities.

The intended channel is private vulnerability reporting through **GitHub Security Advisories** (`Security` → `Report a vulnerability`). This feature is not currently enabled. Do not include sensitive details in a public issue; a working private reporting channel is required before the first release. When submitting a private report, include:

1. A clear description of the issue and affected platform (`core`, `androidApp`, or `macosApp`).
2. Minimal steps to reproduce or a proof of concept.
3. Potential impact (data loss, path traversal, privilege escalation, etc.).

You can expect an initial acknowledgment within 7 days.
