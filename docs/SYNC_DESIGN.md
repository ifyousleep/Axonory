# Local-first sync

Markdown and YAML remain authoritative. Opening, editing and saving a vault require no account or network. Sync is optional replication, never backup. Google Drive is the first planned transport for people with a Google account. A self-hosted Ktor server is the second option. WebDAV, Dropbox and OneDrive would each need to pass the same contract before consideration.

The [comparison model](../core/application/src/commonMain/kotlin/com/ifyou/axonory/sync/Reconciliation.kt) and [binary transport port](../core/application/src/commonMain/kotlin/com/ifyou/axonory/sync/SyncTransport.kt) live in commonMain. The earlier [SyncProvider simulations](../core/application/src/commonTest/kotlin/com/ifyou/axonory/sync/SyncProvider.kt) share the binding and checkpoint types but still model decoded revisions in tests only. The experimental [Drive adapter](../core/drive) has a bounded HTTP executor for JVM/Android and macOS. Stage 1 adds Google OAuth and a settings round trip on test accounts. It still has no encryption, merge, write-owner sync or background work.

**Release gates.** #14 (one write owner) and #15 (consistent live backup and recovery on Android and macOS) have passed acceptance; PR 58 adds explicitly incomplete AXB1 archives with separate restore consent. These are prerequisites, not evidence that sync works. Do not connect a live vault before the remaining checks below. Follow [ADR 0006](adr/0006-vault-backup.md) and [ADR 0007](adr/0007-vault-owner.md). Incomplete AXB1 requires a reader that understands omission entries.

**Local saves and recovery.** Both apps now write Markdown dates and use AXC1 for document drafts and prepared saves ([ADR 0008](adr/0008-markdown-dates.md)). The SBV3 registry and AXB1 container are unchanged. The reader rejects an entire archive containing any SB1 or SB2 draft, even if complete. Archives without those drafts are unaffected by this transition. Consent to restore an incomplete archive covers only verified omissions.

**Future sync state.** Any future persistent agreement, pending publication or conflict state needs a separate compatibility decision, a verified backup and a migration through that owner. No second registry. A restored ORIGINAL starts with full reconciliation, a FORK gets a distinct binding.

**Encryption for the MVP.** [ADR 0009](adr/0009-simplified-sync-encryption.md) proposes one vault key, AEAD with associated data, and wrapping of that key by a user secret. It supersedes, for the MVP, the device-revocation scheme of [SYNC_E2EE_PROPOSAL](SYNC_E2EE_PROPOSAL.md). Independent cryptographic review of that ADR and of the object format is required before any real user data is synced. Until then every stage below uses test accounts only.

## Stages

GitHub issues for these stages are created only after ADR 0009 is agreed. This document does not implement them.

### Stage 0 — decision and cleanup

Record ADR 0009. Mark the [E2EE proposal](SYNC_E2EE_PROPOSAL.md) and the [isolated experiment](../experiments/e2ee/REPORT.md) as historical, superseded for the MVP, and kept for reference. Do not delete or rewrite their content. The Drive transport already in the tree stays as it is.

### Stage 1 — vertical slice on a test account

No encryption. Test accounts only. Goal: validate Drive assumptions, not ship a feature.

- Real OAuth with `drive.appdata`. Android uses Google Identity `AuthorizationClient`. macOS uses a public iOS-type client, PKCE S256, `ASWebAuthenticationSession` and the reversed-client-id URL scheme. The AuthenticationServices completion handler is `@Sendable` and hops to the main actor; Safari may invoke it off the main queue. No client secret is stored or sent.
- A real HTTP engine under `DriveTransport`. `KtorDriveHttp` now implements that executor with OkHttp on JVM/Android and Darwin on macOS. It streams each response, stops at the byte cap, and aborts an in-flight call when `SyncCancellation` is set. Darwin pins `timeoutIntervalForRequest` and `timeoutIntervalForResource` to the same bound as `HttpTimeout`, because that engine has no separate connect timeout. Contract tests cover the byte and time bounds, single query encoding, disabled redirects and retries, Retry-After parsing, chunked oversized bodies, and cancellation. A manual Drive smoke test stays off unless `AXONORY_DRIVE_LIVE=1` and `AXONORY_DRIVE_TOKEN` are set, and it never runs on CI.
- Wiring through the single write owner of [ADR 0007](adr/0007-vault-owner.md).
- One note round-tripping Android → macOS → Android on a test account. Settings can leave a synthetic `ax1p.` object for the other device, read the newest object from the other platform, and delete every `ax1p.` test object.
- A subset of the two-client acceptance matrix: simultaneous first creation, interrupted upload, re-authorization.

