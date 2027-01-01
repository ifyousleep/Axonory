# Performance Benchmarks

Measurements for everyday task operations across Android SAF and local macOS APFS. These are historical measured snapshots, not guarantees for every later build. The original task-operation measurements were recorded with the optimization in `2807216` (baseline `f330928`); links/view results were recorded and revised in `b203cec`, `3d2d36c` and `a260791`; global-search results were recorded in `766320b` and updated in `b85cc43`. Compare future measurements against a pinned revision, with the same device, JDK and vault fixture.

## Environment

- **Android emulator:** `Pixel_9_Pro` (`sdk_gphone64_arm64`, `emulator-5554`), non-debuggable `-Pbench` build (`isDebuggable = false`), synthetic `LargeVault` behind Android SAF (`com.android.externalstorage.documents`), 3 rounds per vault size.
- **macOS:** Apple Silicon (`arm64-apple-macos14.0`), Kotlin/Native Release `VaultCore.framework` with `swiftc -O`, synthetic `LargeVault` on local APFS, 3 rounds per vault size.
- **Scope:** Emulator and Apple Silicon numbers below are reproducible via `androidApp/bench.sh` and `macosApp/bench.sh`; physical Android device numbers vary by flash storage and provider latency.

## Warm Task Operation `Docs`/SAF Call Counts

Single `ChangeStatus` / `ChangePriority` on a warm vault (backup slots `.0`/`.1` already exist, folder already swept, no background scan):

| Operation | Baseline (`f330928`) | After |
| --- | ---: | ---: |
| `Docs.read` | 14 | 6 |
| `Docs.write` | 6 | 5 |
| `Docs.create` | 2 | 1 |
| `Docs.delete` | 1 | 1 |
| `Docs.rename` | 1 | 1 |
| `Docs.find` | (separate query on create/rename) | 0 |
| `Docs.children` | 0 | 0 |
| **Total `Docs` calls** | **24** | **14** |
| **Forced `fsync` calls** | **~8** | **6** |

> `row.draft` lives in private app storage (`PrivateFiles`), not behind SAF `Docs`.

## Android Emulator SAF Latency (median / p95, ms)

### 100 notes

| Step | Before | After | Delta (median / p95) |
| --- | ---: | ---: | ---: |
| `close a task` | 325.6 / 370.4 | 169.0 / 188.3 | -48% / -49% |
| `change priority` | — | 167.9 / 169.9 | new |
| `rapid priority + close` (3 cmds) | — | 476.3 / 556.9 | new |
| `save a note` | 312.3 / 316.1 | 170.9 / 201.4 | -45% / -36% |
| `first save` | 450.1 / 658.0 | 181.8 / 203.5 | -60% / -69% |
| `create a task` | 219.6 / 514.9 | 187.6 / 206.2 | -15% / -60% |
| `sort out a thought` | 366.5 / 389.9 | 181.6 / 199.8 | -50% / -49% |
| `capture a thought` | 227.7 / 368.8 | 167.2 / 178.2 | -27% / -52% |
| `delete a task` | 389.5 / 406.2 | 202.5 / 231.3 | -48% / -43% |
| `restore a task` | 423.4 / 434.3 | 194.4 / 207.9 | -54% / -52% |
| `reading everything` | 685.0 / 685.0 | 455.1 / 455.1 | -34% |
| `open` | 43.8 / 84.4 | 42.4 / 55.6 | -3% / -34% |
| `first check after a restart` | 129.4 / 148.4 | 89.8 / 110.2 | -31% / -26% |
| Peak RSS (`VmHWM`) | 200,388 kB | 211,728 kB | +6% |

### 1000 notes

