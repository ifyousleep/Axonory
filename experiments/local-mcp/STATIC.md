# Fixed tool inventory with authorization on every read

2027-01-02, base `17953e36` (#84), macOS 27.3 (26C62), Python 3.9.6.
[ADR 0011](../../docs/adr/0011-local-mcp.md) remains Proposed.

**The fixed list resolved the discovery problem in the tested Codex
app-server flow.** All five reads were visible before consent and usable
after approval on the same connection. No reload or model turn was needed.
This observation says nothing about when Codex processes change notifications.

| Trial | MCP offer → reply | Initial inventory | After approval |
| --- | --- | --- | --- |
| [#83](README.md) and [#84 baseline](DISCOVERY.md), Codex CLI 0.180.0-alpha.5.1 | 2025-06-18 → 2025-11-25 | pairing only | pairing only in status |
| #84 dual, same Codex | 2025-06-18 → 2025-06-18 | pairing only | pairing only in status |
| Static, same Codex | 2025-06-18 → 2025-06-18 | pairing and five reads | all five returned `synthetic` |
| #84 dual / static, Claude Code 2.1.358 | 2025-11-25 → 2025-11-25 | pairing only / all six | untested |

The offline `--expect-blocked` rerun reproduced #84. Both dynamic modes
kept pairing alone for 31 automatic samples and 31 after reload, with
zero list requests after notification. Claude also reported pairing alone
at startup with dual.
Static uses dual negotiation with `tools.listChanged=false`. Both clients
probed `server/discover` (−32601), initialized and requested the list once.
The trace counted exactly one request per static client session and zero
`notifications/tools/list_changed` through shutdown.

## Evidence and limits

- Six fresh Codex sessions reported exactly `pair_axonory`, `search_notes`,
  `read_note`, `list_projects`, `list_tasks` and `list_inbox`. Each read
  returned `isError`, generic text and `structuredContent.code=forbidden`
  before pairing. All failed again while awaiting the local decision.
  The six digits in raw tool content matched the owner display. Automated
  comparison does not verify native TUI display.
- Three approvals exercised every read, rejected repeat pairing and held
  another `read_note`. Revocation, owner exit (IPC EOF) and simulated idle
  expiry (+901 seconds) each suppressed that reply. Two refusals and a
  real 60-second pairing timeout also closed the channel. Subsequent
  attempts on closed sessions failed in Codex (−32603). New connections
  began without authority, including after a previous approval.
- Direct controls compared every tool field with fixed expectations before
  pairing, while pending and after approval. They also checked the list
  after cancellation, rejected `create_note` and closed stdin during a read.
  Fixtures use empty argument schemas and no storage.
- Claude Code ran with `--bare`, strict config and offline stream-json
  controls. Only startup and connected `mcp_status` were tested. No prompt,
  pairing, native display or post-approval calls.
- **Installed-build trust remains open.** The same live peer checks and
  negative identity controls passed under a trusted test launcher. The
  connection is verified once and the grant confined to that socket and
  single-use owner process. Independent initial pins, replacement and
  rollback policy remain unresolved. No integration approval.

## Invalidation and cancellation rerun

The offline static suite passed 14 direct invalidation cases. Each of
owner, vault, generation, scope, revocation, simulated expiry and a queued
A → B → A vault switch ran after a successful ordinary read and again with
a held reply. Both processes exited without another call or worker release.
The first switch ends the single-use owner before it can process the return.
Each case then started a fresh owner at A. All five reads returned exactly
the data-free denial before pairing and again while pending. No new approval
was given in these reconnect checks.

In the direct `notifications/cancelled` trials, the helper forwarded `X`
over IPC and the owner reported cancellation pending. A second read got
`busy`. On simulated worker completion the owner sent only terminal `K`.
The next read succeeded and no cancelled result appeared through EOF.
With completion withheld the helper closed the channel within the three-second
test bound. Its one-second monotonic deadline is polled every 50 ms during
cancellation. The harness drains stdout and assumes responsive local pipes.

The lab build requires `AXONORY_SYNTHETIC_LAB`. Only supervisor stdin
drives selection, clock and completion. One outstanding operation on an
ordered socket identifies the cancellation. The helper discards results
that cross an accepted cancellation until `K`. Already delivered results
cannot be recalled. These tests do not demonstrate Codex issuing cancellation,
a real worker stopping, or serialization across reconnects to a surviving
owner. See the [proposed worker contract](../../docs/adr/0011-local-mcp.md#session-and-owner).

## Reproduce

From this directory with the [original prerequisites](README.md#reproduce),
run either command. Allow for the real pairing timeout.

```sh
python3 -u lab.py --static
python3 -u lab.py --static --claude /absolute/path/to/claude
```

Both run the original direct controls plus the static suite. For the
dynamic client comparison use [the #84 commands](DISCOVERY.md#reproduce).
The lab uses disposable homes and denies IP with sandbox-exec. Codex
logged a failed Responses WebSocket attempt. No sign-in, model prompt,
vault, app integration or paid signing was used.
