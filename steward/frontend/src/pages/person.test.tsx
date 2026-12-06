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
    expect(screen.getByRole("button", { name: "Copy Discord ID" })).toBeTruthy()
    expect(screen.getByText("Chosen in Discord")).toBeTruthy()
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
    const timeZoneCard = screen.getByText("Time zone").parentElement
    expect(timeZoneCard).toBeTruthy()
    expect(within(timeZoneCard!).getByText("Default")).toBeTruthy()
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

  it("inspects item metadata without changing it and confirms a stored removal", async () => {
    const removed: unknown[] = []
    const frostbite = {
      container: "ENDER_CHEST",
      slot: 3,
      fingerprint: "test-fingerprint",
      item: "minecraft:netherite_sword",
      amount: 1,
      displayName: "Frostbite",
      enchantments: [{ id: "minecraft:sharpness", level: 5 }],
      lore: ["Arena Champion"],
      damage: 420,
      maxDamage: 2031,
      contentsCount: undefined,
    }
    vi.stubGlobal(
      "fetch",
      backend({
        inventories: () => ({
          linked: true,
          binding: "test-binding",
          states: [
            {
              server: "smp",
              mode: "SURVIVAL",
              status: "STORED",
              level: 7,
              progress: 0.5,
              saved: "2026-10-20T09:00:00Z",
              editable: true,
              revision: "test-revision",
              stacks: [frostbite],
            },
          ],
        }),
        removeStack: (_url, body) => {
          removed.push(body)
          return {
            entry: "11111111-2222-4333-8444-555555555555",
            server: "smp",
            mode: "SURVIVAL",
            stack: frostbite,
            settled: "2026-10-25T00:00:00Z",
          }
        },
      }),
    )
    draw(<PersonPage />, `/users/${ALLY}`)

    await screen.findByRole("heading", { level: 1, name: "Ally" })
    openTab(/^inventories$/i)

    expect(await screen.findByText(/Last saved/)).toBeTruthy()
    expect(screen.queryByRole("button", { name: "Refresh from server" })).toBeNull()

    fireEvent.click(screen.getByRole("button", { name: "Frostbite, 1, Ender chest, slot 3" }))
    const popover = await screen.findByRole("dialog")
    expect(within(popover).getByText("Frostbite")).toBeTruthy()
    expect(within(popover).getByText("minecraft:netherite_sword")).toBeTruthy()
    expect(within(popover).getByText("Sharpness V")).toBeTruthy()
    expect(within(popover).getByText("Arena Champion")).toBeTruthy()
    expect(within(popover).getByText("Durability 1,611 / 2,031")).toBeTruthy()

    expect(removed).toEqual([])
    fireEvent.click(within(popover).getByRole("button", { name: "Remove stack" }))
    const confirm = await screen.findByRole("alertdialog")
    expect(within(confirm).getByText("Remove 1 × Frostbite?")).toBeTruthy()
    expect(within(confirm).getByText(/The stack leaves the stored Survival state on SMP\./)).toBeTruthy()
    fireEvent.click(within(confirm).getByRole("button", { name: "Remove stack" }))

    await vi.waitFor(() =>
      expect(removed).toEqual([
        {
          server: "smp",
          mode: "SURVIVAL",
          container: "ENDER_CHEST",
          slot: 3,
          operation: expect.any(String),
          binding: "test-binding",
          revision: "test-revision",
          fingerprint: "test-fingerprint",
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

    expect(await screen.findByText(/Last saved/)).toBeTruthy()
    expect(screen.getByText("SMP")).toBeTruthy()
    expect(document.querySelector('[data-icon-fallback="minecraft:netherite_sword"] svg')).toBeTruthy()

    expect(screen.getByText("Language")).toBeTruthy()

    const item = screen.getByRole("button", { name: /Netherite sword/i })
    const filter = screen.getByRole("searchbox", { name: "Filter items" })
    fireEvent.change(filter, { target: { value: "DIAMOND" } })
    expect(item.className).toContain("opacity-60")
    fireEvent.change(filter, { target: { value: "netherite sword" } })
    expect(item.className).toContain("border-primary")

    fireEvent.click(screen.getByRole("button", { name: /Netherite sword/i }))
    const matches = await screen.findAllByText("minecraft:netherite_sword")
    const itemId = matches.find((element) => element.className.includes("font-mono"))
    expect(itemId?.className).toContain("break-all")
    expect(itemId?.className).not.toContain("truncate")
  })

  it("shows observed custom-namespace and nested container stacks without warning and protects keyboard focus from pointer hover", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        inventories: () => ({
          linked: true,
          states: [
            {
              server: "smp",
              mode: "SURVIVAL",
              status: "HELD",
              level: 10,
              progress: 0.2,
              saved: "2026-10-20T09:00:00Z",
              editable: false,
              stacks: [
                {
                  container: "INVENTORY",
                  slot: 0,
                  item: "nordtal:relic_box",
                  amount: 1,
                  enchantments: [],
                  lore: [],
                  contentsCount: 1,
                  contents: [
                    {
                      item: "nordtal:star_shard",
                      amount: 3,
                      displayName: "Starlight",
                    },
                  ],
                },
                {
                  container: "INVENTORY",
                  slot: 1,
                  item: "minecraft:stone",
                  amount: 64,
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

    const firstSlot = await screen.findByRole("button", { name: /Relic box/i })
    const secondSlot = screen.getByRole("button", { name: /Stone/i })

    firstSlot.focus()
    expect(document.activeElement).toBe(firstSlot)
    fireEvent.pointerEnter(secondSlot)
    fireEvent.pointerMove(secondSlot)
    expect(document.activeElement).toBe(firstSlot)

    fireEvent.click(firstSlot)
    const dialog = await screen.findByRole("dialog")
    expect(within(dialog).getByText("nordtal:relic_box")).toBeTruthy()
    expect(within(dialog).getByText("Starlight", { exact: false })).toBeTruthy()
    expect(within(dialog).getByText("nordtal:star_shard")).toBeTruthy()
    expect(dialog.querySelector(".text-warning")).toBeNull()
  })

  it("scopes inventory enchantment names to the selected server and falls back to friendly labels when text is absent", async () => {
    const baseFetch = backend({
      inventories: () => ({
        linked: true,
        states: [
          {
            server: "hunger-games",
            mode: "SURVIVAL",
            status: "HELD",
            level: 3,
            progress: 0,
            saved: "2026-10-20T09:00:00Z",
            editable: false,
            stacks: [
              {
                container: "INVENTORY",
                slot: 0,
                item: "minecraft:diamond_sword",
                amount: 1,
                enchantments: [
                  { id: "nordtal:soul_bind", level: 1 },
                  { id: "nordtal:smp_only_blade", level: 2 },
                ],
                lore: [],
              },
            ],
          },
        ],
      }),
    })
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      if (new URL(url, "http://localhost").pathname === "/api/game-data") {
        return new Response(
          JSON.stringify({
            version: "26.2",
            datapacks: ["vanilla"],
            registries: {
              item: [{ id: "minecraft:diamond_sword", text: "Diamond Sword" }],
              enchantment: [{ id: "nordtal:soul_bind" }, { id: "nordtal:smp_only_blade", text: "SMP Exclusive Name" }],
            },
            tags: {},
            worlds: {},
            servers: {
              smp: {
                version: "26.2",
                datapacks: ["vanilla"],
                registries: {
                  enchantment: [{ id: "nordtal:smp_only_blade", text: "SMP Exclusive Name" }],
                },
                tags: {},
                completeRegistries: ["enchantment"],
              },
              "hunger-games": {
                version: "26.2",
                datapacks: ["vanilla"],
                registries: {
                  item: [{ id: "minecraft:diamond_sword", text: "Diamond Sword" }],
                  enchantment: [{ id: "nordtal:soul_bind" }],
                },
                tags: {},
                completeRegistries: ["item", "enchantment"],
              },
            },
          }),
          { status: 200, headers: { "Content-Type": "application/json" } },
        )
      }
      return baseFetch(url, init)
    })
    draw(<PersonPage />, `/users/${ALLY}?tab=inventories`)

    const slot = await screen.findByRole("button", { name: /Diamond Sword/i })
    fireEvent.click(slot)
    const dialog = await screen.findByRole("dialog")
    expect(within(dialog).getByText("Soul bind I")).toBeTruthy()
    expect(within(dialog).queryByText("nordtal:soul_bind I")).toBeNull()
    expect(within(dialog).getByText("SMP only blade II")).toBeTruthy()
    expect(within(dialog).queryByText("SMP Exclusive Name II")).toBeNull()
  })
})
