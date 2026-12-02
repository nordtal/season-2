import { cleanup, fireEvent, screen, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { PersonPage } from "@/pages/person"
import { backend, draw } from "@/pages/access.fixtures"

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

const ALLY = "214906139328839681"
const BOB = "300000000000000002"

const storedState = (mode: string) => ({
  server: "smp",
  mode,
  status: "STORED",
  level: 7,
  progress: 0.5,
  saved: "2026-10-20T09:00:00Z",
  editable: mode === "SURVIVAL",
  stacks: [],
})

const ALLYS_PAYMENT = {
  id: "p1",
  reference: "AB12CD",
  discordId: ALLY,
  days: 30,
  amountCents: 500,
  donationCents: 0,
  status: "OPEN",
  created: "2026-09-01T00:00:00Z",
  expires: "2026-09-20T00:00:00Z",
}

const ALLYS_PERIOD = {
  id: "g1",
  discordId: ALLY,
  source: "ADMIN",
  created: "2026-09-01T00:00:00Z",
  validFrom: "2026-09-01T00:00:00Z",
  validUntil: "2027-01-01T00:00:00Z",
}

const ALLYS_ENTRY = {
  id: "j1",
  occurred: "2026-09-18T09:00:00Z",
  action: "GRANT_ACCESS",
  actor: { kind: "PERSON", person: "500000000000000000" },
  subject: ALLY,
  line: {
    key: "journal.grant-access",
    args: { days: { kind: "number", value: 30 }, until: { kind: "instant", value: "2026-10-18T09:00:00Z" } },
  },
}

function allysBackend() {
  return backend({
    personPayments: (discordId) => (discordId === ALLY ? [ALLYS_PAYMENT] : []),
    grants: (discordId) => (discordId === ALLY ? [ALLYS_PERIOD] : []),
    journal: () => [ALLYS_ENTRY],
  })
}

function openTab(name: RegExp) {
  const tab = screen.getByRole("tab", { name })
  fireEvent.mouseDown(tab)
  fireEvent.click(tab)
}

describe("PersonPage - one person on an address of their own", () => {
  it("fetches /api/people/{id} directly without downloading the full roster", async () => {
    const fetch = allysBackend()
    vi.stubGlobal("fetch", fetch)
    draw(<PersonPage />, `/users/${ALLY}`)

    expect(await screen.findByRole("heading", { level: 1, name: "Ally" })).toBeTruthy()
    expect(screen.getByRole("link", { name: "Back to users" }).getAttribute("href")).toBe("/users")
    expect(await screen.findByText("AliceMC")).toBeTruthy()
    expect(screen.getByRole("button", { name: "Copy Discord ID" }).textContent).toContain(ALLY)
    expect(screen.getByText("Language")).toBeTruthy()
    expect(screen.getByText("English")).toBeTruthy()
    expect(screen.getByText("Region")).toBeTruthy()
    expect(screen.getByText("us-east")).toBeTruthy()
    expect(screen.getByText("Time zone")).toBeTruthy()
    expect(screen.getByText("America/New_York")).toBeTruthy()

    const asked = fetch.mock.calls.map(([url]) => url)
    expect(asked).toContain(`/api/people/${ALLY}`)
    expect(asked.some((url) => url === "/api/people" || url.startsWith("/api/people?"))).toBe(false)
  })

  it("says a person chose no country, and that times show in the network's zone", async () => {
    vi.stubGlobal("fetch", backend())
    draw(<PersonPage />, `/users/${BOB}`)

    expect(await screen.findByText("Not chosen")).toBeTruthy()
    expect(screen.getByText("The network's zone")).toBeTruthy()
  })

  it("keeps Grant access in the header, rare/destructive actions in overflow, and inline edit buttons on stats", async () => {
    vi.stubGlobal("fetch", allysBackend())
    draw(<PersonPage />, `/users/${ALLY}`)

    await screen.findByRole("heading", { level: 1, name: "Ally" })
    expect(screen.getByRole("button", { name: "Grant access" })).toBeTruthy()
    expect(screen.queryByRole("button", { name: "Revoke access" })).toBeNull()

    fireEvent.click(screen.getByRole("button", { name: "Edit aura" }))
    expect(await screen.findByText("Set aura")).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: "Cancel" }))

    const trigger = screen.getByRole("button", { name: "Actions for Ally" })
    fireEvent.pointerDown(trigger)
    fireEvent.click(trigger)
    const menu = await screen.findByRole("menu")
    fireEvent.click(within(menu).getByRole("menuitem", { name: "Revoke access" }))
    expect(await screen.findByText("Revoke access?")).toBeTruthy()
  })

  it("switches cleanly between Periods, Payments and Journal tabs", async () => {
    const fetch = allysBackend()
    vi.stubGlobal("fetch", fetch)
    draw(<PersonPage />, `/users/${ALLY}`)

    expect(await screen.findByText("By hand")).toBeTruthy()
    expect(screen.getByText("running")).toBeTruthy()

    openTab(/^payments$/i)
    expect(await screen.findByText("AB12CD")).toBeTruthy()

    openTab(/^journal$/i)
    expect((await screen.findAllByText("Access granted")).length).toBeGreaterThan(0)
    const asked = fetch.mock.calls.map(([url]) => url)
    expect(asked).toContain(`/api/people/${ALLY}/payments`)
    expect(asked).not.toContain("/api/payments")
    expect(asked.some((url) => url.startsWith("/api/journal") && url.includes(`q=${ALLY}`))).toBe(true)
  })

  it("says nobody has this id on 404 rather than drawing an empty person", async () => {
    vi.stubGlobal("fetch", backend())
    draw(<PersonPage />, "/users/999999999999999999")

    expect(await screen.findByText("No user with this ID")).toBeTruthy()
    expect(screen.queryByText("Periods")).toBeNull()
  })

  it("renders paymentReference in the Periods Request column and falls back to truncated UUID when absent", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        grants: () => [
          {
            ...ALLYS_PERIOD,
            id: "g-ref",
            source: "PAYMENT",
            paymentRequestId: "17e019df-1111-2222-3333-444444444444",
            paymentReference: "NT-8001",
          },
          {
            ...ALLYS_PERIOD,
            id: "g-fallback",
            source: "PAYMENT",
            paymentRequestId: "99aabbcc-1111-2222-3333-444444444444",
          },
        ],
      }),
    )
    draw(<PersonPage />, `/users/${ALLY}`)

    expect(await screen.findByText("NT-8001")).toBeTruthy()
    expect(screen.getByText("99aabbcc…")).toBeTruthy()
  })

  it("shows item metadata in a detail popover before removing a stack and supports on-demand refresh", async () => {
    const removed: unknown[] = []
    const refreshed: string[] = []
    vi.stubGlobal(
      "fetch",
      backend({
        inventories: () => ({
          linked: true,
          online: "smp",
          states: [
            {
              server: "smp",
              mode: "SURVIVAL",
              status: "STORED",
              level: 7,
              progress: 0.5,
              saved: "2026-10-20T09:00:00Z",
              editable: true,
              stacks: [
                {
                  container: "ENDER_CHEST",
                  slot: 3,
                  item: "minecraft:netherite_sword",
                  amount: 1,
                  displayName: "Frostbite",
                  enchantments: [{ id: "minecraft:sharpness", level: 5 }],
                  lore: ["Arena Champion"],
                  damage: 420,
                  maxDamage: 2031,
                  contentsCount: undefined,
                },
              ],
            },
          ],
        }),
        refreshInventories: (id) => refreshed.push(id),
        removeStack: (_url, body) => removed.push(body),
      }),
    )
    draw(<PersonPage />, `/users/${ALLY}`)

    await screen.findByRole("heading", { level: 1, name: "Ally" })
    openTab(/^inventories$/i)

    expect(await screen.findByText("stored")).toBeTruthy()
    expect(screen.getByText("Level 7")).toBeTruthy()

    fireEvent.click(screen.getByRole("button", { name: "Refresh from server" }))
    await vi.waitFor(() => expect(refreshed).toEqual([ALLY]))

    fireEvent.click(screen.getByRole("button", { name: "1 × Frostbite" }))
    const popover = await screen.findByRole("dialog")
    expect(within(popover).getByText("Frostbite")).toBeTruthy()
    expect(within(popover).getByText("minecraft:netherite_sword")).toBeTruthy()
    expect(within(popover).getByText("minecraft:sharpness V")).toBeTruthy()
    expect(within(popover).getByText("Arena Champion")).toBeTruthy()
    expect(within(popover).getByText("Durability 1,611 / 2,031")).toBeTruthy()

    fireEvent.click(within(popover).getByRole("button", { name: "Remove stack" }))
    const confirm = await screen.findByRole("alertdialog")
    expect(within(confirm).getByText("Remove 1 × Frostbite?")).toBeTruthy()
    expect(within(confirm).getByText("This permanently deletes the stack from the SMP inventory.")).toBeTruthy()
    fireEvent.click(within(confirm).getByRole("button", { name: "Remove stack" }))

    await vi.waitFor(() =>
      expect(removed).toEqual([
        {
          server: "smp",
          mode: "SURVIVAL",
          container: "ENDER_CHEST",
          slot: 3,
          item: "minecraft:netherite_sword",
          amount: 1,
        },
      ]),
    )
  })

  it("opens a Survival ender chest in the game when editable, and a Creative one not at all", async () => {
    const opened: unknown[] = []
    vi.stubGlobal(
      "fetch",
      backend({
        inventories: () => ({
          linked: true,
          operatorLinked: true,
          states: [storedState("SURVIVAL"), storedState("CREATIVE")],
        }),
        openInventory: (body) => opened.push(body),
      }),
    )
    draw(<PersonPage />, `/users/${ALLY}`)

    await screen.findByRole("heading", { level: 1, name: "Ally" })
    openTab(/^inventories$/i)

    const playerBtn = await screen.findByRole("button", { name: "Edit player inventory in game" })
    const enderBtn = await screen.findByRole("button", { name: "Edit ender chest in game" })
    expect(playerBtn).toBeTruthy()
    fireEvent.click(enderBtn)

    await vi.waitFor(() => expect(opened).toEqual([{ server: "smp", container: "ENDER_CHEST" }]))
    fireEvent.mouseDown(screen.getByRole("tab", { name: /Creative/ }))
    await vi.waitFor(() => expect(screen.queryByRole("button", { name: /Edit .* in game/ })).toBeNull())
  })

  it("defaults offline inventories to the most recently saved server and renders fallback glyphs when sprites are missing", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        inventories: () => ({
          linked: true,
          states: [
            {
              server: "limbo",
              mode: "SURVIVAL",
              status: "STORED",
              level: 1,
              progress: 0,
              saved: "2026-10-10T09:00:00Z",
              editable: false,
              stacks: [],
            },
            {
              server: "smp",
              mode: "SURVIVAL",
              status: "HELD",
              level: 12,
              progress: 0.4,
              saved: "2026-10-20T09:00:00Z",
              editable: true,
              stacks: [
                {
                  container: "INVENTORY",
                  slot: 0,
                  item: "minecraft:netherite_sword",
                  amount: 1,
                  enchantments: [],
                  lore: [],
                },
              ],
            },
          ],
        }),
      }),
    )
    draw(<PersonPage />, `/users/${ALLY}?tab=inventories`)

    expect(await screen.findByText("Level 12")).toBeTruthy()
    expect(screen.getByText("held by SMP")).toBeTruthy()
    expect(screen.getByText("NS")).toBeTruthy()

    const detailsToggle = screen.getByRole("button", { name: "Details" })
    expect(detailsToggle.getAttribute("aria-expanded")).toBe("false")

    expect(document.getElementById("person-stats-grid")?.hidden).toBe(true)
    fireEvent.click(detailsToggle)
    expect(document.getElementById("person-stats-grid")?.hidden).toBe(false)
    fireEvent.click(detailsToggle)

    const item = screen.getByRole("button", { name: /minecraft:netherite_sword/i })
    const filter = screen.getByRole("searchbox", { name: "Filter items" })
    fireEvent.change(filter, { target: { value: "DIAMOND" } })
    expect(item.className).toContain("opacity-35")
    fireEvent.change(filter, { target: { value: "netherite sword" } })
    expect(item.className).toContain("border-primary")

    fireEvent.click(screen.getByRole("button", { name: /minecraft:netherite_sword/i }))
    const matches = await screen.findAllByText("minecraft:netherite_sword")
    const itemId = matches.find((element) => element.className.includes("font-mono"))
    expect(itemId?.className).toContain("break-all")
    expect(itemId?.className).not.toContain("truncate")
  })
})
