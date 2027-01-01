# ADR 0008 — Markdown dates and recoverable saves

Accepted for the first release on 2027-01-01 and implemented in both apps.
This document and [ADR 0005 §4](0005-knowledge-contracts.md) describe the
contract. The design was written against main at `254abe1`, before the code.
Where the implementation is simpler, [As implemented](#as-implemented) says so
and has the last word.

## As implemented

- **The draft is the prepared record.** A save writes one `AXC1` draft that
  holds the base, the submitted input and the finished result with its
  revision, and then publishes that result. This takes no more writes than a
  save without dates. A refused draft stops the save before the file.
- **Commands and creations have no prepared record of their own.** They have no
  typed text that could be lost. The intent of the ledger already names the
  revision and the hash of their result, and settlement finishes it or takes it
  back. A command repeated by the user is a new edit with a new time. Capture
  keeps its stable ID and its unsent thought until the creation is confirmed.
  There are therefore no rowless preparations for a snapshot to wait for.
- **No phase and no intent in the codec.** A record with a result is prepared,
  one without is an editing checkpoint. Saving is the only intent that a record
  can have. Creating, editing and preserving are different functions.
- **Plain files carry no dates.** The demo and a folder opened without a vault
  keep editing checkpoints bound to source and path. Their saved text follows
  from the input alone.
- **Typing on in a source during a save.** Such a text still has the former
  date. It is known by when it was typed, never by the date in it:
  `EditorWrites` is told whether a text comes from during the write, and
  `Document.rebase` gives only that text the date of the save. When the result
  arrives, the window puts the date on the screen, also under letters that were
  typed meanwhile. From then on every date in the text is what the user wants,
  and a former one typed by hand is kept. If a save reaches the file but is not
  confirmed, the session itself knows that the editor still shows the former
  date, until a save is confirmed.
- **A draft of another revision is never published by a save.** Equal bytes are
  no proof, neither on opening nor on saving. The save answers with a conflict
  and keeps the draft, and the user chooses. The only exception is the
  completion of the same prepared save, known by its operation.
- **Limits.** A text that grows over 4 MiB with its dates is refused as too
  long and stays a draft. A file over 4 MiB cannot be edited.
- **Undo of triage** repeats the filing in a fixed order of properties and
  requires the same bytes.
- **Display.** `KnowledgeNote.created` and `updated` are derived from the
  properties. Android shows them at the end of the menu of a note and a task
  card. macOS shows them in the same menu of a card and in the properties of a
  note. A moment is shown in the local zone, a day and a local time as they were
  written. Values that are missing or not understood are left out there and stay
  readable in the source. Lists, sorting and forms have not changed.

## What a date means

`created` and `updated` are ordinary system properties of notes and tasks.
A saved Inbox thought already is a note. Capture at 09:00 followed by
triage at 10:15 can leave the same document ID with this header.

```yaml
---
type: task
title: 'Call the printer'
project: 'Book'
status: open
created: '2027-01-01T09:00:00Z'
updated: '2027-01-01T10:15:00Z'
---
```

- `created` records the first authored save. `updated` records the user edit
  that produced the saved content. Both carry the preparation time of the
  operation that actually committed. A failed operation changes neither
  field on disk. A draft can contain a proposed time.
- Use one injected KMP clock on the worker. Sample once per new operation
  that needs a timestamp. Truncate to seconds and write UTC as
  `YYYY-MM-DDTHH:MM:SSZ`. The two values on creation are identical.
  Keep real readings even within one second or after clock rollback.
  A date proves neither identity, revision order, completion nor causality.
- Read top-level exact keys using ADR 0005. Recognize valid calendar days,
  local times and instants with Z or numeric offset, plain or quoted.
  Validate calendar, time and offset ranges. Compare instants after offset
  conversion. Never assign a zone to a day or local time.
- Preserve the original YAML on ingestion. On an eligible edit insert a
  missing `updated` or replace a supported instant, including an imported
  offset instant. Keep the quote style and trailing comment. Leave an
  existing day, local time, empty value, unsupported precision, arbitrary
  text, list or mapping intact. A key classified as empty by a view still
  occupies its place. Do not silently erase Obsidian data. A nonstandard
  `created` never authorizes repair or prevents a safe `updated` patch.
- No migration or backfill. Never infer creation from modification, mtime,
  a path, a version, discovery, import or restore. Editing an undated
  Obsidian file at 11:00 can add just `updated: '2027-01-01T11:00:00Z'`.
  It may remain without `created` forever. Project descriptors, views,
  attachments and demo fixtures are outside automatic dating.

## Operations

| Event | Date rule |
| --- | --- |
| New blank or titled note, filed note, task or first Inbox capture | Set both once. Checkpointing an unsent thought writes no Markdown. Keep the capture ID across retries. |
| Inbox → note or task | Keep ID and creation value or absence. Set updated once with the type, title, status, project and priority patch. The optional move comes first. If only the move succeeds both dates stay as they were. |
| User edits body, task description, a link by hand, title, tags, project, priority or status including done and reopen | Set updated once on a real difference. A multi-field command is one change. A deliberate whitespace edit counts. |
| Whole-source save | Apply the same rule unless the user explicitly edited or removed either date or removed the header. In that case preserve the submitted edit exactly for this save. Never regenerate created. A later real edit may add a missing updated. |
| Same value, unchanged save, editor Undo back to base, typing, checkpoint, discard, preview, scan, cache rebuild | No automatic dates, clock read or Markdown publication. |
| Rename, move, technical relink or inverse relink | Preserve both dates even in the document whose links change. An interrupted plan retains the normal revisions of completed steps. |
| Obsidian import, vault copy, discovery, export, external edit, accept disk | Preserve supplied bytes, including missing or future dates. A visible folder may renew its row. Keep existing private-file, missing-file and draft conflict rules. |
| Save conflict copy | Preserve the rendered rescue text under a new ID. Keep the original until settlement. This is data recovery. |
| Trash, restore, replay, previous snapshot, AXB1 original or fork | Restore selected bytes verbatim. Later user edits follow the normal rule. Purge creates no Markdown. |
| Card Undo | The inverse status or priority command is another user edit against the resulting Version. Keep created and set updated to the inverse operation's time. |
| Undo triage | Restore the previous slot byte for byte, including missing fields. Attempt the old path second. If that move fails the thought is back in Inbox under its newer name. |

For the example above, immediate Undo triage returns both fields to 09:00.
Instead, marking the task done at 11:00 and undoing that action at 11:02
leaves it open with creation at 09:00 and update at 11:02.

## Responsibilities and write order

1. **Application.** Pass explicit intent (author, user edit, preserve) from
   the command. Route both `MarkdownStore` new notes and `FormStore` blank
   or heading creation through authoring. Keep raw create, `Transfer`,
   `createCopy`, `relink` and snapshot restoration byte-preserving.
   A link typed by the user and a link repaired by a rename plan have
   different intents even when the resulting text matches.
2. **Common Kotlin.** Keep raw `KnowledgeNote.properties`. Derive date
   readings without adding cache fields. Use a pure policy with an explicit
   instant and no platform formatting. In `core:data` first validate the
   request and compute its ordinary candidate against the checked base.
   Detect unchanged editor input before rendering or normalizing newlines.
   Skip identical structured values before patching. Compare the candidate
   with the base before automatic dates. A no-op cannot rotate a slot.
3. **YAML.** Extend `Header` with a narrow instant patch. Reparse after
   ordinary changes and verify that only the intended value changed.
   Preserve BOM, line endings, body, comments, unknown keys and order.
   For plain Markdown add a minimal header after the BOM using the file's
   newline convention. Keep the body editor in body mode even on this first
   insertion. Never wrap a suspected broken header in another header.
   Skip automation for ambiguous delimiters, duplicate or case-colliding
   keys, unreadable YAML or an unsafe patch. Keep structured refusals and
   allow raw repair. Detect explicit date edits from the original and
   submitted source spans before any generated change.
4. **Storage.** Preflight `MarkdownStore.accepts` including the full cost of
   insertion using a fixed-width placeholder before a triage move. Validate
   final UTF-8 bytes against the 4 MiB note limit before publication.
   Prepare exactly once. Feed the final bytes into the existing checked
   create or replacement. For an update, `Revisions.publish` saves the exact
   base in the alternate slot, logs the target row, conditionally replaces
   Markdown and commits the row. Use the prepared revision UUID and digest
   of the final bytes. Return the confirmed text to `written/describe`,
   the editor and indexes. A second metadata write would evict the Undo
   slot. Keep SBV3 and [exclusive vault ownership](0007-vault-owner.md).
5. **Undo checks.** Keep Version, free-path and no-draft guards. For
   `sameBesidesFields`, reproduce the permitted triage patch from the
   previous snapshot and the filed values, including the deterministic
   insertion or replacement using the stored instant. Require exact output
   equality before `takeBack`. For `ranked`, replay removal of the old
   priority with the observed update time and compare the entire result
   before restoring the original line and comment. Then date the inverse
   normally. Neither check reads the clock or drops arbitrary date keys.
   Test missing, protected and same-second values as well as altered
   comments, bodies, creation values and unrelated properties.

## One durable record for editing and prepared saves

Before the dates a completed write was recognized by rendering the draft
again. With automatic dates a new rendering can disagree with the bytes
already on disk. Store the result itself.

Use one current, versioned UTF-8 record for a document. An editing checkpoint
and a prepared save share the same codec. The following is its logical layout.

| Field | Invariant |
| --- | --- |
| Format | One magic/version, `AXC1`. A record with a prepared result is a save, one without is an editing checkpoint. |
| Binding | Managed document ID and path, expected revision UUID (absent for create). For plain source files use source identity and path instead. The owning private namespace supplies vault scope. Check it on every access. |
| Input | Exact original Markdown bytes (absent for create), editor mode (body, source, or no editor for commands), exact submitted editor buffer when present. Empty and absent differ. |
| Prepared result | Only in prepared phase. Operation UUID allocated once and exact final Markdown bytes including BOM, delimiters, quoting and line endings. Use this UUID as the managed target revision. |

The header is `AXC1 <managed or plain> <BODY or SOURCE>` and seven byte counts,
`-` for an absent field: ID or source, path, revision, base, input, operation,
result. Use fixed field order, explicit presence and decimal UTF-8 byte lengths in
a bounded ASCII header followed by raw UTF-8 slices. End with a fixed-width
SHA-256 checksum over the header and slices to detect accidental corruption
of a pending result even before its digest reaches the ledger. Verify on
read. No escaping or Base64.
Reject invalid combinations, unknown versions, oversized or overflowing
lengths, malformed UTF-8, truncation and trailing bytes before use. Bound
the whole record to 16 MiB including framing. Base and target each fit
4 MiB. Check the actual buffer and total independently. An oversized
unsaved buffer may still fit an editing checkpoint. If preparation fails,
retain the last draft and dirty buffer and surface the error.

Editing checkpoints contain no generated time. The submitted buffer uses
the existing document adapter's editable text, including any restored task
heading, in its actual mode. Never put final Markdown in the body buffer.
Keep the unsent thought as a separate domain draft until capture. Its stable
ID connects it to its creation. Preserve the thought until the creation is
confirmed.

### Writer, retry and recovery

- On the single Writer queue, resolve any existing preparation **before**
  `checkpoint(value)`, unchanged checks, new clock reads or allocating IDs.
  Serialize the transition from the exact expected checkpoint (or absence)
  to prepared with a conditional durable write. A failed transition stops
  publication. Never overwrite an unrelated draft. Use the existing private
  draft and spare handling. Reserve the new note ID before create and
  enumerate pending creations at startup even when no row exists yet.
- Settle the ledger intent first on restart. Recheck owner, ID, path,
  revision, checkpoint and actual bytes. Use this same decision in
  `WorkingDocument.save/advance`, `Revisions.update/finished/published`,
  create acknowledgement and `Recovery.open`. Never rerender a prepared
  result or infer success from a matching visible body alone.

| Settled state with the same preparation | Action |
| --- | --- |
| Expected row and exact base on disk, or reserved creation with no row and free path | Reopen editor input in its recorded mode or offer the pending command for retry. On retry publish the stored target once. A restart alone never commits unsaved text. |
| Target revision, matching row digest and exact target on disk | Already committed. Adopt the actual document, acknowledge and conditionally clear just this preparation. No publication, slot rotation or new clock read. |
| Any other combination, including same bytes under a different revision, occupied creation path, external replacement or missing expected file | Preserve both sides and report conflict or unresolved storage failure. Never replay over unknown bytes. A damaged record remains available for rescue. |

For an editing checkpoint without a target, open the exact buffer in its
recorded mode against its base. A changed base enters conflict. Equality
of an ordinary draft rendering with external bytes cannot prove publication.
For a path-only editor compare exact source identity, path and bytes against
base and target without assuming a ledger. Reuse the prepared target on
retry. Keep discard and conflict-copy protections for the last private copy.

For example, prepare at 10:15, lose confirmation and retry at 14:30 or
08:00. If settlement kept the old row, publish the 10:15 bytes on retry.
If it committed the target, return that same revision. A different request
must first settle the earlier outcome. If still unpublished, explicitly
supersede it by conditionally saving the newer input against the intact base.
Only the new operation gets a new time. A transient failure to remove a
confirmed checkpoint retries cleanup alone. After cleanup a delayed callback
can acknowledge the known target Version. A fresh request must pass the
normal expected-Version or creation-ID checks. Never resubmit a stale command
as a new operation.

Reopen both pending and confirmed editor saves in the recorded editor mode.
For a confirmed body save, hide any newly generated header. For source,
show the actual saved source and map selection through the patch. If typing
continued during the write, never replace newer input with the callback.
Carry forward only an unambiguous untouched generated span, preserve any
manual edit and checkpoint the newer buffer against the confirmed document
before retiring its predecessor. If reconciliation is ambiguous retain both
versions for resolution. Keep the Writer generation and vault guards on
Android and macOS. No UI thread performs storage work.

## AXB1, import and the first release

Keep the [ADR 0006](0006-vault-backup.md) AXB1 envelope, manifest, limits,
checksums, referenced previous slot, trash and optional private drafts.
Change the draft payload and its membership check together. This decision
replaces the pre-release document draft rules in ADR 0006 §§2 and 5 and
the corresponding [audit entry](../PRERELEASE_AUDIT.md).

- `VaultSnapshot` checkpoints the editor, settles the ledger and checks
  stability across both passes. Pending commands and rowless creations
  must be resolved or explicitly cancelled before snapshotting. Name the
  blocker and retain the input. Never silently omit a pending operation or
  invent a registered row. Excluding drafts grants no authority to adopt
  external bytes under a live draft.
- For an included document draft, `Backup.belongs` validates the codec,
  archive scope, note ID and path. Require either **expected revision and
  hash of exact base** or, only for prepared, **target revision and hash
  of exact final bytes** against the settled row. Keep the existing visible
  folder exception for external disk divergence with a bound draft. Restore
  that divergence as a conflict. Reject foreign, stale or malformed drafts,
  including identical text belonging to another ID. Never use a fresh render,
  the clock or a date-stripped comparison. A syntactically valid archive
  alone never authorizes replay.
- Restore ORIGINAL and FORK without stamping. The fork gets a new vault
  namespace. Note IDs, paths, revisions, Markdown and draft payloads remain
  intact. Revalidate under that owner before opening. With drafts excluded
  restore only the registered state. Verify before writing, as today.
- No released internal document draft format exists. Replace the old
  codecs together across KMP, both apps, recovery, transfer, fixtures and
  archive readers. Regenerate the shared ZIP fixture with the current codec
  and require both writers to reproduce it exactly. Do not retain parallel
  decoders or require the intermediate fixture to pass. Unsupported data
  must fail closed and remain untouched. Never treat it as an empty vault,
  a disposable cache or permission to delete a draft.
- Before replacing a development build with real data, use the producing
  build to settle pending saves, save or export unsent text and conflict
  copies, and verify an independent readable Markdown copy and a restore
  with the target build. Preserve the original vault, private drafts and
  archives until verified. A backup containing an obsolete private payload
  alone is insufficient. Block an unsafe transition and offer recovery
  with the producing build. This is a rollout check, not a runtime migration.
- Keep Obsidian Markdown, aliases, existing priority spellings, unknown
  YAML, attachments and external names independent of private formats.
  Preserve the active Mac `LocalVault.privateDraft` import path. Validate
  the source document and private checkpoint before rebinding to the new
  row. For a path-only source use its actual source identity and exact base
  instead of inventing a registry revision. Import a verified unsaved buffer
  as an editing checkpoint in the same mode, resolve published results first
  and refuse mismatches without touching the source. Never execute a source
  vault's pending write in a destination vault.

## Future sync

[Sync](../SYNC_DESIGN.md) carries exact committed blobs, including dates.
Keep private drafts and prepared records local. Block transfer while an
edit or unresolved save is pending. Pull, retry and replay preserve bytes.
Use agreed history, parents, immutable heads and digests for comparison.
Even a date-only divergence remains a byte difference. Never select by clock,
mtime or arrival. Keep both sides on conflict. Choosing an existing side
preserves its dates. An explicitly authored merge is a new edit. Keep
agreed creation data, resolve conflicting creation values explicitly and
leave unknown creation unknown.

## Acceptance checks before enabling writes

| Suite | Cases and assertions |
| --- | --- |
| Common policy and YAML | Fixed and reversing clocks, same-second edits, days, offsets, invalid dates, lists, empty keys, mixed case, BOM, CRLF, missing final newline and malformed headers. Compare whole files. Undated import stays identical until an edit adds only updated. Verify manual date deletion and protected Obsidian values. |
| StoreContract and workflow | Both creation paths, capture retry, triage with and without move, move-only failure, exact unfile, occupied old path, stale Undo and priority comment restoration. Test insertion and replacement. Manual link edit advances updated. Technical relink, partial plan and inverse preserve both dates. Compare ID, Version, slot, digest and fresh scan. |
| WriterContract on both apps | Body, task description and source with a first header, concurrent typing, vault switch, external replacement and checkpoint refusal. Interrupt after preparation, slot, intent, file write, registry commit and cleanup. Retry in-process and after restart with an advancing, reversing or throwing clock. Assert exact prepared bytes, original mode, one target revision, no second rotation and no lost buffer. Repeat for create and command saves. |
| Recovery and codec | Empty versus absent, emoji byte lengths, malformed framing, unknown versions, spare draft, lost acknowledgement, same content under another revision, missing file and cancellation. Check 4 MiB note and 16 MiB record boundaries and one byte over. Failure must preserve recoverable data. |
| ArchiveInteropTest, BackupContract and Mac window tests | Round-trip both directions, ORIGINAL and FORK, drafts included and excluded. Cover editing, prepared before and after commit, external conflict, trash, previous slot, pending creation and unsent thought. Reject swapped IDs, wrong hashes, truncated records and stale revisions. Verify private source import and untouched Obsidian fixtures. |
| Future sync comparison | Skewed clocks, date-only divergence, repeated pull, competing heads and explicit merge. No echo revision or automatic winner. |

Sorting by these dates, bulk migration and sync transport are outside this
decision.
