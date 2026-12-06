import { fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { availableWorlds3d } from "@/components/steward/game-groups/model"
import { TopicJumpContext } from "@/components/steward/settings-kit/workspace"
import { backend, draw, json, resetTopics, savebar } from "@/components/steward/settings-topics/topic-fixtures"
import {
  exportedPackOptions,
  exportedPacks,
  extraWorldProblem,
  isExportStale,
  packEnabled,
  packProblem,
  WorldsSettings,
} from "@/components/steward/settings-topics/worlds"
import type { GameData } from "@/lib/api"
import { setDraftValue } from "@/lib/drafts"
import { configSaved } from "@/lib/query-fixtures"
import { documentOf } from "@/lib/setting-fixtures"
import { isJsonObject } from "@/lib/setting-groups"
import type { TopicId } from "@/lib/settings-registry"
import { worldIconFor, worldRolesOf } from "@/lib/world-roles"
import { findWorldUsages } from "@/lib/world-usage"

afterEach(resetTopics)

const SMP_GAME: GameData = {
  version: "26.3",
  datapacks: ["vanilla", "file/ArenaPack.zip", "file/Incendium_Legacy_v5.5.4+26.3.zip"],
  registries: {},
  tags: {},
  worlds: { smp: ["nordtal", "nordtal_nether", "nordtal_the_end", "farmworld"] },
  smp: {
    datapacks: ["vanilla", "file/Incendium_Legacy_v5.5.4+26.3.zip", "file/Terralith_26.3_v2.6.5.zip"],
    exportedAt: new Date(Date.now() - 60_000).toISOString(),
    worldHeights: {},
  },
}

describe("worlds helpers", () => {
  it("validates extra world names against Minecraft characters and core worlds", () => {
    const roles = { nordtal: "nordtal", nether: "hell", end: "nordtal_the_end" }
    expect(extraWorldProblem("event_arena", roles)).toBeNull()
    expect(extraWorldProblem("nordtal_nether", roles)).toBeNull()
    expect(extraWorldProblem("hell", roles)).toBe("hell is already a core world")
    expect(extraWorldProblem("Event Arena", roles)).toMatch(/lowercase letters/)
    expect(extraWorldProblem(".", roles)).toMatch(/lowercase letters/)
    expect(extraWorldProblem("..", roles)).toMatch(/lowercase letters/)
  })

  it("refuses unusual whitespace and control characters in required data pack names", () => {
    expect(packProblem("Big Pack")).toBeNull()
    expect(packProblem("Terra\tlith")).toMatch(/plain spaces/)
    expect(packProblem("Big\u00a0Pack")).toMatch(/plain spaces/)
    expect(packProblem("Pack\u0085Name")).toMatch(/plain spaces/)
  })

  it("unwraps file data packs from SMP, preserves raw search text, and folds Unicode case", () => {
    const unicodePack = "\u0130stanbul_Stra\u00dfe"
    const smp = {
      datapacks: [
        "vanilla",
        "paper",
        "file/Incendium_Legacy_v5.5.4+26.3.zip",
        "file/Terralith_26.3_v2.6.5.zip",
        "file/terralith_26.3_v2.6.5.ZIP",
        `file/${unicodePack}.zip`,
      ],
      exportedAt: "2026-12-05T12:00:00Z",
      worldHeights: {},
    }
    expect(exportedPacks(smp)).toEqual(["Incendium_Legacy_v5.5.4+26.3", "Terralith_26.3_v2.6.5", unicodePack])
    expect(exportedPackOptions(smp)[0]).toEqual({
      value: "Incendium_Legacy_v5.5.4+26.3",
      search: "file/Incendium_Legacy_v5.5.4+26.3.zip",
    })
    expect(packEnabled("incendium", smp.datapacks)).toBe(true)
    expect(packEnabled("i\u0307stanbul", smp.datapacks)).toBe(true)
    expect(packEnabled("stra\u00dfe", smp.datapacks)).toBe(true)
    expect(packEnabled("Nullscape", smp.datapacks)).toBe(false)
    expect(exportedPacks(null)).toEqual([])
  })

  it("detects stale exports older than SMP's start time", () => {
    expect(isExportStale("2026-12-05T11:00:00Z", "2026-12-05T12:00:00Z")).toBe(true)
    expect(isExportStale("2026-12-05T13:00:00Z", "2026-12-05T12:00:00Z")).toBe(false)
    expect(isExportStale(null, "2026-12-05T12:00:00Z")).toBe(false)
  })

  it("resolves world icons by effective core role and defaults extra or unknown worlds to grass", () => {
    const roles = worldRolesOf({
      service: "smp",
      name: "worlds",
      path: "smp/worlds",
      label: "Worlds",
      live: false,
      readable: true,
      writable: true,
      revision: "r1",
      values: { "world-nordtal": "nordtal", "world-nether": "nordtal_nether", "world-end": "nordtal_the_end" },
      overriddenPaths: [],
      environment: ["world-nether"],
      environmentOverrides: { "world-nether": { variable: "NORDTAL_SMP_WORLDS_WORLD_NETHER", value: "hell" } },
    })
    expect(worldIconFor("hell", roles)).toBe("minecraft:netherrack")
    expect(worldIconFor("nordtal_the_end", roles)).toBe("minecraft:end_stone")
    expect(worldIconFor("nordtal_nether", roles)).toBe("minecraft:grass_block")
    expect(worldIconFor("old_world", roles)).toBe("minecraft:grass_block")
  })

  it("includes configured extra worlds in availableWorlds3d", () => {
    const worlds = availableWorlds3d([], {
      "world-nordtal": "nordtal",
      "world-nether": "nordtal_nether",
      "world-end": "nordtal_the_end",
      "extra-worlds": ["event_arena", "farmworld"],
    })
    expect(worlds).toEqual(["nordtal", "nordtal_nether", "nordtal_the_end", "event_arena", "farmworld"])
  })

  it("finds saved world usages from schema WORLD references", () => {
    const usages = findWorldUsages("event_arena", {
      "smp/duels": {
        arena: [
          { world: "event_arena", min: { x: 0, z: 0 }, max: { x: 10, z: 10 } },
          { world: "nordtal", min: { x: 0, z: 0 }, max: { x: 10, z: 10 } },
        ],
      },
      "smp/wheel": {
        "wheel-blocks": [
          { world: "event_arena", x: 1, y: 64, z: 2 },
          { world: "event_arena", x: 3, y: 64, z: 4 },
        ],
      },
    })
    expect(usages).toHaveLength(2)
    expect(usages).toContainEqual({
      groupId: "smp/duels",
      fieldPath: "arena.*.world",
      topicId: "duels",
      count: 1,
      where: "Duels arena",
    })
    expect(usages).toContainEqual({
      groupId: "smp/wheel",
      fieldPath: "wheel-blocks.*.world",
      topicId: "wheel",
      count: 2,
      where: "Wheel blocks",
    })
  })
})

describe("the Worlds topic", { timeout: 15_000 }, () => {
  it("renders core worlds as a read-only 3-cell strip with icons and env-var hints, and drops legacy pinned drafts", async () => {
    setDraftValue("smp/worlds", "world-nether", "stale_draft", "r1")
    backend({
      environment: { "smp/worlds": ["world-nordtal", "world-nether", "world-end"] },
      environmentOverrides: {
        "smp/worlds": {
          "world-nordtal": { variable: "NORDTAL_SMP_WORLDS_WORLD_NORDTAL", value: "nordtal" },
          "world-nether": { variable: "NORDTAL_SMP_WORLDS_WORLD_NETHER", value: "hell" },
          "world-end": { variable: "NORDTAL_SMP_WORLDS_WORLD_END", value: "nordtal_the_end" },
        },
      },
      game: SMP_GAME,
    })
    draw(<WorldsSettings title="Worlds and distances" />)

    expect(await screen.findByText("hell")).toBeTruthy()
    expect(document.getElementById("smp/worlds:world-nordtal")?.textContent).toContain("nordtal")
    expect(document.getElementById("smp/worlds:world-nether")?.textContent).toContain("hell")
    expect(document.getElementById("smp/worlds:world-end")?.textContent).toContain("nordtal_the_end")
    expect(screen.queryByRole("textbox", { name: "Nordtal world" })).toBeNull()
    expect(screen.queryByRole("textbox", { name: "Nether world" })).toBeNull()
    expect(screen.queryByRole("textbox", { name: "End world" })).toBeNull()
    expect(screen.getByLabelText("Set by NORDTAL_SMP_WORLDS_WORLD_NETHER")).toBeTruthy()
    expect(document.querySelector('[data-icon-fallback="minecraft:grass_block"]')).toBeTruthy()
    expect(document.querySelector('[data-icon-fallback="minecraft:netherrack"]')).toBeTruthy()
    expect(document.querySelector('[data-icon-fallback="minecraft:end_stone"]')).toBeTruthy()
    expect(document.querySelector('[data-slot="save-bar"]')).toBeNull()
  })

  it("supports ChipCombobox keyboard navigation, icons, raw pack search, inline Unicode whitespace refusal, Backspace removal and Escape", async () => {
    const puts = backend({
      held: { "smp/worlds": { "required-datapacks": ["Incendium", "Nullscape"] } },
      game: SMP_GAME,
    })
    draw(<WorldsSettings title="Worlds and distances" />)

    const extraInput = await screen.findByRole("combobox", { name: "Extra worlds" })
    fireEvent.focus(extraInput)
    const extraListbox = screen.getByRole("listbox", { name: "Extra worlds" })
    const farmOption = within(extraListbox).getByRole("option", { name: /farmworld/ })
    expect(farmOption.querySelector('[data-icon-fallback="minecraft:grass_block"]')).toBeTruthy()

    fireEvent.keyDown(extraInput, { key: "ArrowDown" })
    fireEvent.keyDown(extraInput, { key: "Enter" })
    const extraList = screen.getByRole("list", { name: "Extra worlds" })
    expect(within(extraList).getByText("farmworld")).toBeTruthy()
    expect(extraList.querySelector('[data-icon-fallback="minecraft:grass_block"]')).toBeTruthy()

    fireEvent.change(extraInput, { target: { value: "nordtal" } })
    fireEvent.keyDown(extraInput, { key: "Enter" })
    expect(screen.getByText("nordtal is already a core world")).toBeTruthy()
    expect(screen.queryByRole("option", { name: "Add nordtal" })).toBeNull()

    fireEvent.change(extraInput, { target: { value: "\u00a0event_arena\u00a0" } })
    expect(screen.getByText(/lowercase letters/)).toBeTruthy()
    expect(screen.queryByRole("option", { name: /Add/ })).toBeNull()
    fireEvent.change(extraInput, { target: { value: "" } })

    fireEvent.keyDown(extraInput, { key: "Escape" })
    expect(screen.queryByRole("listbox", { name: "Extra worlds" })).toBeNull()

    fireEvent.keyDown(extraInput, { key: "Backspace" })
    expect(screen.queryByRole("list", { name: "Extra worlds" })).toBeNull()
    expect(screen.getAllByRole("status").some((el) => el.textContent?.includes("Removed farmworld"))).toBe(true)
    expect(document.activeElement).toBe(extraInput)

    fireEvent.focus(extraInput)
    fireEvent.click(
      within(screen.getByRole("listbox", { name: "Extra worlds" })).getByRole("option", { name: /farmworld/ }),
    )

    expect(screen.getByRole("img", { name: "Not enabled on SMP at the last export" })).toBeTruthy()
    expect(screen.getByText("Not enabled on SMP at the last export: Nullscape")).toBeTruthy()

    const packInput = screen.getByRole("combobox", { name: "Required data packs" })
    fireEvent.focus(packInput)
    const packListbox = screen.getByRole("listbox", { name: "Required data packs" })
    expect(within(packListbox).queryByRole("option", { name: /ArenaPack/ })).toBeNull()

    fireEvent.change(packInput, { target: { value: "file/Terralith_26.3_v2.6.5.zip" } })
    fireEvent.click(within(packListbox).getByRole("option", { name: "Terralith_26.3_v2.6.5" }))

    fireEvent.change(packInput, { target: { value: "\u00a0Terralith\u00a0" } })
    expect(screen.getByText(/plain spaces/)).toBeTruthy()
    expect(screen.queryByRole("option", { name: /Add/ })).toBeNull()

    fireEvent.change(packInput, { target: { value: "incendium" } })
    fireEvent.keyDown(packInput, { key: "Enter" })
    expect(screen.getByText("This entry is already listed.")).toBeTruthy()
    fireEvent.change(packInput, { target: { value: "" } })

    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(puts).toHaveLength(1))
    expect(puts[0]?.body).toEqual({
      revision: "r1",
      changes: {
        "extra-worlds": ["farmworld"],
        "required-datapacks": ["Incendium", "Nullscape", "Terralith_26.3_v2.6.5"],
      },
    })
  })

  it("shows no pack warning and explains the missing export when smp is null", async () => {
    const puts = backend({
      held: { "smp/worlds": { "required-datapacks": ["Nullscape"] } },
      gameResponse: () =>
        json({
          version: "26.3",
          datapacks: ["vanilla"],
          registries: {},
          tags: {},
          worlds: {},
          smp: null,
        }),
    })
    draw(<WorldsSettings title="Worlds and distances" />)

    expect(await screen.findByText("SMP has not reported its datapacks yet")).toBeTruthy()
    expect(screen.queryByRole("img", { name: "Not enabled on SMP at the last export" })).toBeNull()

    const packInput = screen.getByRole("combobox", { name: "Required data packs" })
    fireEvent.change(packInput, { target: { value: "OtherPack" } })
    fireEvent.keyDown(packInput, { key: "Enter" })
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(puts).toHaveLength(1))
    expect(screen.queryByRole("alertdialog")).toBeNull()
  })

  it("notes authoritative empty SMP exports for both worlds and datapacks", async () => {
    backend({
      held: { "smp/worlds": { "required-datapacks": [] } },
      game: {
        version: "26.3",
        datapacks: [],
        registries: {},
        tags: {},
        worlds: { smp: ["nordtal"] },
        smp: { datapacks: [], exportedAt: new Date(Date.now() - 60_000).toISOString(), worldHeights: {} },
      },
    })
    draw(<WorldsSettings title="Worlds and distances" />)

    expect(await screen.findByText("SMP reported no datapacks")).toBeTruthy()
    const extraInput = screen.getByRole("combobox", { name: "Extra worlds" })
    fireEvent.focus(extraInput)
    expect(
      within(screen.getByRole("listbox", { name: "Extra worlds" })).getByText("SMP reported no other worlds"),
    ).toBeTruthy()
  })

  it("flags stale exports older than SMP's container start time", async () => {
    backend({
      game: {
        ...SMP_GAME,
        smp: {
          datapacks: ["file/Incendium_Legacy_v5.5.4+26.3.zip"],
          exportedAt: "2026-12-05T10:00:00Z",
          worldHeights: {},
        },
      },
      services: { smp: { name: "smp", startedAt: "2026-12-05T12:00:00Z" } },
    })
    draw(<WorldsSettings title="Worlds and distances" />)

    expect(await screen.findByText(/^Worlds from /)).toBeTruthy()
    expect(screen.getByText(/^Datapacks from /)).toBeTruthy()
  })

  it("shows unavailable state with Retry and preserves typed text and chips while retrying", async () => {
    let available = false
    backend({
      gameResponse: () => (available ? json(SMP_GAME) : json({ error: "down" }, 500)),
    })
    draw(<WorldsSettings title="Worlds and distances" />)

    const extraInput = await screen.findByRole("combobox", { name: "Extra worlds" })
    fireEvent.focus(extraInput)
    expect(await screen.findByText("Loaded worlds unavailable")).toBeTruthy()

    fireEvent.change(extraInput, { target: { value: "custom_world" } })
    fireEvent.keyDown(extraInput, { key: "Enter" })
    expect(within(screen.getByRole("list", { name: "Extra worlds" })).getByText("custom_world")).toBeTruthy()

    fireEvent.change(extraInput, { target: { value: "farm" } })
    const retry = await within(screen.getByRole("listbox", { name: "Extra worlds" })).findByRole("button", {
      name: "Retry",
    })
    available = true
    fireEvent.click(retry)

    await waitFor(() =>
      expect(
        within(screen.getByRole("listbox", { name: "Extra worlds" })).getByRole("option", { name: /farmworld/ }),
      ).toBeTruthy(),
    )
    expect(extraInput).toHaveProperty("value", "farm")
    expect(within(screen.getByRole("list", { name: "Extra worlds" })).getByText("custom_world")).toBeTruthy()
  })

  it("warns with a topic link when removing an extra world still used by saved settings", async () => {
    const jump = vi.fn<(topic: TopicId) => void>()
    backend({
      held: {
        "smp/worlds": { "extra-worlds": ["event_arena"] },
        "smp/duels": { arena: [{ world: "event_arena", min: { x: 0, z: 0 }, max: { x: 10, z: 10 } }] },
      },
      game: SMP_GAME,
    })
    draw(
      <TopicJumpContext value={jump}>
        <WorldsSettings title="Worlds and distances" />
      </TopicJumpContext>,
    )

    fireEvent.click(await screen.findByRole("button", { name: "Remove event_arena" }))
    const warning = await screen.findByRole("button", { name: "event_arena is still used by 1 Duels arena" })
    fireEvent.click(warning)
    expect(jump).toHaveBeenCalledWith("duels")
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", false)
  })

  it("confirms saving newly added mismatched datapacks, cancels cleanly, and does not ask again after saving", async () => {
    let savedPacks: string[] = ["Incendium"]
    let rev = 1
    const puts = backend({
      held: { "smp/worlds": { "required-datapacks": savedPacks } },
      game: SMP_GAME,
      putResponse: (id, body) => {
        if (id !== "smp/worlds") return undefined
        const changes = isJsonObject(body) && isJsonObject(body.changes) ? body.changes : {}
        const nextPacks = changes["required-datapacks"]
        if (Array.isArray(nextPacks)) {
          savedPacks = nextPacks.filter((entry): entry is string => typeof entry === "string")
        }
        rev += 1
        return json(configSaved(documentOf("smp/worlds", { "required-datapacks": savedPacks }, `r${rev}`)))
      },
    })
    draw(<WorldsSettings title="Worlds and distances" />)

    const packInput = await screen.findByRole("combobox", { name: "Required data packs" })
    fireEvent.change(packInput, { target: { value: "Nullscape" } })
    fireEvent.keyDown(packInput, { key: "Enter" })

    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))
    const confirm = await screen.findByRole("alertdialog", { name: "Missing datapacks on SMP" })
    expect(within(confirm).getByText("SMP does not start while Nullscape is missing.")).toBeTruthy()

    fireEvent.click(within(confirm).getByRole("button", { name: "Cancel" }))
    await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull())
    expect(puts).toHaveLength(0)

    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))
    const confirmAgain = await screen.findByRole("alertdialog", { name: "Missing datapacks on SMP" })
    fireEvent.click(within(confirmAgain).getByRole("button", { name: "Save anyway" }))
    await waitFor(() => expect(puts).toHaveLength(1))

    const extraInput = screen.getByRole("combobox", { name: "Extra worlds" })
    fireEvent.change(extraInput, { target: { value: "event_arena" } })
    fireEvent.keyDown(extraInput, { key: "Enter" })
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(puts).toHaveLength(2))
    expect(screen.queryByRole("alertdialog")).toBeNull()
  })
})
