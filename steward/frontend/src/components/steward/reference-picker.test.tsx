import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { ConfigReference, GameData, GuildList, GuildRoleList, Person } from "@/lib/api"
import { queryResult, words } from "@/lib/query-fixtures"
import { ReferencePicker, SettingsService } from "@/components/steward/reference-picker"

const GAME: GameData = {
  version: "26.2",
  datapacks: [],
  registries: {
    item: [
      { id: "minecraft:oak_log", text: "Oak Log" },
      { id: "minecraft:spruce_log", text: "Spruce Log" },
      { id: "minecraft:stone", text: "Stone" },
    ],
  },
  tags: {
    item: [
      {
        id: "minecraft:logs",
        values: ["minecraft:oak_log", "minecraft:spruce_log"],
      },
    ],
  },
  worlds: { smp: ["world-nordtal", "world-nether"] },
}

let game: GameData | undefined = GAME

const CHANNELS: GuildList = {
  available: true,
  entries: [{ id: "11", name: "admin-log", type: 0 }],
}

const ROLES: GuildRoleList = {
  available: true,
  guildId: "100000000000000001",
  published: "2026-12-05T00:00:00Z",
  entries: [
    { id: "200000000000000011", name: "Admin", color: 0xe74c3c, assignable: true },
    { id: "200000000000000012", name: "Access", color: 0x2ecc71, assignable: true },
    { id: "200000000000000013", name: "Access", color: 0x2ecc71, assignable: true },
    { id: "200000000000000014", name: "Managed", color: 0, assignable: false },
  ],
}

let channels: GuildList = CHANNELS
let roles = ROLES
let people: Person[] = []

vi.mock("@/lib/world-roles", async (original) => ({
  ...(await original<typeof import("@/lib/world-roles")>()),
  useWorldRoles: () => ({ nordtal: "nordtal", nether: "nordtal_nether", end: "nordtal_the_end" }),
}))

vi.mock("@/lib/queries", () => ({
  useGameData: () => queryResult(game),
  useGuildChannels: () => queryResult(channels),
  useGuildRoles: () => queryResult(roles),
  usePeople: () => queryResult(people),
}))

const ITEM: ConfigReference = { to: "ITEM", optional: false }

const itemOptions = () => within(screen.getByRole("listbox", { name: "Items" })).getAllByRole("option")

function draw(reference: ConfigReference, values: string[], multi: boolean, service = "smp") {
  const onChange = vi.fn<(values: string[]) => void>()
  render(
    <SettingsService value={service}>
      <ReferencePicker
        id="field"
        label="Items"
        reference={reference}
        values={values}
        multi={multi}
        disabled={false}
        typed={<p>typed</p>}
        onChange={onChange}
      />
    </SettingsService>,
  )
  return onChange
}

afterEach(() => {
  cleanup()
  game = GAME
  channels = CHANNELS
  roles = ROLES
  people = []
})

