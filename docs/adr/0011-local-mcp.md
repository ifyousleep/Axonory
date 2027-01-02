# ADR 0011 — Local MCP access through the active window

**Status — Proposed.** Based on `main` at `1928b4e`. Acceptance is required
before implementing a server or connecting either app. See the
[implementation plan and synthetic tests](../LOCAL_MCP_PLAN.md).

## Decision requested

Let a user grant one local Model Context Protocol (MCP) client access to
one already open managed vault in one window. Start on macOS. The app
owns authorization, queries and commands. A client-launched helper speaks
MCP over stdio and relays a closed set of typed requests. It has no vault
handle, bookmark, storage adapter or KMP runtime of its own.

Markdown and YAML remain authoritative for note content and properties.
Keep registry identity, revisions, indexing, recovery and publication under
[ADR 0007](0007-vault-owner.md). No new file format, persistent agent
index, background service, account, Sync transport or OAuth dependency.

## What exists at this revision

Paths below are relative to the modules' common Kotlin source packages
unless a platform is named. See also the [layer map](../ARCHITECTURE.md).

| Area | Existing behavior | Gap for an agent |
| --- | --- | --- |
| `:core:domain` — `vault/Address.kt`, `knowledge/Knowledge.kt` | `Version(address, noteId, revision)`, validated `DocumentId`, `KnowledgeNote`, `KnowledgeIndex.query`, task snapshots and status tokens | Project names, paths and display titles are unsuitable as document identities. Metadata, lead and preview do not supply a full body. |
| `:core:application` — `views/Views.kt`, `search/Search.kt` | `BoardController.glance/check`, `Backlog`, `search`, `indexSearch`, `verify` and `SearchAnswer` | Need bounded detached results, explicit freshness and version references independent of window selection. |
| Application storage ports | `NoteStore.recall` may be incomplete, `update` reports own changes, `scan` looks for external changes, `holds` checks a version. Body matches and snippets serve search. `Notes.read/readSource` return editor sessions. | Add a committed-body query. `Revisions.open` can recover a draft or record an external revision even when called to read. Neither editor route is safe for agent reads. |
| `:core:data` | `WorkingVault.store` supplies `MarkdownStore`. `Scanner` and `SearchCache` serve derived data. `Revisions`, `Ledger` and `Settlement` protect changes. | Implement the read port here using existing registered rows, verified bytes and body parsing. Keep all storage objects confined to the owner. |
| Application `workflow/Commands.kt`, `Workspace` | `BoardController.show` dispatches workflow commands to `Workspace.execute`. `NoteStore.create/change` publish typed content or field changes. | The window needs a correlated completion with confirmation and saved identity. `show` reduces command results to board outcomes and may lack a refreshed board even on success. |
| `:core:presentation` and features | `FormStore`, `CardStore`, `WindowCommands`, `Desk`, `Leaving` and editor writes coordinate UI and worker. `:feature:inbox` uses `FeatureWindow` for capture and review. `@RunsCommands` guards direct calls. | Add shared request intents and replies without driving forms, navigation, selection, search history or the user's Inbox composer. Export only the narrow facade through `:shared` for Swift and Android. |

## Transport and alternatives

| Option | Consequence |
| --- | --- |
| **macOS stdio helper → app-owned Unix domain socket** | Works with clients that spawn MCP servers. No listening TCP port. Requires packaging a signed helper, verifying peers and handling app absence. Choose this for the first release. |
| macOS XPC broker | Strong native identity and lifecycle support. A client-launched executable still needs a reachable registered endpoint and compatible signing and sandbox arrangements. Reconsider if socket peer verification or distribution fails review. |
| Embedded Streamable HTTP on loopback | Easier for HTTP-only clients on both systems. Other local apps and browsers can reach the listener. Requires origin and host validation, client authentication, revocation and port management. Defer. |
| Standalone KMP process opening the vault | Competes for the UUID or root lock, misses drafts and UI coordination, and cannot share the window's queue. Reject even as a fallback when the app is closed. |
| Android bound service | Later, use same-process Binder with a signature permission and caller UID/signature checks for a trusted companion. An on-device host needs a compatible bridge. This does not support arbitrary third-party stdio clients. No exported unrestricted service, SAF grant transfer or always-on daemon. |

