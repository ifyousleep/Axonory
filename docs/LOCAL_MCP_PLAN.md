# Local MCP implementation plan

**Planning only.** Start after acceptance of [ADR 0011](adr/0011-local-mcp.md).
Each step is a separate reviewable change. No step depends on Sync, Drive,
OAuth or a change to the on-disk formats.

## Release slices

The MVP covers one open managed vault and five read-only tools on macOS.
Keep every mutation and Android integration outside the MVP. No agent
can open a closed vault or operate while Axonory is absent. Project and
folder restrictions and private-note exclusions remain open questions.

1. **Check feasibility without vault access.** Run both stage 1 gates below
   with synthetic messages only. Record supported client and protocol
   versions, schemas, limits and failure outcomes. Keep wire translation in
   native adapters and define immutable query DTOs in shared presentation.
   Stop before connecting a vault if either gate fails.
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
   visible connected state and disconnect in the owning window. List pairing
   and five generic reads from startup. Authorize reads only after pairing.
   Repeat the client check with synthetic data. Run the protocol suite
   offline without a hosted model. Verify transcripts omit forbidden
   fields, logs contain no payloads and revocation suppresses queued replies.
   This completes the MVP.
5. **After the MVP, add guarded commands.** Extend shared window orchestration
   with correlated results and per-operation deduplication. Reuse
   `WindowCommands` and `BoardController` dispatch through the existing
   Workspace. Separate capture bookkeeping by origin so an agent capture
   cannot confirm or clear a human submission with the same text. Share
   form destination validation and card status rules. Add the native
   preview before enabling each scope. Confirm that UI projections update
   without navigating away or silently saving a conflicting buffer.
   Gate writes on the conflict, lost reply and shutdown cases below.
6. **Expand separately.** For triage share validation through the Inbox
   feature boundary without making core depend on the feature. Review
   multi-step failures and undo semantics before enabling it. For Android
   first identify a trusted on-device client. Bind service lifetime to an
   explicitly enabled foreground window. Revoke on backgrounding, Binder
   death or lost SAF permissions. Repeat the common suite with the Android
   Writer and a fake provider before considering wider access.

## Stage 1 acceptance gates

The preliminary Mac probes do not close the stage 1 gates. Integration
requires acceptance of [ADR 0011](adr/0011-local-mcp.md), independent
macOS security and release engineering review, and both gates to pass. Record
the tested build and OS versions, redacted observations and pass or fail
for each case. No real vault or client secrets belong in the evidence.

### Mutual identity with the current build

Use the repository's ad-hoc signing model, with no paid account. Inspect
both executables with `codesign -dvvv` and their designated requirements
with `codesign -d -r-`. Record how each running peer obtains an independent
trusted expectation for the other and binds it to the live IPC connection.
Static inspection alone cannot pass this gate.

- Verify both directions for a known pair. Reject an unrelated same-user
  process, an independently ad-hoc signed replacement with the same bundle
  ID and an unverified endpoint before pairing.
- Rebuild with changed code. Compare identities, test old app/new helper,
  new app/old helper and both rebuilt. Unknown builds must fail closed.
  Demonstrate how a newly trusted pair can reconnect with fresh consent
  without accepting arbitrary replacements.
- If trust cannot be established and maintained across builds, keep IPC
  undecided and return to architecture review. A display code cannot
  substitute for verified peer identity.

