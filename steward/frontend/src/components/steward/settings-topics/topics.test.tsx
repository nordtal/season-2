import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import type { ReactNode } from "react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { AwardsSettings } from "@/components/steward/settings-topics/awards"
import { BorderSettings } from "@/components/steward/settings-topics/border"
import { GameplaySettings } from "@/components/steward/settings-topics/gameplay"
import { DuelsSettings } from "@/components/steward/settings-topics/duels"
import { MilestonesSettings } from "@/components/steward/settings-topics/milestones"
import { iconSideLabels, mergeCapturedExceptions, SpawnSettings } from "@/components/steward/settings-topics/spawn"
import { TextSetting } from "@/components/steward/settings-kit/fields"
import { TooltipProvider } from "@/components/ui/tooltip"
import type { GameData } from "@/lib/api"
import { clearDraft } from "@/lib/drafts"
import { configSaved } from "@/lib/query-fixtures"
import { documentOf } from "@/lib/setting-fixtures"
import { GROUP_IDS, isGroupId, isJsonObject, type GroupId } from "@/lib/setting-groups"
import type { JsonObject } from "@/lib/setting-rules"
import { useSettingGroup } from "@/lib/use-setting-group"
import { compound, itemData, stack, text } from "@/lib/item-data-fixtures"

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } })
}

const GROUPS = "/api/setting-groups/"
const OPEN = "Your draft is open in the game. Only you see it until you save or discard it."

function backend({
  held = {},
  draft,
  refuse,
  putResponse,
  game,
  exceptionDraft,
  takeIn,
}: {
  held?: Partial<Record<GroupId, JsonObject>>
  /** The draft the admin's player has open in the game. */
  draft?: Record<string, unknown>
  refuse?: Record<string, unknown>
  putResponse?: (id: GroupId, body: unknown) => Response | undefined
  /** The game catalogue, which no server has reported when it is left out. */
  game?: GameData
  /** The doors and trapdoors of a spawn exception capture the admin's player has open in the game. */
  exceptionDraft?: unknown[]
  /** The item the admin's player holds when an import from the game is asked for. */
  takeIn?: { item: string; data: string }
} = {}) {
  const puts: { group: string; body: unknown }[] = []
  const runs = new Map<string, Record<string, unknown>>()
  let nextId = 1
  const run = (answer: Record<string, unknown>) => {
    const id = `smp:${nextId++}`
    runs.set(id, { id, ...answer })
    return json({ id, status: "PENDING" })
  }
  vi.stubGlobal(
    "fetch",
    vi.fn<(url: string, init?: { method?: string; body?: string }) => Promise<Response>>(async (url, init) => {
      const method = init?.method ?? "GET"
      if (url === "/api/setting-groups" && method === "PUT") {
        const body: unknown = JSON.parse(init?.body ?? "null")
        puts.push({ group: "batch", body })
        const items =
          typeof body === "object" && body !== null && "groups" in body && Array.isArray(body.groups) ? body.groups : []
        const documents = items
          .map((item: unknown) => {
            if (typeof item !== "object" || item === null || !("service" in item) || !("name" in item)) return null
            const id = `${String(item.service)}/${String(item.name)}`
            return isGroupId(id) ? documentOf(id, held[id], "r2") : null
          })
          .filter((doc): doc is NonNullable<typeof doc> => doc !== null)
        return refuse
          ? json(refuse, 422)
          : json({ documents, reload: { status: "APPLIED", message: { key: "steward.said.message" } } })
      }
      if (url.startsWith(GROUPS)) {
        const id = url.slice(GROUPS.length)
        if (!isGroupId(id)) throw new Error(`no group ${id}`)
        if (method === "GET") return json(documentOf(id, held[id]))
        const body: unknown = JSON.parse(init?.body ?? "null")
        puts.push({ group: id, body })
        const custom = putResponse?.(id, body)
        if (custom) return custom
        return refuse ? json(refuse, 422) : json(configSaved(documentOf(id, held[id], "r2")))
      }
      if (url === "/api/game-data" && game) return json(game)
      if (url === "/api/smp/capture") return json({ taker: "READY" })
      if (url === "/api/smp/area-editor") return run({ status: "DONE" })
      if (url === "/api/smp/area-draft") {
        const step: unknown = JSON.parse(init?.body ?? "null")
        const reads = typeof step === "object" && step !== null && "step" in step && step.step === "READ"
        if (!reads) return run({ status: "DONE" })
        return run(draft ? { status: "DONE", answer: draft } : { status: "REFUSED", reason: "NO_AREA_DRAFT" })
      }
      if (url === "/api/smp/take-in" && takeIn) return run({ status: "DONE", answer: takeIn })
      if (url === "/api/smp/spawn-exceptions-editor") return run({ status: "DONE" })
      if (url === "/api/smp/spawn-exceptions-draft") {
        const step: unknown = JSON.parse(init?.body ?? "null")
        const reads = typeof step === "object" && step !== null && "step" in step && step.step === "READ"
        if (!reads) return run({ status: "DONE" })
        return run(
          exceptionDraft
            ? { status: "DONE", answer: { entries: exceptionDraft } }
            : { status: "REFUSED", reason: "NO_SPAWN_EXCEPTION_DRAFT" },
        )
      }
      if (url.startsWith("/api/commands/")) return json(runs.get(url.slice("/api/commands/".length)))
      return json({ error: "not in this test" }, 404)
    }),
  )
  return puts
}

