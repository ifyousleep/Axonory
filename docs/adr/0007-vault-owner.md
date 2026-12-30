# ADR 0007 — Exclusive ownership of a managed vault

## Decision

One existing serial Writer holds the right to use a managed vault. Each editor keeps its own selection, buffers, stores and Writer. A second window trying to open the same vault gets a refusal and can retry after release. It can open a different vault immediately. Two writable windows on one vault would need a common dispatcher and a policy for two buffers competing for the single draft slot. Neither is offered yet.

A worker-confined `VaultSession` in common Kotlin reserves **both** the canonical SBV3 UUID (also the namespace of local drafts) and the physical root. Matching either excludes another owner. A pair used as a single map key would incorrectly admit a clone or a replaced registry. The process registry uses atomic set replacement only for admission and release. No file I/O or command runs under a global mutex. The demo has no managed registry and is outside this decision.

## Route and lifetime

1. The window sends an intent through its stores and Desk. Writer checkpoints the native text and runs Leaving where appropriate. EditorWrites and the board use Document, Notes and NoteStore from the same WorkingVault. Ledger, Settlement and Revisions keep their existing responsibilities. Scans, discovery, thought drafts, export and recovery also run on this worker.
2. On the worker, identify a folder from the service index or a private vault from its UUID directory. Acquire both reservations before initialization or any operation that could settle the log. Reading the identity and preparing a private drafts directory can precede admission. An unsuccessful acquisition rolls back newly acquired keys. Creation rechecks emptiness after admission, before it assumes ownership of the contents.
3. Keep the old reservations while opening a candidate. Only this worker may reuse its UUID lock during a reconnect. The adapters still reject a reachable twin. On success the window installs the arrival and enqueues acceptance after the parting callbacks. This retires the old handle and releases keys no longer needed. On failure cancel the candidate and keep the original owner. The existing preference and permission updates remain separate from the registry transaction.
4. Leaving for the demo or removing the active vault releases ownership behind already submitted work. Closing queues a terminal barrier on the durable worker, independent of UI callback delivery. Old documents cannot publish, checkpoint or discard through retired RowFiles. Inspecting a private vault can settle an intent, so inspection and confirmed removal each need an active or temporary reservation. A prompt alone confers no rights.
5. Backup reads run one step at a time on this owner. Packaging uses only a detached snapshot. Restore reserves a new candidate and releases it after publication without switching the window. Future callers must also use this owner or acquire exclusive ownership after release. Raw WorkingVault construction is still available for isolated fixtures and staging. It is a worker-confined implementation detail in the apps. Do not retain a store for use on another queue. See [ADR 0006](0006-vault-backup.md) for staging and snapshot rules.

## Platform boundary

Android uses the canonical private path or SAF authority and document ID, independent of the granting tree URI. A serial dispatcher is allocated per editor. FileChannel.tryLock protects persistent, hashed keys in private no-backup storage. The process registry prevents opening a duplicate descriptor that could release process-scoped locks on close.

macOS uses the existing directory fingerprint (device, inode and birth time) and nonblocking flock on persistent files under Application Support. Each Writer already has its own serial dispatch queue. Closing descriptors releases locks, including on process death. Never unlink live lock files. No lock is written to Markdown, SBV3 or AXB1.

These advisory locks cover cooperating processes sharing the same application storage. They cannot coordinate other devices, profiles, unrelated installations, legacy builds, provider aliases with different IDs and registries, or malicious replacement of paths. They do not make platform preferences a transactional multi-process catalog. Android remains a single-process app. Concurrent changes to shared preferences or grants need separate coordination before supporting multiple simultaneous management UIs.

## Conflicts and recovery

Admission gives no authority over external editors. Keep the expected revision, note ID, draft comparison, file comparison immediately before publication and read-back checks. An external edit can become a revision or leave a conflict alongside the draft. A stale command cannot overwrite newer text. File providers still determine the strength of the final compare and publish operation.

Retry semantics belong to each command. For example, repeating delete on an already trashed ID succeeds without a second change. An unconfirmed save can be recognized by its draft and published bytes. After a stop, reopen under a new reservation and let Settlement resolve the intent. Preserve uncertainty when the bytes cannot be verified. No generic replay, exactly-once receipt or multi-file rollback is introduced. Text still only in a native buffer at process death has no new durability guarantee.