On macOS use newline-delimited UTF-8 JSON-RPC on stdio. Reserve stdout for
protocol messages. Negotiate the MCP version and tools capability, wait for
initialization, then support tool listing, calls and cancellation. No file
resources, client roots, prompts or sampling. Use bounded, versioned IPC
frames with request IDs. Reject unknown versions, fields and oversized
frames before dispatch. The app repeats validation and checks permissions
on every call. Tool annotations only describe behavior.

The app creates the endpoint on explicit enablement in a private per-user
directory (0700, socket 0600). Require same UID and mutual OS-backed
verification of the expected signed app/helper identities bound to the
connection. Fail closed if unavailable. A signed helper alone proves
nothing about who launched it. Require a fresh pairing for each connection.
Show a short-lived matching code in the client setup flow and native window.
The user compares the code and approves the window, vault and scopes in
Axonory. Bind the code to that pending channel, expire after one attempt
or 60 seconds and never log it. Do not trust a client-supplied name.
Allow one paired channel at a time. No data or tool execution before approval.

The grant covers all committed notes in that vault, including searchable
properties. Explain this before approval. A client may send results to a
remote model. Local transport cannot control downstream retention or other
permissions already held by the client. Treat all returned content as
untrusted data, never as authorization. Do not follow links or load embeds.
Keep diagnostics to tool name, duration and outcome. Exclude content,
queries, paths, identifiers, codes and raw errors.

## Session and owner

1. Default off. Require a live window with an accepted `VaultSession`.
   Exclude demo, staging, candidates, inactive vaults and trash. Bind an
   opaque in-memory grant to the channel, window, accepted owner, vault
   identity, generation and scopes. Never accept a vault selector from MCP.
2. Route each call through a shared presentation store on the UI thread.
   Admit one operation at a time with a deadline. Refuse busy work explicitly
   because `Queue.step` may drop a second step. Run storage work on the
   window's existing Writer (serial dispatch queue in `ui/Writer.swift`,
   serial worker in Android `ui/Writer.kt`). Recheck the grant on the
   worker and before releasing detached results. No store crosses queues.
3. For reads use a non-checkpointing worker operation. Ordinary `step`
   checkpoints native text. Never save, settle drafts, trigger discovery,
   scan or build an index on behalf of a read. Use the owner's confirmed
   snapshot and normal maintenance schedule. Today glance, search and verify can reach
   `Workspace.refresh`, which falls back to `rebuild`. Add snapshot-only
   variants sharing their projection and verification logic before exposing
   them. If a normal refresh would
   require a scan, report unavailable until the app refreshes.
4. For changes use the same window command path, checkpoint and leaving
   rules, validation, board refresh and editor reconciliation as native
   changes. Refuse an actively edited target or unresolved draft. Never
   rebase an agent's expected version to the editor's newer one. Keep
   `VaultSession` reservations of both UUID and physical root unchanged.
5. On switch attempt, reconnect, removal, close, lock, revocation, IPC EOF
   or timeout (15 minutes idle), invalidate the generation immediately.
   Cancel pending approvals, discard references and suppress late payloads.
   Serialize the transition behind work already admitted to publication.
   An in-flight commit may finish only on the old owner. Never forward or
   replay it. Keep existing acceptance, cancellation and terminal barriers.
   Even a failed switch or returning to the same UUID requires fresh consent.
   App exit ends service. The helper exits on disconnect and never opens files.

All operations work with networking disabled and locally available data.
An inaccessible folder or offline provider yields an access or availability
error. No download, deferred write or retry on connectivity change.

## Proposed tool contract

Every call requires read permission. Advertise only granted tools and
refuse ungranted calls even by name. Use strict schemas and structured
results. Issue session-local opaque `ref` values bound to note IDs and
`version` tokens bound to the **full** observed Version including address.
Resolve only within the granting generation. An old token must never pick
up a new path or revision. Use separate project references for logical
names and expose a destination version only for an unambiguous receiver.
Project membership follows [ADR 0005](0005-knowledge-contracts.md).

### Read-only

| Tool | Source and result |
| --- | --- |
| `search_notes(text, kind?, projectRef?, openOnly?, limit?)` | Map to `SearchQuery` and `SearchFilter` on the owner's `BoardController.search` with no UI context. Return ranked summaries, match source, optional verified snippet, total, partial, indexed and count. |
| `read_note(ref, version)` | Verify identity and version with `BoardController.verify` and the proposed `NoteStore.readCommitted(expected)`. Return typed summary and saved body text, excluding frontmatter. |
| `list_projects` | Return `Backlog.projects`, project references and destination eligibility. Include names without a description. |
| `list_tasks(projectRef)` | Return the requested project's `openTasks` and `doneTasks` with status, priority, ref and version. Check exact project before projection because Backlog can fall back to the first project. Unassigned tasks remain searchable by kind. |
| `list_inbox` | Return `Backlog.inbox` previews and expected versions. No unsent thought, draft or triage form state. |

