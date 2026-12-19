import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { ConfigReference, GameData, GuildList, GuildRoleList, Person } from "@/lib/api"
import { queryResult, words } from "@/lib/query-fixtures"
import {
  ReferenceMarks,
  ReferencePicker,
  ReferenceValues,
  SettingsService,
  SettingsVersion,
} from "@/components/steward/reference-picker"

const GAME: GameData = {
  version: "26.2",
  datapacks: [],
  registries: {
    item: [
      { id: "minecraft:oak_log", text: "Oak Log" },
      { id: "minecraft:spruce_log", text: "Spruce Log" },
      { id: "minecraft:stone", text: "Stone" },
      { id: "nordtal:relic_blade", text: "Relic Blade" },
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
let personIdentityPending = false
let personSearchPending = false
let personSearchFetching = false
const personSearchQueries: string[] = []

vi.mock("@/lib/world-roles", async (original) => ({
  ...(await original<typeof import("@/lib/world-roles")>()),
  useWorldRoles: () => ({ nordtal: "nordtal", nether: "nordtal_nether", end: "nordtal_the_end" }),
}))

vi.mock("@/lib/queries", () => ({
  useGameData: () => queryResult(game),
  useGuildChannels: () => queryResult(channels),
  useGuildRoles: () => queryResult(roles),
  usePersonIdentity: (_kind: string, id: string | undefined) =>
    personIdentityPending
      ? { ...queryResult(undefined), isPending: true }
      : queryResult(people.find((person) => person.discordId === id) ?? null),
  usePersonSearch: (q: string, enabled = true) => {
    if (enabled) personSearchQueries.push(q)
    if (personSearchPending) return { ...queryResult(undefined), isPending: true, isFetching: true }
    const needle = q.trim().toLowerCase()
    const hits =
      needle === ""
        ? people
        : people.filter((person) =>
            [person.discordId, person.discordDisplayName, person.discordUsername, person.mcName]
              .filter(Boolean)
              .some((value) => value!.toLowerCase().includes(needle)),
          )
    return { ...queryResult(hits), isFetching: personSearchFetching }
  },
}))

const ITEM: ConfigReference = { to: "ITEM", optional: false }

const itemButtons = () => [
  ...screen.getByRole("list", { name: "Items" }).querySelectorAll<HTMLButtonElement>("button[data-picker-select]"),
]

function draw(reference: ConfigReference, values: string[], multi: boolean, service = "smp", face?: React.ReactNode) {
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
        face={face}
        typed={<p>typed</p>}
        onChange={onChange}
      />
    </SettingsService>,
  )
  return onChange
}

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  game = GAME
  channels = CHANNELS
  roles = ROLES
  people = []
  personIdentityPending = false
  personSearchPending = false
  personSearchFetching = false
  personSearchQueries.length = 0
})

