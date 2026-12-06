# Design

How Steward looks, for people and agents. Every value lives once, as a token in `src/index.css` on top of
Tailwind's default theme. The brand blue is a token in the generated `src/brand.gen.css`. This file names
the tokens and never repeats a value.

`src/design-tokens.test.ts` fails `:steward:viteTest` on a class with a bracketed value that names no token,
and on a spacing step off the scale. A token of Tailwind's default theme counts as a token.

## Direction

- **Personality**: a quiet, dense console for one admin. Mouse and keyboard work on equal terms.
- **Foundation**: dark only, on neutral near-black. `primary` is the brand blue and the one accent.
- **Desktop first**: designed at 1280 to 1440 px. Every view reflows cleanly at 1024, 768 and 390 px. `useTier()` in
  `lib/viewport.ts` is the one width a script reads: `phone` below 768 px, `tablet` below 1024, `laptop` below 1280,
  `desktop` below 1600 and `wide` from 1600. A narrow
  view may hide a secondary column or docked preview, and never drops a function. _(reflow rules checked in
  `reflows-to-a-phone.test.ts`)_
- **Frame and sheet**: the shell frame holds the sidebar in the darkest tone. The workspace sits on it as one
  sheet in the page tone, with a hairline border and a radius, inset by 8 px on desktop and flush on a phone.
- **Depth**: hairlines separate cards and sections on the page tone. Floating surfaces and controls stand out
  as lighter neutral tones, with shadows on floating surfaces and stronger edges on controls.
- **Steward shows data, not explanatory text.** Its texts follow Wording in `CONVENTIONS.md`. A sentence
  stays only when it keeps a state honest ("Some of the readings could not be fetched") or reports an error.
  A confirmation keeps the one sentence that names what is lost.
- **Tooltips**: every tooltip is Steward's own (`Hint` or `Tip`), carrying only what the control does not
  show, such as a date, a name or a shortcut. The browser's `title` attribute is forbidden; a name for a
  screen reader is `aria-label`. _(checked in `no-native-tooltip.test.ts`)_

## Spacing

One scale for padding, margin, gap and space, in steps of `--spacing`: 1px, every 2px up to 12px,
every 4px up to 24px, every 8px up to 48px, then 64, 80, 96 and 128px. `SPACING_STEPS` in
`design-tokens.test.ts` lists these steps, and the test refuses any other.

- Parts that belong together are closer to each other than to the padding around them.
- Groups that do not belong together are further apart than that padding.
- One component keeps to few steps: one for its padding, one between its parts.
- `row` and `control` are 32 px with a fine pointer, raised to 40 px for a coarse pointer. `cell` is the
  horizontal padding of a table cell.
- `sidebar` is 15 rem wide. `rail` is 3.5 rem wide. `page-head` and `savebar` are 3 rem tall. On Translations, the sidebar collapses to the icon rail below 1600 px (`app/frames.tsx`, `ui/sidebar.tsx`) so the three panes keep room on 1280 to 1440 px screens.
- Field widths follow the value they hold: `field-xs` (6 rem), `field-sm` (10 rem), `field-md` (16 rem),
  `field-lg` (24 rem) or full width. A unit sits as a suffix inside the field. Labels sit above fields in
  one style, aligned on the section's grid.
- `max-w-page` is the widest a page's content grows. `max-w-person` is the widest a person grows in a row.
  `rows` is the width of a table's own box from which its rows fit; a narrower box draws each row as a card.
- `list` is the height of a scrolling list inside a page, dialog or drawer.
- `npc-canvas`, `npc-inspector` and `npc-node` size the NPC dialogue workspace below its head.
- `settings-workspace` is the height of a settings topic's frame below the page head and its tabs.
- `list-inspector` is the container width from which `ListInspector` places its list beside the inspector and enables sticky scrolling; above it, the list track clamps `--list-inspector-share` between `list-inspector-min` and `list-inspector-max` (`grid-cols-list-inspector`) while the inspector fills the rest. `inspector-fields` is the inspector inner width from which paired fields and `grid-cols-loadout` use wide columns.
- `map-split` is the container width from which Border and Spawn place the form beside the map (`inspector`,
  `gap-6` and `min-map`). `map-dialog-w` and `map-dialog-h` size the expanded map dialog above a phone.
  `grid-cols-corners` aligns corner rows (index and drag handle, X, Z and actions).