| Step | Before | After | Delta (median / p95) |
| --- | ---: | ---: | ---: |
| `close a task` | 307.6 / 380.6 | 164.6 / 167.4 | -46% / -56% |
| `change priority` | — | 173.3 / 175.6 | new |
| `rapid priority + close` (3 cmds) | — | 449.2 / 466.3 | new |
| `save a note` | 321.1 / 405.2 | 176.7 / 188.1 | -45% / -54% |
| `first save` | 235.3 / 568.8 | 167.5 / 183.2 | -29% / -68% |
| `create a task` | 360.3 / 406.1 | 257.7 / 274.4 | -28% / -32% |
| `sort out a thought` | 367.1 / 420.0 | 180.6 / 199.2 | -51% / -53% |
| `capture a thought` | 396.0 / 632.2 | 222.4 / 266.4 | -44% / -58% |
| `delete a task` | 301.3 / 465.4 | 270.2 / 282.1 | -10% / -39% |
| `restore a task` | 376.7 / 412.9 | 195.9 / 199.8 | -48% / -52% |
| `reading everything` | 6577.4 / 6577.4 | 3915.0 / 3915.0 | -40% |
| `open` | 219.4 / 256.2 | 128.5 / 137.3 | -41% / -46% |
| `check for outside edits` | 520.0 / 695.8 | 627.3 / 676.5 | +21% / -3% (noise; finer 24-note scan chunks) |

## macOS Release Latency (median / p95, ms)

| Size | Step | Before | After |
| --- | --- | ---: | ---: |
| 100 | `close a task` | 3.0 / 3.3 | 2.1 / 2.4 |
| 100 | `save a note` | 4.8 / 5.7 | 3.6 / 4.1 |
| 100 | `change priority` | — | 2.2 / 2.3 |
| 100 | `rapid priority + close` (3 cmds) | — | 6.4 / 7.5 |
| 1000 | `close a task` | 8.0 / 28.5 | 2.7 / 2.8 |
| 1000 | `save a note` | 5.2 / 5.4 | 3.3 / 3.4 |
| 1000 | `change priority` | — | 2.9 / 3.0 |
| 1000 | `rapid priority + close` (3 cmds) | — | 7.7 / 8.1 |

## Links and Views

`VaultBenchmark` on a JVM with 10,000 notes of `LargeVault` in memory (Linux cloud container, JDK 21, SHA-256, `-Xmx2g`, 15 rounds, two warm-up runs). There is no disk in these numbers, so they show the cost of the core and nothing else. Baseline and change ran in turns, six times each. The median of the six runs is shown as median / p95, ms.

| Step | Pre-links baseline at the time of measurement | With links and views |
| --- | ---: | ---: |
| `reading everything` | 411.4 / 411.4 | 378.8 / 378.8 |
| `check for outside edits` | 35.5 / 58.3 | 36.6 / 64.7 |
| `open a note` | 0.2 / 0.5 | 0.2 / 0.3 |
| `save a note` | 1.7 / 2.8 | 1.7 / 2.2 |
| `lists after a save` | 22.3 / 31.5 | 22.7 / 28.2 |
| `capture a thought` | 38.3 / 65.2 | 40.4 / 53.9 |
| `sort out a thought` | 22.0 / 36.1 | 22.5 / 32.8 |
| `create a task` | 40.6 / 60.7 | 42.5 / 69.7 |
| `change priority` | 3.2 / 4.3 | 3.3 / 4.7 |
| `close a task` | 2.3 / 3.5 | 2.5 / 3.5 |
| `rapid priority + close` | 6.5 / 9.1 | 6.8 / 9.2 |
| `delete a task` | 30.0 / 42.3 | 30.7 / 43.0 |
| `restore a task` | 36.9 / 54.5 | 37.2 / 48.4 |
| `first lists after a restart` | 118.0 / 143.9 | 118.3 / 166.0 |
| `first check after a restart` | 53.6 / 73.9 | 54.4 / 73.8 |
| `links of the whole vault` | — | 22.4 / 31.0 |
| `a page of a saved view` | — | 17.9 / 19.9 |
| `plan a rename with links` | — | 74.0 / 112.0 |
| `rename with links` | — | 181.9 / 251.9 |
| `take the rename back` | — | 179.1 / 249.6 |

The last five steps are new and work on a note with three incoming links. Opening, saving, triage and the lists do not compute links or views. What is new for them is the search for Markdown links while a changed note is read. `capture a thought` was 1 to 6 ms slower in five of the six pairs. Runs of one version differ by up to 8 ms, so this may be noise.