function draw(node: ReactNode) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <TooltipProvider>{node}</TooltipProvider>
    </QueryClientProvider>,
  )
}

function savebar(): HTMLElement {
  const bar = document.querySelector<HTMLElement>('[data-slot="save-bar"]')
  if (bar === null) throw new Error("no SaveBar is drawn")
  return bar
}

/** Returns the changes a save sent for `group`, alone or in a batch. */
function changesOf(puts: { group: string; body: unknown }[], group: string): unknown {
  for (const put of puts) {
    const sent: { id: string; body: unknown }[] =
      put.group === "batch" && isJsonObject(put.body) && Array.isArray(put.body.groups)
        ? put.body.groups.filter(isJsonObject).map((item) => ({
            id: `${typeof item.service === "string" ? item.service : ""}/${typeof item.name === "string" ? item.name : ""}`,
            body: item,
          }))
        : [{ id: put.group, body: put.body }]
    const found = sent.find((one) => one.id === group)
    if (found && isJsonObject(found.body)) return found.body.changes
  }
  return undefined
}

afterEach(() => {
  cleanup()
  for (const id of GROUP_IDS) clearDraft(id)
  vi.unstubAllGlobals()
})

describe("the Gameplay topic", { timeout: 15_000 }, () => {
  it("marks a changed value, counts it in the one SaveBar and saves it to its own group with Ctrl+S", async () => {
    const puts = backend()
    draw(<GameplaySettings title="Gameplay" />)

    const penalty = await screen.findByLabelText("Death penalty")
    expect(screen.queryByText("Applies on save")).toBeNull()
    expect(screen.queryByLabelText("Changed")).toBeNull()
    fireEvent.change(penalty, { target: { value: "8" } })
    fireEvent.change(screen.getByLabelText("Top speed"), { target: { value: "40" } })

    expect(screen.getAllByLabelText("Changed")).toHaveLength(2)
    expect(screen.getByText("2 changed")).toBeTruthy()

    fireEvent.keyDown(window, { key: "s", ctrlKey: true })

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(puts[0]).toEqual({
      group: "batch",
      body: {
        groups: [
          { service: "smp", name: "deaths-and-graves", revision: "r1", changes: { "death-penalty": 8 } },
          { service: "smp", name: "rails", revision: "r1", changes: { "top-speed": 40 } },
        ],
      },
    })
  })

  it("keeps a half-typed number out of the draft and names the field in the SaveBar", async () => {
    backend()
    draw(<GameplaySettings title="Gameplay" />)

    const penalty = await screen.findByLabelText("Death penalty")
    fireEvent.change(penalty, { target: { value: "" } })

    expect(penalty.getAttribute("aria-invalid")).toBe("true")
    expect(screen.getByRole("button", { name: "Save" })).toHaveProperty("disabled", true)
    fireEvent.click(screen.getByRole("button", { name: "Takes a whole number, such as 12." }))
    expect(document.activeElement).toBe(penalty)
  })

  it("opens on the control a link names", async () => {
    backend()
    draw(<GameplaySettings title="Gameplay" focus="smp/rails:crawl-speed" />)

    const crawl = await screen.findByLabelText("Crawl speed at a junction")
    await waitFor(() => expect(document.activeElement).toBe(crawl))
  })

  it("shows and edits reference fields and the spawn station world without game data", async () => {
    backend({
      held: {
        "smp/deaths-and-graves": { "death-causes-listed": ["minecraft:lava"] },
        "smp/rails": { "spawn-station": [{ world: "nordtal", x: 1, y: 64, z: 2 }] },
        "smp/boards": { boards: [{ kind: "AURA", world: "nordtal", x: 0, y: 64, z: 0, yaw: 0 }] },
      },
    })
    draw(<GameplaySettings title="Gameplay" />)

    expect(await screen.findByText("minecraft:lava")).toBeTruthy()
    const causes = screen.getByLabelText("Listed death causes")
    fireEvent.change(causes, { target: { value: "minecraft:fall" } })
    fireEvent.keyDown(causes, { key: "Enter" })
    expect(screen.getByText("minecraft:fall")).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: "Remove minecraft:lava" }))
    expect(screen.queryByText("minecraft:lava")).toBeNull()

    const worlds = screen.getAllByLabelText("World")
    expect(worlds).toHaveLength(2)
    expect(worlds[0]).toHaveProperty("value", "nordtal")
    expect(worlds[1]).toHaveProperty("value", "nordtal")
    fireEvent.change(worlds[0] ?? document.body, { target: { value: "nordtal_nether" } })
    expect(worlds[0]).toHaveProperty("value", "nordtal_nether")
    fireEvent.change(worlds[1] ?? document.body, { target: { value: "nordtal_the_end" } })
    expect(worlds[1]).toHaveProperty("value", "nordtal_the_end")
  })

  it("lets the admin retry Save after a failed save without a refusal", async () => {
    let fail = true
    const puts = backend({
      putResponse: () => (fail ? json({ error: "Bad gateway." }, 502) : undefined),
    })
    draw(<GameplaySettings title="Gameplay" />)

    const penalty = await screen.findByLabelText("Death penalty")
    fireEvent.change(penalty, { target: { value: "8" } })
    fireEvent.click(screen.getByRole("button", { name: "Save" }))

    await waitFor(() => expect(within(savebar()).getByRole("alert").textContent).toBe("Bad gateway."))
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", false)

    fail = false
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(puts).toHaveLength(2))
  })

  it("clears a number error when another board is selected in the inspector", async () => {
    backend({
      held: {
        "smp/boards": {
          boards: [
            { kind: "AURA", world: "nordtal", x: 10, y: 64, z: 20, yaw: 0 },
            { kind: "PLAYTIME", world: "nordtal", x: 30, y: 64, z: 40, yaw: 90 },
          ],
        },
      },
    })
    draw(<GameplaySettings title="Gameplay" />)

    const rows = await screen.findAllByRole("option")
    fireEvent.click(rows[1] ?? document.body)
    const xInput = document.getElementById("smp/boards:boards.1.x")
    if (!(xInput instanceof HTMLInputElement)) throw new Error("board 1 X input missing")
    fireEvent.change(xInput, { target: { value: "abc" } })
    expect(xInput.getAttribute("aria-invalid")).toBe("true")
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", true)

    fireEvent.click(rows[0] ?? document.body)
    await waitFor(() => expect(document.querySelector('[data-slot="save-bar"]')).toBeNull())

    fireEvent.click(rows[1] ?? document.body)
    const xAgain = document.getElementById("smp/boards:boards.1.x")
    expect(xAgain).toHaveProperty("value", "30")
    expect(xAgain?.getAttribute("aria-invalid")).toBeNull()
  })

  it("restores an emptied number field when Discard is clicked", async () => {
    backend()
    draw(<GameplaySettings title="Gameplay" />)

    const penalty = await screen.findByLabelText("Death penalty")
    fireEvent.change(screen.getByLabelText("Top speed"), { target: { value: "40" } })
    fireEvent.change(penalty, { target: { value: "" } })
    expect(penalty).toHaveProperty("value", "")

    fireEvent.click(screen.getByRole("button", { name: "Discard" }))
    await waitFor(() => expect(penalty).toHaveProperty("value", "5"))
  })
})

