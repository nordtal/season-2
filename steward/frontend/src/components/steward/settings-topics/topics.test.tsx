import { fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { AppearanceSettings } from "@/components/steward/settings-topics/appearance"
import { AwardsSettings } from "@/components/steward/settings-topics/awards"
import { BackupPolicySettings } from "@/components/steward/settings-topics/backup-policy"
import { BorderSettings } from "@/components/steward/settings-topics/border"
import { GameplaySettings } from "@/components/steward/settings-topics/gameplay"
import { LanguagesSettings } from "@/components/steward/settings-topics/languages"
import { SeasonSettings } from "@/components/steward/settings-topics/season"
import { PrestigeSettings } from "@/components/steward/settings-topics/prestige"
import { PaymentSettings } from "@/components/steward/settings-topics/payments"
import { WorldsSettings } from "@/components/steward/settings-topics/worlds"
import { areaSeedFingerprint, writeSeedRecord } from "@/components/steward/game-groups/border-editor"
import { backend, draw, json, OPEN, resetTopics, savebar } from "@/components/steward/settings-topics/topic-fixtures"
import { TextSetting } from "@/components/steward/settings-kit/fields"
import { setDraftValue } from "@/lib/drafts"
import { entryFile, settingGroup, valueAt } from "@/lib/setting-groups"
import { useSettingGroup } from "@/lib/use-setting-group"
import { asInput } from "@/lib/test-elements"
import { TOPICS } from "@/lib/settings-registry"
import { ServiceTopicsContext } from "@/components/steward/settings-kit/workspace"

afterEach(resetTopics)

it("shows English as the network default without a language selector", async () => {
  backend()
  draw(<LanguagesSettings title="Languages" />)

  expect(await screen.findByText("English is the network default.")).toBeTruthy()
  expect(screen.queryByRole("combobox", { name: "Default language" })).toBeNull()
  expect(await screen.findByLabelText("Default time zone")).toBeTruthy()
  expect(screen.getByText("Supported languages")).toBeTruthy()
})

describe("the Gameplay topic", { timeout: 15_000 }, () => {
  it("marks a changed value, counts it in the one SaveBar and saves it to its own group with Ctrl+S", async () => {
    const puts = backend()
    draw(<GameplaySettings title="Gameplay" />)

    const penalty = await screen.findByLabelText("Default death penalty")
    expect(screen.queryByText("Applies on save")).toBeNull()
    expect(screen.queryByLabelText("Unsaved change")).toBeNull()
    fireEvent.change(penalty, { target: { value: "8" } })
    fireEvent.change(screen.getByLabelText("Top speed"), { target: { value: "40" } })

    expect(screen.getAllByLabelText("Unsaved change")).toHaveLength(2)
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

    const penalty = await screen.findByLabelText("Default death penalty")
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
    const causes = screen.getByRole("textbox", { name: "Death causes with a different penalty" })
    fireEvent.change(causes, { target: { value: "minecraft:fall" } })
    fireEvent.keyDown(causes, { key: "Enter" })
    expect(screen.getByText("minecraft:fall")).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: "Remove minecraft:lava" }))
    expect(screen.queryByText("minecraft:lava")).toBeNull()

    expect(screen.getAllByText("nordtal")).toHaveLength(2)
    const [station] = screen.getAllByRole("button", { name: /^Edit / })
    fireEvent.click(station ?? document.body)
    const dialog = await screen.findByRole("dialog")
    fireEvent.change(await within(dialog).findByLabelText("World"), { target: { value: "nordtal_nether" } })
    fireEvent.click(within(dialog).getByRole("button", { name: "Apply" }))
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull())
    expect(screen.getByText("nordtal_nether")).toBeTruthy()
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", false)
  })

  it("lets the admin retry Save after a failed save without a refusal", async () => {
    let fail = true
    const puts = backend({
      putResponse: () => (fail ? json({ error: "Bad gateway." }, 502) : undefined),
    })
    draw(<GameplaySettings title="Gameplay" />)

    const penalty = await screen.findByLabelText("Default death penalty")
    fireEvent.change(penalty, { target: { value: "8" } })
    fireEvent.click(screen.getByRole("button", { name: "Save" }))

    await waitFor(() => expect(within(savebar()).getByRole("alert").textContent).toBe("Bad gateway."))
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", false)

    fail = false
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(puts).toHaveLength(2))
  })

  it("edits the selected board's place in the location dialog and refuses a coordinate that is no number", async () => {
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
    expect(screen.getByText("X 30")).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: "Edit PLAYTIME" }))
    const dialog = await screen.findByRole("dialog")
    const x = within(dialog).getByLabelText("X")
    fireEvent.change(x, { target: { value: "abc" } })
    expect(x.getAttribute("aria-invalid")).toBe("true")
    expect(within(dialog).getByRole("button", { name: "Apply" })).toHaveProperty("disabled", true)

    fireEvent.change(x, { target: { value: "31.5" } })
    fireEvent.click(within(dialog).getByRole("button", { name: "Apply" }))
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull())
    expect(screen.getByText("X 31.5")).toBeTruthy()
    fireEvent.click(rows[0] ?? document.body)
    expect(screen.getByText("X 10")).toBeTruthy()
  })

  it("restores an emptied number field when Discard is clicked", async () => {
    backend()
    draw(<GameplaySettings title="Gameplay" />)

    const penalty = await screen.findByLabelText("Default death penalty")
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
        counterpartRevision: "r1",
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
    writeSeedRecord({
      draftId: "draft-border-1",
      purpose: "smp/custom-border/areas",
      mode: "edit",
      world: "nordtal",
      seedFingerprint: areaSeedFingerprint([{ ...spawn, bottom: 0, top: 0 }]),
      slots: [0],
    })
    const puts = backend({
      held: { "smp/custom-border": walls },
      draft: {
        status: "ok",
        draftId: "draft-border-1",
        purpose: "smp/custom-border/areas",
        mode: "edit",
        world: "nordtal",
        revision: 2,
        shapes: [harbor],
      },
    })
    draw(<BorderSettings title="Border" />)

    await screen.findByText(OPEN)
    expect(screen.getByText("Harbor is 90 blocks from the edge of the map. Keep at least 160 blocks.")).toBeTruthy()
    expect(document.querySelector('[data-square-border="start-border-diameter"] rect')).not.toBeNull()

    // Seeded area's name field is locked while the edit draft is open.
    fireEvent.click(screen.getByRole("button", { name: /^Spawn/ }))
    expect(screen.getByLabelText("Area name")).toHaveProperty("disabled", true)

    fireEvent.click(
      within(screen.getByText(OPEN).closest("section") ?? document.body).getByRole("button", {
        name: "Apply to draft",
      }),
    )

    await waitFor(() => expect(screen.queryByText(OPEN)).toBeNull())
    expect(puts).toHaveLength(0)
    expect(screen.getByText("1 changed")).toBeTruthy()
    expect(screen.getByRole("button", { name: /^Harbor/ })).toBeTruthy()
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
    const name = screen.getByLabelText("Area name")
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
    const name = screen.getByLabelText("Area name")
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

  it("clears the polygon selection when a focus jump changes worlds and keeps it within the same world", async () => {
    const netherArea = {
      name: "Bastion",
      corners: [
        { x: 10, z: 10 },
        { x: 90, z: 10 },
        { x: 50, z: 90 },
      ],
    }
    backend({
      held: {
        "smp/custom-border": {
          worlds: [
            { world: "nordtal", enabled: true, polygons: [spawn] },
            { world: "nordtal_nether", enabled: true, polygons: [netherArea] },
          ],
        },
      },
    })
    const { rerender } = draw(<BorderSettings title="Border" />)

    fireEvent.click(await screen.findByRole("radio", { name: "nordtal_nether" }))
    fireEvent.click(await screen.findByRole("button", { name: /Bastion/ }))
    expect(screen.getByLabelText("Area name")).toHaveProperty("value", "Bastion")

    rerender(<BorderSettings title="Border" focus="smp/custom-border:worlds.0.enabled" />)
    await waitFor(() =>
      expect(screen.getByRole("radio", { name: "nordtal" }).getAttribute("aria-checked")).toBe("true"),
    )
    expect(screen.queryByLabelText("Area name")).toBeNull()

    fireEvent.click(screen.getByRole("button", { name: /Spawn/ }))
    expect(screen.getByLabelText("Area name")).toHaveProperty("value", "Spawn")
    rerender(<BorderSettings title="Border" focus="smp/custom-border:worlds.0.world" />)
    await waitFor(() =>
      expect(screen.getByRole("radio", { name: "nordtal" }).getAttribute("aria-checked")).toBe("true"),
    )
    expect(screen.getByLabelText("Area name")).toHaveProperty("value", "Spawn")
  })
})

