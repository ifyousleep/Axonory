# Pairing in a disposable macOS session

Base 98fa2132 (#87), macOS 27.3 (26C62), Python 3.9.6, Codex CLI
0.180.0-alpha.5.1. [ADR 0011](../../docs/adr/0011-local-mcp.md) remains
Proposed. No installed-build trust or integration approval.

## Reproduce

Use an interactive macOS desktop with Xcode tools, codesign, sandbox-exec
and permission to listen on temporary AF_UNIX sockets. From this directory
run the offline controls first. Allow for a real 60-second timeout.

```sh
python3 -Bu pairing.py
python3 -Bu trust/run.py
python3 -Bu lab.py --static
```

For the separate live test, the owner runs the following in Terminal.
Use the absolute path to the unmodified CLI if it isn't on PATH.
Sign in personally in the disposable home. Never copy a profile, API key
or login output into the lab. Only the TUI needs a live model connection.
The client can send the synthetic results and short-lived comparison
code to the model. Do not enter other data.

```sh
cli=$(command -v codex)
# On the test Mac the GUI app bundled the CLI outside Terminal's PATH.
cli=${cli:-/Applications/ChatGPT.app/Contents/Resources/codex-cli/CodexCLI.app/Contents/MacOS/codex}
d=$(mktemp -d /private/tmp/axo-ui.XXXXXX)
(cd "$d" && HOME="$d" CODEX_HOME="$d" "$cli" -c 'cli_auth_credentials_store="file"' login)
python3 -Bu pairing.py --tui "$d" --codex "$cli"
```

1. The launcher supplies a read-only working directory policy, empty
   working directory, process-local MCP overrides and an initial prompt.
   Observe the denied read. For pair_axonory choose **1. Allow** once
   in Codex. Avoid persistent choices. Switch back to Terminal if the
   AppKit alert covers the result. Press **Control+T** in Codex to expand
   the transcript. Compare the six digits directly beneath
   `Called lab.pair_axonory({})` with the Mac dialog. Ignore the model's
   separate reply. If the tool result is missing or differs, refuse.
2. With matching codes click **Разрешить чтение** within 60 seconds.
   Keep the revoke window open. Ask Codex to call all five lab reads
   sequentially and show results without using shell or files. Record failures as well
   as successes. The helper accepts only one outstanding call.
3. Click **Отозвать доступ**. Ask for a new lab read_note invocation,
   checking the call itself because the model retains earlier text.
   Enter `/exit` including the slash. Plain `exit` goes to the model.
   Capture the owner outcome and helper handshake before closing Terminal.
4. Repeat the last Python command for a new session. Check the initial
   denial again and click **Отказать**. To test timeout separately,
   leave the comparison dialog unanswered for over 60 seconds.
5. After the last run sign out of the disposable profile in the same
   Terminal and remove only that temporary directory.

```sh
(cd "$d" && HOME="$d" CODEX_HOME="$d" "$cli" -c 'cli_auth_credentials_store="file"' logout)
```

## Boundary

The launcher builds a single ad hoc runtime-signed pair per run and
enrolls its measured hashes with a fresh in-memory fixture authority.
Both peers require the original live pin check plus the shared
[#87 checks](trust/README.md) on the same connection. A separate local
socket carries challenges, signed responses and the verification barrier.
The supervisor accepts only nonce requests there. Enrollment stays on
the private authority pipe. Each side compares the signed epoch and
ordered hashes before the protocol starts. No fallback on failure.

The trusted supervisor owns the single-use owner's stdin. In TUI mode
only the separate AppKit dialog can supply approval. Refusal is the
default button. The owner enforces the deadline and per-call checks.
The supervisor releases simulated read_note work and forwards revocation.
The helper uses constant in-memory strings for successful reads. No
filesystem-backed notes, real worker, vault or persisted grants.
Trust in the launcher, UI process and test directory is assumed.
The TUI and the person comparing digits are not authenticated by the
peer checks. Session here means one helper socket and one owner process,
not a Codex conversation change on a surviving socket.

## Stock Codex CLI in Terminal

Three launches with a separate login and live model. The first and third
used Terminal on the owner's Mac. The second used an interactive PTY.
No screenshots, profile or comparison code committed.

- The CLI bundled with ChatGPT was missing from the Terminal PATH.
  Launching by absolute path worked. Codex showed a failed lab.read_note
  and reported forbidden. It then prompted separately to run pair_axonory.
  This first decision authorizes the tool invocation only.
- AppKit showed a six-digit code, rights, session and time limits.
  The owner approved manually and the revoke window appeared. Codex
  displayed all five expected results on the same connection. The owner
  could not confirm seeing or matching the digits in Terminal on this run.
- After revocation the CLI reported Transport closed for all five reads,
  including retry. This gives no specific explanation or recovery step.
  Closing the channel cannot erase previous results from the conversation.

| Tool | Displayed result |
| --- | --- |
| read_note | Luna: blue telescope. Atlas: red map. |
| search_notes | Luna, Atlas |
| list_inbox | Inbox: star chart |
| list_projects | Project: Observatory |
| list_tasks | Task: polish lens |

### Reconnect and usability

The second stock TUI started with the same temporary profile, fresh
processes, fresh enrollment and a new socket. It reported forbidden
again. A one-time Allow for pair_axonory produced a collapsed tool row
and six digits in the assistant reply. That reply depends on the prompt
and model. It is not independent proof of the raw tool output. No grant
was given. The dialog was left pending through the 60-second window.
The launcher reported “expired or disconnected”, which does not
distinguish the causes. No confirmed manual refusal in this run.

Second helper trace, omitting process identifiers:

```text
server/discover -32601
offer 2025-06-18
reply 2025-06-18 tools.listChanged=false
initialized
tools/list request
list static
read_note denied
EOF
```

### Manual comparison in Terminal

On the third run the default view collapsed the activity into a “Worked
for” row. Control+T exposed the actual tool results. The owner's screenshots
showed `forbidden` directly under `Called lab.read_note({})`, then six digits
directly under `Called lab.pair_axonory({})`. All six matched the AppKit
alert. The model also repeated them separately. The owner confirmed
comparing the tool result before clicking **Разрешить чтение**.

The Terminal window closed before the third launcher summary was captured.
The five successful reads and post-revocation failures above belong to the
first run. There is no single captured run covering comparison through
revocation. The complete client gate remains open.

The raw result is accessible but easy to miss. Explain Control+T before
starting the 60-second comparison and give a recovery step after revocation.
The first run lacks a helper trace. The trace above applies only to the
second. Manual refusal remains unverified. No claim about thread changes
inside a surviving process or reconnect to a persistent owner.

## Offline evidence

- Direct driver, three fresh connections with the same enrolled builds.
  Each matched all six names, five exact data-free denials before pairing
  and five more while pending, plus identical six-digit codes. Two scripted
  approvals returned all five expected strings, including Luna and Atlas,
  with unchanged tool definitions. Revoking during another held read
  closed both processes with no extra stdout. The middle connection
  refused and closed. No human or Codex UI in these trials.
- The standalone trust suite passed its positive and negative controls,
  including stale builds, replay, foreign key and unavailable authority.
- The [#85 regression suite](STATIC.md) ran separately with the original
  marker payload and automated Codex app-server calls. These do not
  demonstrate TUI rendering or manual approval.