**OAuth configuration.** Client IDs are public and may be committed as development defaults. Override them without editing source: copy `oauth.properties.example` to untracked `oauth.properties`, or pass `AXONORY_MACOS_OAUTH_CLIENT_ID` / `-Paxonory.drive.androidClientId`. An empty value disables sign-in on that platform. Android injects the ID into `BuildConfig`. `macosApp/build.sh` writes the macOS ID and reversed-client-id URL scheme into the built `Info.plist`. Gradle, `build.sh` and the Kotlin helper each read the same keys because they run in different build and test contexts; they are not three sources of truth. No client secret is used. The Settings round trip deletes the `ax1p.` test object after read-back. The macOS refresh token is stored with `SecItem` in the legacy file-based login Keychain. That store is not the Data Protection Keychain: `kSecAttrAccessible*`, `ThisDeviceOnly`, and access groups do not apply, and an ad-hoc signed build gets no entitlement-backed guarantee. The app writes the token, reads it back, and compares. `SecItemCopyMatching` is tri-state: `errSecSuccess` means the token is present, `errSecItemNotFound` means it is confirmed absent, and any other status is a read failure. A read failure is never treated as absence. If store-and-read-back confirms the token is absent, the session stays in memory and Settings says so. If a write might have succeeded but the read-back fails, the app treats persistence as unknown, attempts to delete the item, keeps a signed-out marker so a possibly stored token is not restored later, and Settings says the save could not be confirmed. Sign-out, revoke and `invalid_grant` delete the Keychain item and check `SecItemDelete`: `errSecSuccess` and `errSecItemNotFound` count as success only when a read-back returns `errSecItemNotFound`. A read error after delete leaves deletion unconfirmed. If deletion fails, the in-memory session is still cleared, a signed-out marker is stored, and Settings says the saved sign-in could not be removed and offers retry. The next launch honors that marker, does not restore the session, and retries the deletion. `restore()` on a read error does not restore the session, does not clear the marker, and Settings says the saved sign-in could not be read. After signing in on a Mac, quit and reopen: if the session remains, login Keychain store and read-back worked; if Settings asks to sign in again, the in-memory fallback is active. **Sign out** clears the local session only on both platforms. **Revoke Google access** is a separate action with an explicit confirmation: it revokes this app’s Google access for the account and affects every device and client of the project. Android awaits `AuthorizationClient.revokeAccess`. macOS POSTs `https://oauth2.googleapis.com/revoke` through the shared Ktor client: only HTTP 200 counts as revoked. HTTP 400 `invalid_token` is not proof that the project grant was revoked, and is treated as unconfirmed, the same as any other status or a network failure. After every revoke attempt the local session is cleared. If revocation is not confirmed, Settings says so and offers retry. The Google grant may still be active until a retry succeeds. Token exchange, refresh and revoke use the shared bounded Ktor client.

Unencrypted objects in this stage are test data only. They never carry a real vault. They use a distinct name prefix, `ax1p.<vault>.<incarnation>.<id>`, and never the encrypted-object prefix `ax1.`. A later encrypted client ignores `ax1p.` names. A Stage 1 client never writes `ax1.`.

### Stage 2 — simplified encryption

Apply [ADR 0009](adr/0009-simplified-sync-encryption.md): one random 256-bit vault key; an AEAD whose construction and nonce rule remain an open decision; associated data that binds format version, object kind, vault ID, incarnation and the kind-specific identifiers; wrapped-key objects with a generation and a precise selection rule. Still test data only until the cryptographic review passes. Open KDF, secret-form, strength-policy, AEAD, Android-cache and macOS-cache questions stay open until that review and the owner settle them. The proposed macOS MVP default holds the vault key in memory for the session and re-enters the secret. Encrypted objects use the `ax1.` prefix. They never share names with Stage 1 `ax1p.` test objects.