describe("compact settings tables", { timeout: 15_000 }, () => {
  it("resets sound keys, volume and pitch individually", async () => {
    const id = "network/sounds"
    const defaults = settingGroup(id).defaults
    backend({ held: { [id]: { "small-success": { key: "minecraft:entity.cat.ambient", volume: 0.52, pitch: 0.59 } } } })
    draw(<AppearanceSettings title="Appearance" />)

    await screen.findByDisplayValue("minecraft:entity.cat.ambient")
    for (const key of ["key", "volume", "pitch"] as const) {
      const input = document.getElementById(`${id}:small-success.${key}`)
      const cell = input?.closest<HTMLElement>('[role="cell"]')
      if (!cell) throw new Error(`Missing sound cell for ${key}`)
      fireEvent.click(within(cell).getByRole("button", { name: /to its default$/ }))
      const fallback = valueAt(defaults, `small-success.${key}`)
      if (typeof fallback !== "number" && typeof fallback !== "string") throw new Error(`Missing default for ${key}`)
      expect(input).toHaveProperty("value", String(fallback))
      expect(within(cell).queryByRole("button", { name: /to its default$/ })).toBeNull()
    }
  })

  it("resets Prestige hours and colour individually and gives the hex control a full row on phones", async () => {
    const id = "network/prestige"
    const defaults = settingGroup(id).defaults
    backend({ held: { [id]: { hours: { "tier-02": 3 }, colours: { "tier-02": "#5fbfae" } } } })
    draw(<PrestigeSettings title="Prestige" />)

    await screen.findByRole("table", { name: "Prestige tiers" })
    const hex = document.getElementById(`${id}:colours.tier-02`)
    if (!hex) throw new Error("Missing Prestige hex input")
    const colour = hex.closest<HTMLElement>('[role="cell"]')
    const hours = document.getElementById(`${id}:hours.tier-02`)
    const hoursCell = hours?.closest<HTMLElement>('[role="cell"]')
    if (!colour || !hoursCell) throw new Error("Missing Prestige tier cells")
    expect(colour.classList.contains("max-sm:basis-full")).toBe(true)

    fireEvent.click(within(hoursCell).getByRole("button", { name: /to its default$/ }))
    const defaultHours = valueAt(defaults, "hours.tier-02")
    if (typeof defaultHours !== "number") throw new Error("Missing default Prestige hours")
    expect(hours).toHaveProperty("value", String(defaultHours))
    expect(hex).toHaveProperty("value", "#5fbfae")

    fireEvent.click(within(colour).getByRole("button", { name: /to its default$/ }))
    expect(hex).toHaveProperty("value", valueAt(defaults, "colours.tier-02"))
    expect(within(colour).queryByRole("button", { name: /to its default$/ })).toBeNull()
  })

  it("exposes the hours unit to assistive technology while keeping Play time as the visible label", async () => {
    backend()
    draw(<PrestigeSettings title="Prestige" />)

    const table = await screen.findByRole("table", { name: "Prestige tiers" })
    const inputs = within(table).getAllByRole("textbox", { name: "Play time" })
    const first = inputs[0]
    if (!first) throw new Error("Missing Prestige play time input")
    const describedBy = first.getAttribute("aria-describedby")
    expect(describedBy).toBeTruthy()
    const unit = describedBy ? document.getElementById(describedBy) : null
    expect(unit?.textContent).toBe("hours")
    expect(unit?.getAttribute("aria-hidden")).toBeNull()
  })
})

