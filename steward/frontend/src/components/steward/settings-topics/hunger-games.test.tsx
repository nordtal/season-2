import { fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { HungerGamesSettings } from "@/components/steward/settings-topics/hunger-games"
import { backend, changesOf, draw, resetTopics, savebar } from "@/components/steward/settings-topics/topic-fixtures"

afterEach(resetTopics)

const north = { label: "north", x: 0, y: 64, z: -150 }
const east = { label: "east", x: 150, y: 64, z: 0 }
const south = { label: "south", x: 0, y: 64, z: 150 }
const west = { label: "west", x: -150, y: 64, z: 0 }
const spawn = { label: "spawn", x: 0, y: 64, z: 0 }
const early = { "delay-minutes": 0, items: ["minecraft:bread"] }
const late = { "delay-minutes": 60, items: ["minecraft:iron_sword"] }

describe("the Hunger Games topic", { timeout: 15_000 }, () => {
  it("saves a round setting and a distance to their own groups in one save", async () => {
    const puts = backend()
    draw(<HungerGamesSettings title="Hunger Games" />)

    fireEvent.change(await screen.findByLabelText("Countdown"), { target: { value: "90" } })
    fireEvent.change(screen.getByLabelText("View distance"), { target: { value: "8" } })
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "hunger-games/config")).toEqual({ "countdown-seconds": 90 })
    expect(changesOf(puts, "hunger-games/distances")).toEqual({ "view-distance": 8 })
  })

  it("shows a restart badge for Loot points and Refill tiers even when the lists are empty", async () => {
    backend({ held: { "hunger-games/config": { "loot-points": [], "refill-tiers": [] } } })
    draw(<HungerGamesSettings title="Hunger Games" />)

    for (const name of ["Loot points", "Refill tiers"]) {
      const heading = await screen.findByRole("heading", { name })
      const section = heading.closest("section")
      if (!section) throw new Error(`Missing section for ${name}`)
      expect(within(section).getByText("Applies after a restart")).toBeTruthy()
    }
  })

  it("replaces a loot point and offers no sixth", async () => {
    const puts = backend({ held: { "hunger-games/config": { "loot-points": [spawn, north, east, south, west] } } })
    draw(<HungerGamesSettings title="Hunger Games" />)

    await screen.findByRole("button", { name: "Remove north" })
    expect(screen.getAllByRole("button", { name: "Add" })[0]).toHaveProperty("disabled", true)
    fireEvent.click(screen.getByRole("button", { name: "Remove north" }))
    fireEvent.click(screen.getAllByRole("button", { name: "Add" })[0] ?? document.body)
    const label = await waitFor(() => {
      const found = document.getElementById("hunger-games/config:loot-points.4.label")
      if (found === null) throw new Error("the new loot point has no label field")
      return found
    })
    fireEvent.change(label, { target: { value: "ruin" } })
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "hunger-games/config")).toEqual({
      "loot-points": [spawn, east, south, west, { label: "ruin", x: 0, y: 64, z: 0 }],
    })
  })

  it("removes a refill tier and keeps the others in order", async () => {
    const puts = backend({ held: { "hunger-games/config": { "refill-tiers": [early, late] } } })
    draw(<HungerGamesSettings title="Hunger Games" />)

    fireEvent.click(await screen.findByRole("button", { name: "Remove Tier 1" }))
    expect(screen.queryByRole("button", { name: "Remove Tier 2" })).toBeNull()
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "hunger-games/config")).toEqual({ "refill-tiers": [late] })
  })
})