### Stage 3 — optional encrypted AXB1 copies on Drive

An optional encrypted copy of an AXB1 snapshot on Drive, using the same authorization and encryption as Stage 2. No two-way logic. Snapshots larger than the current 5 MiB object limit are mandatory: Stage 3 must support them, for example by chunked or resumable transfer. Before any restore, the device checks the integrity of the whole snapshot. After that check and decryption, restore uses the existing restore path of [ADR 0006](adr/0006-vault-backup.md).

This copy is not a backup. Restore needs the user secret. The user can wipe `appDataFolder` in Drive with hidden-app-data deletion. Sync remains replication, never backup. An independent local AXB1 file remains required. The UI must say both facts before upload and again before a restore that depends on Drive.

Stage 3 cannot start until open decision 2 of ADR 0009, the recovery-key choice, is settled, and until the cryptographic review has passed for any real user data.

### Stage 4 — opt-in beta two-way sync

Keep-both conflicts: if both sides changed since the agreed base, keep both. The second becomes a conflict copy file and the UI shows a badge. Timestamps never pick winners. The beta shows sync status and a manual **Sync now** action. Local work continues when sync is off or frozen.

### Stage 5 — compaction

Periodic full encrypted snapshot in a new incarnation. Old history must not be deleted until the new snapshot is confirmed by read-back and verification, and until unsynchronized local changes are guaranteed preserved. Compaction does not add freshness or rollback protection. A device that was offline across a compaction follows the new incarnation after a full inventory. A new incarnation after a compromise replaces both the vault key and the secret used to unwrap it. Rotating only the key while keeping a leaked secret is insufficient. Every remaining device re-enters the new secret. Rotation protects only objects written after it. Data already copied cannot be revoked. A new incarnation is also the fallback if the chosen AEAD needs a per-key object limit.

### Stage 6 — three-way merge

Later work. Compare YAML properties individually and the body line by line. Conflict copies remain the fallback when a merge cannot proceed. Timestamps still never pick winners.

## Transport boundary

The shared application owns binding checks, encryption and verification, retry identity, reconciliation, conflict retention and when to acknowledge a page. An adapter owns authorization, provider IDs, inventory, paging, rate control and translation of provider errors. It treats content as opaque. Neither network types nor credentials belong in the domain or editor.

- Bind each session to provider instance (including server endpoint or app namespace), stable authenticated account ID, vault ID and authenticated incarnation. Check the binding before reads, uploads and application, including after reauthorization. Never key by display name, email or folder name. Partition pending writes, agreements, keys, receipts and checkpoints accordingly. Validate remote identity before mapping addresses to the local vault.
- A logical change has a client-generated unique ID stable across retries, parent change references and the existing Revision (Version including address and note ID, kind, hash). The ID identifies a publication, independent of local revision tokens, provider file IDs and feed position. Keep the agreed snapshot and its bytes for three-way comparison. Two devices can produce the same revision token with different bytes or paths.
- `SyncProvider.read(after)` returns a page, a scoped opaque continuation and whether more pages follow. Null input means inventory. The prototype uses null output for reset. A real port must distinguish transient failure, authorization required, incomplete data, corruption and reset. Never parse or order tokens in shared code. Drain even short or empty pages with a continuation. Detect stalled pagination and bound staging, time and memory. Abort incomplete scans safely.
- `publish(change)` creates one immutable object. No global ordering, atomic batch, name uniqueness or conditional write is assumed. Prepare and retain the exact encrypted bytes and ID before sending. On UNKNOWN (including timeout after commit), look up and verify or retry the same object. Coalesce identical authenticated copies, quarantine conflicting bodies under one ID and stop advancement. A create receipt alone never advances agreement or the read checkpoint. Pull again to discover concurrent siblings.
- Require eventual discovery of every retained object by complete paged inventory plus catch-up or repeatable scans, exact read-back, safe additive publication and a way to detect or conservatively handle lost access/history. Without a reliable feed, rescan and deduplicate. Without create-only semantics use independent fresh physical IDs and verify all copies. If a provider can only overwrite a shared head, cannot isolate accounts or cannot enumerate reliably, disable automatic two-way sync. Keep local work available.

