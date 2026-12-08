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
  sheet in the page tone, with a 1 px hairline border (`border-border`) and `rounded-xl`, inset by 8 px on desktop and flush on a phone.
- **Depth**: cards and subtle containers sit on the quiet `card` tone with a 1 px `border-border` hairline and `rounded-lg`. Floating surfaces (`popover`) stand above cards with a 1 px `border-border` and shadows (`shadow-xl` on modals and drawers, `shadow-md` on popovers and menus). Modals dim the backdrop with `bg-overlay/50` and use no backdrop blur. Controls sit on `control` with `rounded-md` and `border-input`.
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
- `row` and `control` are 32 px with a fine pointer, raised to 40 px for a coarse pointer. `control-compact` is 24 px for inline and table actions on a fine pointer and raises to 40 px on a coarse pointer. Interactive controls use only these two fine-pointer heights (32 px default, 24 px compact). `cell` is the
  horizontal padding of a table cell.
- `sidebar` is 15 rem wide. `rail` is 3.5 rem wide. `page-head` and `savebar` are 3 rem tall. Across every route, the sidebar collapses to the icon rail below 1280 px (`app/frames.tsx`, `ui/sidebar.tsx`), and `ServiceSettings` keeps its topic list behind a compact picker drawer below 1280 px.
- Field widths follow the value they hold: `field-xs` (6 rem), `field-sm` (10 rem), `field-md` (16 rem),
  `field-lg` (24 rem) or full width. Numeric fields use `field-xs` or `field-sm` so units sit beside values. A unit sits as a suffix inside the field. Labels sit above fields in
  one style, aligned on the section's grid.
- Page widths follow two archetypes (`PAGE_WIDTH` in `app/frames.tsx`): `max-w-page` for multi-column tables, streams and split or three-pane workspaces, and `max-w-4xl` (`PAGE_WIDTH.reading`) for left-aligned form bodies under a full-width `PageHead` (Account body and embedded Settings tabs). `PageHead` spans the full page width on every route. `PageHead` to body spacing (`PAGE_GAP`) is 16 px on standard pages and 12 px on viewport workspaces, and major sections inside a page body use `SECTION_GAP` (24 px). `max-w-person` is the widest a person grows in a row.
  `rows` (`--container-rows`, 44 rem) is the width of a table's own box from which its rows fit; a narrower box draws each row as a card.
- Motion tokens live in `src/index.css`: `--duration-fast` (100 ms for overlays, menus, tooltips and sidebar label fades), `--duration-base` (150 ms for controls and hover states), `--duration-shell` (200 ms for sidebar and drawer motion) and `--ease-out`. Interactive controls transition explicit properties rather than `transition-all`. JavaScript scrolling reads `scrollBehavior()` from `lib/motion.ts` so `prefers-reduced-motion: reduce` disables smooth scrolling, and reduced motion replaces spinner rotation with a slow opacity pulse.
- `list` is the height of a scrolling list inside a page, dialog or drawer.
- Viewport-filling workspaces (Translations, Announcements, Service Console, desktop NPC dialogue canvas and desktop `ServiceSettings`) size through a flex column (`min-h-0 flex-1` with `data-viewport-frame`) inside the shell's `--app-height` frame instead of fixed `calc(...)` heights.
- `npc-inspector` and `npc-node` size the NPC dialogue inspector and step cards.
- `list-inspector` is the container width from which `ListInspector` places its list beside the inspector with a vertical divider and enables sticky scrolling; above it, the list track clamps `--list-inspector-share` between `list-inspector-min` and `list-inspector-max` (`grid-cols-list-inspector`) while the inspector fills the rest. `inspector-fields` is the inspector inner width from which paired fields and `grid-cols-loadout` use wide columns.
- `map-split` (`--container-map-split`, 48 rem) is the container width from which Border and Spawn place the form beside the map (`inspector` and `min-map` separated by a continuous vertical divider). `map-dialog-w` and `map-dialog-h` size the expanded map dialog above a phone.
  `grid-cols-corners` aligns corner rows (index and drag handle, X, Z and actions).
