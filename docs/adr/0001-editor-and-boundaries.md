# ADR 0001 — Shared editing policy and native workers

Accepted 2026-12-26

## Context

An editor can receive new text while its previous save is still running. A completed save may replace the document before the native UI receives the result. A successful conflict decision may intentionally discard a draft.

## Decision

Each window owns one `EditorWrites` instance. Its serial worker calls `begin()` at the start of a command. A save or conflict decision records the successor document on that worker. A checkpoint queued during the operation uses the successor and skips a draft discarded by a successful conflict decision. Ordinary checkpoints use the document captured by the editor.

Android owns Compose state and uses a process-scoped worker supplied by Metro. macOS owns the text view, selection and shutdown barrier on its native queue. Both run `WriterContract`. The UI never serializes a mutable document into navigation state.

The domain preserves raw Markdown type tokens and separately classifies them through `NoteKind`. Project lookup uses normalized `ProjectKey` values. File identity preserves the original path. Kotlin explicit API and ABI checks apply to domain.

## Consequences

The native adapters still schedule work independently. Changes to save ordering require contract tests covering both adapters. The platform design system must remain independent of storage. The exported Swift framework still includes the core layers required by native adapters.
