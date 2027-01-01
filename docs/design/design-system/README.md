# Axonory design system

One set of roles for two native apps. A role says what a colour, a size or a component means; each platform draws it with its own controls. Approved on 2026-12-26, softened on 2026-12-28. On 2026-12-30 Android got the impulse, the axon line, a typeface for headings and spring motion, and all its pages one frame. On the same day macOS took over their [meaning](#what-macos-takes-over) and kept its own windows. The mark has its own page in [`../branding`](../branding/README.md).

Tokens and drawing stay per platform without a token generator: each app renders with its own controls. Shared deterministic project marks (`ProjectShade`, `projectShade`, `projectInitial`) and Markdown reading blocks (`markdown`, `MarkdownBlock`, `MarkdownRun`), source marks (`markdownMarks`) and formatting commands (`markdownToggle`, `markdownCheck`, `markdownTick`) live in `:core:presentation`. When a role changes, change it on both platforms and in this table.

| | Android | macOS |
| --- | --- | --- |
| Tokens | `android/designsystem` (`com.ifyou.axonory.designsystem`): `Theme.kt`, `Tokens.kt`, `Motion.kt`, `Frame.kt` | `macosApp/Sources/Axonory/ui/common`: `Colors.swift`, `Tokens.swift` |
| Components | `android/designsystem` (`com.ifyou.axonory.designsystem`): `Blocks.kt`, `Axon.kt`, `Fields.kt`, `Controls.kt`; with app resources `androidApp/ui/common`: `Components.kt`, `Picker.kt`, `Status.kt`, `MarkdownText.kt` | `macosApp/Sources/Axonory/ui/common`: `Notice.swift`, `Rows.swift`, `Flow.swift`, `Plate.swift`; `ui/projects/Signs.swift` for the glyphs, badges and the line |
| Contrast tests | `ThemeTest.kt` | `TintTests.swift` |

## Colour

| Role | Meaning | Light | Dark | Android | macOS |
| --- | --- | --- | --- | --- | --- |
| ground | Behind everything | `#F3F5FA` | `#0F1117` | `surface` | window background |
| card | A row, a panel, a bar | `#FFFFFF` | `#1B1F2A` | `surfaceContainerLow` | `Color.card` |
| raised | A badge, a plate, a filter, code | `#E6EAF4` | `#2A3041` | `surfaceContainerHigh` | `.quaternary` |
| ink | Text | `#161923` | `#ECEFF7` | `onSurface` | `.primary` |
| quiet | Captions | `#4E5668` | `#B2BBD0` | `onSurfaceVariant` | `.secondary` |
| main action | The fill of the one button that a page is about, and white on it | `#2447C4` | `#3F62DE` | `MaterialTheme.mainAction` | the accent of the user |
| accent | A link, a quiet button, work in progress | `#2447C4` | `#AFC5FF` | `primary` | the accent of the user |
| selection | The chosen row | `#DCE5FF` | `#253A70` | `secondaryContainer` | selection of the system |
| line | Between parts | `#DFE3EE` | `#333A4C` | `outlineVariant` | `Color.line` |
| outline | The border of a control, an open task | `#6E778B` | `#828BA0` | `outline` | drawn by the control |
| attention | Look at it, nothing has failed: P1, blocked, draft, conflict, an unreadable note | `#8A5300` on `#FFEED0` | `#F5BF6B` on `#42300E` | `MaterialTheme.attention` | `Color.attention`, `attentionSoft` |
| attention, filled | The one thing that comes first: P0 | `#452A00` on `#FFBE55` | `#42300E` on `#F5BF6B` | `Attention.strong` | `Tint.first`, `firstPlate` |
| impulse | A thought on its way: the count of Inbox or of what is left to triage, the task in progress | `#FFB98A` on `#2447C4` | the same | `MaterialTheme.impulse` | `Tint.impulse`, for the task in progress; the count of Inbox is the badge of the system |
| danger | A known failure, deletion for good | `#B3261E` on `#FBE3E1` | `#FFB4AB` on `#5A1B18` | `error`, `errorContainer` | `Color.danger`, `dangerSoft` |

- The colour never speaks alone: a status has a glyph and a word, a message has a sign and a title.
- Text needs a contrast of 4.5, a glyph or a border 3. The tests check the pairs that are in use.
- Material You replaces every Android role except attention, impulse and the tints of projects, whose meaning must not change with a wallpaper.
- The dot of the impulse is only ever drawn on its blue plate, where its contrast is 4.5. On white it is 1.7, and next to amber it would look like attention. It is a small sign and never the colour of a button.
- Every main action has the same pair, whatever it does: a floating button next to the areas, a button under a form, the first step. In the dark the accent is a pale tone for words, and a button filled with it would outshine the page. Under Material You the pair is `primary` and `onPrimary`.
- A message says how serious it is (`Tone`): something has been done (raised, a check), look at it (attention), a failure (danger). What has succeeded is never shown as a warning.
- macOS keeps the accent of the user and the system colours. Increased contrast has stronger tones.
- On a selected macOS row everything is `.primary` or `.secondary`: the selection may be any colour.

### Colour of a project

A project is recognised by a plate with its first letter. The plate has one of four tints, the same on both platforms.

| | Light: plate, letter | Dark: plate, letter |
| --- | --- | --- |
| Teal | `#CFF2ED`, `#083933` | `#1B4D47`, `#C5F0EA` |
| Plum | `#F3DEF5`, `#5A1F63` | `#4A2A50`, `#F3DEF5` |
| Sky | `#D3EEFA`, `#0B4560` | `#12405A`, `#CFEBFA` |
| Rose | `#FFDDE3`, `#7A1733` | `#5C2434`, `#FFDDE3` |

- `projectShade` and `projectInitial` in `:core:presentation` pick the tint (`ProjectShade`) and first letter/digit from the name alone, so a project keeps them on every device, and a new project does not change the others. Two projects may have the same tint: the letter and the name tell them apart.
- A tint means nothing else. It never marks a status or a priority.

## Status and priority

| | Glyph | Colour |
| --- | --- | --- |
| Open | circle | outline (macOS: quiet) |
| In progress | the impulse: a warm dot on a blue disc | impulse, the word in accent |
| Blocked | circle with a bar | attention, the word too |
| Done | circle with a check | quiet, the title too |
| P0 | badge | attention, filled |
| P1 / P2 / P3 | badge | attention / accent / raised |
| No priority | flag (macOS: only in a choice, a row stays empty) | outline |

In a list the word stands only next to a blocked task and a task in progress. An open circle says enough about the others.

A line (`axonLine`, `AxonLine`) joins the glyphs of the tasks of one group. It repeats the order of the rows and means nothing else, so it is faint and silent for a screen reader. It stops before a glyph and crosses the joint between two rows, but never goes from one group to another.

## Text

| Role | Android | macOS |
| --- | --- | --- |
| Screen | `headlineLarge` 32/40, wide bold Roboto Flex | `.role(.screen)` 26, wide bold Roboto Flex |
| Page in its bar, a sheet, a question | `Typography.bar` 20/26, wide bold Roboto Flex | title of the window or the sheet |
| Page in a bar with a line below | `Typography.barAbove` 16/22, wide bold Roboto Flex | title of the window |
| Name of a project | `Typography.project` 28/36, wide bold Roboto Flex | `.role(.name)` 15 above its lists, wide bold Roboto Flex; the same for the name of an open note |
| Title of a card | `headlineMedium` 24/32, wide bold Roboto Flex | `.role(.title)` 22, wide bold Roboto Flex |
| Section | `titleLarge` 20/26 | `.role(.section)` |
| Row | `titleMedium` 16/22 | `.role(.row)` 13 |
| Reading | `Typography.reading` 17/27 | `.role(.reading)` 15 |
| Caption of a row, a hint, a message | `bodyMedium` 14/20 | `.role(.caption)` 12 |
| State of a note in its bar, a badge | `bodySmall` 13/18 | `.role(.caption)` 12 |
| Path | `Typography.path`, monospaced | `.role(.path)`, monospaced |

The wide letters name what is open: a page, a project, a task, a sheet, a question. The name of a row and everything inside a text keep the letters of the system. `res/font/heading.ttf` is Roboto Flex cut to one style (width 125, weight 720, optical size 32) with Latin and Cyrillic letters; its licence is in `assets/licenses`. `macosApp/build.sh` puts the same two files into the bundle of the Mac app.

The editor has a size of its own, chosen by the user. Android text grows with the system up to 200 %, where a badge moves under its title and a button goes to the next line.

### Markdown

`NotePage` on Android and `PageText` on macOS show a text for reading: a note or the description of a task. The shared `markdown` function in `:core:presentation` splits it into blocks, and each platform draws them. Android sets them with tighter spacing inside lists than between distinct blocks. macOS leaves as much room as the empty lines of the source take, so the text keeps its place when reading changes to editing. Formatted notes open in reading mode, and the editor is a Live Preview: a sign is shown only while the cursor is at what it belongs to, and bullets, checks, rules, bars and grounds are drawn in place of the signs. On both platforms its highlighter takes the marks from the reader of the page, so blocks of code, quotes and links look alike in both modes, and the signs step back in the muted colour.

| Element | Role |
| --- | --- |
| H1 | Android `1.5×`; macOS `1.6×` reading, semibold |
| H2 | Android `1.25×`; macOS `1.3×` reading, semibold |
| H3 | Android `1.1×`; macOS `1.15×` reading, semibold |
| H4+ | reading, semibold on both platforms |
| Paragraph, list | reading, ink |
| Link to a note or a heading | accent, underlined |
| Link that opens nothing | the quiet colour of the text, underlined, with a sign behind it: a warning for a missing note, layers for several files (both in the attention colour), a paper or a clip for an attachment, an arrow for an address out of the vault. The sign is read aloud as words |
| Quote | reading, quiet, with a line on the left |
| Code | `Typography.path` or monospaced font, on raised background on both platforms |
| Properties | caption, quiet |
| Checkbox | compact muted square (no accent fill), read-only on a page and ticked by a click or a tap in the editor; a done line is quiet |
| Marks such as `#` | quiet, and only at the cursor |

## Frame of a page

These rules hold for every page on Android, and a new page gets them from the shared components.

- One bar (`Bar`) on every page: 64 high, 48 in a low window. The signs in it are quiet, and only the way back has the ink. No secondary capture button competes with the page's main action.
- A tab has one name, and it stands in the bar (`HomeBar`), so it stays above a scrolled list. Large letters make it smaller before it is cut off. The list begins with what it comes to, such as the count of open tasks.
- One left edge of 16: the cards, the name of the page, the names of groups, texts, pills and messages. A button of words has a margin inside, so `outdented` puts its words on the edge.
- Only one main action is on a page. It is 56 high under a form (`BottomAction`) and at least 64 high next to `AreaBar` or as a floating button (`CreateFab`).
- The vault menu only switches, creates and opens vaults. It opens from the first row of the `Vault` tab, which shows the whole name of the open vault; the other tabs do not name it. Everything else about the vault is on the `Vault` tab («Данные» in Russian, the page itself is «Хранилище»): `Files`, `Trash`, `Copies and transfer` (`archive` icon), `About this vault` (`info` icon) and `App settings`. A vault is removed or disconnected on `About this vault` (with error tinting for permanent deletion, monospace selectable `Location` and `ID`, and no trailing chevron on non-navigation rows), never from a row that opens it. The demo has no tabs, so its bar has a button for the vault menu and one for `App settings`.
- `AreaBar` measures all three tabs together and shares one uniform font size (minimum `10.sp`) so no tab shrinks independently.
- `Backup` shows a top-bar close icon only during initial configuration; progress, destination picker, and finished states use the bottom action buttons only (`Cancel`, `Open vault` + `Close`, or primary `Close`).
- A sheet is for one quick choice without typing or steps. A list to work in, a text to fill in, progress or several steps are a page, and a `Question` asks for one confirmation. When a row of a sheet leads to a page, the sheet leaves first, and Back returns to what was under the sheet.
- A folder is a page over the tab, and Back goes through the folders above it. A plain Markdown file and a new folder are made by the buttons in the bar of their folder. The main action of the `Vault` tab writes a thought, as in `Inbox`.
- The notes of a project are one list with its folders in a block above. On Android the last row of the block makes a folder, and a folder is a page over the project. On macOS the heading of the section has the button, a folder opens in the same column, and the row above the list or ⌘↑ leads back. A tag hides the folders, because it asks for notes wherever they lie. The form of a new folder always shows its full path, and below it every folder that comes with it.
- Task cards match `NoteScreen`: the Edit/Read toggle sits in the top bar (tapping the description also opens the editor), priority pills reuse the `PriorityBadge` tones (`P0` strong attention, `P1` soft attention, `P2` accent container), and edit mode keeps a single `Status` pill without a duplicate bare glyph.
- Triage wraps the source Inbox entry in a `Panel`, keeps `Project` inside the form (next to `BottomAction` only in low windows), and hides the filename under `Advanced`.
- A sheet, a menu and a question lie over a page (`MaterialTheme.overlay`). In the light they have the ground and the cards of a page. In the dark a shadow is not seen, so everything there is one step lighter.
- A sheet is a small page: a wide name and one block of rows (`Sheet`, `SheetRow`). A choice shows the sign that it has elsewhere: the glyph of a status, the badge of a priority, the plate of a project. The chosen row has the selection colour and a check.
- Every row of a menu has a sign (`MenuScope.entry`). Every question is a `Question`: what it does stands on the right, and it is red when something is deleted.
- The path of a new file is asked for only under "Advanced" (`AdvancedToggle`).

## Space, shape, motion

- Distances: 4, 8, 12, 16, 24, 32 (`Space`). Between the rows of one block Android leaves 3. A list row on macOS has 5 above and below, which gives the heights that `List` needs in advance.
- Corners on Android: 8 joint, 10 badge, 14 plate, 20 field, 24 card, 28 sheet (`MaterialTheme.shapes`); a pill, a segment and the main button are round. On macOS: 6 drop target, 16 card and message (`Radius`).
- A control on Android is filled and has no border. Floating bars (`AreaBar`, `MarkdownToolbar`) use `card` (`surfaceContainerLow`) with a `line` (`outlineVariant`) border and shadow. The focus draws a ring of 2 in accent around a field.
- A target on Android is at least 48 high.
- Icons: outline, 24 grid, stroke 1.8, round ends and corners on Android; SF Symbols on macOS. A decorative icon is hidden from TalkBack and VoiceOver.
- Motion on Android comes from the expressive `MotionScheme`: a screen slides in on a spring and fades, a tab only fades, and a page under the Back gesture follows the finger. In the lists of tasks, notes, Inbox and the trash a row that leaves fades and the others spring into its place (`springing`). Give no durations of your own: the setting of the system that removes animations then switches all of this off. macOS keeps the motion of the system.
- Touch on Android: a short pulse (`Pulses`) when a thought is written down, when it is filed and when a task is closed. Each step that is confirmed sends one event (`Session.feel`), so a refused change is not felt, a change made elsewhere is not either, and two tasks closed at once are two pulses. Nothing else vibrates.

## Components

| Meaning | Android | macOS |
| --- | --- | --- |
| Rows of one block | `BlockRow` with 3 between rows | `List` of the system |
| Rows of a form | `Field`, `ChoiceField` | `.grouped()` with `ValueRow`, `TextRow`, `ChoiceRow` |
| Card with a text or a step | `Panel` | `.panel()` |
| Bar of a page | `Bar`, `ScreenTopBar`, `BarButton` | toolbar |
| A list of choices over a page | `Sheet`, `SheetRow`, `Picker` | menu, popover |
| Menu of a page | `MoreMenu`, `Menu` | `Menu` |
| Question | `Question` | `confirmationDialog`, `alert` |
| Message about the content below | `Banner(tone)`, `MessageBanner` | `Notice(tone)` |
| Name of a page with what waits there | `PageTitle` | title of the window |
| Name of a group | `Heading` | `Section` |
| Areas of the vault | `AreaBar` (`Inbox`, `Projects`, `Vault`) with the contextual main action next to it, `AreaRail` in a wide window | sidebar |
| Project | `ProjectPlate` | `ProjectPlate` |
| Status of a task | `StatusGlyph`, `ImpulseNode` for the one in progress | `StatusGlyph`, `Impulse` for the one in progress |
| Tasks that follow each other | `axonLine` over `BlockRow` | `AxonLine` in `TaskLine` |
| One of a few | `Options` (`designsystem/Controls.kt`) | segmented `Picker` |
| A choice that opens a list | `Pill`, `ChoicePill` (`designsystem/Controls.kt`) | `Picker`, `Menu` |
| Text for reading | `NotePage` with `MarkdownPart` | `PageText` |
| Badge of a priority | `PriorityBadge` | `PriorityBadge` |
| Draft badge | `StatusPill` | `DraftMark` |
| State of a note in the editor | `NoteLine` | label in the bar of the note |
| Main action | `MainButton` in a `BottomAction`, `CreateFab`, the button next to `AreaBar` | `.borderedProminent`, toolbar |
| Nothing here | `EmptyState` | `ContentUnavailableView` |

| State | How it looks |
| --- | --- |
| Loading | Android disables the controls at once and shows a thin line at the top. macOS leaves them as they are for 300 ms, because most steps end within a few frames; a command pressed meanwhile is carried out right after the step. Only then the controls are disabled and the window says so |
| Empty | An icon, a sentence and the next step if there is one |
| Error | A danger message above the content with what can be done |
| Conflict | An attention message with both ways out, the safe one first |
| Draft | An attention pill or label next to the name |
| Disabled | The dimming of the system |
| Selected | The selection colour and the `selected` state for a screen reader |
| Focused | The focus ring or state layer of the system, never removed |

## What macOS takes over

The windows, toolbars, menus, sheets and the accent of the user stay those of the system: the frame above is not to be copied there. macOS shares the meaning:

- The filled P0, the impulse, the line between the tasks of a group and the wide letters are drawn as in the tables above. On a selected row all of them are `.primary`.
- A choice of a status, a priority or a project shows the glyph, badge or plate in front of the word, in the menus of the system too (`Glyph`, `Choice`, `PopUp.signs`).
- A message has three tones (`Tone`): done, attention and danger. A line of text that tells about a success gets the check of the first one.
- Captions, hints and badges are `.role(.caption)`.
- The two lists of a project say how much they hold, a group of done tasks has the check in front of its name, and a message about unsaved changes has the pencil.
- The same thing has the same name in both apps, in both languages. macOS writes titles, buttons and menus in title case in English, as the system does.

What differs on purpose: the accent, the selection and the ground belong to the system; the count of Inbox is its badge; a row without a priority stays empty; the priority of an open task is written out next to its badge.

## Adding a component

1. Look for a system control first, then for a component in the table.
2. Use roles only. A literal colour, corner or text size belongs in the token files.
3. Give it the same name and meaning on both platforms if both need it. The look may differ.
4. An Android component without app resources goes to `android/designsystem`. Others stay in `androidApp/ui/common`.
5. Check light and dark, 200 % text, TalkBack or VoiceOver, the keyboard, and all states from the table.
6. Add a new pair of text and fill to the contrast test, and the component to this page.

## Screens and newer UI

Project backlog filters use status and priority choices, result count and Reset; the count includes matches in collapsed groups. Vault search has separate type/project/open-only filters and a sort choice. On a constrained window, controls should remain readable and wrap or move to another row rather than truncate individual letters. Android wide-window layouts use a rail and a list/detail pair. First launch distinguishes a persistent folder, opening an existing Axonory vault, an isolated sample and a separate imported copy. Advanced path/file-name controls remain hidden until needed.

These screenshots illustrate the redesign in English with a sample vault, both on 2026-12-30; they are not an exhaustive catalog of the latest screens. The golden previews maintained under `androidApp/src/screenshotTestDefaultDebug/reference` are the regression snapshots. Refresh public marketing screenshots from a reviewed build on a sample vault when the visible UI changes.

Android, light and dark: projects, backlog, card of a task, editor.

![](screens/android-light.png)
![](screens/android-dark.png)

Android: new thought, card of a blocked task, choice of a priority, triage, files, choice of a vault.

![](screens/android-states.png)

Android at 200 % text.

![](screens/android-font-200.png)

macOS, light and dark: card of a task, editor.

![](screens/macos-light.png)
![](screens/macos-dark.png)

macOS: blocked task, draft.

![](screens/macos-states.png)
