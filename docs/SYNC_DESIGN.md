# Self-Hosted Sync Design

> **Status:** Design document with a tested, internal KMP comparison model in [Reconciliation.kt](../core/application/src/commonMain/kotlin/com/ifyou/axonory/sync/Reconciliation.kt). No network client, server, background sync or storage migration is active.

The caller must validate the server cursor before comparing revisions. A changed epoch, different vault or lower sequence requires full reconciliation. Normalize remote addresses to the local vault identity first. Read snapshots on the writer queue and recheck versions before any future write. An unexpectedly missing local file or an unsaved draft blocks automatic action. An explicit tombstone participates in comparison like any other revision. A merge decision requests conflict handling and never authorizes an overwrite.

## Summary

Axonory's planned synchronization engine lets users run a lightweight self-hosted server (Ktor + SQLite in Docker Compose) with **end-to-end encryption from day one**.

- Devices track the last **agreed version** per note rather than maintaining an ever-growing operation log.
- The server stores ordered revisions and encrypted blobs — it never parses Markdown or merges edits.
- Merges happen on the client in the shared KMP core; unmergeable conflicts preserve **both versions** in one note card as selectable conflict sides.
- Attachments sync separately after notes via chunked blob transfers.

## Why Agreed-Version Comparison?

| Approach | Trade-off |
| --- | --- |
| Operation log | Misses external edits (e.g., Obsidian), grows indefinitely offline, can diverge from disk state |
| CRDT | Requires per-character history alongside plain Markdown; external edits still arrive as full files |
| Git / Syncthing / WebDAV | Unaware of note IDs or YAML properties; renames and property edits produce text conflicts or duplicate files |
| **Agreed-version comparison** | Builds directly on stable note IDs, monotonic revisions, and hashes; retries after drops are naturally idempotent |

## Proposed On-Disk Format (`SBV4`)

The active registry format is still `SBV3`. The following describes the planned migration, not an available feature.

Registry rows would extend the existing `index` and `log` files with two fields (the planned migration would upgrade existing `SBV3` vaults on first write):

- **`agreed`:** `-` (not on server yet), `=` (server matches current row), or the revision/kind/hash/path tuple last agreed with the server.
- **`sent`:** revision currently in flight to the server, or `-`.

Conflict side revisions are stored in `.axonory/<id>.<revision>.side` so users can inspect and resolve them offline. Registry state also records the server vault ID, epoch (changed if server is restored from backup), and last applied change sequence number.

Server URL, encryption keys, and device tokens are stored strictly in app-private storage, never inside the vault folder.

## Sync Protocol

1. **Pull:** Fetch ordered changes after the local sequence number (`GET /v1/vaults/{id}/changes?after=...`) and apply them. Advance the local cursor only after note files are safely committed.
2. **Merge:** When a note changed both locally and remotely, fetch the agreed ancestor revision and perform a structured three-way merge (YAML properties individually, body line-by-line). Preserve unknown properties and comments. Broken frontmatter merges as plain text.
3. **Push:** Mark outgoing revisions as `sent` in the registry, then upload a batch (`POST /v1/vaults/{id}/changes`) guarded by the expected server cursor (`after`). If the server has newer changes, repeat from step 1.

All sync operations run through the same `Writer` queue and `WorkingVault` registry as local edits. Notes with unsaved editor drafts wait until the draft is saved or discarded.

### Conflict Resolution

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

## Server API (Planned)

```
GET      /v1/vaults/{id}/changes?after=1204
POST     /v1/vaults/{id}/changes            { after, changes: [ { note, revision, parent, side, closes, content } ] }
GET      /v1/vaults/{id}/revisions/{revision}
PUT, GET /v1/vaults/{id}/blobs/{blobId}
```

If the server's epoch changes or its sequence number drops below the client's known value, the client deletes nothing and performs a full reconciliation.

## End-to-End Encryption

- Each vault generates a random root key on the first device; the key never leaves user devices.
- Path, kind, timestamp, and content are encrypted client-side using **AES-256-GCM**, binding note ID, revision, and parent as associated data so the server cannot swap revisions across notes.
- Additional devices pair via QR code or recovery code.
- Revoking a device invalidates its server token.

## Prerequisites in Core

1. Introduce `SBV4` with `SBV3` migration and an explicit `gone` marker for accepted external deletions.
2. Extend frontmatter patching to replace arbitrary properties by exact source span.
3. Implement three-way merge as a pure function with full matrix tests.
4. Build an in-memory sync server and randomized multi-device simulation tests before adding Ktor, SQLite, Docker Compose, and encryption.
