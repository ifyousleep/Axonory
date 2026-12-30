# Local-first sync — stage 0

Markdown and YAML remain authoritative. Opening, editing and saving a vault require no account or network. Sync is optional replication, never backup. Google Drive is the first planned transport for people with a Google account. A self-hosted Ktor server is the second option. WebDAV, Dropbox and OneDrive would each need to pass the same contract before consideration.

Only the existing [comparison model](../core/application/src/commonMain/kotlin/com/ifyou/axonory/sync/Reconciliation.kt) is in commonMain. The [port and simulations](../core/application/src/commonTest/kotlin/com/ifyou/axonory/sync/SyncProvider.kt) live entirely in commonTest. They use synthetic decoded snapshots for one note and hold everything in memory. There is no client, encryption, automatic merge, background job or production wiring.

**Release gates.** Do not connect a live vault until #14 (one write owner) and #15 stage 2 (consistent live backup and recovery). Follow [ADR 0006](adr/0006-vault-backup.md). SBV3 and AXB1 stay unchanged. Any future persistent agreement, pending publication or conflict state needs a separate compatibility decision, a verified backup and a migration through that owner. No second registry. A restored ORIGINAL starts with full reconciliation, a FORK gets a distinct binding.

## Transport boundary

The shared application owns binding checks, encryption and verification, retry identity, reconciliation, conflict retention and when to acknowledge a page. An adapter owns authorization, provider IDs, inventory, paging, rate control and translation of provider errors. It treats content as opaque. Neither network types nor credentials belong in the domain or editor.

- Bind each session to provider instance (including server endpoint or app namespace), stable authenticated account ID, vault ID and authenticated incarnation. Check the binding before reads, uploads and application, including after reauthorization. Never key by display name, email or folder name. Partition pending writes, agreements, keys, receipts and checkpoints accordingly. Validate remote identity before mapping addresses to the local vault.
- A logical change has a client-generated unique ID stable across retries, parent change references and the existing Revision (Version including address and note ID, kind, hash). The ID identifies a publication, independent of local revision tokens, provider file IDs and feed position. Keep the agreed snapshot and its bytes for three-way comparison. Two devices can produce the same revision token with different bytes or paths.
- `SyncProvider.read(after)` returns a page, a scoped opaque continuation and whether more pages follow. Null input means inventory. The prototype uses null output for reset. A real port must distinguish transient failure, authorization required, incomplete data, corruption and reset. Never parse or order tokens in shared code. Drain even short or empty pages with a continuation. Detect stalled pagination and bound staging, time and memory. Abort incomplete scans safely.
- `publish(change)` creates one immutable object. No global ordering, atomic batch, name uniqueness or conditional write is assumed. Prepare and retain the exact encrypted bytes and ID before sending. On UNKNOWN (including timeout after commit), look up and verify or retry the same object. Coalesce identical authenticated copies, quarantine conflicting bodies under one ID and stop advancement. A create receipt alone never advances agreement or the read checkpoint. Pull again to discover concurrent siblings.
- Require eventual discovery of every retained object by complete paged inventory plus catch-up or repeatable scans, exact read-back, safe additive publication and a way to detect or conservatively handle lost access/history. Without a reliable feed, rescan and deduplicate. Without create-only semantics use independent fresh physical IDs and verify all copies. If a provider can only overwrite a shared head, cannot isolate accounts or cannot enumerate reliably, disable automatic two-way sync. Keep local work available.

## Pull, apply, acknowledge

1. Capture the writer's committed state. Fetch outside the writer. Stage by change ID, validate scope, authentication, sizes, parent closure and blob references. A child may arrive first. Retry missing dependencies without accepting a partial revision. Treat feed events as discovery hints. A full inventory must account for known history before replacing any view.
2. On the writer queue recheck the active vault, editor, versions and file bytes. Run `Comparison(agreed, local, remote).decide` per note. WAIT_FOR_EDITOR blocks both directions for drafts, unsaved text or an unexpectedly missing file. PUSH publishes a saved local candidate. PULL requires a verified remote revision. AGREED confirms equality. Concurrent heads or divergent edits require MERGE. Keep the local candidate and all immutable remote sides accessible. Never choose by arrival time. The prototype stops there and retries from the old checkpoint.
3. Commit effects and replay receipts together through the future write owner. Save a checkpoint only after all covered changes are durably applied or confirmed identical. A crash in between replays the same IDs without repeating writes. The simulation stages a whole scan and models a crash by retaining applied state while skipping checkpoint persistence. Production will need bounded staging and restart tests on disk.
4. Only explicit authenticated TRASHED or PURGED revisions delete. Missing objects, a lost permission, an empty listing or a removed file are never tombstones. On invalid/lost checkpoint, changed incarnation, missing history or rollback, freeze publication, retain all local versions and pending changes, revalidate identity and inventory from scratch. If history cannot be proved complete, request explicit recovery or relinking to a new incarnation. Never silently reseed or prune. Keep tombstones, parents and blobs until a separate retention protocol accounts for offline devices.

