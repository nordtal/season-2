import { act, cleanup, fireEvent, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { NpcView } from "@/lib/api"
import { readNpcDraft, setNpcDraft } from "@/lib/npc-drafts"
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
  it("collapses equal EN/DE names to one line, filters by search, and keeps dialogue defaults in the drawer", async () => {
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

  it("opens dialogue defaults and focuses the requested field when the URL changes", async () => {
    const fetched = backend({})
    vi.stubGlobal("fetch", (url: string, init?: RequestInit) => {
      if (url === "/api/npcs") return Promise.resolve(Response.json([]))
      if (url === "/api/setting-groups/network/npc-dialogue") {
        return Promise.resolve(
          Response.json({
            service: "network",
            name: "npc-dialogue",
            live: true,
            readable: true,
            writable: true,
            revision: "rev-1",
            values: {},
            overriddenPaths: [],
            environment: [],
            environmentOverrides: {},
          }),
        )
      }
      return fetched(url, init)
    })
    const { router } = draw(<NpcsPage />)

    expect(await screen.findByRole("button", { name: "Dialogue defaults" })).toBeTruthy()
    act(() => router.history.push("/?tab=defaults&field=network%2Fnpc-dialogue%3Atyping-speed"))

    expect(await screen.findByRole("dialog", { name: "Dialogue defaults" })).toBeTruthy()
    const field = await screen.findByLabelText("Typing speed (characters per second)")
    await waitFor(() => expect(document.activeElement).toBe(field))
  })

  it("duplicates an NPC as an unpublished draft with cleared position and opens it", async () => {
    const draftId = "00000000-0000-4000-8000-000000000099"
    const uuidSpy = vi.spyOn(crypto, "randomUUID").mockReturnValue(draftId)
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
      return fetched(url, init)
    })

    try {
      draw(<NpcsPage />)

      const trigger = await screen.findByRole("button", { name: "Actions for Warden Runa" })
      fireEvent.pointerDown(trigger)
      fireEvent.click(trigger)
      const duplicate = await screen.findByRole("menuitem", { name: "Duplicate" })
      fireEvent.click(duplicate)

      await waitFor(() => {
        const draft = readNpcDraft(draftId)
        expect(draft?.base).toBe(0)
        expect(draft?.npc.name.en).toBe("Warden Runa (Copy)")
        expect(draft?.npc.place.world).toBe("")
      })
      expect(calls.some((call) => call.method === "POST")).toBe(false)
    } finally {
      setNpcDraft(draftId, undefined)
      uuidSpy.mockRestore()
    }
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