describe("ReferencePicker", () => {
  it("draws each value as a chip with sibling Details and Remove controls and marks unknown entries", async () => {
    draw(ITEM, ["OAK_LOG", "minecraft:gone"], true)

    const detailsOak = screen.getByRole("button", { name: "Details for Oak Log" })
    const removeOak = screen.getByRole("button", { name: "Remove Oak Log" })
    expect(detailsOak.parentElement).toBe(removeOak.parentElement)
    expect(screen.getByText("Oak Log")).toBeTruthy()
    expect(screen.getByText("minecraft:gone")).toBeTruthy()
    expect(screen.getByRole("button", { name: "Remove minecraft:gone" })).toBeTruthy()

    fireEvent.click(screen.getByRole("button", { name: "Details for minecraft:gone" }))
    const popover = await screen.findByRole("dialog", { name: "Details for minecraft:gone" })
    expect(within(popover).getByText("minecraft:gone is not in this server’s item catalogue.")).toBeTruthy()
  })

  it("finds an item by its name or its id and adds it from the ordered game picker list", async () => {
    const onChange = draw(ITEM, ["minecraft:oak_log"], true)

    fireEvent.click(screen.getByRole("button", { name: "Add to Items" }))
    const search = await screen.findByRole("searchbox", { name: "Search Items" })
    fireEvent.change(search, { target: { value: "minecraft:sto" } })
    const list = screen.getByRole("list", { name: "Items" })
    const selects = [...list.querySelectorAll<HTMLButtonElement>("button[data-picker-select]")]
    expect(selects.map((button) => button.textContent)).toEqual(["Stone"])
    fireEvent.click(selects[0])

    expect(onChange).toHaveBeenLastCalledWith(["minecraft:oak_log", "minecraft:stone"])
  })

  it("browses game rows with roving tab order, opens Details without choosing, and returns focus on Escape", async () => {
    const onChange = draw(ITEM, [], false)

    const trigger = document.getElementById("field")!
    fireEvent.click(trigger)
    const search = await screen.findByRole("searchbox", { name: "Search Items" })
    fireEvent.keyDown(search, { key: "ArrowDown" })
    expect(document.activeElement).toBe(itemButtons()[0])
    expect(itemButtons()[0]?.tabIndex).toBe(0)
    expect(itemButtons()[1]?.tabIndex).toBe(-1)

    fireEvent.keyDown(itemButtons()[0], { key: "ArrowDown" })
    expect(document.activeElement).toBe(itemButtons()[1])
    expect(itemButtons()[0]?.tabIndex).toBe(-1)
    expect(itemButtons()[1]?.tabIndex).toBe(0)
    const secondDetails = screen.getByRole("button", { name: "Details for Relic Blade" })
    expect(secondDetails.tabIndex).toBe(0)

    // Opening Details keeps the row and query; Enter inside Details never selects the item.
    fireEvent.click(secondDetails)
    const detailsDialog = await screen.findByRole("dialog", { name: "Details for Relic Blade" })
    expect(within(detailsDialog).getByText("nordtal:relic_blade")).toBeTruthy()
    fireEvent.keyDown(detailsDialog, { key: "Enter" })
    expect(onChange).not.toHaveBeenCalled()

    // Escape closes Details only and returns focus to the same Details button.
    fireEvent.keyDown(detailsDialog, { key: "Escape" })
    await waitFor(() => expect(screen.queryByRole("dialog", { name: "Details for Relic Blade" })).toBeNull())
    expect(screen.getByRole("searchbox", { name: "Search Items" })).toBeTruthy()
    await waitFor(() => expect(document.activeElement).toBe(secondDetails))

    // ArrowUp back to search and Enter selects the first match, returning focus to trigger.
    fireEvent.keyDown(itemButtons()[1], { key: "ArrowUp" })
    fireEvent.keyDown(itemButtons()[0], { key: "ArrowUp" })
    expect(document.activeElement).toBe(search)

    fireEvent.change(search, { target: { value: "sto" } })
    fireEvent.keyDown(search, { key: "Enter" })
    expect(onChange).toHaveBeenLastCalledWith(["minecraft:stone"])
    await waitFor(() => expect(document.activeElement).toBe(trigger))
  })

  it("adds a tag's members, never the tag", async () => {
    const onChange = draw(ITEM, ["minecraft:oak_log"], true)

    fireEvent.click(screen.getByRole("button", { name: "Add to Items" }))
    fireEvent.click(await screen.findByRole("combobox", { name: "Tag" }))
    fireEvent.click(await screen.findByRole("option", { name: "#minecraft:logs" }))
    fireEvent.click(screen.getByRole("button", { name: "2" }))

    expect(onChange).toHaveBeenLastCalledWith(["minecraft:oak_log", "minecraft:spruce_log"])
  })

  it("lists a game value by its name with non-vanilla badge and hides tag filter for single values", async () => {
    draw(ITEM, [], false)

    fireEvent.click(screen.getByRole("button", { name: "Choose Items" }))
    const list = await screen.findByRole("list", { name: "Items" })
    expect(within(list).queryByText("minecraft:oak_log")).toBeNull()
    expect(within(list).getByText("Oak Log")).toBeTruthy()
    expect(within(list).getByText("nordtal")).toBeTruthy()
    expect(screen.queryByRole("combobox", { name: "Tag" })).toBeNull()
  })

  it("keeps the single-value caret outside custom faces and returns focus on clear and Escape", async () => {
    const onChange = draw({ to: "ITEM", optional: true }, ["minecraft:oak_log"], false)
    const trigger = document.getElementById("field")!
    expect(trigger.querySelectorAll("svg").length).toBeGreaterThanOrEqual(1)

    fireEvent.click(trigger)
    fireEvent.click(await screen.findByRole("button", { name: "Clear selection" }))
    expect(onChange).toHaveBeenLastCalledWith([])
    await waitFor(() => expect(document.activeElement).toBe(trigger))

    cleanup()
    draw(ITEM, [], false, "smp", <span>Custom face</span>)
    const customTrigger = document.getElementById("field")!
    expect(customTrigger.querySelector("svg")).toBeNull()
  })

  it("picks one non-game value, and clears an optional one with none", async () => {
    const onChange = draw({ to: "DISCORD_CHANNEL", optional: true }, [], false)

    fireEvent.click(screen.getByRole("button", { name: "Choose Items" }))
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
    const list = await screen.findByRole("list", { name: "Items" })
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

    fireEvent.click(screen.getByRole("button", { name: "Choose Items" }))
    const button = within(await screen.findByRole("list", { name: "Items" })).getByRole("button", { name: /^Jump$/ })
    expect(button.querySelector("svg")).toBeTruthy()
  })

  it("draws the generic item icon for an item while the game gives no icons", async () => {
    draw(ITEM, [], false)

    fireEvent.click(screen.getByRole("button", { name: "Choose Items" }))
    const button = within(await screen.findByRole("list", { name: "Items" })).getByRole("button", { name: /^Stone$/ })
    expect(button.firstElementChild?.querySelector("svg")).toBeTruthy()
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

  it("toggles and deselects DISCORD_USER entries in a multi picker without duplicating", async () => {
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
      {
        discordId: "214906139328839682",
        memberState: "ACTIVE",
        donor: false,
        admin: false,
        locale: "en",
        localeChosen: false,
        accessStatus: "ACTIVE",
        updated: "2026-12-01T00:00:00Z",
        accessActive: true,
        discordDisplayName: "Ben",
        discordUsername: "ben",
        aura: 0,
        spins: 0,
        online: false,
      },
    ]
    const onChange = draw({ to: "DISCORD_USER", optional: true }, ["214906139328839681"], true)

    expect(screen.getByText("Ada")).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: "Add to Items" }))
    fireEvent.click(await screen.findByRole("option", { name: /Ada/ }))
    expect(onChange).toHaveBeenLastCalledWith([])

    fireEvent.click(screen.getByRole("option", { name: /Ben/ }))
    expect(onChange).toHaveBeenLastCalledWith(["214906139328839681", "214906139328839682"])
  })

  it("debounces DISCORD_USER search and clears stale query when emptied and retyped", async () => {
    vi.useFakeTimers()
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
      {
        discordId: "214906139328839682",
        memberState: "ACTIVE",
        donor: false,
        admin: false,
        locale: "en",
        localeChosen: false,
        accessStatus: "ACTIVE",
        updated: "2026-12-01T00:00:00Z",
        accessActive: true,
        discordDisplayName: "Ben",
        discordUsername: "ben",
        aura: 0,
        spins: 0,
        online: false,
      },
    ]
    const onChange = draw({ to: "DISCORD_USER", optional: true }, [], false)

    fireEvent.click(screen.getByRole("button", { name: "Search Items" }))
    const search = screen.getByRole("searchbox", { name: "Search Items" })
    fireEvent.change(search, { target: { value: "Ada" } })
    // Pressing Enter before debounce settles must not pick a stale unfiltered option.
    fireEvent.keyDown(search, { key: "Enter" })
    expect(onChange).not.toHaveBeenCalled()

    await act(async () => {
      await vi.advanceTimersByTimeAsync(200)
    })
    expect(personSearchQueries).toContain("Ada")

    // Clearing then typing a new query must not query with the stale "Ada" term.
    personSearchQueries.length = 0
    fireEvent.change(search, { target: { value: "" } })
    fireEvent.change(search, { target: { value: "Ben" } })
    expect(personSearchQueries).not.toContain("Ada")

    await act(async () => {
      await vi.advanceTimersByTimeAsync(200)
    })
    expect(personSearchQueries).toContain("Ben")
    fireEvent.keyDown(search, { key: "Enter" })
    expect(onChange).toHaveBeenLastCalledWith(["214906139328839682"])
  })

  it("blocks stale DISCORD_USER options until the debounced search settles", async () => {
    vi.useFakeTimers()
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
      {
        discordId: "214906139328839682",
        memberState: "ACTIVE",
        donor: false,
        admin: false,
        locale: "en",
        localeChosen: false,
        accessStatus: "ACTIVE",
        updated: "2026-12-01T00:00:00Z",
        accessActive: true,
        discordDisplayName: "Ben",
        discordUsername: "ben",
        aura: 0,
        spins: 0,
        online: false,
      },
    ]
    const onChange = draw({ to: "DISCORD_USER", optional: true }, [], false)

    fireEvent.click(screen.getByRole("button", { name: "Search Items" }))
    expect(screen.getByRole("option", { name: /Ada/ })).toBeTruthy()

    const search = screen.getByRole("searchbox", { name: "Search Items" })
    search.focus()
    fireEvent.change(search, { target: { value: "Ben" } })

    // Before debounce settles, ArrowDown and click must not focus or pick the stale Ada option.
    fireEvent.keyDown(search, { key: "ArrowDown" })
    const staleAda = screen.queryByRole("option", { name: /Ada/ })
    if (staleAda) fireEvent.click(staleAda)
    expect(document.activeElement).toBe(search)
    expect(onChange).not.toHaveBeenCalled()

    // While the settled query is still fetching previous placeholder data, options stay blocked.
    personSearchFetching = true
    await act(async () => {
      await vi.advanceTimersByTimeAsync(200)
    })
    fireEvent.keyDown(search, { key: "ArrowDown" })
    expect(screen.queryByRole("option", { name: /Ben/ })).toBeNull()
    expect(onChange).not.toHaveBeenCalled()

    // Once the query finishes fetching, current results become focusable and selectable.
    personSearchFetching = false
    fireEvent.change(search, { target: { value: "Ben " } })
    fireEvent.keyDown(search, { key: "ArrowDown" })
    const ben = screen.getByRole("option", { name: /Ben/ })
    expect(document.activeElement).toBe(ben)
    fireEvent.click(ben)
    expect(onChange).toHaveBeenLastCalledWith(["214906139328839682"])
  })

  it("renders skeletons while DISCORD_USER identities load and marks unknown ids once settled", () => {
    const ref: ConfigReference = { to: "DISCORD_USER", optional: true }
    personIdentityPending = true
    const valuesView = render(<ReferenceValues reference={ref} values={["214906139328839681"]} />)
    expect(valuesView.container.querySelector(".text-warning")).toBeNull()
    expect(valuesView.container.textContent).not.toContain("214906139328839681")
    valuesView.unmount()

    const marksView = render(<ReferenceMarks reference={ref} values={["214906139328839681"]} named />)
    expect(marksView.container.querySelector(".text-warning")).toBeNull()
    expect(marksView.container.textContent).not.toContain("214906139328839681")
    marksView.unmount()

    personIdentityPending = false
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
    const settledValues = render(
      <ReferenceValues reference={ref} values={["214906139328839681", "999999999999999999"]} />,
    )
    expect(settledValues.getByText("Ada")).toBeTruthy()
    expect(settledValues.getByText("999999999999999999")).toBeTruthy()
    settledValues.unmount()

    const settledMarks = render(
      <ReferenceMarks reference={ref} values={["214906139328839681", "999999999999999999"]} named />,
    )
    expect(settledMarks.getByText("Ada")).toBeTruthy()
    expect(settledMarks.getByText("999999999999999999")).toBeTruthy()
    expect(settledMarks.container.querySelector(".text-warning")).not.toBeNull()
    settledMarks.unmount()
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

  it("clears open details state when the matching row is filtered out so keyboard navigation stays responsive", async () => {
    const onChange = draw(ITEM, [], false)

    fireEvent.click(document.getElementById("field")!)
    const search = await screen.findByRole("searchbox", { name: "Search Items" })
    fireEvent.click(screen.getByRole("button", { name: "Details for Relic Blade" }))
    await screen.findByRole("dialog", { name: "Details for Relic Blade" })

    // Filter out Relic Blade while its Details popover is open.
    fireEvent.change(search, { target: { value: "sto" } })
    await waitFor(() => expect(screen.queryByRole("dialog", { name: "Details for Relic Blade" })).toBeNull())

    // Arrow navigation and Enter selection must not be wedged by stale detailId.
    fireEvent.keyDown(search, { key: "ArrowDown" })
    expect(document.activeElement).toBe(itemButtons()[0])
    fireEvent.keyDown(itemButtons()[0], { key: "ArrowUp" })
    expect(document.activeElement).toBe(search)
    fireEvent.keyDown(search, { key: "Enter" })
    expect(onChange).toHaveBeenLastCalledWith(["minecraft:stone"])
  })

  it("suppresses confirmed-unknown warnings when SettingsVersion differs from the server catalogue version", () => {
    game = {
      ...GAME,
      servers: {
        smp: {
          version: "26.2",
          datapacks: ["vanilla"],
          registries: { item: [{ id: "minecraft:oak_log", text: "Oak Log" }] },
          tags: {},
          completeRegistries: ["item"],
        },
      },
    }
    render(
      <SettingsVersion value="26.3">
        <SettingsService value="smp">
          <ReferencePicker
            id="field"
            label="Items"
            reference={ITEM}
            values={["custom:future_item"]}
            multi={false}
            disabled={false}
            typed={<p>typed</p>}
            onChange={() => {}}
          />
        </SettingsService>
      </SettingsVersion>,
    )

    expect(screen.getByText("Future item")).toBeTruthy()
    expect(document.querySelector(".text-warning")).toBeNull()
  })
})
