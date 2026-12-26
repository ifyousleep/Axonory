# Axonory design system

One set of roles for two native apps. A role says what a colour, a size or a component means; each platform draws it with its own controls. Approved on 2026-12-26. The mark has its own page in [`../branding`](../branding/README.md).

There is no shared code and no token generator: the domain and application layers know nothing about the interface, and two short files per platform are easier to read than a pipeline. When a role changes, change it on both platforms and in this table.

| | Android | macOS |
| --- | --- | --- |
| Tokens | `android/designsystem` (`com.ifyou.axonory.designsystem`): `Theme.kt`, `Tokens.kt` | `macosApp/Sources/Axonory/ui/common`: `Colors.swift`, `Tokens.swift` |
| Components | `android/designsystem` (`com.ifyou.axonory.designsystem`): `Blocks.kt`; with app resources `androidApp/ui/common`: `Components.kt`, `Status.kt` | `macosApp/Sources/Axonory/ui/common`: `Notice.swift`, `Rows.swift`, `Flow.swift` |
| Contrast tests | `ThemeTest.kt` | `TintTests.swift` |

## Colour

| Role | Meaning | Light | Dark | Android | macOS |
| --- | --- | --- | --- | --- | --- |
| ground | Behind everything | `#F3F5FA` | `#0F1117` | `surface` | window background |
| card | A row, a panel, a bar | `#FFFFFF` | `#1B1F2A` | `surfaceContainerLow` | `Color.card` |
| raised | A badge, a plate, code | `#E6EAF4` | `#2A3041` | `surfaceContainerHigh` | `.quaternary` |
| ink | Text | `#161923` | `#ECEFF7` | `onSurface` | `.primary` |
| quiet | Captions | `#4E5668` | `#B2BBD0` | `onSurfaceVariant` | `.secondary` |
| accent | The main action, a link, work in progress | `#2447C4` | `#AFC5FF` | `primary` | the accent of the user |
| selection | The chosen row | `#DCE5FF` | `#253A70` | `secondaryContainer` | selection of the system |
| line | Between parts | `#DFE3EE` | `#333A4C` | `outlineVariant` | `Color.line` |
| outline | The border of a control, an open task | `#6E778B` | `#828BA0` | `outline` | drawn by the control |
| attention | Look at it, nothing has failed: P1, blocked, draft, conflict, an unreadable note | `#8A5300` on `#FFEED0` | `#F5BF6B` on `#42300E` | `MaterialTheme.attention` | `Color.attention`, `attentionSoft` |
| danger | A known failure, deletion for good | `#B3261E` on `#FBE3E1` | `#FFB4AB` on `#5A1B18` | `error`, `errorContainer` | `Color.danger`, `dangerSoft` |

- The colour never speaks alone: a status has a glyph and a word, a message has a sign and a title.
- Text needs a contrast of 4.5, a glyph or a border 3. The tests check the pairs that are in use.
- Material You replaces every Android role except attention, whose meaning must not change with a wallpaper.
- macOS keeps the accent of the user and the system colours. Increased contrast has stronger tones.
- On a selected macOS row everything is `.primary` or `.secondary`: the selection may be any colour.

## Status and priority

| | Glyph | Colour |
| --- | --- | --- |
| Open | circle | outline (macOS: quiet) |
| In progress | clock | accent |
| Blocked | circle with a bar | attention, the word too |
| Done | circle with a check | quiet, the title too |
| P1 / P2 / P3 | badge | attention / accent / raised |

## Text

| Role | Android | macOS |
| --- | --- | --- |
| Screen | `headlineLarge` 32/38 | `.role(.screen)` 26 |
| Title of a card | `headlineMedium` 26/32 | `.role(.title)` 22 |
| Section | `titleLarge` 20/26 | `.role(.section)` |
| Row | `titleMedium` 16/22 | `.role(.row)` 13 |
| Reading | `Typography.reading` 17/27 | `.role(.reading)` 15 |
| Caption | `bodySmall` 13/18 | `.role(.caption)` 12 |
| Path | `Typography.path`, monospaced | `.role(.path)`, monospaced |