- `translations-list` and `translations-preview` size the side panes of the three-pane `Workspace` of Translations and Announcements.

## Surfaces

Surfaces stack in five neutral near-black levels. Contrast ratios between levels, hairlines, control edges and text are enforced in `surface-contrast.test.ts`:

| Level    | What                                                                                      | Tokens                                                                  |
| -------- | ----------------------------------------------------------------------------------------- | ----------------------------------------------------------------------- |
| frame    | the outer shell background and the sidebar                                                | `frame`, `sidebar`, `sidebar-border`                                    |
| page     | the workspace sheet and full-bleed editors                                                | `background`, `foreground`                                              |
| card     | cards, summary cards, inspector panels, consoles, table cards on a phone and subtle wells | `card`, `card-foreground`, `muted`                                      |
| floating | a popover, a menu, a select, a tooltip, a dialog, a drawer, a toast                       | `popover`, `popover-foreground`                                         |
| control  | an input, a select trigger, a secondary button, a pill, a keycap, a highlighted item      | `control`, `control-foreground`, `control-hover`, `secondary`, `accent` |

- `frame` to `page` measures at least 1.10:1, `page` to `card` at least 1.04:1, `card` to `floating` at least 1.05:1, `page` to `floating` at least 1.10:1, `floating` to `control` at least 1.10:1, `control` to `page` at least 1.25:1, and `control-hover` to `control` at least 1.10:1.
- `sidebar` aliases `frame`, `muted` aliases `card`, `secondary` aliases `control`, and `secondary-hover` and `accent` alias `control-hover`. Every interactive hover on a `secondary` control moves to `control-hover` or `accent`.
- Hairlines stay quiet and legible: `sidebar-border` measures at least 1.25:1 on `sidebar`, and `border` measures at least 1.25:1 on `background` and at least 1.20:1 on `card`. `border-strong` draws high-contrast map outlines over terrain tiles.
- Control edges (`input`) measure at least 1.30:1 on `control` and at least 1.50:1 on `background` and `card`, strictly stronger than `border` without wireframe noise.
- One nested radius scale holds across containers: `rounded-xl` for the outer shell sheet, `rounded-lg` for cards, containers, workspaces, consoles and dialogs, `rounded-md` for controls, and `rounded-sm` for inner chips and keycaps. `rounded-inherit` gives a scrolling viewport its box's radius.
- A modal surface has a `bg-overlay/50` backdrop with no blur and `shadow-xl`. A non-modal surface has no backdrop. Floating modals never embed darker `background` or `card` boxes inside `popover`.
- Every control shows focus as the same ring in `ring`.
- **Bordered elements are not nested.** Cards lie flat on the page, side by side. An inner card becomes a
  heading or a hairline divider. _(a table inside a card checked in `no-card-around-a-table.test.ts`)_

## Colour

- **Only the theme's colours.** A colour value appears only in `src/index.css` and `src/brand.gen.css`.
  Content keeps its own colours: Minecraft chat colours, game and Discord preview surfaces, and user-picked
  colours. _(checked in `only-theme-colours.test.ts` and `design-tokens.test.ts`)_
- `primary` is the brand blue. It marks the one primary action of a view, links, the focus ring and
  selections. A disabled primary button switches to the neutral `control` surface with `muted-foreground` text and a `border-border` hairline, carrying a `Hint` explaining why it is blocked. The active sidebar row uses a neutral control surface with `foreground` text, not blue.
- `primary-text` is a lighter tint of the brand blue with at least 4.5:1 contrast on every surface level including `control-hover`. It sets links and selected text while `primary` fills buttons.
- `destructive-text` is a lighter red with at least 4.5:1 contrast on every surface level including `control-hover`. Every destructive text, error message, alert cue, failed status label and destructive menu item uses `destructive-text`. `destructive` and `destructive-hover` fill destructive buttons with at least 4.5:1 contrast against `destructive-foreground`.
- **Calm status colour**: colour marks states that need action (`destructive` red dot and `destructive-text` for broken, `warning` amber for look at it) and active positive states (`success` / `healthy` green dot with crisp `foreground` text for verified health, Active, Configured, Done, Paid and Up to date). Inactive, expired, revoked, optional unset and nothing-to-do states (`idle`) stay in `muted-foreground` without a coloured dot.
  Status elements use no translucent tinted fills and no coloured side borders. _(checked in `design-tokens.test.ts`)_
