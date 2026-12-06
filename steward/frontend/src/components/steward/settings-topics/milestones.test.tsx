import { fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { MilestonesSettings } from "@/components/steward/settings-topics/milestones"
import { backend, changesOf, draw, resetTopics, savebar } from "@/components/steward/settings-topics/topic-fixtures"
import type { GameData } from "@/lib/api"

afterEach(resetTopics)

/** A hand-in objective of the milestone track. */
const objective = (key: string, aura: number, spins: number) => ({
  key,
  type: "HAND_IN",
  target: 4,
  "aura-budget": aura,
  "spin-budget": spins,
  items: ["minecraft:iron_ingot"],
  statistic: "",
  subjects: [],
  advancement: "",
  "reward-item": [],
})
describe("the Milestones topic", { timeout: 15_000 }, () => {
  const track = {
    milestones: [
      {
        key: "iron",
        unlocks: "NOTHING",
        "border-regions": [],
        "admin-unlocked": false,
        objectives: [objective("ingots", 5, 1)],
      },
      {
        key: "nether",
        unlocks: "NETHER",
        "border-regions": [],
        "admin-unlocked": false,
        objectives: [objective("portal", 3, 2)],
      },
    ],
  }

  it("moves a milestone down and saves the season's new order", async () => {
    const puts = backend({ held: { "smp/milestones": track } })
    draw(<MilestonesSettings title="Milestones" />)

    fireEvent.click(await screen.findByRole("button", { name: "Move iron down" }))
    expect(screen.getByRole("button", { name: "Move iron up" })).toHaveProperty("disabled", false)
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "smp/milestones")).toEqual({ milestones: [track.milestones[1], track.milestones[0]] })
  })

  it("asks before it removes a milestone and keeps it when the admin cancels", async () => {
    backend({ held: { "smp/milestones": track } })
    draw(<MilestonesSettings title="Milestones" />)

    fireEvent.click(await screen.findByRole("button", { name: "Remove iron" }))
    const ask = await screen.findByRole("alertdialog", { name: "Remove iron?" })
    fireEvent.click(within(ask).getByRole("button", { name: "Cancel" }))
    await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull())
    expect(screen.queryByText("1 changed")).toBeNull()

    fireEvent.click(screen.getByRole("button", { name: "Remove iron" }))
    fireEvent.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Remove it" }))
    await waitFor(() => expect(screen.getByText("1 changed")).toBeTruthy())
    expect(screen.queryByRole("button", { name: "Move iron down" })).toBeNull()
  })

  it("keeps a stored milestone's and objective's ID fixed and a new milestone's ID editable", async () => {
    backend({ held: { "smp/milestones": track } })
    draw(<MilestonesSettings title="Milestones" />)

    const ids = await screen.findAllByLabelText(/^(Milestone|Objective) ID$/)
    expect(ids.map((field) => field.hasAttribute("disabled"))).toEqual([true, true])

    const [addMilestone] = screen.getAllByRole("button", { name: "Add" })
    fireEvent.click(addMilestone ?? document.body)
    await waitFor(() => expect(screen.getAllByLabelText("Milestone ID")).toHaveLength(1))
    expect(screen.getByLabelText("Milestone ID")).toHaveProperty("disabled", false)
  })

  it("keeps a new ID editable while the admin types through a stored one, and fixes it once they leave", async () => {
    backend({ held: { "smp/milestones": track } })
    draw(<MilestonesSettings title="Milestones" />)

    const [addMilestone] = await screen.findAllByRole("button", { name: "Add" })
    fireEvent.click(addMilestone ?? document.body)
    const id = await waitFor(() => {
      const field = screen.getByLabelText("Milestone ID")
      if (field.hasAttribute("disabled")) throw new Error("the new milestone's ID is fixed")
      return field
    })
    fireEvent.focus(id)
    fireEvent.change(id, { target: { value: "iron" } })
    expect(id).toHaveProperty("disabled", false)
    fireEvent.change(id, { target: { value: "iron-2" } })
    fireEvent.change(id, { target: { value: "iron" } })
    fireEvent.blur(id)
    expect(id).toHaveProperty("disabled", true)
  })

  it("sums aura and spin budgets per milestone and for the season", async () => {
    backend({ held: { "smp/milestones": track } })
    draw(<MilestonesSettings title="Milestones" />)

    expect(await screen.findByText("8 aura in total")).toBeTruthy()
    expect(screen.getByText("5 aura in total")).toBeTruthy()
  })

  const statisticTrack = {
    milestones: [
      {
        ...track.milestones[0],
        objectives: [
          {
            ...objective("mined", 0, 0),
            type: "STATISTIC",
            items: [],
            statistic: "minecraft:mined",
            subjects: ["minecraft:stone"],
          },
        ],
      },
    ],
  }
  const catalogue: GameData = {
    version: "26.2",
    datapacks: [],
    registries: {
      statistic: [
        { id: "minecraft:mined", text: "Blocks mined", subject: "block" },
        { id: "minecraft:jump", text: "Jumps" },
      ],
      block: [
        { id: "minecraft:stone", text: "Stone" },
        { id: "minecraft:dirt", text: "Dirt" },
      ],
    },
    tags: {},
    worlds: {},
  }

  it("offers the subjects the objective's statistic counts", async () => {
    backend({ held: { "smp/milestones": statisticTrack }, game: catalogue })
    draw(<MilestonesSettings title="Milestones" />)

    fireEvent.click(await screen.findByRole("button", { name: "Add to Subjects" }))
    const list = await screen.findByRole("list", { name: "Subjects" })
    expect(within(list).getByText("Dirt")).toBeTruthy()
  })

  it("empties the subjects when the statistic changes and hides them for a statistic that counts none", async () => {
    const puts = backend({ held: { "smp/milestones": statisticTrack }, game: catalogue })
    draw(<MilestonesSettings title="Milestones" />)

    await screen.findByRole("button", { name: "Add to Subjects" })
    fireEvent.click(screen.getByText("Blocks mined").closest("button") ?? document.body)
    const list = await screen.findByRole("list", { name: "Statistic" })
    fireEvent.click(within(list).getByRole("button", { name: /^Jumps$/ }))
    await waitFor(() => expect(screen.queryByRole("button", { name: "Add to Subjects" })).toBeNull())
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    const [stored] = statisticTrack.milestones
    expect(changesOf(puts, "smp/milestones")).toEqual({
      milestones: [
        { ...stored, objectives: [{ ...stored?.objectives[0], statistic: "minecraft:jump", subjects: [] }] },
      ],
    })
  })

  it("empties the old type's fields when an objective's type changes", async () => {
    const puts = backend({ held: { "smp/milestones": track } })
    draw(<MilestonesSettings title="Milestones" />)

    fireEvent.keyDown(await screen.findByRole("combobox", { name: "Type" }), { key: "Enter" })
    fireEvent.click(await screen.findByRole("option", { name: /Advancement/i }))
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "smp/milestones")).toEqual({
      milestones: [
        { ...track.milestones[0], objectives: [{ ...objective("ingots", 5, 1), type: "ADVANCEMENT", items: [] }] },
        track.milestones[1],
      ],
    })
  })

  it("scopes statistic subject visibility to smp rather than the unscoped union catalogue", async () => {
    const scopedOnly: GameData = {
      version: "26.2",
      datapacks: [],
      registries: {
        statistic: [{ id: "minecraft:mined", text: "Blocks mined" }],
      },
      tags: {},
      worlds: {},
      servers: {
        smp: {
          version: "26.2",
          datapacks: [],
          registries: {
            statistic: [{ id: "minecraft:mined", text: "Blocks mined", subject: "block" }],
            block: [{ id: "minecraft:stone", text: "Stone" }],
          },
          tags: {},
          completeRegistries: ["statistic", "block"],
        },
      },
    }
    backend({ held: { "smp/milestones": statisticTrack }, game: scopedOnly })
    draw(<MilestonesSettings title="Milestones" />)

    expect(await screen.findByRole("button", { name: "Add to Subjects" })).toBeTruthy()
  })
})
