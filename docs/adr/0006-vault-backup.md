# ADR 0006 — Vault format after the release, backup and restoration

Accepted on 2026-12-29. Checksums of ZIP, empty targets and the link of a draft to its note were made strict on 2026-12-30.

## Context

Markdown files with YAML properties are the only source of truth for what a person has written. The identity of a vault and its notes, revisions, previous versions and the trash are not in these files. They are lost when only the Markdown is copied, and **Save copy to folder** does exactly that: `Transfer.exportTo` writes the live notes and attachments, and nothing else.

This record says what a vault consists of, how its format may change after the first release, what a backup holds and how it becomes a vault again. Android and macOS use the common reader, writer and restore logic. On 2027-01-01 AXB1 gained an explicit omission list before first release. Complete archives and SBV3 retain their byte format.

## 1. What a vault consists of

The audit covers `Registry`, `Ledger`, `Settlement`, `RowFiles`, `WorkingVault`, `Transfer`, `Revisions`, `Trash`, the drafts and the file adapters of both platforms.

| State | Where | Class | In a backup |
| --- | --- | --- | --- |
| Texts of notes, attachments | A folder: under their own names. A private vault: `<id>.md`, `<id>.bin` | Authoritative | Yes, byte by byte |
| Vault ID, note IDs, paths, revisions, folders, marks of erased notes (`gone`) | `index` and `log` | Authoritative | Yes, as one settled text |
| Notes in the trash | `<id>.trash`, private `<id>.md` | Authoritative | Yes |
| The previous version that a row names | `<id>.0` or `<id>.1` | Authoritative | Yes |
| The other slot of the two | The same names | Left over, nothing refers to it | No |
| Drafts of notes, the unsent thought | `<id>.draft`, `thought.draft`, always private to the device | The only copy of a text that is not saved | Yes, unless the user leaves them out (section 5) |
| A discard that has not finished | `<id>.spare.draft` | Read as the draft | As that draft |
| An intent in the log | `log` | A step that has not ended | Never. The step is settled first |
| Descriptions and the full-text index | `notes.cache`, `search.cache*` | Derived, device only | No. They are made again |
| Unfinished stages, `log.next` | Beside the target | Left over | No |
| Files that the registry does not know | A folder | Belong to other programs | No (section 7) |
| The name of a private vault, links to folders, bookmarks and permissions, appearance | DataStore, `UserDefaults` | Private to the device | No |

There is no second registry. A backup holds the rows in the format of `index`, and a restoration hands them to `Ledger.create`, which has written every new registry so far.

Two properties of `SBV3` matter for a backup:

- `index` alone may be old. Only `index` and `log` together say what a vault is, and an intent may wait between them. Copying the two files while the app is running is not a backup.
- A row has the hash of its text, but not that of its previous version. The hash of an attachment is taken from its Base64, and an attachment that was edited in a folder keeps the old one. So a backup needs checksums of its own.

## 2. Compatibility after the release

- Window state and demo sidecars from development builds have no migration. Listing a demo never moves adjacent files. Plain-file imports can recover a private checkpoint written by the current editor for the same source and path. A damaged or conflicting checkpoint blocks the import.
- `SBV3` is the first published format. `SBV1` and `SBV2` were never released and get no migration.
- `AXC1` is the first published format of a document draft. `SB1` and `SB2` of development builds were never released. They are refused and stay untouched, also in an archive. Before such a build is replaced, save or export its unsent text with that build.
- The formats of the registry (`SBV`), of a backup (`AXB`), of drafts (`AXC1`, `SBT1`) and of the caches (`SBS3` and others) have versions of their own. A cache with another version is thrown away. All others are refused and stay untouched.
- A reader accepts the versions that it knows and never guesses. Any change that an older app would misread, an additional column included, needs a new version.
- A later app reads every version that was ever released. It writes the new version only after the whole vault has been read and a backup of it exists, and it does so through the owner of the writes. A step back to an older app is a restoration of that backup.
- `AXB1` holds an `SBV3` registry. A backup with another registry is refused with `UNKNOWN_VERSION` until a reader for it exists, also when the version of the backup itself is known.

## 3. The backup

A backup is one ordinary ZIP file. Every system can open it, so the notes can be taken out without Axonory.