A full reading alone, 12 times in a row, takes 390 ms before and 340 ms after (medians of six runs in turns). Links are looked for with a plain search now, and a regular expression only checks what it finds. This pays for the search of Markdown links and of literal text. `KnowledgeScaleTest` renames a note with 20 incoming links among 10,000. The plan reads at most these 20 notes, and exactly 21 files differ afterwards.

Real folders have not been measured with this change. Run `androidApp/bench.sh` and `macosApp/bench.sh` for them, the new steps are included.

## Global Search

`SearchScaleTest` measures global search on a 10,000-note synthetic `LargeVault` in memory on the JVM (Apple Silicon, JDK 25, SHA-256). `VaultBenchmark` also includes `search by title` and `search by body` steps for real-folder runs via `androidApp/bench.sh` and `macosApp/bench.sh`.

| Measurement (10,000 notes) | Value |
| --- | ---: |
| `scan` (full vault read + index build) | 600.8 ms |
| `coldFirst` (first query before cache warm-up) | 85.2 ms |
| `warmBodyUnique` (unique full-text body term) | 14.5 ms |
| `warmTitle` (title match) | 20.9 ms |
| `warmBodyCommon` (common full-text body term) | 83.4 ms |
| `keystrokeFetches` (disk reads per warm keystroke) | 0 |
| `cacheChars` (all parts of `search.cache`, format `SBS3`) | 3,970,191 characters |

Metadata queries run against a cached `SearchSnapshot` per `KnowledgeIndex` reference on `BoardController` using an ASCII normalization fast-path, single-pass evaluation, and `Scanner.shown` reuse. Body matches resolve through the incremental, recoverable `SBS3` inverted index stored in device-local private storage (`search.cache*`).

### Index of notes of a usual length

The texts of `LargeVault` share a few dozen words, so the table above says little about the memory of the index. `SearchMemoryTest` uses 10,000 synthetic notes with 300 different words each, from a vocabulary of 40,000 (JVM, Apple Silicon, SHA-256, files in memory). Before: one file and a string for every word of every note (`95cd867`). After: words known by number and 32 files.

| 10,000 notes of 300 words | Before | After |
| --- | ---: | ---: |
| Incremental retained index heap after loading | 273 MB | 36 MB |
| Writing the index | `OutOfMemoryError` with a 512 MB heap | passes with a 256 MB heap |
| Written again to erase one note | 34.1 M characters | 1.09 M characters |
| Time for permanent index eviction, without the disk | 182 ms | 5.6 ms |
| Loading the index | 583 ms | 527 ms |

The test fails when the index takes more than 100 MB or when erasing a note writes more than a sixteenth of it.

The same texts in a vault behind Android SAF, `Pixel_9_Pro` emulator with a heap limit of 192 MB for an app, `WORDS=300 androidApp/bench.sh emulator-5554 3 300 10000` (median / p95, ms). A physical phone has not been measured, and there is no run of the old index to compare with. The erase measurement is permanent removal (Purge), not moving a note to Trash. The index memory is not total application PSS; the figures below are separate. No end-to-end speedup for the editor or other unrelated screens is established.

| Step | 300 notes | 10,000 notes |
| --- | ---: | ---: |
| `erase a task` | 159.1 / 170.2 | 343.7 / 355.7 |
| `search by body` | 173.1 / 178.6 | 209.1 / 250.1 |
| `first search after a restart` | 232.9 / 233.5 | 2364.4 / 2399.0 |
| Index in memory | 6 MB | 44 MB |
| PSS at the end | 64 MiB | 205 MiB |
| Peak RSS (`VmHWM`) | 239,036 kB | 379,600 kB |

## macOS Live Preview Editor

`macosApp/bench-editor.sh` measures the macOS `PlainText` + `Painter` Live Preview editor in Release mode (`VaultCore.framework` Release, `swiftc -O`, Apple Silicon) on a 2,000-block Markdown note (~115 KiB UTF-8, `## Шаг\n\nСажаем **кедр** и поливаем.\n\n` repeated 2,000 times, 10 rounds after warm-up).