- `console-page` is the height of a service's Console page, so its log scrolls inside and the command input stays
  in view.
- `translations-workspace`, `translations-list` and `translations-preview` size the three-pane `Workspace` of Translations and Announcements.

## Surfaces

Surfaces stack in four levels. Page and cards share one tone, separated by hairlines. Contrast ratios between
levels, hairlines, control edges and text are enforced in `surface-contrast.test.ts`:

| Level    | What                                                                                  | Tokens                                                                  |
| -------- | ------------------------------------------------------------------------------------- | ----------------------------------------------------------------------- |
| frame    | the outer shell background and the sidebar                                            | `frame`, `sidebar`, `sidebar-border`                                    |
| page     | the workspace sheet, cards, sections, table rows on a phone and the console           | `background`, `foreground`, `card`, `card-foreground`, `muted`          |
| floating | a popover, a menu, a select, a tooltip, a dialog, a drawer, a toast                   | `popover`, `popover-foreground`                                         |
| control  | an input, a select, a secondary button, a pill, a keycap, a highlighted floating item | `control`, `control-foreground`, `control-hover`, `secondary`, `accent` |

- `frame` to `page`, `page` to `floating` and `floating` to `control` each measure at least 1.10:1. `control`
  measures at least 1.25:1 on `page`, and `control-hover` measures at least 1.10:1 on `control`.
- `sidebar` aliases `frame`, `card` and `muted` alias `background`, and `secondary` and `accent` alias
  `control`. No fifth surface tone exists. Cards separate from the page and each other by a 1 px `border`.
- Every hairline (`border` on page and cards, and `sidebar-border` on the frame) measures at least 1.5:1.
  `border-strong` draws high-contrast map outlines over terrain tiles.
- A control edge (`input`) measures at least 1.8:1 on `control` and 2.2:1 on page and cards.
- A nested surface's radius is the outer radius less the space between them, never more. `rounded-inherit`
  gives a scrolling viewport its box's radius.
- A modal surface has a backdrop in `overlay`. A non-modal surface has none.
- Every control shows focus as the same ring in `ring`.
- **Bordered elements are not nested.** Cards lie flat on the page, side by side. An inner card becomes a
  heading. _(a table inside a card checked in `no-card-around-a-table.test.ts`)_

## Colour

- **Only the theme's colours.** A colour value appears only in `src/index.css` and `src/brand.gen.css`.
  Content keeps its own colours: Minecraft chat colours, game and Discord preview surfaces, and user-picked
  colours. _(checked in `only-theme-colours.test.ts` and `design-tokens.test.ts`)_
- `primary` is the brand blue. It marks the one primary action of a view, links, the focus ring and
  selections. The active sidebar row uses a neutral control surface with `foreground` text, not blue.
- `primary-text` is a lighter tint of the brand blue with at least 4.5:1 contrast on every surface level. It
  sets links and selected text while `primary` fills buttons.
- **Calm status colour**: colour marks only states that need action (`destructive` red for broken,
  `warning` amber for look at it). Normal and idle states render in muted grey (`muted-foreground`).
  The one green is `healthy`: the dot of a running service whose latest health check passed, and of a
  checked network without alerts. A running service without a passing check, a current version, a
  completed run and an intended stop stay grey.
  Status elements use no translucent tinted fills and no coloured side borders. `destructive` and
  `destructive-hover` fill destructive buttons with at least 4.5:1 contrast against `destructive-foreground`.
  _(checked in `design-tokens.test.ts`)_