- **Problem cues**: open alerts from `/api/alerts` mark their navigation entry with a red or amber dot whose
  tooltip and accessible name state the cause, and the affected row, card or page head on the target page
  shows the same dot and cause. Steward keeps no separate Needs attention list.
- `muted-foreground` is secondary text (labels, dates, details) with at least 4.5:1 on every surface level including `control-hover`.
- `mark` and `mark-wash` draw a placeholder in a text and the mark of hover text.
- `chart-1` to `chart-5` draw chart series. None is blue.
- `enchantment` draws an item's enchantment badges.
- `overlay` is the backdrop behind a dialog, sheet or drawer.

## Type

- `font-sans` (Inter Variable with system symbol and emoji fallbacks) sets all interface chrome, headings, labels, body text, stats and numeric inputs.
- `font-mono` (bundled JetBrains Mono Variable) sets console lines, commands, identifiers, keycaps, hex
  values and source files.
- `font-game` uses the bundled Monocraft face strictly for rendered Minecraft previews, including game previews,
  NPC dialogue and nametags, never for text editing fields. Figures and coordinates use Inter with tabular figures (`tnum`).
  Addresses, invites and time zones use Inter. _(checked in `font-roles.test.ts` and
  `faces-and-icons.test.ts`)_
- Seven type roles with explicit integer-grid line heights and weights, zero duplicate aliases (`text-sm` and `text-xs` are forbidden) and zero 1 px micro-steps _(checked in `one-type-scale.test.ts`)_:
  - `text-figure`: 24 px / 32 px semibold, restricted strictly to numeric KPIs and counts, never dates or prose.
  - `text-title`: 20 px / 28 px semibold, page title (`h1`) in `PageHead`.
  - `text-heading`: 16 px / 24 px semibold, section heading (`h2`) for `Panel` titles, settings topics, cards, inspectors and dialogs.
  - `text-subhead`: 14 px / 20 px semibold, subhead (`h3`) for `FormSection` titles and subsection headings.
  - `text-body`: 14 px / 20 px regular, body text, controls and table cells.
  - `text-caption`: 12 px / 16 px regular, muted table headers (`TableHead`), metadata, timestamps, secondary hints and compact labels. Service console log lines pair `text-caption` with `leading-5` (12 px / 20 px) for multi-line readability.
  - `text-badge`: 11 px / 16 px medium, compact badges and icon counts (the minimum text size).
  - `text-npc-title` (18 px / 28 px) and `text-npc-body` (16 px / 24 px): zoomed NPC dialogue canvas step cards.
  - `text-inline`: 0.75em / 1, inline placeholder chip inside running text.
- Numbers in tables, inputs and `.tnum` elements use tabular figures.
- No class draws text in all capitals. _(checked in `no-uppercase-text.test.ts`)_
- **Icons**: every Pixelarticon renders with `shape-rendering="crispEdges"` strictly at integer grid multiples of its 24x24 pixel matrix: `size-3` (12 px) for inline, button, table, toolbar and navigation icons, and `size-6` (24 px) for empty states and hero marks. _(checked in `faces-and-icons.test.ts`)_

## Components

- **PageHead** (`components/steward/page-head.tsx`): one 48 px row with unified left `back` slot, title, object state and actions (at
  most one primary), plus an optional underlined tab strip row with horizontal scroll fades. Every route uses it. _(checked in
  `one-page-head.test.ts`)_
- **PageTabs** (`components/steward/page-tabs.tsx`): a page's tabs. `useRouteTab` keeps the open tab in `?tab=`,
  leaves the default tab out of the URL and turns an old `#anchor` into its tab. `PageTabList` draws the strip in
  `PageHead`. Mouse clicks on `TabsTrigger` keep roving focus while suppressing the pointer focus ring.
