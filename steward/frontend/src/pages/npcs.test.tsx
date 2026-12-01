import { cleanup, fireEvent, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { NpcView } from "@/lib/api"
import { NpcsPage } from "@/pages/npcs"
import { backend, draw } from "@/pages/access.fixtures"

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

const NPCS: NpcView[] = [
  {
    version: 3,
    npc: {
      id: "00000000-0000-0000-0000-000000000001",
      name: { en: "Warden Runa", de: "Warden Runa" },
      place: { world: "world", x: 10, y: 64, z: -20, yaw: 90 },
      pose: "STAND",
      pitch: 1,
      equipment: {},
      dialogue: {
        start: "step-1",
        steps: [{ id: "step-1", x: 24, y: 24, pages: [{ en: "Welcome.", de: "Hello." }], answers: [] }],
      },
      skinModel: "CLASSIC",
      plate: { colour: "BLUE" },
    },
  },
  {
    version: 1,
    npc: {
      id: "00000000-0000-0000-0000-000000000002",
      name: { en: "Merchant", de: "Trader" },
      place: { world: "world_nether", x: 5, y: 40, z: 12, yaw: 0 },
      pose: "STAND",
      pitch: 1,
      equipment: {},
      dialogue: {
        start: "step-1",
        steps: [
          { id: "step-1", x: 24, y: 24, pages: [{ en: "Trade?", de: "Deal?" }], answers: [] },
          { id: "step-2", x: 24, y: 120, pages: [{ en: "Farewell.", de: "Bye." }], answers: [] },
        ],
      },
      skinModel: "SLIM",
      plate: { colour: "AMBER" },
    },
  },
]

describe("NpcsPage", () => {
  it("collapses equal EN/DE names to one line, filters by search, and hides dialogue defaults behind its tab", async () => {
    const fetched = backend({})
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      if (url === "/api/npcs") {
        return new Response(JSON.stringify(NPCS), {
          status: 200,
          headers: { "content-type": "application/json" },
        })
      }
      return fetched(url, init)
    })

    draw(<NpcsPage />)

    expect(await screen.findAllByText("Warden Runa")).toHaveLength(1)
    expect(screen.getByText("Merchant")).toBeTruthy()
    expect(screen.getByText("Trader")).toBeTruthy()
    expect(screen.queryByText("Dialogue settings for every NPC")).toBeNull()

    const search = screen.getByRole<HTMLInputElement>("searchbox", { name: "Search NPCs" })
    fireEvent.change(search, { target: { value: "nether" } })
    expect(screen.queryByText("Warden Runa")).toBeNull()
    expect(screen.getByText("Merchant")).toBeTruthy()
  })

  it("duplicates an NPC through POST /api/npcs/{id}/duplicate", async () => {
    const fetched = backend({})
    const calls: { url: string; method: string }[] = []
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      calls.push({ url, method: init?.method ?? "GET" })
      if (url === "/api/npcs") {
        return new Response(JSON.stringify(NPCS), {
          status: 200,
          headers: { "content-type": "application/json" },
        })
      }
      if (url === "/api/npcs/00000000-0000-0000-0000-000000000001/duplicate" && init?.method === "POST") {
        return new Response(
          JSON.stringify({
            version: 1,
            npc: {
              ...NPCS[0].npc,
              id: "00000000-0000-0000-0000-000000000003",
              name: { en: "Warden Runa (Copy)", de: "Warden Runa (Kopie)" },
            },
          }),
          { status: 201, headers: { "content-type": "application/json" } },
        )
      }
      return fetched(url, init)
    })

    draw(<NpcsPage />)

    const trigger = await screen.findByRole("button", { name: "Actions for Warden Runa" })
    fireEvent.pointerDown(trigger)
    fireEvent.click(trigger)
    const duplicate = await screen.findByRole("menuitem", { name: "Duplicate" })
    fireEvent.click(duplicate)

    await waitFor(() =>
      expect(calls).toContainEqual({
        url: "/api/npcs/00000000-0000-0000-0000-000000000001/duplicate",
        method: "POST",
      }),
    )
  })

  it("moves DOM focus with keyboard row selection so Enter opens the highlighted NPC", async () => {
    const fetched = backend({})
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      if (url === "/api/npcs") {
        return new Response(JSON.stringify(NPCS), {
          status: 200,
          headers: { "content-type": "application/json" },
        })
      }
      return fetched(url, init)
    })

    draw(<NpcsPage />)

    const firstLink = await screen.findByRole("link", { name: "Merchant" })
    const secondLink = screen.getByRole("link", { name: "Warden Runa" })
    firstLink.focus()
    fireEvent.focus(firstLink)
    expect(document.activeElement).toBe(firstLink)

    fireEvent.keyDown(firstLink, { key: "j" })
    expect(document.activeElement).toBe(secondLink)
    expect(secondLink.closest("tr")?.hasAttribute("data-selected")).toBe(true)
  })

  it("hides empty Position cells on phone cards and keeps Versions single-line on desktop", async () => {
    const fetched = backend({})
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      if (url === "/api/npcs") {
        return new Response(
          JSON.stringify([
            ...NPCS,
            {
              version: 1,
              npc: {
                ...NPCS[0].npc,
                id: "00000000-0000-0000-0000-000000000004",
                name: { en: "Unplaced NPC", de: "Unplaced NPC" },
                place: { world: "", x: 0, y: 0, z: 0, yaw: 0 },
              },
            },
          ]),
          { status: 200, headers: { "content-type": "application/json" } },
        )
      }
      return fetched(url, init)
    })

    draw(<NpcsPage />)

    const unplacedLink = await screen.findByRole("link", { name: "Unplaced NPC" })
    const row = unplacedLink.closest("tr")!
    const placeCell = row.querySelector('td[data-label="Position"]')
    expect(placeCell?.getAttribute("data-phone")).toBe("off")
    const versionsCell = row.querySelector('td[data-label="Versions"]')
    expect(versionsCell?.getAttribute("data-phone")).toBe("wide")
    expect(versionsCell?.querySelector("span")?.className).toContain("@rows:flex-nowrap")
  })
})