Stage 1 of the re-plan may publish unencrypted test bytes under the `ax1p.` prefix. From Stage 2 onward, `publish` retains ciphertext under `ax1.`. Associated data binds format version, object kind, vault ID, incarnation and the kind-specific identifiers of ADR 0009.

## Transport foundation already in the tree

The following Drive work is already implemented against synthetic services. It is the transport that Stages 1–5 reuse. It is not a user-facing sync feature.

Run `./gradlew :core:application:jvmTest :core:drive:jvmTest checkBoundaries`. The Drive adapter tests still use an in-memory HTTP service, synthetic grants and arbitrary bytes. Separate executor tests talk to a local mock server. `:shared` depends on `:core:drive` so both apps can run the Stage 1 settings round trip. Vault sync is still unwired.

- Construct one serialized worker session per binding. For Drive, provider identifies the Google project. Supply a verified stable account ID, random opaque vault and incarnation aliases and random publication IDs (1–128 ASCII letters, digits, underscores or hyphens). The current adapter names objects `ax1.<vault>.<incarnation>.<id>`. That name leaks grouping and equality. Stage 1 plaintext test objects must use `ax1p.` instead, so they never mix with later encrypted objects. Never use local paths, account names, plaintext hashes or real note IDs. Matching a name or comparing bytes cannot authenticate a revision.
- Inject a grant source, HTTP executor and worker delay. The executor must bound response bytes and time, encode raw query values once, disable redirects and implicit retries, and translate Retry-After to milliseconds. The source must check the actual grant and project on every request including one refresh on 401. Reads retry twice with jitter. A delay over 30 s returns control to the caller. Stop on quota or access denial. Never log grants or wire data.
- `prepare` reserves a physical ID. Retain the returned publication before sending. `publish` searches every matching page, verifies all copies and uses multipart create only if none are visible. After a successful create, ambiguous response or 409 it reads metadata and media back by ID. Reuse the same allocation and bytes after uncertainty, even across a restart. Independent allocations can race. A later pull catches divergent copies. Quarantine collisions and stop advancement. No replace, delete or timestamp winner.
- `scanStep(null, known)` fences inventory with a start token and drains changes. Supply retained history without pending uploads. Keep the prior checkpoint on failure. An empty initial listing cannot prove the identity of a new vault.
- Metadata responses are capped at 256 KiB and objects at 5 MiB. Publication checks at most 128 pages, 512 matching downloads and 32 MiB before failing closed. Inventory uses per-step budgets.

### Bounded resumable scanning

`SyncPublisher` defines binding, allocation and publication. The independent bounded-batch port `SyncTransport` served the isolated E2EE experiment, which is now historical. Drive implements only `ResumableSyncTransport`. It adds `isPublicationFrozen`, `scanStep`, `readStagedBatch`, `acknowledgeScan` and `abortScan`, along with `SyncDigest`, `SyncScanBudget`, `SyncKnownHistory`, `SyncDependencyExtractor` (supporting an optional opaque durable `contextId` via `NONE` and `named`), `SyncCancellation`, `SyncScanProgress`, `SyncScanStep` (`Portion` / `Complete`) and `SyncFailure.CANCELLED`. `SyncObject.digest()` computes an opaque lowercase SHA-256 digest without encryption or authentication semantics.

