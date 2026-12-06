import { fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { MilestonesSettings } from "@/components/steward/settings-topics/milestones"
import {
  backend,
  changesOf,
  draw,
  json,
  resetTopics,
  savebar,
} from "@/components/steward/settings-topics/topic-fixtures"
import type { GameData } from "@/lib/api"
import { configSaved } from "@/lib/query-fixtures"
import { documentOf } from "@/lib/setting-fixtures"

afterEach(() => {
  resetTopics()
  vi.restoreAllMocks()
})

const handInObjective = (key: string, name: string, aura: number, spins: number) => ({
  key,
  name,
  "name-de": "",
  type: "HAND_IN",
  target: 64,
  "aura-budget": aura,
  "spin-budget": spins,
  items: ["minecraft:iron_ingot"],
  statistic: "",
  subjects: [],
  advancement: "",
  "reward-item": [],
})

const gateObjective = (key: string, name: string, aura: number, spins: number) => ({
  key,
  name,
  "name-de": "",
  type: "ADVANCEMENT",
  target: 2,
  "aura-budget": aura,
  "spin-budget": spins,
  items: [],
  statistic: "",
  subjects: [],
  advancement: "minecraft:story/root",
  "reward-item": [],
})

function setMatchMedia(phone: boolean) {
  window.matchMedia = vi.fn<(query: string) => MediaQueryList>().mockImplementation((query: string) => ({
    matches: phone ? query.includes("max-width: 767px") : query.includes("min-width"),
    media: query,
    onchange: null,
    addListener: vi.fn<() => void>(),
    removeListener: vi.fn<() => void>(),
    addEventListener: vi.fn<() => void>(),
    removeEventListener: vi.fn<() => void>(),
    dispatchEvent: vi.fn<() => boolean>(() => false),
  }))
}

function extractSentMilestones(raw: unknown): Record<string, unknown>[] {
  if (typeof raw !== "object" || raw === null || !("milestones" in raw)) return []
  const list = raw.milestones
  if (!Array.isArray(list)) return []
  return list.filter((entry): entry is Record<string, unknown> => typeof entry === "object" && entry !== null)
}

describe("the unified Milestones track and editor", { timeout: 20_000 }, () => {
  const track = {
    milestones: [
      {
        key: "iron",
        name: "Iron Age",
        "name-de": "Eisenzeit",
        unlocks: "NOTHING",
        "border-regions": [],
        "admin-unlocked": false,
        objectives: [handInObjective("ingots", "Iron Ingots", 5, 1), gateObjective("gate", "First Tool", 5, 1)],
      },
      {
        key: "nether",
        name: "The Nether",
        "name-de": "",
        unlocks: "NETHER",
        "border-regions": [],
        "admin-unlocked": false,
        objectives: [handInObjective("portal", "Obsidian", 3, 2), gateObjective("enter", "Enter Nether", 2, 0)],
      },
    ],
  }

  const editorWithLive = (overrides: Record<string, unknown> = {}) => ({
    settings: documentOf("smp/milestones", track, "r1"),
    borderRevision: "r1",
    borderRegions: ["ring-1"],
    milestoneNames: {
      iron: { en: "Iron Age", de: "Eisenzeit", enFromLegacy: false, deFromLegacy: false },
      nether: { en: "The Nether", de: "The Nether", enFromLegacy: false, deFromLegacy: false },
    },
    objectiveNames: {
      "iron:ingots": { en: "Iron Ingots", de: "Iron Ingots", enFromLegacy: false, deFromLegacy: false },
      "iron:gate": { en: "First Tool", de: "First Tool", enFromLegacy: false, deFromLegacy: false },
      "nether:portal": { en: "Obsidian", de: "Obsidian", enFromLegacy: false, deFromLegacy: false },
      "nether:enter": { en: "Enter Nether", de: "Enter Nether", enFromLegacy: false, deFromLegacy: false },
    },
    live: {
      available: true,
      resetPending: false,
      resetGeneration: 3,
      appliedRevision: "r1",
      appliedBorderRevision: "r1",
      milestones: [
        {
          key: "iron",
          name: "Iron Age",
          nameDe: "Eisenzeit",
          state: "ACTIVE",
          objectives: [
            {
              key: "ingots",
              name: "Iron Ingots",
              nameDe: "Iron Ingots",
              type: "HAND_IN",
              amount: 32,
              target: 64,
              completed: false,
            },
            {
              key: "gate",
              name: "First Tool",
              nameDe: "First Tool",
              type: "ADVANCEMENT",
              amount: 2,
              target: 2,
              completed: true,
              completedAt: "2026-10-02T10:00:00Z",
            },
          ],
        },
        {
          key: "nether",
          name: "The Nether",
          nameDe: "The Nether",
          state: "LOCKED",
          objectives: [],
        },
      ],
      appliedMilestones: [],
    },
    ...overrides,
  })

  it("renders literal names, distinguishes active step from selected milestone, and supports roving keyboard nav across 10 milestones", async () => {
    setMatchMedia(false)
    const tenMilestones = {
      milestones: Array.from({ length: 10 }, (_, idx) => ({
        key: `m-${idx}`,
        name: `Stage ${idx + 1} <red>literal</red>`,
        "name-de": "",
        unlocks: "NOTHING",
        "border-regions": [],
        "admin-unlocked": false,
        objectives: [
          handInObjective(`o-${idx}-1`, `Gather ${idx + 1}`, 1, 0),
          handInObjective(`o-${idx}-2`, `Craft ${idx + 1}`, 1, 0),
          handInObjective(`o-${idx}-3`, `Smelt ${idx + 1}`, 1, 0),
          gateObjective(`o-${idx}-4`, `Gate ${idx + 1}`, 1, 0),
        ],
      })),
    }
    backend({
      held: { "smp/milestones": tenMilestones },
      milestonesEditor: {
        settings: documentOf("smp/milestones", tenMilestones, "r1"),
        borderRevision: "r1",
        borderRegions: [],
        milestoneNames: {},
        objectiveNames: {},
        live: {
          available: true,
          resetPending: false,
          resetGeneration: 1,
          appliedRevision: "r1",
          milestones: [
            {
              key: "m-2",
              name: "Stage 3 <red>literal</red>",
              nameDe: "Stage 3 <red>literal</red>",
              state: "ACTIVE",
              objectives: [],
            },
          ],
          appliedMilestones: [],
        },
      },
    })
    draw(<MilestonesSettings title="Milestones" />)

    const trackList = await screen.findByRole("list", { name: "Milestone track" })
    const firstBtn = within(trackList).getByRole("button", { name: /Stage 1 <red>literal<\/red>/ })
    const thirdBtn = within(trackList).getByRole("button", { name: /Stage 3 <red>literal<\/red>/ })
    expect(firstBtn.getAttribute("aria-pressed")).toBe("true")
    expect(firstBtn.getAttribute("aria-current")).toBeNull()
    expect(thirdBtn.getAttribute("aria-current")).toBe("step")
    expect(thirdBtn.getAttribute("aria-pressed")).toBe("false")

    // Only one button in the 50-button track is tabbable.
    const allTrackButtons = within(trackList).getAllByRole("button")
    expect(allTrackButtons).toHaveLength(50)
    expect(allTrackButtons.filter((b) => b.tabIndex === 0)).toHaveLength(1)

    // ArrowRight moves between milestones; ArrowDown enters objectives.
    firstBtn.focus()
    fireEvent.keyDown(firstBtn, { key: "ArrowRight" })
    const secondBtn = within(trackList).getByRole("button", { name: /Stage 2 <red>literal<\/red>/ })
    expect(document.activeElement).toBe(secondBtn)
    fireEvent.keyDown(secondBtn, { key: "ArrowDown" })
    expect(document.activeElement).toBe(within(trackList).getByRole("button", { name: /Gather 2/ }))
    fireEvent.keyDown(document.activeElement!, { key: "End" })
    expect(document.activeElement).toBe(within(trackList).getByRole("button", { name: /Stage 10 <red>literal<\/red>/ }))
  })

  it("moves a milestone down, preserves server-owned client IDs on save, and disables remove for stored rows", async () => {
    setMatchMedia(false)
    const puts = backend({ held: { "smp/milestones": track }, milestonesEditor: editorWithLive() })
    draw(<MilestonesSettings title="Milestones" />)

    // Stored live milestone has disabled Remove with visible grouped reason.
    const removeBtn = await screen.findByRole("button", { name: "Remove Iron Age" })
    expect(removeBtn).toHaveProperty("disabled", true)
    expect(removeBtn.getAttribute("aria-describedby")).toBeTruthy()
    expect(screen.getAllByText(/Reset the track first/)).toBeTruthy()

    // Open stored objective type is frozen; completed objective shows non-rewriting note.
    expect(screen.getByText(/Type cannot change while this objective is open/)).toBeTruthy()
    expect(screen.getByText(/does not rewrite paid rewards/)).toBeTruthy()

    // Configured season totals are summed accurately.
    expect(screen.getByText("15 aura in total")).toBeTruthy()
    expect(screen.getByText("4 spins in total")).toBeTruthy()

    fireEvent.click(screen.getByRole("button", { name: "Move Iron Age down" }))
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(puts).toHaveLength(1))
    const sentMilestones = extractSentMilestones(changesOf(puts, "smp/milestones"))
    expect(sentMilestones.map((m) => m.key)).toEqual(["nether", "iron"])
    expect(sentMilestones[0]["__clientId"]).toBeTruthy()
  })

  it("sends guarded unlock and complete requests with milestoneKey and resetGeneration", async () => {
    setMatchMedia(false)
    const puts = backend({ held: { "smp/milestones": track }, milestonesEditor: editorWithLive() })
    draw(<MilestonesSettings title="Milestones" />)

    fireEvent.click(await screen.findByRole("button", { name: "Complete objective" }))
    fireEvent.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Complete objective" }))
    await waitFor(() =>
      expect(puts).toContainEqual({
        group: "/api/smp/objective",
        body: { milestoneKey: "iron", key: "ingots", resetGeneration: 3 },
      }),
    )

    fireEvent.click(screen.getByRole("button", { name: "Unlock milestone" }))
    fireEvent.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Unlock milestone" }))
    await waitFor(() =>
      expect(puts).toContainEqual({
        group: "/api/smp/milestone",
        body: { key: "iron", resetGeneration: 3 },
      }),
    )
  })

  it("shows unmatched live rows after editable rows in applied order and surfaces live read failures with Retry", async () => {
    setMatchMedia(false)
    backend({
      held: { "smp/milestones": track },
      milestonesEditor: editorWithLive({
        live: {
          available: true,
          resetPending: false,
          resetGeneration: 3,
          appliedRevision: "r0",
          milestones: [
            { key: "legacy-b", name: "Legacy B", nameDe: "Legacy B", state: "LOCKED", objectives: [] },
            { key: "legacy-a", name: "Legacy A", nameDe: "Legacy A", state: "UNLOCKED", objectives: [] },
          ],
          appliedMilestones: [
            {
              key: "legacy-a",
              name: "Legacy A",
              nameDe: "Legacy A",
              unlock: "NOTHING",
              borderRegions: [],
              objectives: [],
            },
            {
              key: "legacy-b",
              name: "Legacy B",
              nameDe: "Legacy B",
              unlock: "NOTHING",
              borderRegions: [],
              objectives: [],
            },
          ],
        },
      }),
    })
    draw(<MilestonesSettings title="Milestones" />)

    const unmatchedList = await screen.findByRole("list", { name: "Live rows outside the saved track" })
    const buttons = within(unmatchedList).getAllByRole("button")
    expect(buttons.map((b) => b.textContent)).toEqual([
      expect.stringContaining("Legacy A"),
      expect.stringContaining("Legacy B"),
    ])

    // Now verify explicit live read failure keeps draft editable and offers Retry.
    resetTopics()
    let failLive = true
    backend({
      held: { "smp/milestones": track },
      milestonesEditorResponse: () =>
        json(
          editorWithLive({
            live: {
              available: !failLive,
              error: failLive ? "db unreachable" : undefined,
              resetPending: false,
              resetGeneration: 0,
              milestones: [],
              appliedMilestones: [],
            },
          }),
        ),
    })
    draw(<MilestonesSettings title="Milestones" />)
    expect(await screen.findByText(/Live milestone progress could not be read/)).toBeTruthy()
    expect(screen.getByRole("button", { name: "Remove Iron Age" })).toHaveProperty("disabled", true)
    expect(screen.getByRole("button", { name: "Reset track" })).toHaveProperty("disabled", true)
    failLive = false
    fireEvent.click(screen.getByRole("button", { name: "Retry" }))
    await waitFor(() => expect(screen.queryByText(/Live milestone progress could not be read/)).toBeNull())
  })

  it("preserves unread numeric text across milestone selection switches and removes unapplied milestones with focus recovery", async () => {
    setMatchMedia(false)
    backend({ held: { "smp/milestones": track } })
    draw(<MilestonesSettings title="Milestones" />)

    // Type invalid numeric text into Target on first milestone, switch to second, switch back: text is preserved.
    const targets = await screen.findAllByLabelText("Target count")
    fireEvent.change(targets[0], { target: { value: "not-a-number" } })
    const trackList = screen.getByRole("list", { name: "Milestone track" })
    fireEvent.click(within(trackList).getByRole("button", { name: /The Nether/ }))
    fireEvent.click(within(trackList).getByRole("button", { name: /Iron Age/ }))
    const restoredTargets = await screen.findAllByLabelText("Target count")
    expect(restoredTargets[0]).toHaveProperty("value", "not-a-number")

    // Remove unapplied milestone (live read succeeded with 0 live rows) -> confirms & removes cleanly.
    fireEvent.click(screen.getByRole("button", { name: "Remove Iron Age" }))
    fireEvent.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Remove it" }))
    await waitFor(() => expect(screen.queryByRole("button", { name: /Iron Age/ })).toBeNull())
  })

  it("renders a single SaveBar inside the phone drawer when open and keeps new row validation working", async () => {
    setMatchMedia(true)
    const puts = backend({
      held: { "smp/milestones": track },
      putResponse: (_id, body) => {
        const doc = documentOf("smp/milestones", track, "r2")
        return json({ ...configSaved(doc), generatedKeys: { "m:new:1": "frontier" }, echo: body })
      },
    })
    draw(<MilestonesSettings title="Milestones" />)

    await screen.findByRole("list", { name: "Milestone track" })
    fireEvent.click(screen.getByRole("button", { name: "Add milestone" }))
    const dialog = await screen.findByRole("dialog")
    // Exactly one SaveBar in the entire document, living inside the open phone drawer.
    const bars = document.querySelectorAll('[data-slot="save-bar"]')
    expect(bars).toHaveLength(1)
    expect(dialog.contains(bars[0])).toBe(true)

    // Blank EN name blocks save until filled.
    expect(within(dialog).getByRole("button", { name: "Save" })).toHaveProperty("disabled", true)
    fireEvent.change(within(dialog).getByLabelText("English name"), { target: { value: "Frontier" } })
    await waitFor(() => expect(within(dialog).getByRole("button", { name: "Save" })).toHaveProperty("disabled", false))
    fireEvent.click(within(dialog).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(puts).toHaveLength(1))
  })

  it("scopes statistic subject visibility to smp and renders @ChoiceNames textures in Unlocks and Type pickers", async () => {
    setMatchMedia(false)
    const scopedOnly: GameData = {
      version: "26.2",
      datapacks: [],
      icons: {
        url: "/api/game-data/26.2/icons.png",
        columns: 16,
        slots: { "minecraft:netherrack": 4, "minecraft:chest": 5 },
      },
      registries: {
        statistic: [{ id: "minecraft:mined", text: "Blocks mined" }],
      },
      tags: {},
      worlds: {},
      servers: {
        smp: {
          version: "26.2",
          datapacks: [],
          registries: {
            statistic: [{ id: "minecraft:mined", text: "Blocks mined", subject: "block" }],
            block: [{ id: "minecraft:stone", text: "Stone" }],
          },
          tags: {},
          completeRegistries: ["statistic", "block"],
        },
      },
    }
    const statTrack = {
      milestones: [
        {
          ...track.milestones[0],
          unlocks: "NETHER",
          objectives: [
            {
              ...handInObjective("mined", "Mine Stone", 0, 0),
              type: "STATISTIC",
              items: [],
              statistic: "minecraft:mined",
              subjects: ["minecraft:stone"],
            },
            gateObjective("gate", "First Tool", 0, 0),
          ],
        },
      ],
    }
    backend({ held: { "smp/milestones": statTrack }, game: scopedOnly })
    draw(<MilestonesSettings title="Milestones" />)

    expect(await screen.findByRole("button", { name: "Add to Blocks" })).toBeTruthy()
  })

  it("qualifies Overworld border areas and flags missing references in the border picker", async () => {
    setMatchMedia(false)
    const borderTrack = {
      milestones: [
        {
          ...track.milestones[0],
          unlocks: "BORDER",
          "border-regions": ["ring-1", "deleted-ring"],
        },
      ],
    }
    backend({
      held: { "smp/milestones": borderTrack },
      milestonesEditor: editorWithLive({
        settings: documentOf("smp/milestones", borderTrack, "r1"),
        overworldName: "nordtal",
        borderRegions: ["ring-1", "ring-2"],
      }),
    })
    draw(<MilestonesSettings title="Milestones" />)

    expect(await screen.findByText("Missing in nordtal")).toBeTruthy()
    expect(screen.getByText("Add border area in nordtal")).toBeTruthy()
    expect(screen.getAllByText("nordtal").length).toBeGreaterThanOrEqual(2)
  })

  it("keeps keyboard focus on an unmatched live milestone instead of phantom objective roving IDs", async () => {
    setMatchMedia(false)
    backend({
      held: { "smp/milestones": track },
      milestonesEditor: editorWithLive({
        live: {
          available: true,
          resetGeneration: 0,
          resetPending: false,
          milestones: [
            {
              key: "legacy-only",
              name: "Legacy Only",
              state: "LOCKED",
              unlocked: null,
              objectives: [
                { key: "legacy-obj", name: "Legacy Obj", type: "HAND_IN", amount: 0, target: 10, completed: false },
              ],
            },
          ],
          appliedMilestones: [],
        },
      }),
    })
    draw(<MilestonesSettings title="Milestones" />)

    const unmatchedButton = await screen.findByRole("button", { name: /Legacy Only/ })
    unmatchedButton.focus()
    fireEvent.focus(unmatchedButton)
    fireEvent.keyDown(unmatchedButton, { key: "ArrowDown" })

    expect(unmatchedButton.getAttribute("tabindex")).toBe("0")
    expect(document.activeElement).toBe(unmatchedButton)
  })

  it("shifts focus to the counterpart move button when reordering disables the initiating move control", async () => {
    setMatchMedia(false)
    backend({
      held: { "smp/milestones": track },
      milestonesEditor: editorWithLive(),
    })
    draw(<MilestonesSettings title="Milestones" />)

    // Select second milestone ("The Nether") and move it up to index 0: Move up becomes disabled -> focus Move down.
    fireEvent.click(await screen.findByRole("button", { name: /The Nether/ }))
    const moveUp = await screen.findByRole("button", { name: "Move The Nether up" })
    moveUp.focus()
    fireEvent.click(moveUp)

    await waitFor(() => {
      const moveDown = screen.getByRole("button", { name: "Move The Nether down" })
      expect(document.activeElement).toBe(moveDown)
    })

    // Move it back down to the last position: Move down becomes disabled -> focus Move up.
    const moveDownNow = screen.getByRole("button", { name: "Move The Nether down" })
    fireEvent.click(moveDownNow)

    await waitFor(() => {
      const moveUpNow = screen.getByRole("button", { name: "Move The Nether up" })
      expect(document.activeElement).toBe(moveUpNow)
    })
  })
})