- **Problem cues**: open alerts from `/api/alerts` mark their navigation entry with a red or amber dot whose
  tooltip and accessible name state the cause, and the affected row, card or page head on the target page
  shows the same dot and cause. Steward keeps no separate Needs attention list.
- `muted-foreground` is secondary text (labels, dates, details) with at least 4.5:1 on every surface level.
- `mark` and `mark-wash` draw a placeholder in a text and the mark of hover text.
- `chart-1` to `chart-5` draw chart series. None is blue.
- `enchantment` draws an item's enchantment badges.
- `overlay` is the backdrop behind a dialog, sheet or drawer.

## Type

- `font-sans` (Inter) sets the interface, labels, body text, stats and numeric inputs.
- `font-heading` (Outfit) sets page titles, section headings and stat labels.
- `font-mono` uses the system monospace stack for console lines, commands, identifiers, keycaps, hex
  values and source files.
- `font-game` uses the bundled Monocraft face for rendered Minecraft text, including game previews,
  NPC dialogue and nametags. Figures and coordinates use Inter with tabular figures (`tnum`).
  Addresses, invites and time zones use Inter. _(checked in `font-roles.test.ts` and
  `faces-and-icons.test.ts`)_
- Seven type roles plus the badge floor at 11 px _(checked in `one-type-scale.test.ts`)_:
  - `text-title`: 20 px, page title in `PageHead`.
  - `text-topic`: 18 px, open settings topic heading (`h2`) below the page title.
  - `text-heading`: 15 px, section heading (`h3` inside a settings topic).
  - `text-body` (or `text-sm`): 14 px, body text and controls.
  - `text-label`: 13 px, form labels and compact rows.
  - `text-caption` (or `text-xs`): 12 px, metadata, timestamps and secondary hints.
  - `text-figure`: 24 px, prominent figures and stats.
  - `text-badge`: 11 px, compact badges and icon counts (the minimum text size).
  - `text-npc-title` (18 px) and `text-npc-body` (16 px): zoomed NPC dialogue canvas step cards.
  - `text-inline`: 0.75em, inline placeholder chip inside running text.
- Numbers in tables, inputs and `.tnum` elements use tabular figures.
- No class draws text in all capitals. _(checked in `no-uppercase-text.test.ts`)_

## Components

- **PageHead** (`components/steward/page-head.tsx`): one 48 px row with title, object state and actions (at
  most one primary), plus an optional underlined tab strip row. Every route uses it. _(checked in
  `one-page-head.test.ts`)_
- **PageTabs** (`components/steward/page-tabs.tsx`): a page's tabs. `useRouteTab` keeps the open tab in `?tab=`,
  leaves the default tab out of the URL and turns an old `#anchor` into its tab. `PageTabList` draws the strip in
  `PageHead`.
- **SplitView** and **Inspector** (`components/steward/split-view.tsx`, `components/steward/inspector.tsx`):
  a list or canvas beside a docked panel that edits the selection in place.
- **Workspace** (`components/steward/workspace.tsx`): the list, editor and preview of Translations and
  Announcements. `useWorkspaceLayout` docks all three from `desktop`, moves the preview into the list's column on
  a `laptop`, puts the list into a drawer on a `tablet` and shows one pane at a time on a `phone`.
- **Field** and **FormSection** (`components/steward/field.tsx`, `components/steward/form-section.tsx`):
  label, control, hint, default marker and error on one shared section grid so columns align across rows.
- **SaveBar** (`components/steward/save-bar.tsx`): the one docked 48 px footer bar of every draft (settings,
  translations, documents, building blocks and plugin files) showing change count, Discard, Save and blocking errors
  with a jump to the field. It registers the draft through `useDraftScope` (`lib/draft-scope.ts`), as the NPC editor and
  an announcement do for their own buttons, and the shell's one `Ctrl+S` saves the scope changed last.
- **DraftDot** (`components/steward/draft-dot.tsx`): the one mark of an unsaved draft, on a field, a list row and the
  sidebar entry of the page that holds it. `Ctrl+K` lists every unsaved draft under Unsaved.
