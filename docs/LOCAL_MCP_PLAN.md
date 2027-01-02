# Local MCP implementation plan

**Planning only.** Start after acceptance of [ADR 0011](adr/0011-local-mcp.md).
Each step is a separate reviewable change. No step depends on Sync, Drive,
OAuth or a change to the on-disk formats.

## Release slices

The first macOS milestone is read-only. The minimum useful write-enabled
MVP adds Inbox capture, titled project notes and explicit status changes
behind independent grants. Inbox triage and Android transport follow
separately. Keep each unavailable tool out of discovery until its gate
passes. No agent can open a closed vault or operate while Axonory is absent.

1. **Freeze the boundary.** Agree on supported MCP versions, JSON schemas,
   field limits, outcome mapping and fixtures for every request and reply.
   Define immutable query and command DTOs with no platform, JSON or MCP
   dependencies in shared presentation. Keep wire translation in native
   adapters. Review the signing, sandbox and distribution constraints for
   launching a helper from a third-party host. Demonstrate authenticated
   local IPC with dummy messages before granting any data access. Stop for
   a transport decision if either peer cannot be verified.
2. **Make reads safe.** Add a typed committed-body result to the application
   storage port and cover it in `StoreContract` and `MemoryStore` before
   implementing it in `MarkdownStore`. Read a bounded registered payload
   once and validate it against the requested Version. Reuse the data
   layer's header parser. Extract snapshot-only paths for search, lists
   and verification without the implicit rebuild fallback. Use the same
   `SearchSnapshot`, body matches, snippets and Backlog rules. Require a
   fresh owner snapshot after invalidation. Instrument writes and scans to
   prove no read calls them, including on cold start and failure.
3. **Bind to the window.** Add a request store next to the window stores
   and a non-checkpointing read operation on its Desk/Writer boundary.
   Carry a generation through submission, worker execution and delivery.
   Provide explicit busy and terminal completions even when UI callbacks
   vanish. Test with a deterministic worker and two windows. Expose a
   narrow handle through `:shared` and `VaultCore.framework`. Keep platform
   file APIs under the apps' existing files boundary.
4. **Deliver macOS read-only.** Package the stdio helper, implement pairing,
   visible connected state and disconnect in the owning window. Provide
   only the five read tools. Exercise a real local client against generated
   fixtures with network denied. Verify transcripts contain no forbidden
   fields, logs contain no payloads and revocation suppresses queued replies.
   This is the first independently shippable slice.
5. **Add guarded commands.** Extend shared window orchestration with
   correlated results and per-operation deduplication. Reuse
   `WindowCommands` and `BoardController` dispatch through the existing
   Workspace. Separate capture bookkeeping by origin so an agent capture
   cannot confirm or clear a human submission with the same text. Share
   form destination validation and card status rules. Add the native
   preview before enabling each scope. Confirm that UI projections update
   without navigating away or silently saving a conflicting buffer.
   Gate the MVP on the conflict, retry and shutdown cases below.
6. **Expand separately.** For triage share validation through the Inbox
   feature boundary without making core depend on the feature. Review
   multi-step failures and undo semantics before enabling it. For Android
   first identify a trusted on-device client. Bind service lifetime to an
   explicitly enabled foreground window. Revoke on backgrounding, Binder
   death or lost SAF permissions. Repeat the common suite with the Android
   Writer and a fake provider before considering wider access.

## Synthetic test matrix

Generate two disposable roots A and B with distinct registry UUIDs and
overlapping note IDs, plus a clone of A and an alias of its root. Seed
projects with zero, one and two descriptions, loose notes, all task
statuses, one thought, Cyrillic and NFC variants, custom YAML, a malformed
header, a large body and an attachment. Use distinct sentinel strings for
committed bodies, drafts, unsent capture, trash, B and diagnostics. Do not
open user folders, import personal data or configure network accounts.

Use pure KMP tests for projections, `StoreContract` for storage adapters,
`WriterContract` and window tests for ordering, then native integration
tests for actual IPC, lock and lifecycle behavior. Freeze unrelated owner
maintenance during side-effect assertions. Record command counts, versions,
UI state and before/after bytes including registry and draft files.

| Case | Stimulus | Required observation |
| --- | --- | --- |
| Protocol | Wrong version, call before initialization, invalid JSON, unknown field, excessive frame, duplicate in-flight ID | Bounded failure, clean stdout, no dispatch or leaked payload |
| Admission | Disabled app, absent owner, wrong peer, expired code, second channel, read-only client invokes write directly | No data before consent, no command, no fallback opener |
| Ownership | Second window tries clone or alias while A is paired | Existing UUID or root refusal still applies. Helper holds neither lock. |
| Search | Cold snapshot, partial body index, short query, Cyrillic, skipped row, index later completes, cancel search | No forced scan, honest coverage and totals, expected ranking without UI recents, cancellation suppresses late hits |
| Read | Saved text plus newer draft, malformed header, external edit between metadata and payload, large note | Only matching saved body or typed error. No draft, raw YAML, partial bytes, checkpoint or registry change. |
| Lists | Duplicate or missing descriptions, unknown project, loose task, Inbox preview, stale page cursor | No fallback project, ambiguous receivers disabled, open/done groups agree with Backlog, stale page rejected |
| Privacy | Guess B's ref, supply a path or URI, include instructions and links in a note | Reject foreign inputs, return inert text, no link fetch, no draft, attachment, trash or B sentinel in A replies or logs |
| Capture | Blank text, user composing identical text, duplicate operation, collision with existing ID | Validation or exactly one confirmed thought in-session, human draft intact, collision alone never confirms |
| Create | Valid title, invalid name, case collision, changed project after preview, unexpected body field | One standard filed note or refusal, no extra editor save, no alternate destination |
| Status | Each token, unchanged or invalid status, non-task, concurrent UI edit, moved note, draft, external replacement | Only a valid current task changes through the owner. Preserve unrelated YAML and body under normal date rules. No blind retry. |
| Approval | Decline, expire, alter arguments, reuse approval, call purge or pass a confirmation flag | Zero publications. No destructive tool exposed. |
| Failure | Busy queue, disk error, fault after publish before reply, lost board refresh, repeated ID with different payload, crash | Explicit busy/refusal or uncertainty, confirmed write stays confirmed, normal Settlement on reopen, no replay |
| Switch | A → B while queued, during preview, during publication and before response. Fail switch, reconnect A, close window. | Queued work cancelled, at most an admitted A commit, B unchanged, no stale result or reusable token, locks released in order |
| Offline | Disable networking for initialization, all tools and restart. Remove backing folder access. | Local operations still work, unavailable provider fails locally, no outbound requests or delayed writes |
| Android follow-up | Untrusted caller, process death, background transition, revoked fake SAF grant | Deny or revoke, no persisted access transfer, same owner and conflict semantics |

For implementation PRs run the repository checks in
[CONTRIBUTING](../CONTRIBUTING.md), including boundaries, affected KMP
tests, adapter contracts and API review. Run macOS build and Swift tests
on Apple Silicon. Add native IPC transcript tests to that gate. Require a
passing offline run and zero unexpected writes before enabling any tool.