## Google Drive first

Evidence from Google's [Drive v3 discovery document](https://github.com/googleapis/google-api-python-client/blob/main/googleapiclient/discovery_cache/documents/drive.v3.json) (revision 20261211, scopes, method parameters and response schemas). The links below identify the corresponding guides and API references. Cross-client behavior is a release test.

| Option | Scope and trade-off |
| --- | --- |
| [Application data](https://developers.google.com/workspace/drive/api/guides/appdata) | Prefer `drive.appdata` alone for private app-managed sync state in `appDataFolder`. Hidden from ordinary Drive browsing, reducing manual edits. No sharing or normal trash workflow. Users can lose app data. Verify intended use for encrypted replicas and lifecycle before shipping. |
| [Per-file access](https://developers.google.com/workspace/drive/api/guides/api-specific-auth) | Alternative `drive.file` for app-created or explicitly opened/selected files in visible Drive. Easier inspection and removal, more moves, duplicates and permission changes. Do not infer access to every descendant from folder selection. |

Use separate Android and macOS desktop OAuth clients under one Google Cloud project, the same app identity and Google account. Use platform authorization on Android and the [installed app flow](https://developers.google.com/identity/protocols/oauth2/native-app) with system browser and PKCE on desktop. No embedded secret, broad Drive scope or simultaneous request for both scopes. Verify granted scopes and stable account identity independently on each device. On 401 refresh once if possible. Revocation, invalid_grant or insufficient permissions suspend sync pending explicit consent and identity check. A 404 can hide inaccessible data.

**Layout.** Use a flat set of ordinary binary files in the chosen space. One authenticated encrypted vault descriptor per incarnation, one immutable encrypted envelope per change, separate immutable encrypted blobs for attachments. Use opaque random names and IDs, no paths or plaintext hashes. Envelopes reference verified blob IDs, sizes and digests inside encryption. Upload blobs before the referring envelope, fetch and verify before application. This avoids shared mutable manifests, reliance on Drive revision retention and resending large attachments on text edits. Orphans cost quota. Defer collection. Concurrent bootstrap descriptors require explicit selection of a verified identity.

[File names](https://developers.google.com/workspace/drive/api/reference/rest/v3/files) are non-unique. A search followed by create races. Persist a [pre-generated ID](https://developers.google.com/workspace/drive/api/reference/rest/v3/files/generateIds) in the correct space per upload where supported. On conflict or lost response read back and compare. Independent creators can still allocate different IDs. Inspect every candidate and deduplicate by authenticated logical ID.

**Discovery.** Obtain [getStartPageToken](https://developers.google.com/workspace/drive/api/reference/rest/v3/changes/getStartPageToken) before [files.list](https://developers.google.com/workspace/drive/api/reference/rest/v3/files/list), enumerate all pages in the chosen space, then drain [changes.list](https://developers.google.com/workspace/drive/api/reference/rest/v3/changes/list) from that token with the same space and removals included. Recheck inventory periodically for concurrent listing changes. Reject incompleteSearch. Restart rejected file pagination from scratch. File page tokens usually last hours. Change tokens are documented as non-expiring. Follow nextPageToken and accept newStartPageToken only at the end after application. A change describes current file state and removed can mean loss of access. Never consume a notification as a note operation.

Both list methods cap pageSize at 1,000 in this specification. Request bounded pages and explicit fields including continuations. Budget reads, creates, bytes and storage against [current quotas](https://developers.google.com/workspace/drive/api/guides/limits) per project and user. Cap concurrency. Retry network failures, 429, rate-limit 403 and transient 5xx with bounded exponential backoff and jitter, honoring Retry-After. Stop on storage exhaustion, policy denial or permanent errors.

**Two-client acceptance still required.** Test Android → macOS and back with separate grants on the same project, account and space, then a different account. Verify visibility, stable identity, scope denial and re-consent, app disconnect, reinstall and deleted app data. Exercise simultaneous first creation, duplicate uploads, interrupted blobs, pagination under concurrent edits, long offline catch-up and quota errors. Confirm generated ID retry behavior and effective project limits. No live Google account or OAuth setup was used here.

## Future merge policy

### Why agreed-version comparison?

| Approach | Trade-off |
| --- | --- |
| Operation log | Misses external edits (e.g., Obsidian), grows indefinitely offline, can diverge from disk state |
| CRDT | Requires per-character history alongside plain Markdown; external edits still arrive as full files |
| Git / Syncthing / WebDAV | Unaware of note IDs or YAML properties; renames and property edits produce text conflicts or duplicate files |
| **Agreed-version comparison** | Builds directly on stable note IDs, revision tokens and hashes. Publication IDs make retries idempotent |

Three-way merge is future client work. Compare YAML properties individually and the body line by line. Preserve comments and unknown properties, treat broken frontmatter as text. Keep both sides until confirmed resolution. The following targets assume an ordered server where they refer to arrival order. Unordered adapters must retain competing choices for explicit resolution.

| Device A | Device B | Outcome |
| --- | --- | --- |
| Priority edit | Body edit | Both changes preserved |
| Different YAML properties | Different YAML properties | Both changes preserved |
| Tags added/removed | Tags added/removed | Union of additions/removals |
| Different body regions | Different body regions | Both changes preserved |
| Same property or line | Different value | Conflict: first-arrived revision stays primary, second becomes a side revision |
| Rename / move | Body edit | New path + new body |
| Rename | Different rename | First-arrived name wins with user notice |
| New note | Different note at same path | Both kept; second gets a numeric suffix |
| Move to trash | Edit | Edit wins (note kept) with user notice |
| Permanent purge | Edit | Edit preserved as a new note with a new ID |
| External file deletion | — | Treated as missing file, not sync deletion, until user confirms |

Timestamps are never used to decide merge order or conflict winners.

## Self-hosted option — Ktor, SQLite and Docker Compose

The server stores encrypted revisions and blobs. It never parses Markdown or merges. Here alone the adapter can use the existing Cursor (vault, epoch, sequence), ordered incremental GET and a guarded batch POST. Reject stale after values, pull and compare again. A restored server changes epoch. A lower head or different vault also invalidates resume. Device tokens can be revoked independently on this server.

```
GET      /v1/vaults/{id}/changes?after=1204
POST     /v1/vaults/{id}/changes            { after, changes: [ { note, revision, parent, side, closes, content } ] }
GET      /v1/vaults/{id}/revisions/{revision}
PUT, GET /v1/vaults/{id}/blobs/{blobId}
```

## E2EE requirements before any real upload

Assume a curious or malicious storage operator, stolen OAuth tokens, replay, object substitution, lost devices and a compromised authorized device. TLS and OAuth control transport and access. Neither protects plaintext from storage. Use a reviewed protocol and audited platform-compatible libraries with independent review and interoperability vectors. No cryptography is implemented here.

- Encrypt locally before upload, including Markdown, YAML, path, deletion kind, timestamps, attachments and private metadata. Use authenticated encryption with unique nonces per key. Authenticate protocol version, binding, key generation, change and parent IDs, note and revision identity, device identity and blob references, inside the ciphertext or as associated data. Verify device authorization, integrity and replay state before interpreting data. Reject mismatches without advancing.
- Generate a random vault key locally. Protect keys and credentials separately in device-private storage backed by Android Keystore or macOS Keychain, outside the vault, logs and AXB1. Pair by verifying the new device key over an independent channel (e.g. QR) before transferring wrapped keys. Offer an offline high-entropy recovery secret for an authenticated wrapped key backup. Google account access alone cannot recover keys. Losing all trusted devices and recovery material loses encrypted remote access.
- Revoke device authorization, rotate keys for future writes and distribute only to remaining trusted devices. Drive grants under one account cannot guarantee selective device exclusion. Revoke compromised grants separately. Rotation cannot erase already downloaded copies or protect an unlocked compromised endpoint. Object counts, sizes and timing remain observable. Retained authenticated heads help detect rollback but cannot prevent withholding, forks or deletion, especially on a fresh install. Keep independent backups.
