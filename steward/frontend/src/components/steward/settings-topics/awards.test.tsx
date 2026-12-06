import { fireEvent, screen, within } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { AwardsSettings } from "@/components/steward/settings-topics/awards"
import { backend, draw, resetTopics } from "@/components/steward/settings-topics/topic-fixtures"

afterEach(resetTopics)

describe("Awards reference resolution", { timeout: 15_000 }, () => {
  it("shows no warning for valid recipe advancements omitted from the picker, warns on unknown ones, and marks custom namespaces", async () => {
    backend({
      held: {
        "smp/advancement-awards": {
          "advancement-awards": [
            { advancement: "minecraft:recipes/decorations/torch", aura: 1, spins: 0 },
            { advancement: "nordtal:special/quest", aura: 5, spins: 1 },
            { advancement: "minecraft:gone/missing", aura: 2, spins: 0 },
          ],
        },
      },
      game: {
        version: "26.2",
        datapacks: ["vanilla", "nordtal"],
        registries: {
          advancement: [
            { id: "minecraft:story/root", text: "Minecraft", frame: "task" },
            { id: "nordtal:special/quest", text: "Special Quest", frame: "goal" },
          ],
        },
        tags: {},
        worlds: {},
        servers: {
          smp: {
            version: "26.2",
            datapacks: ["vanilla", "nordtal"],
            registries: {
              advancement: [
                { id: "minecraft:story/root", text: "Minecraft", frame: "task" },
                { id: "minecraft:recipes/decorations/torch" },
                { id: "minecraft:recipes/misc/charcoal", text: "Charcoal", frame: "task" },
                { id: "nordtal:special/quest", text: "Special Quest", frame: "goal" },
              ],
            },
            tags: {},
            completeRegistries: ["advancement"],
          },
        },
      },
    })
    draw(<AwardsSettings title="Awards" />)

    const table = await screen.findByRole("table", { name: "Advancement awards" })
    expect(await within(table).findByText("Special Quest")).toBeTruthy()
    expect(within(table).getByText("Torch")).toBeTruthy()
    expect(within(table).getByText("nordtal")).toBeTruthy()
    expect(within(table).getByText("minecraft:gone/missing")).toBeTruthy()
    expect(table.querySelectorAll(".text-warning").length).toBeGreaterThanOrEqual(1)
    expect(within(table).queryByText("minecraft:recipes/decorations/torch")).toBeNull()

    fireEvent.click(within(table).getByRole("button", { name: "Details for Torch" }))
    const details = await screen.findByRole("dialog", { name: "Details for Torch" })
    expect(within(details).getByText("minecraft:recipes/decorations/torch")).toBeTruthy()

    // Recipe advancements stay excluded from selectable picker choices even when present in unfiltered server registries.
    fireEvent.click(screen.getByRole("button", { name: "Advancement" }))
    const pickerList = await screen.findByRole("list", { name: "Advancement" })
    expect(within(pickerList).getByText("Minecraft")).toBeTruthy()
    expect(within(pickerList).queryByText("Torch")).toBeNull()
    expect(within(pickerList).queryByText("Charcoal")).toBeNull()
  })
})
