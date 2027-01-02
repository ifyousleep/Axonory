# Does matching the MCP revision refresh Codex tools?

Follow-up to [the original macOS lab](README.md), 2027-01-02.
Keep both stage 1 gates closed. This experiment supplies no new trust
anchor for distribution.

**Matching June did not restore discovery in this Codex build.** One approval
per mode per run. These bounded samples cannot establish the cause or rule
out a later refresh during a model turn.

In 4b16e56e the helper logged the optional `server/discover` probe and
fell through to the pre-initialization guard (`-32600`, Invalid Request).
Both clients proceeded to initialize. The rerun below explicitly returns
`-32601` (Method not found) with the request ID in both modes. The driver
counts probes separately and checks the order of the required handshake
and first listing even when a client omits the probe.

| Codex observation | Baseline | Dual |
| --- | --- | --- |
| server/discover, then initialize offer | yes, 2025-06-18 | yes, 2025-06-18 |
| initialize reply, tools.listChanged | 2025-11-25, true | 2025-06-18, true |
| notifications/initialized then tools/list | pair_axonory only | pair_axonory only |
| notifications/tools/list_changed sent on approval | 1 | 1 |
| tools/list before / after notification through EOF | 1 / 0 | 1 / 0 |
| Automatic, 31 samples | pair_axonory, 30.007 s | pair_axonory, 30.013 s |
| After reload, 31 samples | pair_axonory, 30.008 s | pair_axonory, 30.012 s |

The table shows the run without `--expect-blocked`. The run with the flag
also reported discovery blocked in each mode (baseline 30.003 and 30.014 s,
dual 30.011 and 30.012 s). Each run used one helper build for both modes
and included the Claude startup probe. All samples contained only pair_axonory.
Both earlier runs with the generic error also saw zero repeat requests.
The trace proves emission without proving client receipt or processing.
A direct JSON-RPC control
on each revision requested tools/list after notification and got exactly
search_notes, read_note, list_projects, list_tasks and list_inbox.

In both modes Codex's raw content[0].text matched all six digits before
approval. A stock Codex TUI in an empty home stopped at sign-in. Native
display remains unverified. A guessed list_inbox failed before consent and
returned synthetic after it. Denial, expiry, revocation during read_note
and fresh pairing passed. A failed Responses WebSocket attempt was visible
with IP denied.

## Separate Claude Code observation

Local Claude Code 2.1.358 with the dual helper sent server/discover,
offered 2025-11-25 and received 2025-11-25 with tools.listChanged=true.
After notifications/initialized it requested tools/list. Its mcp_status
reported connected with only pair_axonory. Compare the November reply
with the Codex baseline, keeping in mind the clients offered different
versions. This is a startup observation only.

The probe uses --bare, a fresh configuration, strict explicit MCP config
and stream-json control messages only. The installed claude mcp help and
[SDK control interface](https://code.claude.com/docs/en/agent-sdk/typescript)
gave us status but no direct pairing call like Codex's. No user prompt,
model request or injected call. No pairing, approval or notification in
this trial. Code display and post-consent discovery remain unknown for
Claude. Its [documented refresh behavior](https://code.claude.com/docs/en/mcp)
alone cannot pass the gate.

## What changes

One build of the same helper accepts two lab modes. The baseline offers
only November, as in #83. Dual also supports June for this bounded tools
subset. It returns June exactly when requested and otherwise November,
including for an unknown offer. The test client disconnects if it cannot
support the counteroffer. Direct tests cover both supported offers, the probe
error and `-32602` (Invalid params) for an extra tools/list field, a numeric
cursor and an array in `_meta`, followed by a valid list on the same channel.

Same local Codex CLI 0.180.0-alpha.5.1, fresh home and ephemeral thread
per trial, stdio, synthetic app, pinned peers, consent and revocation.
Same IP denial. No model turn. The control API samples the thread's tool
inventory immediately and about once per second. After an automatic miss,
it calls list_inbox by name, requests config/mcpServer/reload and samples
again. The second window includes both interventions. The trace appends
across helper launches and counts requests separately from list results.

## Protocol scope

Both [June](https://modelcontextprotocol.io/specification/2025-06-18/server/tools)
and [November](https://modelcontextprotocol.io/specification/2025-11-25/server/tools)
describe list_changed for servers advertising tools.listChanged. Neither
requires a client to immediately re-list. Under the [handshake rules](https://modelcontextprotocol.io/specification/2025-06-18/basic/lifecycle)
a server supporting the offered version must select it. A client continuing
after a counteroffer shows only that it proceeded in this trial.

[2026-07-28](https://modelcontextprotocol.io/specification/2026-07-28/server/tools)
prohibits varying the list by connection or as a side effect of another
request on it. Do not port this connection-local inventory switch to that
revision. The lab rejects server/discover before initialization. A
[stdio probe and fallback](https://modelcontextprotocol.io/specification/2026-07-28/basic/versioning)
does not establish a modern session.

## Reproduce

Use the [original prerequisites](README.md#reproduce) from experiments/local-mcp.
Allow about four minutes for two 60-second expiries and four polling windows.

```sh
codex --version
python3 -u lab.py --expect-blocked
# To include the separate status probe on the same binaries after both misses
python3 -u lab.py --expect-blocked --claude /absolute/path/to/claude
python3 -u lab.py --claude /absolute/path/to/claude
```

Both modes report discovery independently. Without `--expect-blocked`,
either observed outcome is allowed. With it, rediscovery fails the run.
Claude status runs only with a supplied binary and two Codex misses.
A skip prints its reason. A completed status probe covers startup only.

For the stock UI check, run the following in a terminal and stop at
onboarding without signing in. The separate lab.py --inspect path renders
the API response in Python.

```sh
(
  home=$(mktemp -d /private/tmp/axonory-ui.XXXXXX) || exit 1
  binary=$(command -v codex) || exit 1
  cd "$home" || exit 1
  env -i HOME="$home" CODEX_HOME="$home" TERM=xterm-256color PATH=/usr/bin:/bin \
    sandbox-exec -p '(version 1)(allow default)(deny network* (remote ip "*:*"))(deny network-bind (local ip "*:*"))' \
    "$binary" --no-alt-screen
)
```