- **Restart pending**: a saved setting or plugin file that waits for its service to restart marks the service page's
  head until the service starts again, beside an Apply and restart button that starts a Recreate run.
- **Settings kit** (`components/steward/settings-kit/`): what a settings topic is built from.
  `SettingsWorkspace` frames a topic with its title, a restart band and one `SaveBar` for every group it
  edits. The bound fields of `fields.tsx` read and write one typed value through `useSettingGroup`.
  `ListEditor` edits a list of records in place, `ListInspector` puts a list beside the fields of its
  selection, and `PlanView` draws world coordinates top-down with corners that move by drag or arrow keys.
  Every field of a group is registered in `lib/settings-registry.ts` under exactly one topic. _(checked in
  `every-setting-has-a-control.test.ts`)_ A topic has one home: its service's Settings tab, or the operational page
  where its effect shows (`home`), such as prices on Payments and alert thresholds on the Journal. `TOPICS` lists the
  topics in the order an admin reaches for them, which orders each Settings sidebar. `Ctrl+K` finds every setting, and
  `is:changed` or `is:env` narrows it to changed or environment-pinned ones.
- **EmptyState** (`components/steward/empty-state.tsx`): one line of text and an optional action, with no
  dashed box. _(checked in `one-empty-state.test.ts`)_
- **Badge** (`components/ui/badge.tsx`) and **StatusBadge** (`components/steward/status.tsx`): `StatusBadge`
  renders a small dot plus the word across five tones (`down` red, `warn` amber, `healthy` with a green dot
  and grey text, `ok` and `idle` muted grey)
  with no translucent tinted fill or coloured border. `AlertDot` and `AlertCue` share the same red and amber
  dots for navigation and target-page problem cues. A run, a run stage, an artefact resolve status or a payment
  status renders as `<Status domain value>`, whose tone comes from `statusOf(domain, value)`. An unknown value is
  neutral and never green. `CountBadge` shows the item count beside a list heading or a filter trigger.
- **Toasts** (`lib/notify.ts`, `app/pack-save-watcher.tsx`): `notify.saved(title, note?)` reports a change that took effect and
  `notify.failed(error, title?)` reports a failure with the error's message below the action's name. A resource pack
  publication triggered by an editor save shows at most one non-focus-stealing action toast with an Apply to SMP button
  that opens the shared confirmation dialog; it expires after five minutes and withdraws when superseded or ineligible.
- **Segmented** (`components/steward/segmented.tsx`): compact option group with a clear selected state.
- **Lists** (`lib/list-state.ts`, `components/steward/filter-bar.tsx`): a list keeps its search, filters, order
  and page in the URL through `useListState`, whose keys the route keeps with `listSearch`. Its filters sit in one
  `FilterMenu` beside the `SearchField`, and a change of either goes back to the first page.
- **ListRow** (`components/steward/list-row.tsx`): 32 px selectable row for lists.
- **Toolbar** (`components/steward/toolbar.tsx`): compact control strip. Icon-only buttons live in toolbars
  or row action slots and always carry a `Hint` naming the action and shortcut.
- **RowActions** (`components/steward/row-actions.tsx`): shared overflow menu on `DropdownMenu` with a `Hint`
  tooltip on its trigger, regular actions above a separator and destructive actions below in plain red text.
- **Kbd** (`components/steward/kbd.tsx`): keycap mark for shortcuts.
- **Button** (`components/ui/button.tsx`): `default` for the one primary action, `secondary` and `outline`
  beside it, `ghost` for quiet actions, `destructive` for data loss, `link` in prose.
- **Panel** (`components/steward/panel.tsx`), **Card** (`components/ui/card.tsx`), **DataTable**
  (`components/steward/data-table.tsx`), **ResponsiveDialog** (`components/ui/responsive-dialog.tsx`),
  **ScrollArea** (`components/ui/scroll-area.tsx`), **Icons** (`components/ui/icons.tsx`) and **Term icons**
  (`components/steward/term-icons.tsx`).