Summaries allow only ref, version, kind, title, project reference, status,
priority and invalid flag where applicable. Never serialize domain objects
wholesale. The new read port must check row, address, ID, revision and
digest against the same bytes it parses. Reject unsafe headers, missing or
changed bytes and excessive size. No `Document`, raw source or draft return.

Use top results for search (default 20, maximum 100). Preserve core
normalization and short-query rules. Mark truncation separately from
partial indexing and skipped files. A partial empty answer cannot prove
absence. For lists use pages of up to 100 with an opaque cursor bound to
query, generation and snapshot. Restart on stale cursor. Cap serialized
responses at 1 MiB and request frames at 64 KiB. Return an explicit size
error for a single oversized item. No silent body truncation.

### Changes with separate opt-in scopes

Require a native preview and one explicit approval per mutation, outside
the worker queue. Bind it to the session, exact arguments, target versions
and operation ID. Expire after 60 seconds or any change. Repeat checks on
the Writer after approval. Refusal or expiry causes no command.

| Tool and scope | Existing use case and constraints |
| --- | --- |
| `capture_inbox(text)` · capture | `Capture` with owner identity, nonblank text and a fresh note ID. Isolate agent operation IDs from `BoardController.capture`, its confirmation tracking and the user's thought draft. |
| `create_note(projectRef, projectVersion, title)` · create | Reuse form naming and portability rules to propose a destination in the vault root, show it in the preview and validate via `Paths.document`. Submit `CreateNote` with that destination and project Version. This creates a titled project note without caller-supplied body. |
| `set_task_status(ref, version, target)` · status | Submit `ChangeStatus(expected, target)` for a valid task. Accept only `open`, `in-progress`, `blocked`, `done`. Reject unchanged status explicitly before submission after version verification. |
| Later `triage_inbox` · triage | Reuse Inbox validation and `Triage` with entry and project versions, title, classification and optional task priority. Keep path null. Preview reclassification and loss of Inbox membership. |

Free text goes through capture. Creating a project note with arbitrary
body would need a separately reviewed application contract. Do not chain
create and editor save. Exclude raw edits, move, deletion, purge, restore,
bulk updates and vault management. Any future destructive tool requires
separate review, a distinct scope and a single-use native confirmation
showing exact targets, impact and reversibility. Recompute the impact and
versions before execution. A changed plan requires new consent. A model's
`confirm=true` or note content can never approve a command.

## Completion, conflicts and retries

Use JSON-RPC errors for malformed envelopes and unknown methods. Report
tool failures with `isError` and a stable code, retry guidance and operation
ID if applicable. Map typed outcomes, never localized text.

| Evidence | Response and next action |
| --- | --- |
| No live owner, stale grant, missing scope, declined preview | `unavailable`, `session_expired`, `forbidden`, `declined` respectively. No disclosure of other vaults. |
| Bad input, size, busy, cancellation before execution | `invalid_argument`, `too_large`, `busy`, `cancelled`. Retry busy work only after idle. |
| Confirmed absence, failed access, unreadable data | `not_found`, `access_denied` for Status.ACCESS, `unavailable` for indeterminate reads. A null verify alone cannot establish absence. |
| Status.CONFLICT, file change, stale project, collision or draft | `conflict` with safe reason when known. Refresh, read again and seek new approval. No overwrite, auto-rename or automatic retry. |
| Status.FAILED | Use a known validation reason if available. Otherwise distinguish proven refusal from `outcome_unknown` if publication was possible. |

Require an additional client operation ID on each change. Keep a bounded
in-memory table per grant of arguments, allocated note ID and destination,
pending state and confirmed result. Coalesce identical requests, reject
reuse with different arguments and refuse new writes when full. Keep IDs
throughout the session. A confirmed command with unavailable refreshed
data returns success with `refreshRequired`. Return a fresh ref and version
when proven. A taken ID alone proves no success. After lost acknowledgment,
cancellation during publication or restart, reconcile through normal owner
refresh and user review before any new attempt. There is no durable
exactly-once guarantee or rollback beyond existing storage semantics.