describe("settings validation and topic fixes", { timeout: 15_000 }, () => {
  it("renders SMP Worlds and distances without crashing", async () => {
    backend()
    draw(<WorldsSettings title="Worlds and distances" />)

    expect(await screen.findByText("Nordtal world")).toBeTruthy()
    expect(document.getElementById("smp/worlds:world-nordtal")?.textContent).toContain("nordtal")
    expect(document.getElementById("smp/worlds:world-nether")?.textContent).toContain("nordtal_nether")
    expect(document.getElementById("smp/worlds:world-end")?.textContent).toContain("nordtal_the_end")
  })

  it("edits Prices in decimal Euros, stores integer cents, and explains when edits take effect", async () => {
    const puts = backend()
    draw(<PaymentSettings title="Prices" />)

    expect(
      await screen.findByText(
        "Saved changes apply to new offers. Existing requests keep their quoted price and duration.",
      ),
    ).toBeTruthy()
    const table = screen.getByRole("table", { name: "Access tiers" })
    const tierDays = within(table).getAllByRole("textbox", { name: "Access duration" })
    const firstDays = tierDays[0]
    if (!firstDays) throw new Error("Missing Access duration input")
    const daysUnitId = firstDays.getAttribute("aria-describedby")
    expect(daysUnitId).toBeTruthy()
    const daysUnit = daysUnitId ? document.getElementById(daysUnitId) : null
    expect(daysUnit?.textContent).toBe("days")
    expect(daysUnit?.getAttribute("aria-hidden")).toBeNull()

    const tierPrices = within(table).getAllByRole("textbox", { name: "Access price" })
    expect(tierPrices).toHaveLength(3)
    expect(tierPrices[0]).toHaveProperty("value", "3.00")

    const donation = screen.getByLabelText("Donation amount")
    expect(donation).toHaveProperty("value", "5.00")
    fireEvent.change(donation, { target: { value: "7.50" } })
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(puts[0]?.body).toEqual({ revision: "r1", changes: { "donation-cents": 750 } })
  })

  it("keeps an edited tier in place after a focused row is removed without a blur and a tier is added", async () => {
    backend()
    draw(<PaymentSettings title="Prices" />)

    const table = await screen.findByRole("table", { name: "Access tiers" })
    const durations = () => within(table).getAllByRole("textbox", { name: "Access duration" }).map(asInput)
    const remove = within(table).getByRole("button", { name: "Remove 90 days" })
    fireEvent.focus(remove)
    fireEvent.click(remove)
    fireEvent.click(screen.getByRole("button", { name: "Add" }))
    expect(durations().map((input) => input.value)).toEqual(["30", "60", "90"])

    const edited = durations()[0]
    fireEvent.focus(edited)
    fireEvent.change(edited, { target: { value: "100" } })
    expect(durations().map((input) => input.value)).toEqual(["100", "60", "90"])
  })

  it("adds a tier after the longest one and shows tiers by duration once focus leaves the table", async () => {
    const puts = backend()
    draw(<PaymentSettings title="Prices" />)

    const table = await screen.findByRole("table", { name: "Access tiers" })
    expect(within(table).queryByRole("button", { name: /^move/i })).toBeNull()
    fireEvent.click(screen.getByRole("button", { name: "Add" }))
    const durations = () => within(table).getAllByRole("textbox", { name: "Access duration" }).map(asInput)
    const prices = () => within(table).getAllByRole("textbox", { name: "Access price" }).map(asInput)
    expect(durations().map((input) => input.value)).toEqual(["30", "60", "90", "120"])

    const edited = durations()[0]
    const itsPrice = prices()[0]
    fireEvent.focus(edited)
    fireEvent.change(edited, { target: { value: "100" } })
    fireEvent.blur(edited, { relatedTarget: itsPrice })
    fireEvent.focus(itsPrice)
    expect(durations().map((input) => input.value)).toEqual(["100", "60", "90", "120"])
    expect(itsPrice.value).toBe("3.00")
    fireEvent.change(itsPrice, { target: { value: "8.00" } })
    fireEvent.blur(itsPrice, { relatedTarget: null })
    await waitFor(() => expect(durations().map((input) => input.value)).toEqual(["60", "90", "100", "120"]))
    expect(prices().map((input) => input.value)).toEqual(["5.00", "7.00", "8.00", "7.00"])

    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(puts).toHaveLength(1))
    expect(puts[0]?.body).toEqual({
      revision: "r1",
      changes: {
        tiers: [
          { days: 100, "price-cents": 800 },
          { days: 60, "price-cents": 500 },
          { days: 90, "price-cents": 700 },
          { days: 120, "price-cents": 700 },
        ],
      },
    })
  })

  it("validates HH:mm time of day on Backup policy and allows blank", async () => {
    backend()
    draw(<BackupPolicySettings title="Backup policy" />)

    const at = await screen.findByLabelText("Scheduled backup time")
    fireEvent.change(at, { target: { value: "25:99" } })
    expect(at.getAttribute("aria-invalid")).toBe("true")
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", true)

    fireEvent.change(at, { target: { value: "" } })
    expect(at.getAttribute("aria-invalid")).toBeNull()
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", false)
  })

  it("renders distinct Play time and Colour labels on Prestige and flags invalid hex colours", async () => {
    backend()
    draw(<PrestigeSettings title="Prestige" />)

    expect(await screen.findByText("Tier 1")).toBeTruthy()
    expect(screen.getAllByLabelText("Play time")).toHaveLength(13)
    expect(screen.getAllByLabelText("Colour")).toHaveLength(13)

    const admin = screen.getByLabelText("Admin prestige colour")
    fireEvent.change(admin, { target: { value: "not-hex" } })
    expect(admin.getAttribute("aria-invalid")).toBe("true")
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", true)
  })
})