describe("ReferencePicker", () => {
  it("draws each value as a named chip and one nobody lists as a warning, kept", () => {
    draw(ITEM, ["OAK_LOG", "minecraft:gone"], true)

    expect(screen.getByText("Oak Log")).toBeTruthy()
    expect(screen.getByText("minecraft:gone")).toBeTruthy()
    expect(screen.getByRole("button", { name: "Remove minecraft:gone" })).toBeTruthy()
  })

  it("finds an item by its name or its id and adds it", async () => {
    const onChange = draw(ITEM, ["minecraft:oak_log"], true)

    fireEvent.click(screen.getByRole("button", { name: "Add to Items" }))
    const search = await screen.findByRole("searchbox", {
      name: "Search Items",
    })
    fireEvent.change(search, { target: { value: "minecraft:sto" } })
    const list = screen.getByRole("listbox", { name: "Items" })
    expect(
      within(list)
        .getAllByRole("option")
        .map((option) => option.textContent),
    ).toEqual(["Stone"])
    fireEvent.click(within(list).getByRole("option"))

    expect(onChange).toHaveBeenLastCalledWith(["minecraft:oak_log", "minecraft:stone"])
  })

  it("moves through the options with the arrow keys, back to the search, and picks the first match with Enter", async () => {
    const onChange = draw(ITEM, [], false)

    fireEvent.click(document.getElementById("field")!)
    const search = await screen.findByRole("searchbox", { name: "Search Items" })
    fireEvent.keyDown(search, { key: "ArrowDown" })
    expect(document.activeElement).toBe(itemOptions()[0])
    fireEvent.keyDown(itemOptions()[0], { key: "ArrowDown" })
    expect(document.activeElement).toBe(itemOptions()[1])
    fireEvent.keyDown(itemOptions()[1], { key: "ArrowUp" })
    fireEvent.keyDown(itemOptions()[0], { key: "ArrowUp" })
    expect(document.activeElement).toBe(search)

    fireEvent.change(search, { target: { value: "sto" } })
    fireEvent.keyDown(search, { key: "Enter" })
    expect(onChange).toHaveBeenLastCalledWith(["minecraft:stone"])
  })

  it("adds a tag's members, never the tag", async () => {
    const onChange = draw(ITEM, ["minecraft:oak_log"], true)

    fireEvent.click(screen.getByRole("button", { name: "Add to Items" }))
    fireEvent.click(await screen.findByRole("combobox", { name: "Tag" }))
    fireEvent.click(await screen.findByRole("option", { name: "#minecraft:logs" }))
    fireEvent.click(screen.getByRole("button", { name: "2" }))

    expect(onChange).toHaveBeenLastCalledWith(["minecraft:oak_log", "minecraft:spruce_log"])
  })

  it("lists a game value by its name alone, and leaves the tag filter out where it picks one value", async () => {
    draw(ITEM, [], false)

    fireEvent.click(screen.getByRole("button", { name: "none" }))
    const list = await screen.findByRole("listbox", { name: "Items" })
    expect(within(list).queryByText("minecraft:oak_log")).toBeNull()
    expect(within(list).getByText("Oak Log")).toBeTruthy()
    expect(screen.queryByRole("combobox", { name: "Tag" })).toBeNull()
  })

  it("picks one value, and clears an optional one with none", async () => {
    const onChange = draw({ to: "DISCORD_CHANNEL", optional: true }, [], false)

    fireEvent.click(screen.getByRole("button", { name: "none" }))
    fireEvent.click(await screen.findByRole("option", { name: /^admin-log/ }))
    expect(onChange).toHaveBeenLastCalledWith(["11"])

    cleanup()
    const cleared = draw({ to: "DISCORD_CHANNEL", optional: true }, ["11"], false)
    fireEvent.click(screen.getByRole("button", { name: /admin-log/ }))
    fireEvent.click(await screen.findByRole("option", { name: "none" }))
    expect(cleared).toHaveBeenLastCalledWith([])
  })

  it("offers no none for a required value and hides raw Discord snowflake IDs inline", async () => {
    channels = {
      available: true,
      entries: [{ id: "123456789012345678", name: "admin-log", type: 0 }],
    }
    draw({ to: "DISCORD_CHANNEL", optional: false }, ["123456789012345678"], false)

    const trigger = screen.getByRole("button", { name: /admin-log/ })
    expect(trigger.textContent).not.toContain("123456789012345678")
    fireEvent.click(trigger)
    const option = await screen.findByRole("option", { name: /^admin-log/ })
    expect(option.textContent).not.toContain("123456789012345678")
    expect(screen.queryByRole("option", { name: "none" })).toBeNull()
  })

  it("picks a world from those the setting's own server reported, and marks a stored name it did not", async () => {
    const onChange = draw({ to: "WORLD", optional: false }, ["world-gone"], false)

    expect(screen.getByRole("button", { name: /world-gone/ }).querySelector("svg")).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: /world-gone/ }))
    const options = await screen.findAllByRole("option")
    expect(options.map((option) => option.textContent)).toEqual(
      expect.arrayContaining(["world-nordtal", "world-nether"]),
    )
    expect(options.some((option) => option.textContent === "limbo")).toBe(false)
    fireEvent.click(screen.getByRole("option", { name: "world-nether" }))
    expect(onChange).toHaveBeenLastCalledWith(["world-nether"])
  })

  it("types a world while its server has reported none", () => {
    draw({ to: "WORLD", optional: false }, [], false, "limbo")

    expect(screen.getByText("typed")).toBeTruthy()
  })

  it("offers none of the entries its schema leaves out", async () => {
    draw({ ...ITEM, except: ["minecraft:stone"] }, [], true)

    fireEvent.click(screen.getByRole("button", { name: "Add to Items" }))
    const list = await screen.findByRole("listbox", { name: "Items" })
    expect(within(list).queryByText("Stone")).toBeNull()
    expect(within(list).getByText("Oak Log")).toBeTruthy()
  })

  it("draws an entry the game gives no item by a generic icon, not an empty square", async () => {
    game = {
      ...GAME,
      registries: { statistic: [{ id: "minecraft:jump", text: "Jump" }] },
      icons: {
        url: "/icons.png",
        columns: 4,
        slots: { "minecraft:oak_log": 0 },
      },
    }
    draw({ to: "STATISTIC", optional: false }, [], false)

    fireEvent.click(screen.getByRole("button", { name: "none" }))
    const option = within(await screen.findByRole("listbox", { name: "Items" })).getByRole("option", { name: /Jump/ })
    expect(option.querySelector("svg")).toBeTruthy()
  })

  it("draws the generic item icon for an item while the game gives no icons", async () => {
    draw(ITEM, [], false)

    fireEvent.click(screen.getByRole("button", { name: "none" }))
    const option = within(await screen.findByRole("listbox", { name: "Items" })).getByRole("option", { name: /Stone/ })
    expect(option.firstElementChild?.querySelector("svg")).toBeTruthy()
  })

  it("falls back to typing, with the reason, where nothing can be listed", () => {
    channels = {
      available: false,
      reason: words("no bot token in this test"),
      entries: [],
    }
    draw({ to: "DISCORD_CHANNEL", optional: false }, ["42"], false)
    expect(screen.getByText("typed")).toBeTruthy()
    expect(screen.getByText("no bot token in this test")).toBeTruthy()

    cleanup()
    game = undefined
    draw(ITEM, [], true)
    expect(screen.getByText("Game data has not been reported by any server yet.")).toBeTruthy()
  })

  it("keeps manual entry alongside the picker for DISCORD_USER when the roster loads", async () => {
    people = [
      {
        discordId: "214906139328839681",
        memberState: "ACTIVE",
        donor: false,
        admin: false,
        locale: "en",
        localeChosen: false,
        accessStatus: "ACTIVE",
        updated: "2026-12-01T00:00:00Z",
        accessActive: true,
        discordDisplayName: "Ada",
        discordUsername: "ada",
        aura: 0,
        spins: 0,
        online: false,
      },
    ]
    const onChange = draw({ to: "DISCORD_USER", optional: true }, ["999888777666555444"], false)

    expect(screen.getByText("typed")).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: "Search Items" }))
    fireEvent.click(await screen.findByRole("option", { name: /Ada/ }))
    expect(onChange).toHaveBeenLastCalledWith(["214906139328839681"])
  })

  it("asks for a legacy role to be picked again and saves the chosen ID even when names match", async () => {
    const onChange = draw({ to: "DISCORD_ROLE", optional: false }, ["Access"], false)

    expect(screen.getByText("Pick this role again to save its Discord ID.")).toBeTruthy()
    expect(screen.queryByText("typed")).toBeNull()
    fireEvent.click(screen.getByRole("button", { name: "Access" }))
    const search = await screen.findByRole("searchbox", { name: "Search Items" })
    expect(screen.queryByRole("option", { name: /Managed/ })).toBeNull()
    fireEvent.change(search, { target: { value: "200000000000000013" } })
    fireEvent.keyDown(search, { key: "ArrowDown" })
    const access = screen.getByRole("option", { name: /Access.*200000000000000013/ })
    expect(document.activeElement).toBe(access)
    fireEvent.click(access)
    expect(onChange).toHaveBeenLastCalledWith(["200000000000000013"])
  })

  it("keeps a missing role visible and keeps ID fields read-only when roles are unavailable", () => {
    draw({ to: "DISCORD_ROLE", optional: false }, ["200000000000000999"], false)
    expect(screen.getByRole("button", { name: "200000000000000999" })).toBeTruthy()
    expect(screen.getByText("This role is missing from the server.")).toBeTruthy()

    cleanup()
    roles = { available: false, guildId: ROLES.guildId, entries: [] }
    draw({ to: "DISCORD_ROLE", optional: false }, ["200000000000000999"], false)
    expect(screen.getByRole<HTMLButtonElement>("button", { name: "200000000000000999" }).disabled).toBe(true)
  })

  it("still lets a language role be typed or picked by name", async () => {
    const onChange = draw({ to: "DISCORD_ROLE_NAME", optional: true }, [], false)
    expect(screen.getByText("typed")).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: "Search Items" }))
    fireEvent.click(await screen.findByRole("option", { name: "Access" }))
    expect(onChange).toHaveBeenLastCalledWith(["Access"])
  })

  it("shows a Close button on a phone sheet and closes on one Escape press", async () => {
    const previousWidth = window.innerWidth
    window.innerWidth = 390
    window.dispatchEvent(new Event("resize"))
    try {
      draw(ITEM, [], true)
      fireEvent.click(screen.getByRole("button", { name: "Add to Items" }))

      const close = await screen.findByRole("button", { name: "Close" })
      const sheet = close.closest('[data-slot="drawer-content"]')
      expect(sheet?.getAttribute("data-state")).toBe("open")

      fireEvent.keyDown(screen.getByRole("searchbox", { name: "Search Items" }), { key: "Escape" })
      await waitFor(() => expect(sheet?.getAttribute("data-state")).toBe("closed"))
    } finally {
      window.innerWidth = previousWidth
      window.dispatchEvent(new Event("resize"))
    }
  })
})