| Name | Contents |
| --- | --- |
| `axonory-backup.txt` | The manifest, always the first file |
| `registry` | All rows as `index` of `SBV3` holds them: digest, title with the kind and ID of the vault, rows |
| `notes/<path>` | Live notes and attachments |
| `service/<id>.trash` | The text of a note in the trash |
| `service/<id>.0`, `service/<id>.1` | The previous version that the row names |
| `drafts/<id>.draft`, `drafts/thought.draft` | Drafts as they lie on the device |

The manifest is UTF-8 with `\n` and tabs, and without a line end after the last line:

```
AXB1
<SHA-256 of everything below this line>
drafts
<SHA-256>	<size in bytes>	<name>
…
```

- The first line is the version. It comes first in every future version, too, so an older app can say that a backup is newer before it looks at anything else.
- The third line is `drafts` or `no drafts`. A backup that has left drafts out says so.
- The kind and the ID of the vault are only in `registry`. They are not repeated.

### Explicitly incomplete archives

Only an incomplete backup inserts one or more lines of the form `incomplete<TAB><archive name>` immediately after the draft policy and before the first digest record. The manifest digest covers the policy, omissions and file records together. The writer requests an `Axonory-incomplete-<uuid>.zip` name. The manifest remains authoritative even if a provider or the user renames the ZIP.

For review and reporting, KMP pairs each canonical archive name with the registry path and its role (note, attachment, previous version or trash). Android and macOS localize the role. A deleted note and its previous version may share a display path. Consent, order and checksums still refer to the exact archive names. Display labels never enter AXB1.

Both capture passes must observe absence, with the same settled registry. A failed read or listing, malformed data, oversized file or failed checksum cannot authorize an omission. A listed draft that disappears stops capture. Draft inclusion remains a separate choice. Included drafts are checked against the registered note even when its Markdown is absent. The snapshot reports all missing paths and withholds the frozen copy until the user explicitly accepts that exact list. The user can instead return to the vault, open the affected entry or put the file back and retry. Cancellation discards private scratch data.

The reader derives all required note, attachment, trash and previous-version names from SBV3. Their difference from the actual payload names must equal the declared omissions exactly. Duplicate, unknown, present, registry and draft omissions fail. A missing ZIP entry promised by a digest record always fails. The digest detects damage, not deliberate rewriting by someone who can recompute it.

Both ORIGINAL and FORK require separate consent to restore an incomplete archive. Restoration rechecks the manifest and registry before writing, copies available payloads and creates the full registry last. Missing files stay absent. No placeholder, tombstone or deletion is inferred. Counts describe registered rows. The omission report accompanies the result. The prerelease reader before PR 58 expects a three-column digest entry where the incomplete variant has a two-column omission entry, so it may report a valid incomplete archive as `DAMAGED`. Use a reader supporting the incomplete variant. PR 58 left complete archives byte-identical. The switch to AXC1 leaves SBV3 and the AXB1 container unchanged. The reader rejects the entire archive if it contains an SB1 or SB2 draft, even when complete. Consent to omissions cannot override draft validation. A private scan reports absent notes alongside the remaining board, while unexpected private edits and read failures still fail. The files list retains the entry to open its draft or resolve the discrepancy.

The ZIP has one strict shape: files are stored without compression, one directly behind the other in the order of the list at the end. Names are UTF-8 (flag `0x0800`). There are no comments, extra fields, folders, links, data descriptors, ZIP64 or bytes between the files. The version needed is 2.0, and the time is always the first that ZIP knows. The checksums of ZIP (CRC-32) have to be right as well: the SHA-256 in the manifest is the stronger one, but other programs know only the CRC and refuse a file when it is wrong. A backup that was unpacked and packed again is therefore refused. This is the price for a format in which nothing can overlap, unfold into gigabytes or be seen by one program and not by another.

**Limits of `AXB1`:** 4 GiB and 65,534 files in a backup, 4 MiB for a note, an attachment and a previous version, 16 MiB for the registry, the manifest and a draft. The sizes of files are the limits that the storage ports have for writing. With a previous version for every note about 32,000 notes fit, which is less than the 80,000 of a registry. More needs ZIP64 and is a new version of the format.

## 4. Check and restoration

`Backup.check(source)` reads everything and writes nothing. The source offers its size and `read(offset, count)`. The steps:

