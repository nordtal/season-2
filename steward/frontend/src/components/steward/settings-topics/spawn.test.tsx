import { fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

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

  it("shows one world's protected areas and takes the game's draft for it, keeping the other world's", async () => {
    const harbor = { name: "Harbor", corners, bottom: 50, top: 80 }
    const puts = backend({
      held: { "smp/spawn": { "protected-areas": [gate, fort], "nordtal-spawn": spot } },
      draft: { world: "nordtal", shapes: [harbor] },
    })
    draw(<SpawnSettings title="Spawn" />)

    expect(await screen.findByRole("button", { name: /^Gate(?! door)/ })).toBeTruthy()
    expect(screen.queryByRole("button", { name: /^Fort/ })).toBeNull()

    await screen.findByText(OPEN)
    fireEvent.click(
      within(screen.getByText(OPEN).closest("section") ?? document.body).getByRole("button", { name: "Save" }),
    )
    await waitFor(() => expect(screen.queryByText(OPEN)).toBeNull())
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "smp/spawn")).toEqual({
      "protected-areas": [fort, { name: "Harbor", world: "nordtal", "min-y": 50, "max-y": 80, corners }],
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

  it("merges an open capture in the game into the draft and keeps labels, timers and icon sides", async () => {
    backend({
      held: { "smp/spawn-exceptions": { entries: [door, hatch] } },
      exceptionDraft: [
        { world: "nordtal", x: 1, y: 64, z: 1, kind: "DOOR", facing: "EAST", defaultOpen: false },
        { world: "nordtal", x: 9, y: 64, z: 9, kind: "TRAPDOOR", facing: "NORTH", defaultOpen: true },
      ],
    })
    draw(<SpawnSettings title="Spawn" />)

    expect(await screen.findByText("Right-click wood or copper doors and trapdoors inside spawn.")).toBeTruthy()
    await waitFor(() => expect(screen.getByText("9, 64, 9")).toBeTruthy())
    expect(screen.getByRole("option", { name: /Gate door/ })).toBeTruthy()
    expect(screen.queryByRole("option", { name: /Hatch/ })).toBeNull()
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

  it("names icon sides by the direction they face in the block's default state", () => {
    expect(iconSideLabels("TRAPDOOR", "NORTH", "CLOSED")).toEqual({ front: "Top", back: "Bottom" })
    expect(iconSideLabels("TRAPDOOR", "EAST", "OPEN")).toEqual({ front: "East", back: "West" })
    expect(iconSideLabels("DOOR", "NORTH", "CLOSED")).toEqual({ front: "North", back: "South" })
    expect(iconSideLabels("DOOR", "NORTH", "OPEN")).toEqual({ front: "East", back: "West" })
  })
})