- **Separate continuation and staging.** `DriveScanStaging` keeps unfinished scan state (binding, `APP_DATA_SCOPE`, `FULL`/`INCREMENTAL` mode, base checkpoint, phase, fencing token, page token, current-page `pendingEntries`, seen page tokens, pending logical dependencies, pinned `known` fingerprint, bounded `VERIFYING` cursor with durable `verifyContextId` and bounded `verifyRestarts`, physical ID → name map, and staged logical digests/payloads) completely separate from the confirmed checkpoint, confirmed physical catalog and publication freeze reason. It has no dependency on real vaults, `SBV3`, `AXB1`, or a second production database.
- **Durability and write-ahead ordering.** Implementations isolate every record by `SyncBinding`, persist `saveScan`, `abortScan`, `setFreezeReason` and `commitScan` atomically per binding, write physical names, staged objects, seen page tokens and dependency updates before `saveScan` advances past an entry or page, serve bounded cursor pagination via `listStagedIds`, and fail closed (`TransportException(SyncFailure.RESET)`) without touching confirmed state if active scan state or digest metadata is corrupt.
- **Checkpoint identity.** Drive accepts only a v2 cursor and catalog generation matching the binding’s confirmed checkpoint and physical catalog. An unknown checkpoint requires a full rescan.
- **Bounded portions, pinned validation and integrity checks.** Each `scanStep` bounds downloaded objects, downloaded bytes, fetched listing pages and staged `VERIFYING` reads to `SyncScanBudget`, drains even empty pages with a continuation, detects repeated page tokens across restarts, and stops before exceeding budget (an object larger than `budget.maxBytes` fails closed with `LIMIT`). Scans pin an order-independent O(1)-RAM fingerprint of `known` history and persist the active `verifyContextId` during `VERIFYING` and `READY_TO_COMMIT`. If a scan resumes after a restart or `READY_TO_COMMIT` replay without a matching durable `verifyContextId`, it resets `verifyAfterLogicalId` to re-verify all staged objects and bounds unpinned verification restarts (`MAX_VERIFY_RESTARTS = 1`), failing closed with `RESET` instead of skipping objects or looping indefinitely. `readStagedBatch` verifies binding, logical ID, byte length and SHA-256 against the stored digest before returning bytes, aborting and freezing on mismatch (`INVALID_DATA`) while preserving the prior confirmed checkpoint and catalog. `readStagedBatch` and `acknowledgeScan` reject unfinished scans (`INCOMPLETE`). `prepare` and `publish` stay frozen while any scan is active or a freeze reason is set, until a full inventory is verified and confirmed.
- **Failure handling, publish freeze and recovery.** `CANCELLED`, `TRANSIENT` (timeout/lost reply, 429, 5xx) and `QUOTA` (including HTTP 507) preserve active scan continuation for safe resume after re-checking grants; `publish()` also treats `UNKNOWN_PUBLICATION` as resumable. Non-resumable failures from scans or `publish()` (`RESET`, `INCOMPLETE`, `COLLISION`, `ACCESS`, `AUTHORIZATION`, `INVALID_DATA`, `LIMIT`) keep the prior confirmed checkpoint untouched and durably freeze publication (aborting any uncommitted resumable scan). After applying staged batches durably, pass an independent view of local history to `acknowledgeScan`. It rechecks the verified object count and each staged ID and digest in bounded batches. Missing objects fail with `INCOMPLETE` and mismatched bytes with `COLLISION`. Retry with the applied history after restart. Only a verified full commit clears a freeze. Remote removal never deletes a note. Old versions, tombstones and blobs are never pruned to fit limits. Identical physical copies coalesce; divergent copies collide.
- **Verification.** Synthetic `commonTest` suites in `:core:drive` (`FakeDurableStaging` serialized as raw `ByteArray` blocks across simulated restarts) exercise 515+ objects (56 tasks × 9 versions + 11 extra + blobs/tombstones), 2,500+ physical objects with incremental rename detection, > 32 MiB total with strict per-step budgets, empty continuation pages and multi-hop token cycles across restarts, cross-portion duplicates/collisions, mutations between inventory and catch-up, cancellation/429/503/crash/commit-failure recovery, access loss/history reset/account switch freezes, binding isolation, idempotent replay after mid-apply crash, changed history and dependency rules after restart, same-length corruption, and missing or divergent recovery data before acknowledgement.

### Remaining work before a user-facing release

1. Agree [ADR 0009](adr/0009-simplified-sync-encryption.md). Then obtain an independent cryptographic review of that ADR and of the object format. Until the review passes, no real user data is synced.
2. Complete Stage 1 on a test account: write-owner wiring, a cross-device note round trip, and the named subset of the two-client matrix. OAuth and a single-device settings round trip are in the tree.
3. Design a disk-backed `DriveScanStaging`, durable pending uploads, receipts, conflict retention and atomic checkpoints with crash recovery under the existing single write owner. The application still has no production sync engine, separate sync status screen or wrapped-key workflow.
4. Add resumable chunked transfer for individual objects above 5 MiB, account-wide quota scheduling, periodic inventory and explicit conflict resolution. Validate the two-client acceptance matrix below before any opt-in integration.
5. Encryption and live vault wiring do not exist yet. Adapter tests still use synthetic `FakeDrive` and `FakeDurableStaging`. The optional Drive HTTP smoke test is manual and disabled by default (and Linux cannot execute `./scripts/check.sh mac` native Apple Silicon checks).

