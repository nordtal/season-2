import { fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { areaSeedFingerprint, writeSeedRecord } from "@/components/steward/game-groups/border-editor"
import { iconSideLabels, mergeCapturedExceptions, SpawnSettings } from "@/components/steward/settings-topics/spawn"
import {
  backend,
  changesOf,
  draw,
  OPEN,
  resetTopics,
  savebar,
} from "@/components/steward/settings-topics/topic-fixtures"

afterEach(resetTopics)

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

  it("shows one world's protected areas and takes the game's draft for it, keeping the other world's in slot order", async () => {
    const harbor = { name: "Harbor", corners, bottom: 50, top: 80 }
    writeSeedRecord({
      draftId: "draft-spawn-1",
      purpose: "smp/spawn/protected-areas",
      mode: "edit",
      world: "nordtal",
      seedFingerprint: areaSeedFingerprint([{ name: "Gate", corners, bottom: 60, top: 90 }]),
      slots: [0],
    })
    const puts = backend({
      held: { "smp/spawn": { "protected-areas": [gate, fort], "nordtal-spawn": spot } },
      draft: {
        status: "ok",
        draftId: "draft-spawn-1",
        purpose: "smp/spawn/protected-areas",
        mode: "edit",
        world: "nordtal",
        revision: 2,
        shapes: [harbor],
      },
    })
    draw(<SpawnSettings title="Spawn" />)

    expect(await screen.findByRole("button", { name: /^Gate(?! door)/ })).toBeTruthy()
    expect(screen.queryByRole("button", { name: /^Fort/ })).toBeNull()

    await screen.findByText(OPEN)
    // Seeded area inspector fields (name, world, min-y, max-y) are locked while edit draft is open.
    expect(document.getElementById("smp/spawn:protected-areas.0.name")).toHaveProperty("disabled", true)
    expect(document.getElementById("smp/spawn:protected-areas.0.min-y")).toHaveProperty("disabled", true)
    expect(document.getElementById("smp/spawn:protected-areas.0.max-y")).toHaveProperty("disabled", true)

    fireEvent.click(
      within(screen.getByText(OPEN).closest("section") ?? document.body).getByRole("button", {
        name: "Apply to draft",
      }),
    )
    await waitFor(() => expect(screen.queryByText(OPEN)).toBeNull())
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "smp/spawn")).toEqual({
      "protected-areas": [{ name: "Harbor", world: "nordtal", "min-y": 50, "max-y": 80, corners }, fort],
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

  it("offers a closed trapdoor's icon sides as top and bottom", async () => {
    backend({ held: { "smp/spawn-exceptions": { entries: [hatch] } } })
    draw(<SpawnSettings title="Spawn" />)

    fireEvent.keyDown(await screen.findByRole("combobox", { name: "Icon side" }), { key: "Enter" })
    expect(screen.getAllByRole("option").map((option) => option.textContent)).toEqual(["Both", "Top", "Bottom", "None"])
  })

  it("keeps probe highlights out of the draft until Apply to draft merges captured exceptions", async () => {
    backend({
      held: { "smp/spawn-exceptions": { entries: [door, hatch] } },
      exceptionDraft: [
        { world: "nordtal", x: 1, y: 64, z: 1, kind: "DOOR", facing: "EAST", defaultOpen: false },
        { world: "nordtal", x: 9, y: 64, z: 9, kind: "TRAPDOOR", facing: "NORTH", defaultOpen: true },
      ],
    })
    draw(<SpawnSettings title="Spawn" />)

    expect(await screen.findByText("Right-click wood or copper doors and trapdoors inside spawn.")).toBeTruthy()
    // Probe must not overwrite the page draft before Apply to draft.
    expect(screen.queryByRole("option", { name: /9, 64, 9/ })).toBeNull()
    expect(screen.getByRole("option", { name: /Hatch/ })).toBeTruthy()

    fireEvent.click(screen.getByRole("button", { name: "Apply to draft" }))
    await waitFor(() => expect(screen.getByRole("option", { name: /9, 64, 9/ })).toBeTruthy())
    expect(screen.getByRole("option", { name: /Gate door/ })).toBeTruthy()
    expect(screen.queryByRole("option", { name: /Hatch/ })).toBeNull()
  })

  it("blocks starting spawn exception capture while protected areas have unsaved changes", async () => {
    backend({
      held: {
        "smp/spawn": { "protected-areas": [gate], "nordtal-spawn": spot },
        "smp/spawn-exceptions": { entries: [door] },
      },
    })
    draw(<SpawnSettings title="Spawn" />)

    fireEvent.click(await screen.findByRole("button", { name: /^Gate(?! door)/ }))
    const nameInput = await waitFor(() => {
      const input = document.getElementById("smp/spawn:protected-areas.0.name")
      if (!input) throw new Error("missing protected area name input")
      return input
    })
    fireEvent.change(nameInput, { target: { value: "Gate edited" } })

    expect(screen.getByRole("button", { name: "Select in the game" })).toHaveProperty("disabled", true)
    expect(screen.getByText("Save the protected areas first.")).toBeTruthy()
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

  it("distinguishes pending reload vs failed reload on not-applied and reuses opId on pending CLOSE retry", async () => {
    const closeOpIds: string[] = []
    let closeFailures = 1
    let openStatus = "not-applied"
    let seq = 1
    const runs = new Map<string, Record<string, unknown>>()
    const askRun = (payload: Record<string, unknown>) => {
      const id = `smp:${seq++}`
      runs.set(id, { id, ...payload })
      return new Response(JSON.stringify({ id, status: "PENDING" }), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      })
    }

    backend({ held: { "smp/spawn-exceptions": { entries: [door] } } })
    const origFetch = globalThis.fetch
    globalThis.fetch = async (input, init) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url
      const body = typeof init?.body === "string" ? JSON.parse(init.body) : undefined
      if (url === "/api/setting-groups/smp/spawn") {
        const res = await origFetch(input, init)
        const doc = await res.json()
        return new Response(JSON.stringify({ ...doc, problem: "reload failed" }), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        })
      }
      if (url === "/api/smp/spawn-exceptions-editor") {
        return askRun({
          status: "DONE",
          answer:
            openStatus === "not-applied"
              ? { status: "not-applied" }
              : { status: "ok", draftId: "exc-1", revision: 1, entries: [door] },
        })
      }
      if (url === "/api/smp/spawn-exceptions-draft") {
        if (body?.step === "READ") {
          return askRun({
            status: "DONE",
            answer:
              openStatus === "not-applied"
                ? { status: "none" }
                : {
                    status: "ok",
                    draftId: "exc-1",
                    revision: 2,
                    entries: [
                      { world: "nordtal", x: 1, y: 64, z: 1, kind: "DOOR", facing: "NORTH", defaultOpen: false },
                      { world: "nordtal", x: 9, y: 64, z: 9, kind: "TRAPDOOR", facing: "NORTH", defaultOpen: true },
                    ],
                  },
          })
        }
        if (body?.step === "CLOSE") {
          if (typeof body.opId === "string") closeOpIds.push(body.opId)
          if (closeFailures > 0) {
            closeFailures--
            return askRun({ status: "EXPIRED" })
          }
          return askRun({ status: "DONE", answer: { status: "closed", draftId: "exc-1" } })
        }
      }
      if (url.startsWith("/api/commands/")) {
        const stored = runs.get(url.slice("/api/commands/".length))
        if (stored) {
          return new Response(JSON.stringify(stored), {
            status: 200,
            headers: { "Content-Type": "application/json" },
          })
        }
      }
      return origFetch(input, init)
    }

    draw(<SpawnSettings title="Spawn" />)
    fireEvent.click(await screen.findByRole("button", { name: "Select in the game" }))
    expect(
      await screen.findByText("SMP did not apply the saved protected areas. Check the Spawn save message."),
    ).toBeTruthy()

    // Start capture now succeeds; Apply merges once, CLOSE expires -> pendingClose retries with exact same opId.
    openStatus = "ok"
    fireEvent.click(screen.getByRole("button", { name: "Retry" }))
    expect(await screen.findByText("Right-click wood or copper doors and trapdoors inside spawn.")).toBeTruthy()

    fireEvent.click(screen.getByRole("button", { name: "Apply to draft" }))
    expect(await screen.findByText("Game draft still open. Changes were copied to Steward’s draft.")).toBeTruthy()
    expect(screen.getByRole("option", { name: /9, 64, 9/ })).toBeTruthy()
    expect(closeOpIds).toHaveLength(1)

    fireEvent.click(screen.getByRole("button", { name: "Close game draft" }))
    await waitFor(() => expect(closeOpIds).toHaveLength(2))
    expect(closeOpIds[1]).toBe(closeOpIds[0])
    await waitFor(() => expect(screen.queryByRole("button", { name: "Close game draft" })).toBeNull())
  })

  it("names icon sides by the direction they face in the block's default state", () => {
    expect(iconSideLabels("TRAPDOOR", "NORTH", "CLOSED")).toEqual({ front: "Top", back: "Bottom" })
    expect(iconSideLabels("TRAPDOOR", "EAST", "OPEN")).toEqual({ front: "East", back: "West" })
    expect(iconSideLabels("DOOR", "NORTH", "CLOSED")).toEqual({ front: "North", back: "South" })
    expect(iconSideLabels("DOOR", "NORTH", "OPEN")).toEqual({ front: "East", back: "West" })
  })

  it("selects the protected area and corner named by a focus jump across worlds", async () => {
    const areaCorners = [
      { x: 0, z: 0 },
      { x: 20, z: 0 },
      { x: 20, z: 20 },
    ]
    backend({
      held: {
        "smp/spawn": {
          "protected-areas": [
            { name: "Hub", world: "nordtal", "min-y": 0, "max-y": 100, corners: areaCorners },
            { name: "Portal", world: "nordtal_nether", "min-y": 30, "max-y": 80, corners: areaCorners },
          ],
        },
      },
    })
    draw(<SpawnSettings title="Spawn" focus="smp/spawn:protected-areas.1.corners.2.z" />)

    const cornerZ = await screen.findByLabelText<HTMLInputElement>("Corner 3 Z")
    expect(cornerZ.value).toBe("20")
    await waitFor(() => expect(document.activeElement).toBe(cornerZ))
    expect(screen.getByLabelText<HTMLInputElement>("Name").value).toBe("Portal")
  })

  it("validates < 3 corners on unselected areas in other worlds and clears the error once removed", async () => {
    backend({
      held: {
        "smp/spawn": {
          "protected-areas": [gate, { name: "EmptyFort", world: "nether", "min-y": 30, "max-y": 70, corners: [] }],
          "nordtal-spawn": spot,
        },
      },
    })
    draw(<SpawnSettings title="Spawn" />)

    await waitFor(() => expect(within(savebar()).getByText("At least 3 corners are required.")).toBeTruthy())

    fireEvent.click(screen.getByRole("radio", { name: "nether" }))
    fireEvent.click(await screen.findByRole("button", { name: "Remove EmptyFort" }))
    await waitFor(() => expect(within(savebar()).queryByText("At least 3 corners are required.")).toBeNull())
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", false)
  })
})
