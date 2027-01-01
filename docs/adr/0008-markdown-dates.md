# ADR 0008 — Creation and edit times in Markdown

Proposed on 2027-01-01 against main at `254abe1` (#55). No runtime change.

## Decision

A date describes the **saved document**. Capture starts its life, even if it
becomes a task months later. A revision identifies a particular storage state.
Restoring yesterday's text can therefore produce a new revision with yesterday's
dates. Neither date proves freshness, identity or causality.

New notes and tasks, including Inbox thoughts, get two top-level YAML scalars.
For example, after capture at 09:00 and triage at 10:15 the same ID could hold

```yaml
---
type: task
title: 'Call the printer'
project: 'Book'
status: open
created: '2027-01-01T09:00:00Z'
updated: '2027-01-01T10:15:00Z' # axonory:auto
---
```

- `created` records first publication. Axonory never generates it again for
  this document. `updated` records the local edit that produced the saved
  content, initially the same instant. Neither means completion or a due date.
- Sample an injected KMP wall clock once when preparing a real write on the
  worker. Truncate to seconds, write UTC, four-digit year, zero-padded fields
  and literal `T` and `Z`. No fractions, device locale or local zone. Two edits
  can share a second and a clock can go backwards. Keep the actual reading.
  Never increment a timestamp to force order.
- Follow [ADR 0005 §4](0005-knowledge-contracts.md) for exact keys and scalar
  types. Read valid calendar days as days, local times as local times and
  instants with Z or numeric offset as instants, quoted or plain. Validate
  calendar and clock ranges. Compare instants after offset conversion. Never
  attach a zone to a day or local time. Preserve raw values including
  unsupported precision, lists, invalid values and absence. No date sorting,
  filters or general YAML type migration in this change.
- ADR 0005 reserves `created` but leaves `updated` to users. Recognizing an
  ISO value alone would silently take over existing keys. **Only** an exact
  trailing YAML comment `# axonory:auto` on a patchable top-level `updated`
  instant opts that field into automatic writes. Recognize the comment after
  the scalar with the YAML reader, never inside quotes or nested mappings.
  On generated files use single quotes. Preserve existing scalar quoting.
  A user can remove the comment to stop updates. A tool that strips comments
  also stops tracking. This trade-off avoids a registry flag that would be
  lost on import and avoids adding a third property.
- **No migration.** An undated file remains undated even on edit. A lone
  `created` stays alone. A marked `updated` can advance without a `created`.
  Never copy one field into the other or infer either from file metadata,
  paths, a revision, backup time, discovery time or the first open. No header
  is added to existing plain Markdown for dates. Project descriptors,
  views, attachments and demo fixtures are outside automatic dating.

## Operations

| Event | Result |
| --- | --- |
| New blank or titled note, filed note, task, first successful Inbox capture | Both fields from one sample. An unsent thought, its checkpoint and a failed attempt establish no creation time. Recover an already committed capture by its existing ID. |
| Inbox → note or task | Keep ID and original creation value or absence. Stamp the single field change covering type, title, status, project and priority. The optional move happens first. If only the move succeeds the thought retains both dates. |
| Save body or Markdown source, change title, project, priority or status (including done and reopen) | Stamp once if the undated transformation actually changes content. A whitespace change in saved Markdown counts. A multi-field command gets one stamp. |
| Source edit of either date or the opt-in comment | The user's exact edit wins, including removal, even with a body edit in that save. Resume automatic updates on the next eligible edit. Never repair malformed YAML. |
| Rename or move only, list, scan, cache rebuild, preview, draft, discard, unchanged save or same status | No automatic date change. No extra publication. A path change can still change Version. |
| Rewrite links during rename, including its inverse | Each actually rewritten document is edited once. A partial plan dates only published rewrites. A path-only step adds nothing. |
| Import, vault copy, discovery, export, external edit or accept disk | Keep supplied Markdown, including stale, missing or future dates. A visible folder can renew the registry row without rewriting the file. Preserve existing conflict handling for private files, missing files and drafts. |
| Save a conflict copy | Preserve the rendered rescue text exactly, even under a new ID. This is recovery of user data. Leave the original to the existing settlement flow. |
| Trash, restore from trash, recover a published write, restore a snapshot or AXB1 archive (original or copy) | Preserve the selected bytes and dates. A restored unsaved draft is still a draft. Saving a new edit later follows the edit rule. Purge creates no Markdown. |
| Editor Undo before saving | Only the eventual difference from the saved base counts. Returning to the base writes nothing. |
| Card Undo of status or priority | Today this issues an inverse command against the resulting Version. Treat it as another edit, including its own update time. Reject stale Undo. |
| Undo Inbox triage | Today this restores a previous snapshot. Restore its exact bytes, including the old update time or absence, then try the old path. A failed move back leaves the restored thought at the newer path. |

Thus in the example, immediate Inbox Undo returns to 09:00 for both fields.
Instead, marking the task done at 11:00 and undoing that action at 11:02 leaves
it open with the original 09:00 creation time and an 11:02 update time.

## Smallest implementation across both apps

1. **Common Kotlin.** Keep raw `KnowledgeNote.properties` as the read model.
   Add a pure date reader and write policy, with a clock supplied at the
   `WorkingVault` boundary. Use explicit intent (author, edit, preserve) from
   application commands. No path heuristics. Neither Swift nor Compose
   formats persisted dates. Keep derived reads out of serialized caches.
   If stored descriptions change, bump `NoteCache` as required by `describe`.
2. **Authoring.** In `core:data`, extend `MarkdownStore.markdown` for
   `NewNote.Thought`, `Filed` and `Task`. Route the separate `FormStore`
   blank/heading path through an explicit authoring operation. Keep its
   visible body unchanged and check lost confirmation against the prepared
   result and ID. Keep raw `Notes.create(path, text)`, `Revisions.createCopy`,
   `Transfer` and archive installation byte-preserving. Do not stamp every
   call to `Revisions.create`.
3. **Edit.** Compute the ordinary candidate first. Compare with the checked
   base before reading the clock. In `MarkdownStore.change`, `relink` and
   `WorkingDocument.save` apply the same final transformation. Work from
   freshly parsed candidate ranges after all other patches. For source edits
   compare the date lines against the base before taking ownership. Skip
   automation on ambiguity, duplicate/case collisions, unsupported values
   or invalid headers. Keep existing refusals for unsafe structured edits
   and allow raw source repair. Extend `Header` with a narrow instant patch,
   reparse and verify only the intended value changed. Preserve BOM, CRLF,
   comments, unknown keys, order and body bytes. Preflight `accepts` with
   a fixed-width placeholder before triage moves. Check final UTF-8 bytes
   against the 4 MiB limit before publication. Fail safely and retain the
   draft on overflow.
4. **Publication.** Feed one final string to the existing checked write.
   `Revisions.replace/update` must still check vault, Version, disk and
   draft ownership. `publish` saves the exact previous text in the alternating
   slot, records one intent, writes against the base and commits one new
   revision with the digest of the final bytes. Return that same text to
   `written/describe`, the editor and indexes. A second metadata write
   would displace the Undo slot and invalidate the command's Version.
   Keep the registry and [vault ownership](0007-vault-owner.md) unchanged.
5. **Undo guards.** Today `MarkdownStore.sameBesidesFields` would reject a
   stamped triage. Permit only the exact automatic scalar substitution
   between two eligible lines in addition to the allowed workflow fields.
   Reconstruct that substitution from the two snapshots and recheck all
   other properties and body. Never ignore arbitrary differences in
   `updated`. Keep `takeBack` checks for draft, Version and destination.
   Likewise `ranked` currently compares the old text minus priority byte
   for byte. Account for just that substitution before matching, so restoring
   a priority recovers its position and comment without rolling back the date.

### Writer and interrupted saves

The main risk is an edit that succeeds on disk and looks like a conflict on
restart. Today `Recovery.decode` recognizes `disk == base.render(draft)`.
`WorkingDocument.advance` renders the unconfirmed value again, and
`Revisions.finished/published` require exact text and checkpoint equality.
A late stamp inside `publish` alone would break all three.

Use a prepared save containing the submitted buffer, original mode, exact base,
final Markdown and checkpoint. Keep ordinary typing checkpoints unchanged.
For a stamped save, persist a source checkpoint (`SB2`) against the original
source with the final source as its editable value, excluding the hidden BOM
and respecting `Note` newline conversion. Require an exact render round trip
before writing. Replace the old checkpoint conditionally, then supply those
same checkpoint bytes to `update`. Never publish if staging fails. Keep the
prepared result for `advance` and retries of an uncertain write. Resolve the
old attempt before sampling again. Never compare by stripping dates.

This reuses the current draft format with a visible cost. A crash before
publication can reopen a body edit in source mode with a proposed timestamp.
It is still unsaved. On restart against the unchanged base, treat the recovered
source as an explicit draft, preserving its proposed value on resubmission.
After publication, exact render equality clears the stale checkpoint.
If a candidate cannot round-trip, retain the original draft and report failure.
Verify this path before rollout. If preserving editor mode across this crash
is required, design a versioned prepared checkpoint and archive compatibility
separately.

Keep the single Writer queue and existing vault and editor guards. On success
adopt the confirmed document. In source mode reflect the patch in the buffer
and map selection through its range only if the submitted generation is
current. If typing continued, carry the patch forward only when the original
date line is still intact and unambiguous. Preserve newer edits otherwise.
Checkpoint the newer buffer against the confirmed base. Never mark it clean
from an earlier callback. Keep all disk work off the UI thread.

### Backups and future sync

[ADR 0006](0006-vault-backup.md) includes the referenced previous slot,
trash, settled registry and optionally drafts. `Backup.belongs` accepts a
draft only when its base or rendered result hashes to the row. The prepared
checkpoint must satisfy that check on either side of publication. Keep the
same SBV and AXB1 layouts, exact hashes, rejection of unrelated drafts and
existing interop fixture. Snapshotting may reconcile external bytes under
the existing guards. It never advances YAML time.

[Sync](../SYNC_DESIGN.md) carries the exact blob, including dates. Pull,
retry and replay never stamp. A draft still blocks transfer. Use agreed
history, parents, immutable heads and content digests for comparison.
Even a date-only divergence remains a byte difference. Never select a winner
by clock, file time or arrival. Preserve both sides on conflict. Choosing an
existing side preserves its bytes. An explicitly authored merge is a new edit.
Keep agreed creation data, require an explicit choice on conflicting creation
values, and leave unknown creation unknown. No sync protocol change here.

## Acceptance tests for the implementation

- **Common parser and policy** — fixed clock, offset equivalence, leap day,
  impossible date, day-only and local input, absent and partial pairs,
  unmarked ISO values, quoted comment lookalike, nested keys, duplicates,
  BOM, CRLF and no trailing newline. Compare full bytes. Count clock calls
  for no-op, creation, same-second edits and clock rollback.
- **StoreContract and workflow** — exercise both creation paths, capture
  retry with the same ID, both triage outcomes, failure after move, exact
  unfile, occupied old path, stale Undo, card inverse with priority comment,
  link rewrite and partial failure. Assert ID, Version, hash, previous slot,
  index versus fresh scan and final size at the limit and one byte over.
- **WriterContract on Android and macOS** — body, task description and
  whole-source saves, manual date removal, typing during save, switch vault,
  external replacement with and without draft, failed checkpoint, lost
  confirmation and restart after each intent, file, registry and cleanup
  step. Advance fake time between attempts. Expect one publication, a
  recoverable draft or a real conflict, never a second stamp or lost input.
- **ArchiveInteropTest, BackupContract and Mac window tests** — keep the old
  ZIP byte-identical. Add a dated fixture alongside undated Markdown, trash,
  previous slot and prepared drafts before and after publication. Round-trip
  both restore modes with and without drafts across platforms. Reject a
  mismatched draft. Verify import, export and recovery use no clock.
- **Future sync comparison** — skewed and identical clocks, divergent heads,
  date-only differences, pull twice and an explicit merge. Verify no echo
  revision and no automatic winner.

Ship the policy and byte-level tests first, then integrate authoring, commands
and Writer together behind the same contract. Do not enable stamping until
recovery and cross-platform backup tests pass. UI for dates, bulk backfill,
history and sync implementation are separate work.
