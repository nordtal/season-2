import { readFileSync, readdirSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

import { assert, describe, expect, it } from "vitest"

const source = path.resolve(path.dirname(fileURLToPath(import.meta.url)))

/**
 * Every view that loads data waits through `QueryState`. Only `Loading` is guarded, because `isPending` and `Failure` also serve mutations.
 */
const QUERIES = /from "@\/lib\/queries"/
const GATE = /from "@\/components\/steward\/query-state"/
const FLAT_BARS = /<Loading\b/

/** Files that read from `@/lib/queries` and draw no waiting shape, each with its reason. */
const NO_WAITING_SHAPE = new Map<string, string>([
  [
    "app/alert-announcer.tsx",
    "Renders an sr-only polite live region with no visible placeholder to reserve while /api/alerts loads.",
  ],
  [
    "app/translation-hits.tsx",
    "Its rows are the command palette's, which says it is still reading while the search is pending.",
  ],
  [
    "app/app-sidebar.tsx",
    "Every label but the services' comes from navigation.ts. The service rows wait for /api/topology as" +
      " skeleton rows of their own shape, and HealthDot in components/steward/status.tsx draws its own.",
  ],
  ["app/pending-indicator.tsx", "The shell shows the indicator only while drafts or pending restarts exist."],
  [
    "components/steward/announcement-draft-actions.tsx",
    "It imports only the type of useSendAnnouncement and draws buttons for a draft the admin already has. Nothing" +
      " here waits to draw.",
  ],
  [
    "components/steward/announcement-receipt.tsx",
    "useGuildChannels only resolves channel names on a receipt already loaded by Announcements; channel ids show" +
      " until the list arrives.",
  ],
  [
    "components/steward/document-save-bar.tsx",
    "It draws its SaveBar only for a draft the admin already has, and its drawing only adds the draft's problems to" +
      " it. Nothing here waits to draw.",
  ],
  [
    "components/steward/recreate.tsx",
    "useAskForRun is a mutation, and useAgent only gates the button, whose title says when its state is not" +
      " known yet. Nothing here waits to draw.",
  ],
  [
    "components/steward/console.tsx",
    "useConsole is a mutation. The log is a stream, not a query, and says" +
      ' "Waiting for the log" in its own window until the first line arrives.',
  ],
  ["components/steward/active-run-strip.tsx", "The shell shows the strip only while a run is open."],
  [
    "components/steward/settings-kit/schedule-fields.tsx",
    "The schedule fields draw with their settings group. Only the preview waits for the schedule time zone.",
  ],
  ["app/hold-key.tsx", "useHoldKey is a mutation. Nothing here is read."],
  [
    "app/user-menu.tsx",
    "useEndStepUp is a mutation. The step-up row reads the /api/me the shell has already waited for.",
  ],
  ["pages/person-smp.tsx", "useSetAura and useSetSpins are mutations. The dialogs read the person they are given."],
  [
    "pages/access-person.tsx",
    "The dialogs draw with the person and fields they already have. The grant preview adds one line after a valid day count.",
  ],
  ["app/security-key.tsx", "useRegisterKey is a mutation. Nothing here is read."],
  [
    "components/steward/message-editor/rich-field.tsx",
    "The glyphs only draw the glyph pills and fill the glyph menu; until they arrive a glyph shows as its name.",
  ],
  [
    "app/step-up.tsx",
    "useMe is read for one number in a sentence, behind a default of five minutes. There is no" +
      " surface to reserve.",
  ],
  [
    "components/steward/message-editor/short-text-editor.tsx",
    "The syntax, examples, glyphs and live check enrich fields drawn from the start; the page waited for the texts.",
  ],
  [
    "components/steward/translations-view.tsx",
    "useGameAction is a mutation and useTranslationBlocks enriches the already loaded texts with custom building blocks; the page waited for the texts.",
  ],
  [
    "components/steward/game-actions.tsx",
    "useGameAction is a mutation behind ActionDialog. Nothing here waits to draw.",
  ],
  [
    "components/steward/game-item.tsx",
    "The catalogue only names an item's enchantments and translated text, which show by their id until it arrives;" +
      " the tile or dialog that draws the item waited for its group.",
  ],
  [
    "components/steward/stack-details.tsx",
    "The snapshot or receipt supplies the stack. The catalogue adds names and an icon to facts already drawn.",
  ],
  [
    "components/steward/settings-topics/duel-kits.tsx",
    "useGameData only enriches duel kit icons and loadout item names; SettingsWorkspace handles the loading state.",
  ],
  [
    "components/steward/settings-kit/fields.tsx",
    "useGameData only resolves optional choice icons in SelectSetting; SettingsWorkspace handles the loading state.",
  ],
  [
    "components/steward/settings-topics/milestone-objectives.tsx",
    "useGameData only hides or labels statistic subjects inside an already loaded milestone; SettingsWorkspace handles the loading state.",
  ],
  [
    "components/steward/settings-topics/milestone-track-list.tsx",
    "useResetTrack is a mutation behind the reset confirmation dialog. Nothing here waits to draw.",
  ],
  [
    "components/steward/settings-topics/milestones.tsx",
    "useGameData only enriches milestone icons and subject scope; SettingsWorkspace handles the loading state.",
  ],
  [
    "components/steward/settings-topics/wheel.tsx",
    "useGameData only enriches wheel prize icons and names; SettingsWorkspace handles the loading state.",
  ],
  [
    "components/steward/settings-topics/worlds.tsx",
    "useService reads SMP's start time only to flag stale catalogue suggestions; SettingsWorkspace handles the loading state.",
  ],
])

/** The views that still draw flat grey bars, each with its reason. */
const FLAT_BARS_ALLOWED = new Map<string, string>([
  [
    "pages/operations.tsx",
    "The run being looked up is one row out of a list, so there is no shape to draw until it is" +
      " known which run it is. The card holds its height instead.",
  ],
])

function sourceFiles(directory: string): string[] {
  const found: string[] = []
  for (const entry of readdirSync(directory, { withFileTypes: true })) {
    const full = path.join(directory, entry.name)
    if (entry.isDirectory()) {
      found.push(...sourceFiles(full))
    } else if (entry.name.endsWith(".tsx") && !entry.name.includes(".test.")) {
      found.push(full)
    }
  }
  return found
}

/** A `.ts` file has no layout for a skeleton. */
function views(): { relative: string; text: string }[] {
  return sourceFiles(source).map((file) => ({
    relative: path.relative(source, file),
    text: readFileSync(file, "utf8"),
  }))
}

function withoutTheGate(): string[] {
  return views()
    .filter(({ relative }) => !NO_WAITING_SHAPE.has(relative))
    .filter(({ text }) => QUERIES.test(text) && !GATE.test(text))
    .map(({ relative }) => relative)
}

function drawingFlatBars(): string[] {
  return views()
    .filter(({ relative }) => relative !== "components/steward/query-state.tsx")
    .filter(({ relative }) => !FLAT_BARS_ALLOWED.has(relative))
    .filter(({ text }) => FLAT_BARS.test(text))
    .map(({ relative }) => relative)
}

describe("one waiting state, and it is QueryState", () => {
  it("has no view that fetches without importing the thing that draws the wait", () => {
    assert.deepEqual(
      withoutTheGate(),
      [],
      "These files read from @/lib/queries and never import @/components/steward/query-state, so" +
        " whatever they fetch appears out of nothing. Draw the waiting shape through QueryState -" +
        " or, if there is genuinely nothing to reserve, say so in NO_WAITING_SHAPE with the" +
        " reason.\n\n" +
        withoutTheGate().join("\n"),
    )
  })

  it("has no view drawing flat grey bars of its own", () => {
    assert.deepEqual(
      drawingFlatBars(),
      [],
      "These files draw <Loading> themselves, which knows nothing about the layout under it, so" +
        " it cannot resemble it. Pass the shape to QueryState instead - or, if the shape is" +
        " genuinely unknowable before the data (a form whose fields come from the answer), name" +
        " the file in FLAT_BARS_ALLOWED with the reason.\n\n" +
        drawingFlatBars().join("\n"),
    )
  })

  /** A broken path would make both rules above pass by finding nothing. */
  it("actually reads the sources, so an empty result means something", () => {
    const all = views()
    expect(all.length).toBeGreaterThan(40)
    expect(all.filter(({ text }) => QUERIES.test(text)).length).toBeGreaterThan(20)
    expect(all.some(({ relative }) => relative === "components/steward/query-state.tsx")).toBe(true)
  })

  /** An exemption that a file no longer needs is stale. */
  it("has no exemption that is already stale", () => {
    const stale: string[] = []
    const byName = new Map(views().map((view) => [view.relative, view.text]))
    for (const [relative, reason] of NO_WAITING_SHAPE) {
      const text = byName.get(relative)
      if (text === undefined) stale.push(`${relative} (${reason}) no longer exists`)
      else if (!QUERIES.test(text)) {
        stale.push(`${relative} (${reason}) no longer reads anything - drop the exemption`)
      } else if (GATE.test(text)) {
        stale.push(`${relative} (${reason}) goes through the gate now - drop the exemption`)
      }
    }
    for (const [relative, reason] of FLAT_BARS_ALLOWED) {
      const text = byName.get(relative)
      if (text === undefined) stale.push(`${relative} (${reason}) no longer exists`)
      else if (!FLAT_BARS.test(text)) {
        stale.push(`${relative} (${reason}) draws no flat bars any more - drop the exemption`)
      }
    }
    expect(stale).toEqual([])
  })
})