describe("the Awards topic", { timeout: 15_000 }, () => {
  const awards = [
    { advancement: "minecraft:story/mine_stone", aura: 2, spins: 0 },
    { advancement: "minecraft:story/smelt_iron", aura: 4, spins: 1 },
  ]

  it("edits an award's aura in its row and saves the whole list as numbers", async () => {
    const puts = backend({ held: { "smp/advancement-awards": { "advancement-awards": awards } } })
    draw(<AwardsSettings title="Awards" />)

    const table = await screen.findByRole("table", { name: "Advancement awards" })
    const aura = within(table).getAllByRole("textbox")[0]
    if (aura === undefined) throw new Error("the first award has no aura field")
    fireEvent.change(aura, { target: { value: "3" } })
    fireEvent.click(screen.getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(puts[0]?.body).toEqual({
      revision: "r1",
      changes: { "advancement-awards": [{ ...awards[0], aura: 3 }, awards[1]] },
    })
  })

  it("removes an award from its row", async () => {
    backend({ held: { "smp/advancement-awards": { "advancement-awards": awards } } })
    draw(<AwardsSettings title="Awards" />)

    const table = await screen.findByRole("table", { name: "Advancement awards" })
    const remove = within(table).getAllByRole("button", { name: /^Remove / })[0]
    if (remove === undefined) throw new Error("the first award has no remove action")
    fireEvent.click(remove)

    expect(within(table).getAllByRole("row")).toHaveLength(2)
    expect(screen.getByText("1 changed")).toBeTruthy()
  })

  it("refuses to add an advancement that is already awarded when game data is unavailable", async () => {
    backend({ held: { "smp/advancement-awards": { "advancement-awards": awards } } })
    draw(<AwardsSettings title="Awards" />)

    const table = await screen.findByRole("table", { name: "Advancement awards" })
    const input = await screen.findByPlaceholderText("Advancement")
    fireEvent.change(input, { target: { value: "minecraft:story/mine_stone" } })
    fireEvent.keyDown(input, { key: "Enter" })

    expect(within(table).getAllByRole("row")).toHaveLength(3)
    expect(screen.getByRole("button", { name: "Add" })).toHaveProperty("disabled", true)
  })

  it("shows one notice above the table instead of per-row warnings when game data is missing", async () => {
    backend({ held: { "smp/advancement-awards": { "advancement-awards": awards } } })
    draw(<AwardsSettings title="Awards" />)

    const table = await screen.findByRole("table", { name: "Advancement awards" })
    expect((await screen.findByRole("status")).textContent).toBe("Game data has not been reported by any server yet.")
    expect(table.querySelectorAll("svg.text-warning")).toHaveLength(0)
  })
})

function RestartFieldProbe() {
  const worlds = useSettingGroup("smp/worlds")
  return <TextSetting group={worlds} path="world-nordtal" />
}

describe("restart notes on settings kit fields", { timeout: 15_000 }, () => {
  it("notes on the field itself when its group only applies after a restart", async () => {
    backend()
    draw(<RestartFieldProbe />)

    expect(await screen.findByText("Applies after a restart")).toBeTruthy()
  })
})

describe("the Border topic", { timeout: 15_000 }, () => {
  const spawn = {
    name: "Spawn",
    corners: [
      { x: 500, z: 500 },
      { x: 900, z: 500 },
      { x: 700, z: 900 },
    ],
  }
  const walls = { worlds: [{ world: "nordtal", enabled: true, polygons: [spawn] }] }

  it("moves a corner on the plan with the keyboard and saves the wall's worlds", async () => {
    const puts = backend({ held: { "smp/custom-border": walls } })
    draw(<BorderSettings title="Border" />)

    fireEvent.click(await screen.findByRole("button", { name: /Spawn/ }))
    fireEvent.keyDown(screen.getByRole("button", { name: /Corner 1 of Spawn/ }), { key: "ArrowRight", shiftKey: true })

    expect(screen.getByRole("textbox", { name: "Corner 1 X" })).toHaveProperty("value", "510")
    fireEvent.click(screen.getByRole("button", { name: "Save" }))
    await waitFor(() => expect(puts).toHaveLength(1))
    expect(puts[0]).toEqual({
      group: "smp/custom-border",
      body: {
        revision: "r1",
        changes: {
          worlds: [
            {
              world: "nordtal",
              enabled: true,
              polygons: [{ ...spawn, corners: [{ x: 510, z: 500 }, spawn.corners[1], spawn.corners[2]] }],
            },
          ],
        },
      },
    })
  })

  it("takes the areas of the draft in the game into the browser draft, which the SaveBar saves", async () => {
    const harbor = {
      name: "Harbor",
      corners: [
        { x: 90, z: 500 },
        { x: 500, z: 500 },
        { x: 500, z: 900 },
      ],
      bottom: 0,
      top: 0,
    }
    const puts = backend({
      held: { "smp/custom-border": walls },
      draft: { world: "nordtal", shapes: [harbor] },
    })
    draw(<BorderSettings title="Border" />)

    await screen.findByText(OPEN)
    expect(screen.getByText("Harbor is 90 blocks from the edge of the map. Keep at least 160 blocks.")).toBeTruthy()

    fireEvent.click(
      within(screen.getByText(OPEN).closest("section") ?? document.body).getByRole("button", { name: "Save" }),
    )

    await waitFor(() => expect(screen.queryByText(OPEN)).toBeNull())
    expect(puts).toHaveLength(0)
    expect(screen.getByText("1 changed")).toBeTruthy()
    expect(screen.getByRole("button", { name: /Harbor/ })).toBeTruthy()
  })

  it("leads to the field a refused save names", async () => {
    backend({
      held: { "smp/custom-border": walls },
      refuse: {
        error: "Not saved.",
        code: "SETTINGS_REFUSED",
        refusal: { setting: "worlds.polygons.name", entries: [0, 0], rule: "NOT_BLANK", value: "" },
      },
    })
    draw(<BorderSettings title="Border" />)

    fireEvent.click(await screen.findByRole("button", { name: /Spawn/ }))
    const name = screen.getByLabelText("Name")
    fireEvent.change(name, { target: { value: " " } })
    fireEvent.click(screen.getByRole("button", { name: "Save" }))

    await waitFor(() => expect(name.getAttribute("aria-invalid")).toBe("true"))
    fireEvent.click(within(savebar()).getAllByRole("button")[0] ?? document.body)
    expect(document.activeElement).toBe(name)
  })

  it("refuses to add a world that is already listed when game data is unavailable", async () => {
    backend({ held: { "smp/custom-border": walls } })
    draw(<BorderSettings title="Border" />)

    const input = await screen.findByPlaceholderText("World")
    fireEvent.change(input, { target: { value: "nordtal" } })
    fireEvent.keyDown(input, { key: "Enter" })

    expect(screen.getAllByRole("radio")).toHaveLength(1)
    expect(screen.getByRole("button", { name: "Add" })).toHaveProperty("disabled", true)
  })

  it("moves focus to the area's name field when an area is picked from the list", async () => {
    backend({ held: { "smp/custom-border": walls } })
    draw(<BorderSettings title="Border" />)

    fireEvent.click(await screen.findByRole("button", { name: /Spawn/ }))
    const name = screen.getByLabelText("Name")
    await waitFor(() => expect(document.activeElement).toBe(name))
  })

  it("clears a corner number error when another area is selected", async () => {
    const second = {
      name: "Harbor",
      corners: [
        { x: 100, z: 100 },
        { x: 200, z: 100 },
        { x: 150, z: 200 },
      ],
    }
    backend({
      held: { "smp/custom-border": { worlds: [{ world: "nordtal", enabled: true, polygons: [spawn, second] }] } },
    })
    draw(<BorderSettings title="Border" />)

    fireEvent.click(await screen.findByRole("button", { name: /Spawn/ }))
    const cornerX = document.getElementById("smp/custom-border:worlds.0.polygons.0.corners.1.x")
    if (!(cornerX instanceof HTMLInputElement)) throw new Error("corner X input missing")
    fireEvent.change(cornerX, { target: { value: "12a" } })
    expect(cornerX.getAttribute("aria-invalid")).toBe("true")
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", true)

    fireEvent.click(screen.getByRole("button", { name: /Harbor/ }))
    await waitFor(() => expect(document.querySelector('[data-slot="save-bar"]')).toBeNull())
  })
})

/** A hand-in objective of the milestone track. */
const objective = (key: string, aura: number, spins: number) => ({
  key,
  type: "HAND_IN",
  target: 4,
  "aura-budget": aura,
  "spin-budget": spins,
  items: ["minecraft:iron_ingot"],
  statistic: "",
  subjects: [],
  advancement: "",
  "reward-item": [],
})
describe("the Milestones topic", { timeout: 15_000 }, () => {
  const track = {
    milestones: [
      {
        key: "iron",
        unlocks: "NOTHING",
        "border-regions": [],
        "admin-unlocked": false,
        objectives: [objective("ingots", 5, 1)],
      },
      {
        key: "nether",
        unlocks: "NETHER",
        "border-regions": [],
        "admin-unlocked": false,
        objectives: [objective("portal", 3, 2)],
      },
    ],
  }

  it("moves a milestone down and saves the season's new order", async () => {
    const puts = backend({ held: { "smp/milestones": track } })
    draw(<MilestonesSettings title="Milestones" />)

    fireEvent.click(await screen.findByRole("button", { name: "Move iron down" }))
    expect(screen.getByRole("button", { name: "Move iron up" })).toHaveProperty("disabled", false)
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "smp/milestones")).toEqual({ milestones: [track.milestones[1], track.milestones[0]] })
  })

  it("asks before it removes a milestone and keeps it when the admin cancels", async () => {
    backend({ held: { "smp/milestones": track } })
    draw(<MilestonesSettings title="Milestones" />)

    fireEvent.click(await screen.findByRole("button", { name: "Remove iron" }))
    const ask = await screen.findByRole("alertdialog", { name: "Remove iron?" })
    fireEvent.click(within(ask).getByRole("button", { name: "Cancel" }))
    await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull())
    expect(screen.queryByText("1 changed")).toBeNull()

    fireEvent.click(screen.getByRole("button", { name: "Remove iron" }))
    fireEvent.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Remove it" }))
    await waitFor(() => expect(screen.getByText("1 changed")).toBeTruthy())
    expect(screen.queryByRole("button", { name: "Move iron down" })).toBeNull()
  })

  it("keeps a stored milestone's and objective's ID fixed and a new milestone's ID editable", async () => {
    backend({ held: { "smp/milestones": track } })
    draw(<MilestonesSettings title="Milestones" />)

    const ids = await screen.findAllByLabelText("ID")
    expect(ids.map((field) => field.hasAttribute("disabled"))).toEqual([true, true])

    const [addMilestone] = screen.getAllByRole("button", { name: "Add" })
    fireEvent.click(addMilestone ?? document.body)
    await waitFor(() => expect(screen.getAllByLabelText("ID")).toHaveLength(1))
    expect(screen.getByLabelText("ID")).toHaveProperty("disabled", false)
  })

  it("sums aura and spin budgets per milestone and for the season", async () => {
    backend({ held: { "smp/milestones": track } })
    draw(<MilestonesSettings title="Milestones" />)

    expect(await screen.findByText("8 aura in total")).toBeTruthy()
    expect(screen.getByText("5 aura in total")).toBeTruthy()
  })

  const statisticTrack = {
    milestones: [
      {
        ...track.milestones[0],
        objectives: [
          {
            ...objective("mined", 0, 0),
            type: "STATISTIC",
            items: [],
            statistic: "minecraft:mined",
            subjects: ["minecraft:stone"],
          },
        ],
      },
    ],
  }
  const catalogue: GameData = {
    version: "26.2",
    datapacks: [],
    registries: {
      statistic: [
        { id: "minecraft:mined", text: "Blocks mined", subject: "block" },
        { id: "minecraft:jump", text: "Jumps" },
      ],
      block: [
        { id: "minecraft:stone", text: "Stone" },
        { id: "minecraft:dirt", text: "Dirt" },
      ],
    },
    tags: {},
    worlds: {},
  }

  it("offers the subjects the objective's statistic counts", async () => {
    backend({ held: { "smp/milestones": statisticTrack }, game: catalogue })
    draw(<MilestonesSettings title="Milestones" />)

    fireEvent.click(await screen.findByRole("button", { name: "Add to Subjects" }))
    const list = await screen.findByRole("listbox", { name: "Subjects" })
    expect(within(list).getByText("Dirt")).toBeTruthy()
  })

  it("empties the subjects when the statistic changes and hides them for a statistic that counts none", async () => {
    const puts = backend({ held: { "smp/milestones": statisticTrack }, game: catalogue })
    draw(<MilestonesSettings title="Milestones" />)

    await screen.findByRole("button", { name: "Add to Subjects" })
    fireEvent.click(screen.getByText("Blocks mined").closest("button") ?? document.body)
    fireEvent.click(await screen.findByRole("option", { name: /Jumps/ }))
    await waitFor(() => expect(screen.queryByRole("button", { name: "Add to Subjects" })).toBeNull())
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    const [stored] = statisticTrack.milestones
    expect(changesOf(puts, "smp/milestones")).toEqual({
      milestones: [
        { ...stored, objectives: [{ ...stored?.objectives[0], statistic: "minecraft:jump", subjects: [] }] },
      ],
    })
  })

  it("empties the old type's fields when an objective's type changes", async () => {
    const puts = backend({ held: { "smp/milestones": track } })
    draw(<MilestonesSettings title="Milestones" />)

    fireEvent.keyDown(await screen.findByRole("combobox", { name: "Type" }), { key: "Enter" })
    fireEvent.click(await screen.findByRole("option", { name: /Advancement/i }))
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "smp/milestones")).toEqual({
      milestones: [
        { ...track.milestones[0], objectives: [{ ...objective("ingots", 5, 1), type: "ADVANCEMENT", items: [] }] },
        track.milestones[1],
      ],
    })
  })
})

