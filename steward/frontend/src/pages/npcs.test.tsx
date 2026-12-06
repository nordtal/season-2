import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { NpcView } from "@/lib/api"
import { readNpcDraft, setNpcDraft } from "@/lib/npc-drafts"
import { NpcEditor } from "@/components/steward/npc/editor"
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
    const field = await screen.findByLabelText("Typing speed")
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

function openCharacter() {
  const { npc, version } = NPCS[0]
  const edited = { ...npc, pitch: 1.2, equipment: { HAND: { item: "minecraft:iron_sword", data: "AAAA" } } }
  setNpcDraft(npc.id, { npc: edited, base: version })
  const fetched = backend({})
  const publish = vi.fn<(body: string) => void>()
  vi.stubGlobal("fetch", (url: string, init?: RequestInit) => {
    if (url === `/api/npcs/${npc.id}`) {
      if (init?.method === "PUT") {
        publish(typeof init.body === "string" ? init.body : "")
        return Promise.resolve(Response.json({ npc: edited, version: version + 1 }))
      }
      return Promise.resolve(Response.json({ npc, version }))
    }
    if (url === "/api/game-data") {
      return Promise.resolve(
        Response.json({
          version: "26.2",
          tags: {},
          registries: {
            item: [
              { id: "minecraft:iron_sword", text: "Iron Sword" },
              { id: "minecraft:stone", text: "Stone" },
            ],
          },
          worlds: { smp: ["world"] },
        }),
      )
    }
    if (url === "/api/npc-menus" || url === "/api/npc-text/measure") return Promise.resolve(Response.json([]))
    return fetched(url, init)
  })

  draw(<NpcEditor id={npc.id} />)
  return { npc, publish }
}

describe("the Character tab", () => {
  afterEach(() => setNpcDraft(NPCS[0].npc.id, undefined))

  it("applies the place from the location dialog only while every coordinate is a number, and publishes it", async () => {
    const { publish } = openCharacter()
    fireEvent.mouseDown(await screen.findByRole("tab", { name: "Character" }), { button: 0 })
    fireEvent.click(await screen.findByRole("button", { name: "Edit Position" }))
    const dialog = await screen.findByRole("dialog")
    const apply = within(dialog).getByRole<HTMLButtonElement>("button", { name: "Apply" })
    for (const label of ["X", "Y", "Z", "Yaw"]) {
      const coord = within(dialog).getByRole("textbox", { name: label })
      fireEvent.change(coord, { target: { value: "oops" } })
      expect(coord.getAttribute("aria-invalid")).toBe("true")
      expect(apply.disabled).toBe(true)
      fireEvent.change(coord, { target: { value: "12.5" } })
    }
    expect(apply.disabled).toBe(false)
    fireEvent.click(apply)
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull())

    fireEvent.click(screen.getByRole("button", { name: "Publish" }))
    const ask = await screen.findByRole("alertdialog", { name: /^Publish / })
    expect(within(ask).getByText("Position")).toBeDefined()
    fireEvent.click(within(ask).getByRole("button", { name: "Publish" }))
    await waitFor(() => expect(publish).toHaveBeenCalledWith(expect.stringContaining('"x":12.5')))
  })

  it("applies the place dialog on Ctrl+S without opening Publish", async () => {
    const { npc, publish } = openCharacter()
    fireEvent.mouseDown(await screen.findByRole("tab", { name: "Character" }), { button: 0 })
    fireEvent.click(await screen.findByRole("button", { name: "Edit Position" }))
    const dialog = await screen.findByRole("dialog")
    const x = within(dialog).getByRole("textbox", { name: "X" })
    fireEvent.change(x, { target: { value: "42" } })
    fireEvent.keyDown(x, { key: "s", ctrlKey: true })

    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull())
    expect(screen.queryByRole("alertdialog")).toBeNull()
    expect(publish).not.toHaveBeenCalled()
    expect(readNpcDraft(npc.id)?.npc.place.x).toBe(42)
  })

  it("preserves captured stack data when its item is picked again", async () => {
    const { npc } = openCharacter()
    fireEvent.mouseDown(await screen.findByRole("tab", { name: "Character" }), { button: 0 })
    const picker = await screen.findByRole("button", { name: "Iron Sword" })
    fireEvent.click(picker)
    const firstList = await screen.findByRole("list", { name: "Main hand" })
    fireEvent.click(within(firstList).getByRole("button", { name: /^Iron Sword$/ }))
    expect(readNpcDraft(npc.id)?.npc.equipment.HAND).toEqual({ item: "minecraft:iron_sword", data: "AAAA" })
    fireEvent.click(picker)
    const secondList = await screen.findByRole("list", { name: "Main hand" })
    fireEvent.click(within(secondList).getByRole("button", { name: /^Stone$/ }))
    expect(readNpcDraft(npc.id)?.npc.equipment.HAND).toEqual({ item: "minecraft:stone", data: "" })
  })
})

