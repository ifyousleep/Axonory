# Build trust probe, 2027-01-02

**Installed identity gate open.** [PR83](../README.md#gate-1--live-mutual-identification)
trusted launcher arguments. Here both peers require a fresh signed statement
from a separate fixture authority. The trusted build driver still stands in
for enrollment and installation. [Proposed policy and missing evidence](../../../docs/adr/0011-local-mcp.md#proposed-build-trust).

## Reproduce from repository root

Base f857158b (#85), arm64 macOS 27.3 (26C62), Apple clang 21.0.0,
Swift 6.4.4, Python 3.9.6. Requires Xcode tools, codesign and permission
to listen on a temporary AF_UNIX socket. A restricted runner denied
the listener with EPERM. Stop there if unavailable. No OS settings needed.

```sh
python3 -u experiments/local-mcp/trust/run.py
python3 -u experiments/local-mcp/trust/run.py --interactive
```

The first scripts both decisions. The second prompts for PAIR 1, READ,
PAIR 2, READ in order. The driver sets each peer's lifetime at build time
to 10 seconds for automated runs and 120 seconds for interactive runs.
Enter READ before that lifetime expires. Wrong input or EOF aborts the run.
These controls simulate operator
decisions over fixture pipes. They do not authenticate a human or test UI.
Both modes exited 0 on the test Mac with the same outcomes below. Exit
zero requires both peer exit codes, every expected verdict and no extra
stdout. No MCP host, installed app, vault, account or network service.

## Method

The Swift authority creates a new CryptoKit P-256 key in memory. Only
its public point goes into a generated header before building all six
executables. A second authority supplies the wrong-key control. The driver
builds from fixed source in a disposable directory, signs ad hoc with
runtime enabled, checks the flags and absent team, and captures six distinct
CDHashes directly at build time. Each role keeps one signing identifier.
All test binaries, module cache, header and socket are temporary.

Only the driver can issue approve on the authority pipe in this model.
It selects previously captured build outputs. The authority remembers one
strictly increasing epoch and ordered pair. For each fresh 32-byte random
challenge it signs lab1/, 16 hex epoch digits, two 40-hex CDHashes and
64 hex nonce digits as ASCII with ECDSA/SHA-256. It never signs pins
supplied by the challenger. Each peer verifies its own response against the
compiled key and nonce. The only argument is the socket location.

Each checks itself with SecCodeCopySelf and its connected peer with
LOCAL_PEERTOKEN, kSecGuestAttributeAudit and strict SecCodeCheckValidity
against the role-specific requirements. A driver barrier keeps both alive
for both checks. Successful peers exchange the signed message prefix
excluding the nonce to agree on the same pair and epoch. The app alone
holds a one-process boolean for synthetic reads. Update occurs only after
both previous processes exit. No messages contain real data.

## Observations

| Fixture | Observed on both sides unless indicated |
| --- | --- |
| 1/1 before enrollment | No statement, exit 11 |
| Approve epoch 1, 1/1 | Both checks pass each way, forbidden → app approval → synthetic |
| 2/2 while epoch 1 active | Both checks fail each way, exit 17 |
| Approve epoch 2, then propose 1 and a different pair at 2 | Authority accepts update, denies both follow-ups |
| 1/1 with recorded epoch 1 responses | Fresh challenges mismatch, exit 13 |
| 1/1 and never approved 3/3 with current responses | Both checks fail each way, exit 17 |
| 1/2 and 2/1 | Current side rejects peer, stale side fails self, exit 17 |
| 2/2 with foreign key or closed confirmation pipe | Signature failure 12 or missing response 11 |
| 2/2 with current authority | Both checks pass each way, forbidden → new app approval → synthetic |

Interactive run sample, ephemeral identifiers only, never use as pins.

| Epoch | App | Helper |
| --- | --- | --- |
| 1 | 7d508c47e21dcee836a35692525878f257b538c3 | b0a69363fbd5595f5feb4dc4a8e5910d4e9b9971 |
| 2 | 46baccd18dcfeb2e7b92460c5793f97b640c6118 | 7ff7d90cf8b1933803adf0ca3529750a97ff7c2f |

The authority trusts the driver completely. A greater epoch containing
old bytes would be accepted if that driver approved it. No installed
artifact provenance, key isolation from same-user code, persistent floor,
atomic installation, live revocation, per-message identity or protection
against replacing the entire test environment was demonstrated. A nonce
blocks recorded replies to new challenges. It cannot revoke a delayed
valid reply to an outstanding challenge. The old pair must be drained.