| Step | Median / p95 / max, ms | Samples |
| --- | ---: | ---: |
| `open and dress` | 212.55 / 232.27 / 232.27 | 10 |
| `keystroke (main thread)` | 3.4 / 3.57 / 3.67 | 60 |
| `cursor move (AppKit)` | 21.34 / 22.34 / 24.62 | 200 |
| `cursor diff (Highlighter)` | 9.23 / 9.36 / 9.36 | 10 |

CPU: 9.1 s of 8.42 s wall time, peak RSS: 177 MiB. Functional and structural editor guarantees (`Painter` off-main-thread highlighting past `Painter.quick`, live-sign toggling, and minimal `Highlighter.changes` diffing) stay in `MarkupScenario.swift` and `HighlighterTests.swift` without wall-clock limits.

## Memory of the Longest Note

The smallest heap of a JVM (Serial GC, 4 MiB steps) in which each step passes for one note of 4 MiB. Every step is a process of its own on real files, so each includes opening the note. The draft of a save holds the base, the input and the result.

| Step | `SB1` drafts, ASCII / Cyrillic, MiB | `AXC1` drafts with dates, ASCII / Cyrillic, MiB |
| --- | ---: | ---: |
| Open | 11 / 19 | 11 / 19 |
| Draft of typed text | 27 / 43 | 43 / 59 |
| Draft, then save | 82 / 59 | 98 / 98 |
| Open after an interrupted save | 27 / 43 | 51 / 59 |
| Repeat that save | 82 / 59 | 90 / 67 |
| Archive with that draft | 35 / 43 | 67 / 67 |

## Key Optimizations & Safety Invariants

1. **In-fd SAF verification (`Saf.writeFd` / `Os.pread`):** Verifies written bytes directly on the open descriptor without a second Binder `openInputStream` round-trip (falls back to `read(key)` on `ErrnoException`). Fast paths in `Saf.create` and `Saf.rename` avoid redundant `find()` queries when the provider returns a standard child document ID.
2. **Unchecked backup slot writes (`UncheckedSlots`):** Unreferenced inactive backup slots (`.0`/`.1`) are overwritten in place without reading their old content first.
3. **Spare-log reuse across clean → intent → commit (`FolderStore.writeLog`):** On the clean → intent transition, `log.next` retains the synced intent bytes until the immediately following commit writes and syncs `log` and then truncates and syncs `log.next` to empty. On any failure outside `log`, `watched()` clears `log.next` with `sync = true`; on any `log` failure, `log.next` is preserved for crash recovery. `Ledger.current()` re-writes never leave `log.next` populated because `keepSpare` requires `pendingPrefix(expected) == null`.
4. **Zero-retention incremental registry diff (`Index.parentStamp`):** Uses an opaque empty `stamp` token instead of holding references to previous `Index` snapshots, clearing `parentStamp` and `replacedEntry` upon `Registry.accept`.
5. **Direct post-publish confirmation (`Revisions.confirmed`):** Reuses already-verified written text instead of re-reading `log` and the note, remembers it in `Readings`, and enforces `notice == null && !session.conflict`.
6. **Finer background scan preemption:** Reduced `PORTION` from `256` to `24` and `GLANCES` from `1024` to `128` so background scans yield to user actions up to 10× sooner.
7. **Incremental `Overview` & skipped card re-read:** `Workspace.finish` updates `KnowledgeIndex` in place for existing notes; `Overview.updated` updates only the changed project's task slice and open count; `WindowCommands.run` keeps `Details` for in-place card edits and avoids triggering a background scan after confirmed writes.
8. **Instant MVI pending UX (`PendingCard`):** `CardStore` exposes immediate pending status/priority/project before the single serial worker finishes, coalesces rapid consecutive edits for the same card against fresh revisions, displays explicit `Saving…` progress indicators on Android `TaskCard`, and rolls back cleanly on refusal or failure.