## Pull, apply, acknowledge

1. Capture the writer's committed state. Fetch outside the writer. Stage by change ID, validate scope, authentication, sizes, parent closure and blob references. A child may arrive first. Retry missing dependencies without accepting a partial revision. Treat feed events as discovery hints. A full inventory must account for known history before replacing any view.
2. On the writer queue recheck the active vault, editor, versions and file bytes. Run `Comparison(agreed, local, remote).decide` per note. WAIT_FOR_EDITOR blocks both directions for drafts, unsaved text or an unexpectedly missing file. PUSH publishes a saved local candidate. PULL requires a verified remote revision. AGREED confirms equality. Concurrent heads or divergent edits require MERGE. Keep the local candidate and all immutable remote sides accessible. Never choose by arrival time. The prototype stops there and retries from the old checkpoint.
3. Commit effects and replay receipts together through the future write owner. Save a checkpoint only after all covered changes are durably applied or confirmed identical. A crash in between replays the same IDs without repeating writes. The simulation stages a whole scan and models a crash by retaining applied state while skipping checkpoint persistence. Production will need bounded staging and restart tests on disk.
4. Only explicit authenticated TRASHED or PURGED revisions delete. Missing objects, a lost permission, an empty listing or a removed file are never tombstones. On invalid/lost checkpoint, changed incarnation, missing history or rollback, freeze publication, retain all local versions and pending changes, revalidate identity and inventory from scratch. If history cannot be proved complete, request explicit recovery or relinking to a new incarnation. Never silently reseed or prune. Keep tombstones, parents and blobs until a separate retention protocol accounts for offline devices.

From Stage 2, "authenticated" means AEAD verification with the associated data of ADR 0009. A shared vault key does not name the device that wrote the object. Parent chains can show a gap. They do not prove that storage served the newest state.

## Google Drive first

Evidence from Google's [Drive v3 discovery document](https://github.com/googleapis/google-api-python-client/blob/main/googleapiclient/discovery_cache/documents/drive.v3.json) (revision 20261211, scopes, method parameters and response schemas). The links below identify the corresponding guides and API references. Cross-client behavior is a release test.