function serve(npcs: NpcView[] = NPCS) {
  const fetched = backend({})
  const asked: string[] = []
  vi.stubGlobal("fetch", (url: string, init?: RequestInit) => {
    asked.push(url)
    const found = npcs.find((view) => url === `/api/npcs/${view.npc.id}`)
    if (found) return Promise.resolve(Response.json(found))
    if (url === "/api/npcs") return Promise.resolve(Response.json(npcs))
    if (url === "/api/npc-menus" || url === "/api/npc-text/measure") return Promise.resolve(Response.json([]))
    return fetched(url, init)
  })
  return asked
}

describe("the NPC editor", () => {
  it.each(["character", "settings"])("opens the Character tab from ?tab=%s", async (tab) => {
    serve()
    const { router } = draw(<NpcEditor id={NPCS[0].npc.id} />, `/?tab=${tab}`)
    const character = await screen.findByRole("tab", { name: "Character" })
    expect(character.getAttribute("aria-selected")).toBe("true")
    await waitFor(() => expect(router.state.location.search).toEqual({ tab: "character" }))
  })

  it("never asks the server for a copy that only lives in this browser", async () => {
    const asked = serve()
    const id = "00000000-0000-4000-8000-000000000077"
    setNpcDraft(id, { npc: { ...NPCS[0].npc, id, name: { en: "Copy", de: "Kopie" } }, base: 0 })
    try {
      draw(<NpcEditor id={id} />)
      expect(await screen.findByRole("heading", { name: "Copy" })).toBeTruthy()
      expect(asked).not.toContain(`/api/npcs/${id}`)
      expect(screen.queryByText("This NPC no longer exists.")).toBeNull()
    } finally {
      setNpcDraft(id, undefined)
    }
  })

  it("reads the live NPC after a copy that was never published meets one another tab published", async () => {
    const id = "00000000-0000-4000-8000-000000000078"
    const copy = { ...NPCS[0].npc, id, name: { en: "Copy", de: "Kopie" } }
    const fetched = backend({})
    const versions: number[] = []
    let live = false
    vi.stubGlobal("fetch", (url: string, init?: RequestInit) => {
      if (url === `/api/npcs/${id}`) {
        if (init?.method === "PUT") {
          const version = Number(/"version":(\d+)\}$/.exec(typeof init.body === "string" ? init.body : "")?.[1])
          versions.push(version)
          if (version === 0) {
            live = true
            return Promise.resolve(Response.json({ message: "Copy changed.", code: "NPC_CHANGED" }, { status: 409 }))
          }
          return Promise.resolve(Response.json({ npc: copy, version: 3 }))
        }
        if (!live) return Promise.resolve(Response.json({ message: "No NPC." }, { status: 404 }))
        return Promise.resolve(Response.json({ npc: { ...copy, pitch: 2 }, version: 2 }))
      }
      if (url === "/api/npcs") return Promise.resolve(Response.json([]))
      if (url === "/api/npc-menus" || url === "/api/npc-text/measure") return Promise.resolve(Response.json([]))
      return fetched(url, init)
    })
    setNpcDraft(id, { npc: copy, base: 0 })
    try {
      draw(<NpcEditor id={id} />)
      fireEvent.click(await screen.findByRole("button", { name: "Publish" }))
      const ask = await screen.findByRole("alertdialog", { name: /^Publish / })
      fireEvent.click(within(ask).getByRole("button", { name: "Publish" }))

      const overwrite = await screen.findByRole<HTMLButtonElement>("button", { name: "Publish over version 2" })
      await waitFor(() => expect(overwrite.disabled).toBe(false))
      expect(readNpcDraft(id)?.npc.name.en).toBe("Copy")
      fireEvent.click(overwrite)
      await waitFor(() => expect(versions).toEqual([0, 2]))
    } finally {
      setNpcDraft(id, undefined)
    }
  })

  it("puts Play dialogue beside Play on me", async () => {
    serve()
    draw(<NpcEditor id={NPCS[0].npc.id} />)
    const follow = await screen.findByRole("button", { name: "Play dialogue" })
    expect(follow.nextElementSibling?.textContent).toBe("Play on me")
  })

  it("flags an NPC that has no German name in the list", async () => {
    const unnamed = { ...NPCS[1], npc: { ...NPCS[1].npc, name: { en: "Merchant", de: "" } } }
    serve([NPCS[0], unnamed])
    draw(<NpcsPage />)
    const link = await screen.findByRole("link", { name: "Merchant" })
    expect(within(link.closest("tr")!).getByText("No German name")).toBeTruthy()
    expect(
      within(screen.getByRole("link", { name: "Warden Runa" }).closest("tr")!).queryByText("No German name"),
    ).toBeNull()
  })
})
