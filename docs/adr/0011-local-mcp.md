# ADR 0011 — Local MCP access through the active window

## Status

**Proposed** against `main` at `f857158b`. No server or app integration
before acceptance. The macOS IPC transport remains open pending the
[first-stage checks](../LOCAL_MCP_PLAN.md#stage-1-acceptance-gates).

## Context

A local Model Context Protocol (MCP) client needs committed data without
opening the vault independently or changing the user's editor state.
Cloud Codex runs in a separate environment. It gets no automatic access
to a Mac's stdio processes, local IPC endpoints or vault.

## Proposed decision

Limit the MVP to read-only access from one local client to one already
open managed vault in one macOS window. The app owns authorization and
queries. A client-launched helper speaks MCP over stdio and relays a
closed set of typed requests. It has no vault handle, bookmark, storage
adapter or KMP runtime of its own. All mutations and Android support
belong to later stages.

Markdown and YAML remain authoritative for note content and properties.
Keep registry identity, revisions, indexing, recovery and publication under
[ADR 0007](0007-vault-owner.md). No new file format, persistent agent
index, background service, account, Sync transport or OAuth dependency.

### Existing contracts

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
| **macOS stdio helper → app-owned Unix domain socket** | Candidate for the first feasibility check. Avoids a TCP listener. Requires proof of mutual peer identity and handling of app absence. |
| macOS XPC broker | Offers native peer inspection and lifecycle support. Still needs a trustworthy identity policy. A client-launched executable still needs a reachable registered endpoint and compatible signing and sandbox arrangements. Reconsider if socket peer verification or distribution fails review. |
| Embedded Streamable HTTP on loopback | Easier for HTTP-only clients on both systems. Other local apps and browsers can reach the listener. Requires origin and host validation, client authentication, revocation and port management. Defer. |
| Standalone KMP process opening the vault | Competes for the UUID or root lock, misses drafts and UI coordination, and cannot share the window's queue. Reject even as a fallback when the app is closed. |
| Android bound service | Later, use same-process Binder with a signature permission and caller UID/signature checks for a trusted companion. An on-device host needs a compatible bridge. This does not support arbitrary third-party stdio clients. No exported unrestricted service, SAF grant transfer or always-on daemon. |

### Open question — macOS peer identity

The [build script](../../macosApp/build.sh) recreates the bundle and runs
`codesign --force --options runtime --sign -`. The
[Swift package](../../macosApp/Package.swift)
declares one app executable. There is no packaged helper to verify today.
Ad-hoc signing with hardened runtime provides no certified publisher or
stable team identity shared by the two processes. A code directory hash
can identify a specific trusted build but can change after recompilation.
The current build supplies no independent trust anchor for either side
to recognize a replacement. No Developer ID or paid membership is assumed.

For the socket candidate, create the endpoint only on explicit enablement
in a private per-user directory (0700, socket 0600). Same UID, path,
bundle ID, signature validity and a matching display code cannot establish
the expected binary identity. Require both peers to verify the running
counterpart on the actual connection against independently trusted build
identities. Checking a file at a path or a reusable PID is insufficient.
Unrecognized rebuilds must fail closed until trust is established again.
Neither socket nor XPC is approved without evidence under these constraints.
No fallback to weaker checks.

Stage 1 must demonstrate how each peer obtains its first trusted hash,
who can authorize a replacement and how both peers authenticate updates
and reject unauthorized rollback. The source of trust must be independent
of the connecting client and the files being verified. Client-supplied
arguments cannot establish trust. The [feasibility lab](../../experiments/local-mcp/README.md)
assumes a trusted supervisor and checks identity at connection time only.
That result leaves this gate open.

### Proposed build trust

**Keep the installed-build gate open.** The [isolated Mac probe](../../experiments/local-mcp/trust/README.md)
demonstrates admission under a trusted build driver and a live authority
for one run. Neither is present in the distribution. No integration decision.

Assume an untrusted client can choose arguments, launch arbitrary same-user
code and replace user-writable files. Trust the OS and an independently
authenticated operator/build or installation environment. Compromise of
that environment, the publisher or an approved running process is outside
this proposal. An attacker replacing both peers can remove all their
checks. An independent verifier must control what is launched as the
trusted app and what the user treats as its approval surface. Two files
that pin each other, or a key first read from their directory, cannot
establish this boundary.

| Candidate | Who establishes and changes trust | Remaining requirement |
| --- | --- | --- |
| Explicit local dev pair | Developer starts a reviewed build driver from trusted source and tools, confirms both role hashes from that build together and approves each rebuild separately. | Protect build output through verified launch and isolate the approval channel. End the run on authority loss. No unattended enrollment from installed files. |
| Verified installer and signed release manifest | Operator authenticates a small verifier and publisher key through an independent channel before installation. Publisher signs exact releases offline. Operator authorizes activation through the verifier. | Protect verifier, current state and launch independently of both peers. A signed manifest alone permits replay. |
| Native XPC | Both endpoints can enforce [peer requirements on received messages](https://developer.apple.com/documentation/xpc/xpc_connection_set_peer_requirement). | Still needs one of the above sources for requirements. Test exact ad-hoc pins, OS availability, endpoint registration, sandbox and stdio reachability separately. No broker installed or tested here. |

[Apple TN3127](https://developer.apple.com/documentation/technotes/tn3127-inside-code-signing-requirements)
explains the build-specific ad-hoc designated requirement. With a trusted
expected CDHash, code validation can identify that signed build. Anyone can
sign different code ad hoc with the same identifier. Runtime hardening
adds restrictions without certifying a publisher, successor or version.
A separate release signature can authenticate artifact metadata without
a paid Apple identity. It supplies no Developer ID, notarization or
[Gatekeeper clearance](https://support.apple.com/en-us/102445). If normal
OS policy prevents launch, stop. Release feasibility remains unproven.

**Minimum dev experiment.** Use a disposable authority per trusted build
session. Compile its public key into both roles before capturing pins.
Only the developer's separate control channel may select a pair. Each
process obtains a fresh signed response for its nonce naming the current
epoch and both pins, validates self and live counterpart on the actual
connection and agrees on the same epoch before pairing. The client can
relay bytes but cannot select the authority or policy. The probe scripts
this with private pipes. For real dev use require independent verification
of inputs, both outputs and launch, and a trusted confirmation surface.
End all grants on authority loss. Starting over requires explicit trusted
rebuild and enrollment. This provides no durable version history.

**Minimum release candidate.** Avoid a permanent signing service if a
separately verified installer can maintain a protected current manifest
read independently by both roles. Pin its publisher root outside the
download. Bind product, channel, architecture, strictly increasing release
number, both roles, full artifact digests and per-slice CDHashes in one
signed statement. Verify the entire staged artifacts including dependencies
before launch. Both peers verify the signature, protected active selection
and exact live identities. Never accept a manifest path or floor from the
host. A writable preferences file or a signed old snapshot cannot be the
floor. Without independently protected state and a trusted initial minimum
release, disable access. No such storage or installer is assumed available.

For either route, stop admission, revoke grants, discard pending output
and drain old processes before activating a complete replacement. Fail
closed during interruption or mixed installation. Commit selection and
rollback floor atomically. Reject lower versions and same-version changes.
Never silently reinstall old bytes under a higher number. Recovery needs
a separately reviewed, explicitly authorized forward release. Lost state,
revocation or key rotation requires independent re-provisioning with a
current minimum. Missing, invalid, expired or unavailable confirmation
means no access, including on restart. Require a new comparison and user
grant after every change. Package approval never grants reads.

### Pairing over standard stdio

Use newline-delimited UTF-8 JSON-RPC 2.0 with stdout reserved for MCP.
Use bounded, versioned app IPC frames with request IDs. Validate schemas
and limits again in the app. No client roots, resources, prompts or
sampling. Pairing is an Axonory tool workflow over standard MCP messages.

1. **Initialize.** Negotiate a supported MCP revision (the lab tests
   `2025-06-18` and `2025-11-25`). Set `capabilities.tools.listChanged = false`.
   If the helper counters with a version the client cannot support, the
   client disconnects. After `notifications/initialized`,
   serve a fixed `tools/list` immediately. Include `pair_axonory` and all five
   reads below. Names, descriptions, schemas and annotations are generic.
   Never derive them from a vault, selection, permission or connection.
   Expose no mutation. Initialization requires no human interaction.
2. **Pair.** Before approval, reject each read before consulting storage.
   Return `isError: true`, `structuredContent: {"code":"forbidden"}` and
   generic text only. On `tools/call` for `pair_axonory` with empty arguments,
   require verified IPC and return a one-use comparison code immediately
   in a standard text content block. Display the same code in Axonory.
   Require a client that lets the user inspect the actual tool result.
   Never rely on stderr, a custom dialog in the host or model paraphrase.
   Only generic setup metadata, the code and generic errors may leave the
   app before approval. No vault name, ID, path, counts or note data.
3. **Approve.** The user compares both displays and approves the selected
   window, vault and read scope in Axonory only. The code identifies one
   pending channel for one decision within 60 seconds. It grants no
   authority on its own. Do not trust the host's self-reported name.
   Allow one channel at a time. Denial, mismatch or expiry closes it.
4. **Authorize each read.** Require the verified peer on the bound channel,
   a live grant, matching selected owner, vault and generation, and read
   scope. Recheck before releasing results. Reject repeat pairing on the
   channel. Approval changes no metadata and requires no notification,
   refresh or second listing. [Static discovery in the lab](../../experiments/local-mcp/STATIC.md)
   addresses the stale inventory observed with dynamic listing.
5. **Revoke.** Invalidate access first, suppress queued results and close
   IPC and stdio. A stale tool list confers no rights. Every new helper,
   including an automatic restart, starts at initialization and requires
   a new code and consent. Never resume a grant from cached client state.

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
   snapshot and normal maintenance schedule. Today `glance`, `search` and
   `verify` can reach `Workspace.refresh`, which falls back to `rebuild`. Add snapshot-only
   variants sharing their projection and verification logic before exposing
   them. If a scan is required, report unavailable until the app refreshes.
4. For future changes use the same window command path, checkpoint and leaving
   rules, validation, board refresh and editor reconciliation as native
   changes. Refuse an actively edited target or unresolved draft. Never
   rebase an agent's expected version to the editor's newer one. Keep
   `VaultSession` reservations of both UUID and physical root unchanged.
5. On any owner, vault, generation or scope change, switch attempt,
   reconnect, removal, close, lock, revocation, IPC EOF or timeout
   (15 minutes idle), immediately invalidate the grant and its generation.
   Close the channel in the same step.
   Cancel pending approvals, discard references and suppress late payloads.
   Serialize the transition behind work already admitted to publication.
   An in-flight commit may finish only on the old owner. Never forward or
   replay it. Keep existing acceptance, cancellation and terminal barriers.
   Even a failed switch or returning to the same UUID requires fresh consent.
   App exit ends service. The helper exits on disconnect and never opens vault files.

For a cancelled read, suppress delivery immediately and forward cancellation
to the owner by channel, generation and request ID. The owner cancels queued
work or requests cooperative stop. Acknowledge only after the worker reaches
a terminal state and cannot publish another result. Until then keep the
operation slot occupied and refuse overlapping work. Discard crossed replies.
Close the channel if a bounded acknowledgement deadline expires. Disconnect
does not prove worker termination. The owner must retain the barrier across
reconnects until actual completion. The single-use lab owner
models completion with a manual signal and cannot prove that worker guarantee.

The 15-minute idle limit is a product default. It leaves time to review
results between requests while limiting unattended access. Count from
approval or the last successful vault call. Pings and discovery do not
extend it. Reuse normal revocation without a renewal protocol.

All operations work with networking disabled and locally available data.
An inaccessible folder or offline provider yields an access or availability
error. No download, deferred write or retry on connectivity change.

## Proposed tool contract

Every vault call requires read permission. Listing a tool or marking it
read-only conveys no permission. Use strict schemas and structured
results. Issue session-local opaque `ref` values bound to note IDs and
`version` tokens bound to the **full** observed Version including address.
Resolve only within the granting generation. An old token must never pick
up a new path or revision. Use separate project references for logical
names and expose a destination version only for an unambiguous receiver.
Project membership follows [ADR 0005](0005-knowledge-contracts.md).

### Read-only MVP

| Tool | Source and result |
| --- | --- |
| `search_notes(text, kind?, projectRef?, openOnly?, limit?)` | Map to `SearchQuery` and `SearchFilter` on the proposed snapshot-only variant of `BoardController.search` with no UI context. Return ranked summaries, match source, optional verified snippet, total, partial, indexed and count. |
| `read_note(ref, version)` | Verify identity and version with the proposed snapshot-only variant of `BoardController.verify` and the proposed `NoteStore.readCommitted(expected)`. Return typed summary and saved body text, excluding frontmatter. |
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

### After the MVP — changes with separate opt-in scopes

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

## Errors and completion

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

### Future changes and lost replies

Require a client operation ID distinct from the JSON-RPC request ID.
Within one grant keep a bounded in-memory table of arguments, allocated
note ID and destination, pending state and result. For the same operation
ID and arguments return the known state without executing again. Reject
changed arguments under that ID and refuse new writes when full. Never
deduplicate by text. Two separately approved captures with identical text
and different IDs can be intentional.

A confirmed write with missing refreshed data returns success with
`refreshRequired`. Return a fresh ref and version when proven. If a reply
is lost after submission, the client must assume `outcome_unknown` even
when no error could be delivered. Never automatically resubmit, including
after cancellation, reconnect or restart. A new session has no previous
operation table. Neither an old operation ID nor an expired ref is proof.

After fresh pairing, reconcile through the vault owner's normal refresh
and user review in the app. Check the original vault and stable note ID
when available to the owner, current version and intended effect across
the vault. A captured thought may already have been filed into a project.
An empty Inbox, matching text or an occupied ID alone proves nothing.
If confirmed, report the observed result without replay. Otherwise retain
uncertainty and explain the risk of duplication. Any further attempt needs
a new intentional request, fresh versions where applicable and separate
explicit native approval. Pairing alone never authorizes a retry.

## Consequences

The MVP keeps a single owner and needs no network service or persistent
agent index. It requires the open app, a compatible local host and fresh
consent on reconnect. A read may be incomplete while the owner refreshes.
Future writes carry no durable exactly-once or cross-session replay guarantee.

Project-only grants, folder restrictions and exclusion of private notes
remain open for a later stage. Project membership and folder placement
differ. A future policy must cover direct reads, search matches, snippets,
counts and lists consistently. Until then, filters only shape results.
Users who cannot share the entire committed vault should decline pairing.