| Option | Scope and trade-off |
| --- | --- |
| [Application data](https://developers.google.com/workspace/drive/api/guides/appdata) | Prefer `drive.appdata` alone for private app-managed sync state in `appDataFolder`. Hidden from ordinary Drive browsing, reducing manual edits. No sharing or normal trash workflow. Users can lose app data. Verify intended use for encrypted replicas and lifecycle before shipping. |
| [Per-file access](https://developers.google.com/workspace/drive/api/guides/api-specific-auth) | Alternative `drive.file` for app-created or explicitly opened/selected files in visible Drive. Easier inspection and removal, more moves, duplicates and permission changes. Do not infer access to every descendant from folder selection. |

Use separate Android and macOS OAuth clients under one Google Cloud project, the same app identity and Google account. Android uses platform authorization. macOS uses a public iOS-type client (bundle id `com.ifyou.axonory`), the system browser, PKCE S256 and the reversed-client-id URL scheme. The earlier Desktop client is unused. No client secret, broad Drive scope or simultaneous request for both scopes. Verify granted scopes and stable account identity independently on each device. On 401 refresh once if possible. Revocation, invalid_grant or insufficient permissions suspend sync pending explicit consent and identity check. A 404 can hide inaccessible data. Revoking access for one Google Cloud project affects all of its OAuth clients, including both the Android and macOS clients ([OAuth 2.0 for Desktop Apps](https://developers.google.com/identity/protocols/oauth2/native-app)). It is never per device, and it does not clear a vault key already held on a device.

**Layout.** Use a flat set of ordinary binary files in the chosen space. Wrapped-key objects for an incarnation, one immutable encrypted envelope per change, separate immutable encrypted blobs for attachments, and optional encrypted AXB1 snapshots. Use opaque random names and IDs, no paths or plaintext hashes. Encrypted objects use `ax1.`. Stage 1 plaintext test objects use `ax1p.`. Envelopes reference verified blob IDs, sizes and digests inside encryption. Upload blobs before the referring envelope, fetch and verify before application. This avoids shared mutable manifests, reliance on Drive revision retention and resending large attachments on text edits. Orphans cost quota. Defer collection of envelopes and blobs. A secret change publishes a new wrapped-key generation and deletes the previous wrapped-key object only after the new one is confirmed. Selection follows [ADR 0009](adr/0009-simplified-sync-encryption.md): take the highest generation; fail closed if the entered secret cannot open that generation; freeze if that generation opens to more than one vault key.

[File names](https://developers.google.com/workspace/drive/api/reference/rest/v3/files) are non-unique. A search followed by create races. Persist a [pre-generated ID](https://developers.google.com/workspace/drive/api/reference/rest/v3/files/generateIds) in the correct space per upload where supported. On conflict or lost response read back and compare. Independent creators can still allocate different IDs. Inspect every candidate and deduplicate by authenticated logical ID.

**Discovery.** Obtain [getStartPageToken](https://developers.google.com/workspace/drive/api/reference/rest/v3/changes/getStartPageToken) before [files.list](https://developers.google.com/workspace/drive/api/reference/rest/v3/files/list), enumerate all pages in the chosen space, then drain [changes.list](https://developers.google.com/workspace/drive/api/reference/rest/v3/changes/list) from that token with the same space and removals included. Recheck inventory periodically for concurrent listing changes. Reject incompleteSearch. Restart rejected file pagination from scratch. File page tokens usually last hours. Change tokens are documented as non-expiring. Follow nextPageToken and accept newStartPageToken only at the end after application. A change describes current file state and removed can mean loss of access. Never consume a notification as a note operation.

Both list methods cap pageSize at 1,000 in this specification. Request bounded pages and explicit fields including continuations. Budget reads, creates, bytes and storage against [current quotas](https://developers.google.com/workspace/drive/api/guides/limits) per project and user. Cap concurrency. Retry network failures, 429, rate-limit 403 and transient 5xx with bounded exponential backoff and jitter, honoring Retry-After. Stop on storage exhaustion, policy denial or permanent errors.

**Two-client acceptance still required.** Test Android → macOS and back with separate grants on the same project, account and space, then a different account. Verify visibility, stable identity, scope denial and re-consent, app disconnect, reinstall and deleted app data. Exercise simultaneous first creation, duplicate uploads, interrupted blobs, pagination under concurrent edits, long offline catch-up and quota errors. Confirm generated ID retry behavior and effective project limits. Stage 1 runs a subset of this matrix on a test account.

## Conflict policy

### Stage 4 — keep both

Until Stage 6, a note that changed on both sides since the agreed base is a conflict. Keep both texts. The second becomes a conflict copy file. The UI shows a badge. Timestamps, arrival order and file mtime never pick a winner. Choosing an existing side is an explicit user action.

### Stage 6 — three-way merge

Three-way merge is later client work. Compare YAML properties individually and the body line by line. Preserve comments and unknown properties, treat broken frontmatter as text. Keep both sides until confirmed resolution. Conflict copies remain the fallback. The following targets assume an ordered server where they refer to arrival order. Unordered adapters, including Drive, must retain competing choices for explicit resolution until a merge rule is implemented. Drive has no arrival order that clients may treat as authority.

| Device A | Device B | Outcome |
| --- | --- | --- |
| Priority edit | Body edit | Both changes preserved |
| Different YAML properties | Different YAML properties | Both changes preserved |
| Tags added/removed | Tags added/removed | Union of additions/removals |
| Different body regions | Different body regions | Both changes preserved |
| Same property or line | Different value | Conflict: keep both; the second becomes a conflict copy |
| Rename / move | Body edit | New path + new body |
| Rename | Different rename | Keep both names as a conflict until the user chooses |
| New note | Different note at same path | Both kept; second gets a numeric suffix |
| Move to trash | Edit | Edit wins (note kept) with user notice |
| Permanent purge | Edit | Edit preserved as a new note with a new ID |
| External file deletion | — | Treated as missing file, not sync deletion, until user confirms |

Timestamps are never used to decide merge order or conflict winners.

### Why agreed-version comparison?

| Approach | Trade-off |
| --- | --- |
| Operation log | Misses external edits (e.g., Obsidian), grows indefinitely offline, can diverge from disk state |
| CRDT | Requires per-character history alongside plain Markdown; external edits still arrive as full files |
| Git / Syncthing / WebDAV | Unaware of note IDs or YAML properties; renames and property edits produce text conflicts or duplicate files |
| **Agreed-version comparison** | Builds directly on stable note IDs, revision tokens and hashes. Publication IDs make retries idempotent |

## Self-hosted option — Ktor, SQLite and Docker Compose

The server stores encrypted revisions and blobs. It never parses Markdown or merges. Here alone the adapter can use the existing Cursor (vault, epoch, sequence), ordered incremental GET and a guarded batch POST. Reject stale after values, pull and compare again. A restored server changes epoch. A lower head or different vault also invalidates resume. A self-hosted server may refuse a device token. Under ADR 0009 that still does not exclude a device that already holds the vault key. Per-device revocation remains a dropped MVP guarantee.

```
GET      /v1/vaults/{id}/changes?after=1204
POST     /v1/vaults/{id}/changes            { after, changes: [ { note, revision, parent, side, closes, content } ] }
GET      /v1/vaults/{id}/revisions/{revision}
PUT, GET /v1/vaults/{id}/blobs/{blobId}
```

## Encryption requirements before any real upload

Assume a curious or malicious storage operator and stolen OAuth tokens. TLS and OAuth control transport and access. Neither protects plaintext from storage. Use a reviewed protocol and audited platform-compatible libraries. No production cryptography is implemented here.

[ADR 0009](adr/0009-simplified-sync-encryption.md) is the proposed MVP model. Until that ADR is agreed and independently reviewed, no real user data is uploaded.

- Encrypt locally before upload, including Markdown, YAML, path, deletion kind, timestamps, attachments and private metadata. Use authenticated encryption. The AEAD construction and nonce rule are an open decision in ADR 0009: one long-lived AES-256-GCM key with random 96-bit nonces is not acceptable without a recorded mitigation. Bind format version, object kind, vault ID, incarnation and the kind-specific identifiers as associated data. For a wrapped-key object also bind the KDF parameters and salt. Reject mismatches without advancing.
- Generate a random 256-bit vault key locally. Wrap it with a key derived from the user secret. Store each wrap as an immutable Drive object with a generation and object ID. How a device holds the unwrapped key is an open decision in ADR 0009. The proposed macOS MVP default keeps the key in memory for the session and re-enters the secret. Data Protection Keychain storage waits on verified Developer ID signing and entitlements. The Android cache construction is also open: Keystore does not store the exportable vault key. Changing the secret publishes a new wrapped-key generation and deletes the old object only after the new one is confirmed. Changing the secret does not repair a secret leak; that needs a new incarnation with a new vault key and a new wrapping secret. Google account access alone cannot recover the vault key. Losing the secret and every in-memory or cached copy loses encrypted remote access.
- The MVP cannot revoke one device. Revoking access for one Google Cloud project affects all of its OAuth clients, including both the Android and macOS clients ([OAuth 2.0 for Desktop Apps](https://developers.google.com/identity/protocols/oauth2/native-app)). It is never per device. A device that already holds the vault key still holds it. If the device is still in hand, sign out of sync there and clear the local key. If the device is lost or untrusted, rotate both the vault key and the wrapping secret through a new incarnation and re-upload; every remaining device re-enters the new secret. Rotating only the vault key while keeping a leaked secret is insufficient. Data already copied by a compromised device or an attacker cannot be revoked; rotation protects only objects written after it. Object counts, sizes, timing and filename grouping remain observable. Storage can withhold new objects or serve an older authentic state. Keep independent backups. A Drive copy of an AXB1 snapshot is not one of those backups.

The kept guarantees, the consciously dropped guarantees, and the open KDF, secret-policy, AEAD, Android-cache and macOS-cache questions are listed in ADR 0009. They are not repeated here as if they were already decided.