## Keyboard

Every global shortcut is declared once in `src/lib/shortcuts.ts`, shown in its control's `Hint` and listed in
the `?` shortcut sheet (`src/app/shortcuts-sheet.tsx`). Global `keydown` listeners outside the registry fail
the build. _(checked in `shortcuts-are-listed.test.ts`)_

| Key                                     | Effect                                                                                                              |
| --------------------------------------- | ------------------------------------------------------------------------------------------------------------------- |
| `Ctrl/Cmd + K`                          | Open command palette                                                                                                |
| `Ctrl/Cmd + B`                          | Toggle sidebar and icon rail                                                                                        |
| `G` then a letter                       | Go to a sidebar page, `G H` to the Hunger Games                                                                     |
| `Ctrl/Cmd + S`                          | Save the draft changed last, or jump to its first error                                                             |
| `Ctrl/Cmd + F`                          | Find in the service console                                                                                         |
| `Ctrl/Cmd + Enter`                      | Save and open the next filtered item on Translations                                                                |
| `/`                                     | Focus the search field of Translations or of the page's main list                                                   |
| `ArrowDown`, `ArrowUp`, `J`, `K`        | Move selection in Translations or in the main list, a `DataTable` with `keyboard` (NPCs, Users)                     |
| `Ctrl/Cmd + Z`, `Shift`, `Ctrl/Cmd + Y` | Undo and redo in the NPC dialogue editor                                                                            |
| `Delete`, `Backspace`, `Enter`          | Delete or edit the selected step in NPC dialogue; `Enter` opens the selected row or focuses the Translations editor |
| `Escape`                                | Clear selection or cancel a drag in NPC dialogue; return to the search field or clear search on Translations        |
| Arrow keys, with `Shift` for ten blocks | Move the focused corner in a `PlanView`                                                                             |
| `Insert`, `Delete`                      | Add or remove a corner in a `PlanView`                                                                              |
| `Alt` + `Up` or `Down`, `Enter`         | Move a `ListEditor` row, or go down its column                                                                      |
| `Alt + N`                               | Focus the notification region                                                                                       |
| `?`                                     | Open the keyboard shortcuts sheet                                                                                   |

## States

- **Loading**: `Skeleton` and `SkeletonText` through `QueryState`. _(checked in `one-waiting-state.test.ts`)_
- **Empty**: `EmptyState` renders one quiet line and an optional action, never a dashed box.
- **Error**: `Failure` reports the cause with a retry action. Field errors appear directly beneath the field
  and link from `SaveBar`.
- **Dirty draft**: changed fields carry a default marker, `SaveBar` counts changes and binds `Ctrl+S`.

## Content

The message and document previews (`components/steward/message-editor/preview.tsx` and
`document-preview.tsx`) and Discord text editor (`visual-editor.tsx`) follow the game's and Discord's own
look. Their classes that `design-tokens.test.ts` and `one-type-scale.test.ts` exempt follow the game and
Discord, not this file.

## Decisions

| Decision                                                   | Why                                                                                |
| ---------------------------------------------------------- | ---------------------------------------------------------------------------------- |
| Four surface levels with ratio tests                       | Flat cards use hairlines while floating surfaces and controls keep distinct tones. |
| Separate `primary-text` token                              | Brand blue fills buttons while a lighter tint meets 4.5:1 on every surface.        |
| Desktop first with explicit reflow                         | Admin work happens at a desk; narrow screens reflow cleanly without compromise.    |
| `cn` comes from `lib/utils.ts`, configured with the tokens | Prevents `tailwind-merge` from reading custom `text-*` sizes as colours.           |
| Separate technical and game monospace                      | Keeps stat rows in one readable tabular face while preserving game identity.       |
| Central shortcut registry                                  | Prevents conflicting listeners and keeps the `?` sheet accurate by construction.   |
