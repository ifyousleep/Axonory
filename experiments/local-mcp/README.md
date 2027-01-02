# Local MCP feasibility on macOS, 2027-01-02

**Stop before integration. Both [stage 1 gates](../../docs/LOCAL_MCP_PLAN.md#stage-1-acceptance-gates)
remain blocked.** The socket can check two specific builds under a trusted
test launcher. The current distribution lacks that launcher’s independent
trust decision. The tested Codex client also kept the initial inventory
after approval. [ADR 0011](../../docs/adr/0011-local-mcp.md) remains proposed.

## Static discovery after #84

[Fixed inventory and authorization results](STATIC.md) cover the separate
`--static` mode. Codex saw all six tools immediately. Installed-build trust
and native code display remain open. The dynamic controls remain available.

## Follow-up after #83

See [revision comparison and Claude Code probe](DISCOVERY.md) for current
commands and observations. The November-only results below are historical.
The automated command now runs both modes (about four minutes), and
--inspect uses the helper with June support.

## Reproduce

Base `2649f981` (#82), Apple Silicon, macOS 27.3 (26C62), Xcode 27.3
(27C47), Apple clang 21.0.0, Python 3.9.6, codex-cli 0.180.0-alpha.5.1.
Use a Mac shell with those tools, including sandbox-exec and codex on PATH.

```sh
cd experiments/local-mcp
sw_vers
codex --version
python3 -u lab.py --expect-blocked
python3 lab.py --inspect
```

Each mode includes a real 60-second expiry and up to two 30-second
discovery windows. Missing codex or sandbox-exec stops the run before build.
With `--expect-blocked`, exit 0 reproduces the recorded blocker. If Codex
rediscovers the five reads, the run exits 1 and asks for reassessment.
Omit the flag for an exploratory run accepting either outcome. In both
modes, disagreement between the helper trace and client inventory fails.
The optional interactive run shows a live synthetic code on the controlling
terminal. Compare both values and type A to approve or D to deny. Do not
record the terminal. The harness automatically revokes during a held call.

All executables, sockets, Codex home, traces and configuration live in
disposable directories. No Axonory modules, app launch, vault, notes,
account setup, model turn or installation. This tests two command-line
executables standing in for the app and helper. It does not test packaging,
GUI isolation or OS denial of existing user file permissions.

## Gate 1 — live mutual identification

`build.sh` compiles the roles separately and changes a compiled build
number for each rebuild. It runs `codesign --force --options runtime --sign -`
with fixed identifiers and inspects both `-dvvv` and `-d -r-`.
All four showed flags 0x10002 (adhoc,runtime), Signature=adhoc,
TeamIdentifier=not set and a designated requirement of the form
`cdhash H"…"`. Observed CDHashes are evidence for this run only.

| Identifier suffix under dev.axonory.lab | Build 1 | Build 2 |
| --- | --- | --- |
| app | a2c56fbae5e1b17ce318dc757d0bc446027cf764 | 5d46055d7ac5a0611f499dfcf64338c1f1869922 |
| helper | dc16a8d36ae9ec9bb5ba122490fe706add60beb6 | fbd7e815568e0440fbee5f496f7d6e9b6cfc8f5c |

The supervisor selects the expected artifacts separately from the processes
it launches. Each side receives the other expected CDHash via argv.
On the connected AF_UNIX stream each checks the effective UID, obtains
LOCAL_PEERTOKEN and passes the audit token to SecCodeCopyGuestWithAttributes
via kSecGuestAttributeAudit. SecCodeCheckValidity checks a strict exact
CDHash requirement before either side sends its version byte. No PID lookup,
path-based peer check, code comparison or fallback on failure. Directory
0700 and socket 0600 verified. The listener closes after one accept.

| App / helper | Trusted pair | Observed |
| --- | --- | --- |
| 1 / 1 | 1 / 1 | Both verified, pairing and reads passed |
| 1 / 2 | 1 / 1 | App rejected helper |
| 2 / 1 | 1 / 1 | Helper rejected app |
| 2 / 2 | 1 / 1 | Both rejected |
| 2 / 2 | 2 / 2 | Verified, fresh pairing required and reads passed |
| Python in place of either peer | 1 / 1 | Other side rejected, no pairing |

Rejections above returned Security status -67050 on the rejecting side.
The changed, independently signed builds retain the same signing identifier
within each role. Missing listener and second connection failed at connect.

**Limit.** Trusting the supervisor, its output directory and its arguments
is a lab assumption. The helper is normally launched by a client that can
supply arbitrary arguments. An unprotected manifest or rehashing whatever
is installed would also let a replacement define its own expected identity.
This experiment gives no secure enrollment, update or rollback policy.
It checks connection establishment only, with no proof against descriptor
transfer, process changes after verification or compromise of either peer.

## Gate 2 — Codex observations

Unmodified `codex app-server`, ephemeral thread, empty temporary home.
The Python driver uses the CLI's local control API (`thread/start`,
`mcpServerStatus/list`, `mcpServer/tool/call`). Codex itself launches the
configured stdio server from `[mcp_servers.lab]`. A shell exec redirects
only helper stderr to a temporary event trace. No custom MCP client is
inserted between Codex and the helper.

| Step | Evidence |
| --- | --- |
| Initialize | Codex offered `2025-06-18`. Helper responded `2025-11-25` with tools.listChanged=true. Codex sent notifications/initialized and tools/list. Continuation confirms this exchange, not full support for the newer spec. |
| Before approval | Only pair_axonory visible. Direct list_inbox returned isError. |
| Display | The CLI control response contained the exact six digits in content[0].text. Verified against the app output before approval, including an interactive run. The driver rendered both outputs. Native Codex TUI visibility remains unverified. |
| Denial and timeout | Separate sessions closed on decline and on 60-second expiry. Helper saw EOF. A subsequent call failed with control API error -32603. |
| Approval | Helper sent notifications/tools/list_changed. Automatic discovery took 31 samples over 30.013 s. After config/mcpServer/reload the driver took 31 more over 30.015 s. Neither window saw the five reads. Both ended with only pair_axonory. The helper received no second tools/list before EOF. |
| Direct call | Calling list_inbox by name after approval returned synthetic. This does not satisfy discovery. |
| Revoke | App held read_note at a controlled barrier. Revocation ended the channel, Codex returned failure without synthetic content and the next call failed. A fresh CLI and helper again saw only pairing and rejected the cached read name. |

The driver polls the same thread immediately and about once a second
using a monotonic clock. It stops on the exact five-tool inventory
in any order or takes a final sample at 30 seconds. Only if the first
window misses does it request reload and repeat. Success also requires
the helper to have received a post-approval tools/list in that session.
The trace does not establish why refresh failed, what a later model turn
would do or how other clients behave. No automatic restart was assumed.

## Independent controls

* Direct JSON-RPC driver, both trusted pairs. After the change notification
  a second tools/list on the same connection returned exactly search_notes,
  read_note, list_projects, list_tasks and list_inbox. All five returned
  synthetic text. The same held read completed on explicit release and
  produced no output on revocation.
* UTF-8 JSON lines, 65,536 bytes maximum before newline. Empty object
  arguments only, no extra properties. One outstanding tool call.
  Private wire version V uses one-byte operations P and 0–4, one-byte
  outcomes and exactly six ASCII digits after C. The app owns the timer,
  approval and read gate. No query DTOs or actual note schemas.
* Invalid JSON, pre-init calls, premature listing, extra call fields,
  path input, oversized frame and duplicate outstanding ID rejected.
  Invalid envelopes preserved string and numeric IDs (including zero).
  Boolean and array IDs and an array envelope produced a null response ID.
  An unsupported version got the supported counteroffer and the test
  client disconnected. Guessed reads before approval, repeat pairing
  while pending and create_note before and after approval returned errors.
* sandbox-exec applied the same IP denial profile to the app, direct
  helper, CLI and its children. TCP connect probes to IPv4 and IPv6
  loopback returned EPERM. Unix IPC and all flows above worked. Codex
  logged a failed Responses WebSocket attempt during startup. The lab
  requires no successful IP connection. This is neither a packet capture
  nor a claim that the host client makes no network attempts.

## Decisions for review, untested

1. Decide who authenticates both installed artifacts and authorizes changes.
   Evaluate a separately trusted installer with a protected, versioned pair
   manifest or independently provisioned release verification keys and a
   signed pair manifest. Specify bootstrap, rollback protection and fresh
   consent on updates before testing again. No paid identity assumed.
2. Keep Unix sockets provisional. Evaluate a registered XPC broker if
   lifecycle or per-message peer checks require it. Registration, sandbox
   compatibility and the same trust problem still need evidence. Loopback
   HTTP adds a listener and browser exposure without resolving identity.
   A standalone vault opener breaks the owner contract.
3. Retest a host that visibly preserves the raw tool result and refreshes
   inventory on the existing channel. If that fails, revisit discovery
   in the ADR. Do not expose read tools early or carry consent across a
   restart to accommodate a client cache.
