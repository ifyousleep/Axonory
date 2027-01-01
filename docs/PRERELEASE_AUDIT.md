# Pre-release compatibility audit

Base `e7df558`. The table groups related readers, writers and tests into eight removals and eight retained contracts. [ADR 0006](adr/0006-vault-backup.md) governs published formats. No cleanup job visits user directories.

**Later status (2027-01-01):** PR 58 adds explicitly incomplete AXB1 archives without changing complete archives; older development readers may reject the new omission entries. PR 59 replaces derived search caches with rebuildable SBS3 shards. PR 60 and PR 61 attempt to sweep only app-private stale stage files on supported vault open/disconnect, under reservation. Both apps now write Markdown dates and use AXC1 for document drafts and prepared saves. Before upgrading, use the producing build to settle or export every pending or conflicting edit and verify recovery. The new reader rejects any archive containing an SB1 or SB2 draft, even with a complete manifest. See [ADR 0008](adr/0008-markdown-dates.md).

| Decision | Area | Evidence and regression coverage |
| --- | --- | --- |
| Remove | Android hub snapshot translation | `WindowSnapshot.toDto` writes shared routes. The hub belongs to `VaultRouter`. Unknown nested routes discard the whole snapshot. `WindowSnapshotTest` round-trips the current chain, selection and edits. |
| Remove | Short router list | The saver writes owner, hub, search session and stack before pages. `VaultRouterTest` covers malformed lists, restored pages, search origin and vault changes. |
| Remove | SharedPreferences transfer | `DataStoreVaultPreferences` writes only the no-backup DataStore. Tests cover empty selection, termination, reload and failed writes. |
| Remove | Demo sidecar moves on Android and Mac | Both editors persist in private directories. `StorageTest` and the Swift file contract check adjacent files remain untouched and private drafts reopen. |
| Remove | Android SAF path checkpoint lookup | `Tree` is used only by import and export. Only Demo subclasses plain Storage in the app. Working folder drafts use vault and note IDs. No current writer uses the tree URI as draft identity. |
| Remove | Mac window decoder default | `Place.store` always writes source. Synthesized Codable and optional load discard invalid preferences. ClosingScenario checks round-trip and refusal. |
| Remove | Drive single-batch inventory and inline checkpoint | Repository-wide callers of Drive batch reads were tests. They now exercise scan steps, staged batches and confirmed catalogs. No app depends on Drive. |
| Remove | Drive pending recovery candidate and digest map | Durable staging already retains payloads and digests. Acknowledgement checks independent applied history before committing. DriveReviewRegressionTest covers restart, missing objects, collisions and stale confirmation. |
| Keep | Private source drafts | Mac `LocalVault.persist` and `privateDraft` use the same shelf. The Swift file contract imports an unsaved edit without changing the source. WorkingTest checks conflict refusal. |
| Keep | Obsidian and external names | ADR 0005, Knowledge priorities (words and P1–P3), ProjectList groups without descriptions, and Names read existing Markdown/YAML. Creation rules remain stricter. |
| Keep | Vault and backup formats | SBV3, AXB1 ORIGINAL/FORK, revisions, attachments, aliases and trash retain their validation and refusal tests. |
| Keep | Drafts and caches | AXC1 represents document drafts in both editor modes and prepared saves, SBT1 the unsent thought. SB1 and SB2 of development builds were never released and are refused. Unknown drafts fail closed. SBK5 and SBS3 caches can be rebuilt. |
| Keep | Access and platform behavior | SAF grants and Android 9 rename, OS checks, Mac confinement, byte-exact names and Swift interop support current platforms. |
| Keep | Write and crash safety | Single writer, atomic staging, journal settlement and PendingRestore marker rejection protect current writes. |
| Keep | Provider contracts | Device and Pairing call SyncTransport.read through Hostile in the isolated E2EE experiment. SyncPublisher shares allocation and publication with resumable providers. SyncProvider models decoded revisions in tests. |
| Keep | Drive publication and security | Exact-name lookup still bounds copies, bytes and pages. Physical IDs, binding, RESET, freeze, idempotent retry and verified full rescan remain required. The ax1 file prefix, Google API version and proposed server paths are independent of checkpoint version. E2EE is unchanged. |