1. The version.
2. The list of the archive: limits, kinds of files, names, twins, places. No contents have been read so far except the first bytes of the manifest.
3. The manifest against the list: a missing and an additional file are both refused.
4. The registry, with the rules of `Ledger` and those for new names. The names of the files that may be there are worked out from its rows. So a name in the archive is only ever compared and never used as a path, and there is no place for a cache, a setting or a key.
5. All contents, one after another: the CRC-32 of ZIP, the SHA-256 of the manifest, UTF-8, the hash of the row, the form of a draft and its link to its note (section 5).

| Issue | Meaning |
| --- | --- |
| `NOT_A_BACKUP`, `UNKNOWN_VERSION` | Another file, or a later version of the backup or of the registry in it |
| `UNREADABLE` | The storage gave no bytes or too few |
| `DAMAGED`, `CHECKSUM` | Cut or changed. The second one names the file whose CRC-32 or SHA-256 is wrong |
| `LIMIT` | Larger than section 3 allows |
| `BAD_NAME` | `..`, an absolute path, a backslash, a control character. For a folder also what `FolderNames` refuses, `.axonory` included |
| `COLLISION` | Two names that are equal after NFC and in lower case. This applies to private vaults, too, because a backup may be unpacked anywhere |
| `LINK`, `UNEXPECTED`, `MISSING` | A symbolic link, any other special or unexplained file, a file that is not there |
| `INCONSISTENT` | Whole files that do not belong together |

`backup.restore(target, how)` then fills new files behind the port `WorkingFiles`:

- The platform makes them: a new directory for a private vault, a new folder with an empty `.axonory` for a visible one, and new private files for the drafts. No `WorkingVault` may be opened on them before the restoration has ended.
- The target has to be empty, not only free of the names in the backup. The port `StagingFiles` lists everything that is there: hidden files, links, folders, caches. For a visible vault these are the folder, the contents of `.axonory` and the private files on the device. Only the directory `.axonory` itself may exist. One name, a listing that fails or a storage without this port gives `NOT_EMPTY`, and nothing is written.
- The target belongs to the restoration until its end. The list is read once at the beginning, so it cannot stop another program from adding a file later. Every file is still written with `put(name, null, …)`, which never replaces one.
- Every file is read and compared again before it is written, because the backup may have changed since the check. Every write is compared by the adapter.
- The registry comes last. A stop at any point leaves files without a registry, which no app opens. Only when the last confirmation is lost can the registry be there, and then every promised file is present. The caller removes the target in both cases and starts again. The backup is never changed.
- A private vault is restored into private files and a folder into a folder. To change the kind, open the restored vault and copy it, as today. That copy has no previous versions and no drafts.

At most one file is in memory. The ports take a file as one text, so an attachment cannot be written in pieces. This is why the limit of 4 MiB exists.

### The same vault or a fork

The target has its ID before the restoration, and the caller says what it expects. If the two do not agree, nothing is written (`WRONG_IDENTITY`).

- `ORIGINAL`: the ID of the backup. This is the lost vault again. Drafts belong to a vault ID on a device, so two connected folders with one ID would share them. Both apps already refuse to connect a second one. Both check before restoration. Drafts of a folder that was removed from the list wait on the device under the same ID and stop a restoration with `NOT_EMPTY`. The user has to decide about them.
- `FORK`: any other ID. The notes keep their IDs and revisions, as in a copy of a private vault to a folder, and also their previous versions, drafts and the trash. The vault is another one for drafts and for a future server.

Synchronization (see [SYNC_DESIGN](../SYNC_DESIGN.md)) will meet an `ORIGINAL` that is older than what the server knows. A backup carries no cursor, so such a vault starts with a full reconciliation. It must not take a lower state for a deletion.

## 5. Private data