The [build trust probe](../experiments/local-mcp/trust/README.md) passed
with a disposable authority. **Installed trust remains open.** Before
accepting the [proposal](adr/0011-local-mcp.md#proposed-build-trust),
require independent macOS security and release engineering review.

1. Establish who authenticates the installer or dev driver, its inputs,
   both launched artifacts and the approval UI outside client control.
   Demonstrate that substitution of both peers cannot establish trust.
2. Verify protected state across restart, interrupted activation, restored
   snapshots, unavailable confirmation, key loss and rotation. Test stale
   initial install and rollback separately from same-run replay.
3. Exercise authority loss and update during pending approval and active
   work. Check delayed replies, process changes and descriptor handoff.
   Evaluate XPC message checks if socket lifetime guarantees fall short.
   Stop if any required protection depends on bypassing OS policy.

### Real stdio client

Run an unmodified local Codex CLI or Claude Code on macOS with a synthetic
MCP endpoint launched through its normal stdio configuration. A protocol
harness alone cannot pass. Record the client version, negotiated MCP
version, how the raw result is displayed and the initial inventory.
See the [static lab evidence](../experiments/local-mcp/STATIC.md) and
[macOS pairing experiment](../experiments/local-mcp/PAIRING.md).

1. Observe `initialize`, the agreed version, `notifications/initialized`
   and `tools/list`. Require exactly `pair_axonory` and the five reads.
   Check generic metadata and structured, data-free denials for all reads
   both before pairing and while approval is pending.
2. Invoke pairing. Inspect the returned code in the actual client before
   native approval. Test refusal and expiry, then reconnect for success.
3. Approve on the Mac. Exercise all five synthetic reads without another
   listing, refresh or `list_changed`. Separately compare the full tool
   definitions across approval. Reject attempts to invoke mutations.
4. Test revocation, expiry, EOF and every owner, vault, generation or
   scope change after a normal read and during a held reply. Require
   immediate closure, including A → B → A. Repeat all reads without
   approval on a fresh connection and require data-free errors.
5. Check IPC cancellation, busy rejection until terminal acknowledgement,
   late result suppression and bounded disconnect on missing acknowledgement.
   In the later worker tests, stall actual completion across reconnect and
   prove no second operation starts until the first stops. The lab only
   simulates worker completion. Keep the client gate open until native
   code display and the complete flow are verified.

## Synthetic test matrix

Run mutation cases only in the post-MVP write stage and Android cases
when its bridge is under review.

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
| Idle | Advance a fake clock with only pings and discovery for 15 minutes after approval or last successful read | Grant expires, pending replies suppressed, new pairing required |
| Capture | Blank text, user composing identical text, duplicate operation, collision with existing ID | Validation or exactly one confirmed thought in-session, human draft intact, collision alone never confirms |
| Create | Valid title, invalid name, case collision, changed project after preview, unexpected body field | One standard filed note or refusal, no extra editor save, no alternate destination |
| Status | Each token, unchanged or invalid status, non-task, concurrent UI edit, moved note, draft, external replacement | Only a valid current task changes through the owner. Preserve unrelated YAML and body under normal date rules. No blind retry. |
| Approval | Decline, expire, alter arguments, reuse approval, call purge or pass a confirmation flag | Zero publications. No destructive tool exposed. |
| Failure | Busy queue, disk error, fault after publish before reply, lost board refresh, repeated ID with different payload, crash | Explicit busy/refusal or uncertainty, confirmed write stays confirmed, normal Settlement on reopen, no replay |
| Lost capture reply | Publish thought X, drop the reply, close the channel and file X into a project through the native owner. Reconnect with a new grant and an empty Inbox. | Client treats the result as `outcome_unknown`. No automatic submission. Owner review locates X by stable ID across the vault where available. If evidence is insufficient, keep uncertainty. Publication count for capture stays one. |
| Intentional duplicate | After review, explicitly request the same text under a fresh operation ID and approve a second native preview | Two distinct note IDs. Repeating the second ID within that grant produces no third note. |
| Switch | A → B while queued, during preview, during publication and before response. Fail switch, reconnect A, close window. | Queued work cancelled, at most an admitted A commit, B unchanged, no stale result or reusable token, locks released in order |
| Offline | Disable networking for initialization, all tools and restart. Remove backing folder access. | Local operations still work, unavailable provider fails locally, no outbound requests or delayed writes |
| Android follow-up | Untrusted caller, process death, background transition, revoked fake SAF grant | Deny or revoke, no persisted access transfer, same owner and conflict semantics |

For implementation PRs run the repository checks in
[CONTRIBUTING](../CONTRIBUTING.md), including boundaries, affected KMP
tests, adapter contracts and API review. Run macOS build and Swift tests
on Apple Silicon. Add native IPC transcript tests to that gate. Require a
passing offline run and zero unexpected writes before enabling any tool.