describe("the Season topic", () => {
  it("distinguishes a saved override from an edit and a pending reset", async () => {
    const puts = backend({ held: { "network/players": { "max-players": 24 } } })
    draw(<SeasonSettings title="Season" />)

    const count = await screen.findByLabelText("Maximum players")
    const field = count.closest<HTMLElement>('[data-slot="field"]')!
    expect(within(field).getByLabelText("Saved override")).toBeTruthy()
    expect(within(field).queryByLabelText("Unsaved change")).toBeNull()

    fireEvent.change(count, { target: { value: "30" } })
    expect(within(field).getByLabelText("Unsaved change")).toBeTruthy()
    expect(within(field).getByText("Saved value 24")).toBeTruthy()
    fireEvent.click(within(field).getByRole("button", { name: "Discard edit to Maximum players" }))
    expect(count).toHaveProperty("value", "24")
    expect(document.activeElement).toBe(count)

    fireEvent.click(within(field).getByRole("button", { name: /to its default$/ }))
    expect(within(field).getByText("Default on save")).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: "Save" }))
    await waitFor(() => expect(puts).toHaveLength(1))
    expect(puts[0]).toEqual({
      group: "network/players",
      body: {
        revision: "r1",
        changes: { "max-players": { reset: settingGroup("network/players").defaults["max-players"] } },
      },
    })
  })

  it("retains a reset of an override equal to the default after a failed save", async () => {
    const id = "network/players"
    const fallback = settingGroup(id).defaults["max-players"]
    if (typeof fallback !== "number") throw new Error("Expected a numeric player limit")
    const puts = backend({
      held: { [id]: { "max-players": fallback } },
      putResponse: () => json({}, 503),
    })
    draw(<SeasonSettings title="Season" />)

    const count = await screen.findByLabelText("Maximum players")
    const field = count.closest<HTMLElement>('[data-slot="field"]')!
    expect(within(field).getByLabelText("Saved override")).toBeTruthy()
    fireEvent.click(within(field).getByRole("button", { name: /to its default$/ }))
    fireEvent.click(screen.getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    await waitFor(() => expect(screen.getByRole("button", { name: "Save" })).toHaveProperty("disabled", false))
    expect(within(field).getByText("Default on save")).toBeTruthy()
    expect(count).toHaveProperty("value", String(fallback))
  })

  it("keeps a list entry typed but not added when the topic closes and opens again, until Discard", async () => {
    backend({ held: { "network/players": { "command-allowlist": ["spawn"] } } })
    const first = draw(<SeasonSettings title="Season" />)
    fireEvent.change(await screen.findByPlaceholderText("New entry"), { target: { value: "unfinished" } })
    first.unmount()

    draw(<SeasonSettings title="Season" />)
    const input = await screen.findByPlaceholderText("New entry")
    expect(input).toHaveProperty("value", "unfinished")
    fireEvent.change(screen.getByLabelText("Maximum players"), { target: { value: "42" } })
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", true)
    fireEvent.click(within(savebar()).getByRole("button", { name: "Discard" }))
    await waitFor(() => expect(input).toHaveProperty("value", ""))
  })

  it("drops the duplicate alert when Discard clears the typed entry", async () => {
    backend({ held: { "network/players": { "command-allowlist": ["spawn"] } } })
    draw(<SeasonSettings title="Season" />)
    const input = await screen.findByPlaceholderText("New entry")
    fireEvent.change(input, { target: { value: "spawn" } })
    fireEvent.keyDown(input, { key: "Enter" })
    expect(screen.getByText("This entry is already listed.")).toBeTruthy()
    fireEvent.change(screen.getByLabelText("Maximum players"), { target: { value: "42" } })
    fireEvent.click(within(savebar()).getByRole("button", { name: "Discard" }))
    await waitFor(() => expect(input).toHaveProperty("value", ""))
    expect(screen.queryByText("This entry is already listed.")).toBeNull()
  })

  it("blocks a save past a typed entry kept for a list whose group failed to load", async () => {
    backend()
    const answer = vi.mocked(fetch).getMockImplementation()
    vi.mocked(fetch).mockImplementation(async (url, init) =>
      url === "/api/setting-groups/network/players" ? json({ error: "down" }, 500) : answer!(url, init),
    )
    setDraftValue("network/season", "name", "Season two", "r1")
    setDraftValue(entryFile("network/players"), "command-allowlist", "unfinished")
    draw(
      <ServiceTopicsContext value={TOPICS.filter((topic) => topic.id === "season" || topic.id === "languages")}>
        <SeasonSettings title="Season" />
      </ServiceTopicsContext>,
    )
    expect(await within(savebar()).findByRole("button", { name: "Save" })).toHaveProperty("disabled", true)
  })

  it.each([
    ["unfinished", true],
    [" ", false],
  ])("blocks a save on another topic while %j waits in the command list: %s", async (text, blocked) => {
    backend()
    const topics = TOPICS.filter((topic) => topic.id === "season" || topic.id === "languages")
    const first = draw(
      <ServiceTopicsContext value={topics}>
        <SeasonSettings title="Season" />
      </ServiceTopicsContext>,
    )
    fireEvent.change(await screen.findByPlaceholderText("New entry"), { target: { value: text } })
    first.unmount()

    draw(
      <ServiceTopicsContext value={topics}>
        <LanguagesSettings title="Languages" />
      </ServiceTopicsContext>,
    )
    fireEvent.change(await screen.findByLabelText("Default time zone"), { target: { value: "UTC" } })
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", blocked)
  })

  it("keeps every command fully readable and reports a duplicate", async () => {
    backend({ held: { "network/players": { "command-allowlist": ["a-long-command"] } } })
    draw(<SeasonSettings title="Season" />)

    const input = await screen.findByPlaceholderText("New entry")
    const list = screen.getByRole("list", { name: /commands available to players/i })
    expect(within(list).getByText("a-long-command").classList.contains("truncate")).toBe(false)
    fireEvent.change(input, { target: { value: "/A-LONG-COMMAND" } })
    fireEvent.keyDown(input, { key: "Enter" })
    expect(screen.getByText("This entry is already listed.")).toBeTruthy()
    expect(within(list).getAllByRole("listitem")).toHaveLength(1)
    fireEvent.change(input, { target: { value: "another-command" } })
    fireEvent.keyDown(input, { key: "Enter" })
    expect(within(list).getAllByRole("listitem")).toHaveLength(2)
    fireEvent.change(input, { target: { value: "unfinished" } })
    expect(await screen.findAllByText("Add or clear the text in this list before saving.")).not.toHaveLength(0)
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", true)
    fireEvent.change(input, { target: { value: "/" } })
    fireEvent.keyDown(input, { key: "Enter" })
    expect(screen.getByText("Type a name to add.")).toBeTruthy()
    fireEvent.change(input, { target: { value: "" } })
    fireEvent.click(within(list).getByRole("button", { name: "Remove a-long-command" }))
    await waitFor(() =>
      expect(document.activeElement).toBe(within(list).getByRole("button", { name: "Remove another-command" })),
    )
    expect(within(list).getAllByRole("listitem")).toHaveLength(1)
    fireEvent.click(within(list).getByRole("button", { name: "Remove another-command" }))
    await waitFor(() => expect(document.activeElement).toBe(input))
  })
})