- **Keys, tokens and passwords** have no name in the format, and unknown names are refused. A future sync keeps them in private storage outside the vault. A backup is not encrypted: it is as private as the notes in it. The app cannot know what a person has written into a note.
- **Android includes drafts by default. macOS requires explicit opt-in for each archive.** A draft is the only copy of a text that was typed and not saved. A draft also holds the text that it was made from. Drafts otherwise never leave the device, so the UI has to name their number and let the user choose whether to include them.
- **A draft has to belong to its note.** Its name alone proves nothing: the draft of another note under this name would come up as a conflict of a note that it has nothing to do with. A draft names its note, path and revision, and holds the text that it was made from ([ADR 0008](0008-markdown-dates.md)). The note and the path have to be those of the row, and one of two things has to be true, otherwise the backup is refused with `INCONSISTENT` and the name of the draft:
  1. The draft waits for the registered revision and was made from the registered text. A file that was edited outside beside such a draft is accepted, and the user sees the conflict that was there before.
  2. The draft is a save whose revision and result are the registered ones. It has been published and stopped before the draft was removed.

  So a draft from an older revision is refused, too. This has a price. When a folder note changes outside while it is open, its row can move on, and the draft of that conflict keeps the former text. The conflict has to be settled before the backup, or drafts are left out. Someone who builds a backup on purpose can make any draft fit: this rule finds mistakes, it is no signature. The unsent thought has no row and is only checked for its form.
- **Not in any backup:** text typed after the last checkpoint of the editor, undo, the cursor, open windows, and files that were never registered. The name of a private vault is a setting of the app. The user chooses one again.

## 6. What the tests show

The contract `BackupContract` in `:core:contract` restores a vault whose registry is written out by hand and opens it without caches or settings: IDs, revisions, bytes (BOM, CRLF, unknown YAML), links, an attachment, the trash, the previous version, a draft and the unsent thought. It is a common test in memory, for the JVM and Kotlin/Native, and runs on the Android and macOS adapters for private files and folders. It also puts a foreign file and a cache into a target and expects a refusal. `BackupTest` adds a vault that was made with real commands, one changed bit in every byte, a cut at every length, a stop before every write, and the negative cases of section 4. `FolderFilesTest` stops the Android folder adapter before every change of the disk. `PrivateFilesTest` changes every bit of a small backup: whatever the check accepts is read to the end with `java.util.zip`, checksums included.

`macosApp/Tests/Files/main.swift` runs the contract on the Swift adapters. It needs Apple Silicon and runs in the `mac` job of CI.

Independent acceptance of PR 58 (`b43bee8`, 2027-01-01) used a separate synthetic checkout: native macOS file contract and 22 window scenarios, plus Android API 36 arm64 emulator instrumentation and a Robolectric UI test at 200% font scale. Confirmed separate omission consent, ORIGINAL and FORK, surviving payloads and recoverable draft, absence of missing files, unchanged source file hashes and refusal of a truncated ZIP or damaged draft. This was not a manual TalkBack/VoiceOver or physical-phone test.

## 7. Backups of an open vault

Each app checkpoints the editor with the existing Writer. Only the active VaultSession may start a snapshot. Each advance runs on the same worker and yields after one input. Ledger settles pending work. Two passes compare the SHA-256 of every included payload, including attachments and previous versions. A fresh ledger checks the rows again. A changed input restarts the entire capture, at most three attempts in all. A stable external Markdown edit without a draft becomes a revision in the archive only. Capture never commits those rows to the source. The Writer checks again for a draft before freezing the revision, even when drafts are excluded. The normal check decides whether a draft and an external edit belong together. This detects changes between observations. There is no filesystem snapshot or lock on unrelated editors.

FrozenBackup holds offsets into private scratch storage and has no access to the vault. On another dispatcher it writes a new stored ZIP and calls Backup.check. Android unlinks the scratch files on opening them. Publication uses a newly created document in a primary-storage tree, compares the bytes read back, then requests a new UUID-based name. The provider can leave a .partial file after a stop. A failed stage comparison reports the actual temporary name. After rename Android opens the returned URI and compares the entire published document, including its length, before reporting success. A backup can always be checked again without importing it into an existing vault.

Restoration checks a private copy of the input. The original is opened only for reading. The platform reserves the new identity and physical root, checks the catalog and private drafts, and estimates space for the data, registry and allocation overhead. Free space can change. A refused write stops the operation. The active vault stays selected.

Private staging lives outside Working and moves into it only after the registry is complete. On primary SAF storage a new child gets its registry last, without renaming the directory. Drafts remain private. A private marker records the exact child before the index write. If publication stops after that write, open that child to finish connecting its drafts. An incomplete child without a registry cannot be connected. Inspect it before manual removal, since another app could have added files. Startup reclaims unmarked private stages under reservation. When retrying ORIGINAL under the same parent, the app reclaims only its private stage if neither an index nor a recoverable index stage exists. A complete or uncertain index blocks reuse of the ID. A fork remains possible.