describe("the Spawn topic", { timeout: 15_000 }, () => {
  const corners = [
    { x: 0, z: 0 },
    { x: 100, z: 0 },
    { x: 50, z: 100 },
  ]
  const gate = { name: "Gate", world: "nordtal", "min-y": 60, "max-y": 90, corners }
  const fort = { name: "Fort", world: "nether", "min-y": 30, "max-y": 70, corners }
  const spot = { world: "nordtal", x: 0, y: 64, z: 0, yaw: 0, pitch: 0 }
  const door = {
    world: "nordtal",
    x: 1,
    y: 64,
    z: 1,
    label: "Gate door",
    kind: "DOOR",
    facing: "NORTH",
    "default-state": "CLOSED",
    "reset-mode": "STAY",
    "reset-minutes": 0,
    "reset-seconds": 0,
    "icon-side": "FRONT",
  } as const
  const hatch = {
    ...door,
    x: 3,
    label: "Hatch",
    kind: "TRAPDOOR",
    "reset-mode": "AUTO_RESET",
    "reset-minutes": 2,
    "icon-side": "BOTH",
  } as const

  it("shows one world's protected areas and takes the game's draft for it, keeping the other world's", async () => {
    const harbor = { name: "Harbor", corners, bottom: 50, top: 80 }
    const puts = backend({
      held: { "smp/spawn": { "protected-areas": [gate, fort], "nordtal-spawn": spot } },
      draft: { world: "nordtal", shapes: [harbor] },
    })
    draw(<SpawnSettings title="Spawn" />)

    expect(await screen.findByRole("button", { name: /^Gate(?! door)/ })).toBeTruthy()
    expect(screen.queryByRole("button", { name: /^Fort/ })).toBeNull()

    await screen.findByText(OPEN)
    fireEvent.click(
      within(screen.getByText(OPEN).closest("section") ?? document.body).getByRole("button", { name: "Save" }),
    )
    await waitFor(() => expect(screen.queryByText(OPEN)).toBeNull())
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "smp/spawn")).toEqual({
      "protected-areas": [fort, { name: "Harbor", world: "nordtal", "min-y": 50, "max-y": 80, corners }],
    })
  })

  it("shows reset timers only for a door or trapdoor that resets itself", async () => {
    backend({ held: { "smp/spawn-exceptions": { entries: [door, hatch] } } })
    draw(<SpawnSettings title="Spawn" />)

    await screen.findByLabelText("Reset behaviour")
    expect(screen.queryByLabelText("Reset minutes")).toBeNull()

    fireEvent.click(screen.getByRole("option", { name: /Hatch/ }))
    expect(await screen.findByLabelText("Reset minutes")).toHaveProperty("value", "2")
  })

  it("merges an open capture in the game into the draft and keeps labels, timers and icon sides", async () => {
    backend({
      held: { "smp/spawn-exceptions": { entries: [door, hatch] } },
      exceptionDraft: [
        { world: "nordtal", x: 1, y: 64, z: 1, kind: "DOOR", facing: "EAST", defaultOpen: false },
        { world: "nordtal", x: 9, y: 64, z: 9, kind: "TRAPDOOR", facing: "NORTH", defaultOpen: true },
      ],
    })
    draw(<SpawnSettings title="Spawn" />)

    expect(await screen.findByText("Right-click wood or copper doors and trapdoors inside spawn.")).toBeTruthy()
    await waitFor(() => expect(screen.getByText("9, 64, 9")).toBeTruthy())
    expect(screen.getByRole("option", { name: /Gate door/ })).toBeTruthy()
    expect(screen.queryByRole("option", { name: /Hatch/ })).toBeNull()
  })

  it("merges a capture by position, taking kind and facing from the game", () => {
    const merged = mergeCapturedExceptions(
      [door, hatch],
      [
        { world: "nordtal", x: 1, y: 64, z: 1, kind: "DOOR", facing: "EAST", defaultOpen: false },
        { world: "nordtal", x: 9, y: 64, z: 9, kind: "TRAPDOOR", facing: "WEST", defaultOpen: true },
      ],
    )
    expect(merged).toEqual([
      { ...door, facing: "EAST" },
      {
        world: "nordtal",
        x: 9,
        y: 64,
        z: 9,
        label: "",
        kind: "TRAPDOOR",
        facing: "WEST",
        "default-state": "OPEN",
        "reset-mode": "STAY",
        "reset-minutes": 0,
        "reset-seconds": 0,
        "icon-side": "BOTH",
      },
    ])
  })

  it("names icon sides by the direction they face in the block's default state", () => {
    expect(iconSideLabels("TRAPDOOR", "NORTH", "CLOSED")).toEqual({ front: "Top", back: "Bottom" })
    expect(iconSideLabels("TRAPDOOR", "EAST", "OPEN")).toEqual({ front: "East", back: "West" })
    expect(iconSideLabels("DOOR", "NORTH", "CLOSED")).toEqual({ front: "North", back: "South" })
    expect(iconSideLabels("DOOR", "NORTH", "OPEN")).toEqual({ front: "East", back: "West" })
  })
})