The editor has a size of its own, chosen by the user. Android text grows with the system up to 200 %, where a badge moves under its title and a button goes to the next line.

### Markdown

The roles for the coming Markdown view. The editor highlights a part of them today.

| Element | Role |
| --- | --- |
| H1 / H2 / H3 | title / section / row |
| Paragraph, list | reading, ink |
| Link, wiki link | accent, underlined |
| Quote | reading, quiet, with a line on the left |
| Code | `Typography.code` or a monospaced font, on raised |
| Properties | caption, quiet |
| Checkbox, done | the glyph of the status; a done line is quiet |
| Marks such as `#` | quiet |

## Space, shape, motion

- Distances: 4, 8, 12, 16, 24, 32 (`Space`). Between the rows of one block Android leaves 2. A list row on macOS has 5 above and below, which gives the heights that `List` needs in advance.
- Corners on Android: 4 joint, 8 badge, 12 field, 16 card, 28 sheet (`MaterialTheme.shapes`). On macOS: 6 drop target, 12 card and message (`Radius`).
- A target on Android is at least 48 high.
- Icons: outline, 24 grid, stroke 1.8 on Android; SF Symbols on macOS. A decorative icon is hidden from TalkBack and VoiceOver.
- Motion: screens fade in 180 ms and out in 150 ms. Nothing else moves by itself, so there is nothing to switch off for reduced motion; the system animations follow its setting.

## Components

| Meaning | Android | macOS |
| --- | --- | --- |
| Rows of one block | `BlockRow` with 2 between rows | `List` of the system |
| Rows of a form | Material fields | `.grouped()` with `ValueRow`, `TextRow`, `ChoiceRow` |
| Card with a text or a step | `Panel` | `.panel()` |
| Message about the content below | `Banner(tone)` | `Notice(tone)` |
| Name of a page | `PageTitle` | title of the window |
| Name of a group | `Heading` | `Section` |
| Badge of a priority | `PriorityBadge` | in `TaskLine` |
| State of a text | `StatusPill` | label in the bar of the note |
| Main action | `BottomAction`, `CreateFab` | `.borderedProminent`, toolbar |
| Nothing here | `EmptyState` | `ContentUnavailableView` |

| State | How it looks |
| --- | --- |
| Loading | The controls are disabled at once. Android shows a thin line at the top, macOS says so after a moment |
| Empty | An icon, a sentence and the next step if there is one |
| Error | A danger message above the content with what can be done |
| Conflict | An attention message with both ways out, the safe one first |
| Draft | An attention pill or label next to the name |
| Disabled | The dimming of the system |
| Selected | The selection colour and the `selected` state for a screen reader |
| Focused | The focus ring or state layer of the system, never removed |

## Adding a component

1. Look for a system control first, then for a component in the table.
2. Use roles only. A literal colour, corner or text size belongs in the token files.
3. Give it the same name and meaning on both platforms if both need it. The look may differ.
4. An Android component without app resources goes to `android/designsystem`. Others stay in `androidApp/ui/common`.
5. Check light and dark, 200 % text, TalkBack or VoiceOver, the keyboard, and all states from the table.
6. Add a new pair of text and fill to the contrast test, and the component to this page.

## Screens

Historical reference captures below show the Russian interface prior to switching default `Demo`/`Example` fixtures to English-first. Fresh English screenshots are tracked as a release-readiness follow-up. The macOS pictures show the list and the work area; the sidebar is the one of the system.

| | Before | After |
| --- | --- | --- |
| Android, light | ![](screens/android-before-light.png) | ![](screens/android-after-light.png) |
| Android, dark | ![](screens/android-before-dark.png) | ![](screens/android-after-dark.png) |
| macOS | ![](screens/macos-before.png) | ![](screens/macos-after.png) |

Android: blocked task, its card, triage, files, choice of a vault.

![](screens/android-states.png)

Android at 200 % text.

![](screens/android-font-200.png)

macOS: blocked task, draft; the dark look below.

![](screens/macos-states.png)
![](screens/macos-dark.png)