### macOS publication and recovery

The File menu and sidebar share VaultCommands. BackupStore drives a sheet. The Writer checkpoints native input before counting drafts and advances the snapshot one step per queue turn. Swift adapters already read previous versions as strict UTF-8. Archive implements BackupBuffer with an unlinked file and 64-bit seeks. Packaging and input checks run off the Writer. NSOpenPanel grants access to a parent so the app can create both a temporary file and a new ZIP in the same directory. It syncs the file, compares every byte, publishes with RENAME_EXCL and verifies the published inode and length. A volume without exclusive rename cannot publish.

Restore checks a private copy before asking for a parent. The existing session reserves the new identity and directory fingerprint, which survives the exclusive rename. Private vaults move into Working only when complete. Folder vaults are built in a hidden sibling. Their drafts are staged privately and installed under the reserved UUID before the folder becomes visible. The app records the destination before these moves. A successful folder restore requires a security-scoped bookmark that resolves to the same directory, grants access and survives catalog read-back. The window keeps its original owner and selection.

Cancellation before publication removes the current stages. A process kill can leave a hidden .partial file or .restore- directory in the chosen parent. Inspect these before manual removal. Startup reclaims unlocked private stages only.

Before installing drafts, macOS records both paths, the physical staging root and a stamp of the private directory and its entries. At startup and again after the user picks a parent, the Writer reserves the ID and root. If the original hidden stage is still there, the final path is demonstrably absent, and the draft directory still matches, the Writer moves those drafts back out of the ID namespace and clears the marker. This lets ORIGINAL retry from the archive after a process kill between the two renames. A missing stage, changed drafts, an unavailable volume or a legacy path-only marker cannot authorize deletion. The user-selected parent is never swept.

A complete folder survives a failure to save its bookmark. Use **Open Vault…** to reconnect that folder and its drafts. If the recorded destination is missing, check the volume and hidden staging folder before retrying. An uncertain identity stays occupied. No transaction spans two volumes and the preferences database.

ArchiveInteropTest and the Mac window test share [a synthetic AXB1](../../fixtures/backup/roundtrip.zip). Both live writers must reproduce it byte for byte. Android restores it through BackupContract. The Mac test kills a child process after draft installation, checks both startup recovery and direct ORIGINAL retry, renames the restored folder, opens it in a fresh process, and tests inclusion and exclusion of drafts. The standard tests use a synthetic Android document provider and a Mac test home outside App Sandbox. For sandbox acceptance, sign a separate test bundle with App Sandbox, user-selected read/write and app-scoped bookmark entitlements. Restore the fixture, rename the folder, exit completely and reopen by catalog ID. Repeat with process exit just after publication and before bookmark creation. The next launch should offer reconnection, and the recovered vault should retain its draft. The local ad hoc probe exercised both paths in its own container. External picker grants and physical SAF providers still need device acceptance.

**Remaining limits:**

- **Attachments over 4 MiB** cannot be restored: `WorkingFiles.put` takes one Base64 text, and the adapters refuse more. A folder may hold such a file, because other programs can enlarge a registered attachment. A backup of such a vault has to be refused by name until the ports can stream. This is a change of the storage contract and of the hash in the row ([ADR 0005](0005-knowledge-contracts.md), section 7), so it is not worked around here.
- **A conflict whose draft is older than its row** (section 5) stops a backup with drafts. The UI has to name the note and offer to settle the conflict.
- **Files that the registry does not know** in a folder, such as pictures added with Obsidian and its settings, are not in a backup. The UI has to say this and offer to register Markdown files first (`Discovery`).
- **The owner of a private vault with twins** (`é.md` in two spellings) from an early version has to rename one of them before a backup.

## Alternatives

- **A copy of the folder with `.axonory`**: has no drafts, may catch the log between two steps, and a part that was not copied is noticed late. It remains a good second copy while the app is closed.
- **A container of our own**: a simpler reader without the limits of ZIP, but useless without the app. A backup is most needed when the app is of no help.
- **Any ZIP, with a library of the platform**: two readers with different ideas about broken archives, and compression to defend against.
- **Rows in the manifest**: a second format of the registry that would have to follow every change of the first.