describe("the Duels topic", { timeout: 15_000 }, () => {
  const corners = [
    { x: 0, z: 0 },
    { x: 40, z: 0 },
    { x: 20, z: 40 },
  ]
  const lobby = { name: "Lobby", world: "nordtal", "min-y": 60, "max-y": 80, corners }
  const pit = { name: "Pit", world: "nordtal", "min-y": 50, "max-y": 70, corners }
  const deep = { name: "Deep", world: "nether", "min-y": 30, "max-y": 50, corners }
  const kit = (name: string) => ({
    name,
    "name-de": name,
    icon: "minecraft:iron_sword",
    loadout: [{ item: "minecraft:bread", amount: 4, data: "" }],
  })

  it("shows one world's areas and takes the game's draft into the chosen kind of area only", async () => {
    const hall = { name: "Hall", corners, bottom: 62, top: 75 }
    const puts = backend({
      held: { "smp/duels": { "negotiation-area": [lobby], arena: [pit, deep], "duel-kits": [kit("Knight")] } },
      draft: { world: "nordtal", shapes: [hall] },
    })
    draw(<DuelsSettings title="Duels" />)

    expect(await screen.findByRole("button", { name: /^Pit/ })).toBeTruthy()
    expect(screen.queryByRole("button", { name: /^Deep/ })).toBeNull()

    await screen.findByText(OPEN)
    fireEvent.click(
      within(screen.getByText(OPEN).closest("section") ?? document.body).getByRole("button", { name: "Save" }),
    )
    await waitFor(() => expect(screen.queryByText(OPEN)).toBeNull())
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "smp/duels")).toEqual({
      "negotiation-area": [{ name: "Hall", world: "nordtal", "min-y": 62, "max-y": 75, corners }],
    })
  })

  it("keeps the last kit", async () => {
    backend({ held: { "smp/duels": { "duel-kits": [kit("Knight")] } } })
    draw(<DuelsSettings title="Duels" />)

    await screen.findByRole("option", { name: /Knight/ })
    expect(screen.queryByRole("button", { name: "Remove Knight" })).toBeNull()
  })

  it("stops adding kits at four", async () => {
    backend({ held: { "smp/duels": { "duel-kits": ["A", "B", "C", "D"].map(kit) } } })
    draw(<DuelsSettings title="Duels" />)

    await screen.findByRole("option", { name: /^D/ })
    expect(screen.getByRole("button", { name: "Kit" })).toHaveProperty("disabled", true)
  })

  it("drops a new kit nobody touched when another kit is picked", async () => {
    backend({ held: { "smp/duels": { "duel-kits": [kit("Knight"), kit("Archer")] } } })
    draw(<DuelsSettings title="Duels" />)

    fireEvent.click(await screen.findByRole("button", { name: "Kit" }))
    await waitFor(() => expect(screen.getAllByRole("option")).toHaveLength(3))
    fireEvent.click(screen.getByRole("option", { name: /Archer/ }))

    await waitFor(() => expect(screen.getAllByRole("option")).toHaveLength(2))
    expect(screen.queryByText("1 changed")).toBeNull()
  })

  it("imports a loadout item from the game with its name and saves its data", async () => {
    const data = await itemData(
      stack("minecraft:diamond_sword", { "minecraft:custom_name": compound({ text: text("Frostbite") }) }),
    )
    const puts = backend({
      held: { "smp/duels": { "duel-kits": [kit("Knight")] } },
      takeIn: { item: "minecraft:diamond_sword", data },
    })
    draw(<DuelsSettings title="Duels" />)

    const tile = await waitFor(() => {
      const found = document.getElementById("smp/duels:duel-kits.0.loadout.0.data")
      if (found === null) throw new Error("no loadout tile")
      return found
    })
    fireEvent.click(within(tile).getByRole("button", { name: "Import from game" }))
    expect(await within(tile).findByText("Frostbite")).toBeTruthy()

    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "smp/duels")).toEqual({
      "duel-kits": [{ ...kit("Knight"), loadout: [{ item: "minecraft:diamond_sword", amount: 4, data }] }],
    })
  })
})