- **Inspector** (`components/steward/inspector.tsx`):
  a docked panel beside a list or canvas that edits the selection in place. `Inspector`, `ListInspector`, `ServiceSettings` and `Workspace` share one pane header height (`min-h-page-head`), hairline vertical dividers (`border-border`) and neutral selection grammar (`bg-control` with a 2 px `bg-primary` leading indicator).
- **Workspace** (`components/steward/workspace.tsx`): the list, editor and preview of Translations and
  Announcements. `useWorkspaceLayout` docks all three from `desktop`, moves the preview into the list's column on
  a `laptop`, puts the list into a drawer on a `tablet` and shows one pane at a time on a `phone`. Multi-language field grids split into two columns from `@4xl`, and formatting toolbars wrap cleanly without horizontal clipping.
- **Field** and **FormSection** (`components/steward/field.tsx`, `components/steward/form-section.tsx`):
  label, control, unified `QuestionIcon` help and hint triggers, compact override dot with inline trailing revert icon, and error on one shared section grid so columns align across rows.
- **SaveBar** (`components/steward/save-bar.tsx`): the one docked 48 px footer bar of every draft (settings,
  translations, documents, building blocks and plugin files) showing change count, Discard, Save and blocking errors
  with a jump to the field. It stays hidden everywhere when the draft is clean. It registers the draft through `useDraftScope` (`lib/draft-scope.ts`), as the NPC editor and
  an announcement do for their own buttons, and the shell's one `Ctrl+S` saves the scope changed last.
- **DraftDot** (`components/steward/draft-dot.tsx`): the one mark of an unsaved draft, on a field, a list row and the
  sidebar entry of the page that holds it. `Ctrl+K` lists every unsaved draft under Unsaved.
- **Restart pending**: a saved setting or plugin file that waits for its service to restart marks the service page's
  head until the service starts again, beside an Apply and restart button that starts a Recreate run.
- **Settings kit** (`components/steward/settings-kit/`): what a settings topic is built from.
  `SettingsWorkspace` frames a topic with its title, one quiet metadata line, a restart band and one dirty-only `SaveBar` for every group it
  edits. Embedded topics omit horizontal outer padding so sections align flush with `PageHead`. The bound fields of `fields.tsx` read and write one typed value through `useSettingGroup`.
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
  renders across five tones (`down` red dot and `destructive-text`, `warn` amber dot and text, `healthy` and `ok`
  green dot and `foreground` text, `idle` muted grey text with no coloured dot)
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
  `FilterMenu` beside the `SearchField` with explicit checkmarks on active choices and scroll fade cues on overflow, and a change of either goes back to the first page.
- **ScrollFade** (`components/steward/scroll-fade.tsx`): shared `useScrollFade` hook for horizontal strips (`PageHead` tabs, `MilestonesTrackList`) and scrollable overlays (`CommandList`, `FilterMenu`).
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

| Decision                                                   | Why                                                                                     |
| ---------------------------------------------------------- | --------------------------------------------------------------------------------------- |
| Five surface levels with ratio tests                       | Cards sit on a quiet surface tier while floating surfaces and controls stay distinct.   |
| Separate `primary-text` and `destructive-text` tokens      | Brand blue and destructive red fill buttons while lighter tints meet 4.5:1 on surfaces. |
| Inter for all chrome, bundled JetBrains Mono for code      | Keeps headings, labels and technical strings crisp without font switching or fallback.  |
| Integer-grid Pixelarticons with `crispEdges`               | Rendering 24x24 pixel glyphs at 12 px or 24 px prevents subpixel blur.                  |
| Two fine-pointer control heights (32 px and 24 px)         | Eliminates height drift across buttons, inputs, selects, tabs and compact actions.      |
| Desktop first with explicit reflow                         | Admin work happens at a desk; narrow screens reflow cleanly without compromise.         |
| `cn` comes from `lib/utils.ts`, configured with the tokens | Prevents `tailwind-merge` from reading custom `text-*` sizes as colours.                |
| Separate technical and game monospace                      | Keeps stat rows in one readable tabular face while reserving Monocraft for previews.    |
| Central shortcut registry                                  | Prevents conflicting listeners and keeps the `?` sheet accurate by construction.        |
