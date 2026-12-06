import { act, fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { WheelSettings } from "@/components/steward/settings-topics/wheel"
import { backend, changesOf, draw, resetTopics, savebar } from "@/components/steward/settings-topics/topic-fixtures"
import type { GameData } from "@/lib/api"
import { requestFieldJump } from "@/lib/field-jump"
import { compound, itemData, stack, text } from "@/lib/item-data-fixtures"

afterEach(resetTopics)

const catalogue: GameData = {
  version: "26.2",
  datapacks: [],
  registries: {
    item: [
      { id: "minecraft:diamond", text: "Diamond" },
      { id: "minecraft:emerald", text: "Emerald" },
    ],
  },
  tags: {},
  worlds: {},
}

/** A wheel prize of one stack. */
const prize = (item: string, weight: number, data = "") => ({ item, amount: 1, weight, data, structure: "" })

describe("the Wheel topic", { timeout: 15_000 }, () => {
  it("shows a chance below 1 % with two significant digits", async () => {
    backend({
      held: { "smp/wheel": { "wheel-prizes": [prize("minecraft:diamond", 999), prize("minecraft:emerald", 1)] } },
    })
    draw(<WheelSettings title="Wheel" />)

    expect(await screen.findByText("0.10%")).toBeTruthy()
    expect(screen.getByText("99.9%")).toBeTruthy()
  })

  it("selects the prize a jump to one of its fields names and focuses that field", async () => {
    backend({
      held: { "smp/wheel": { "wheel-prizes": [prize("minecraft:diamond", 3), prize("minecraft:emerald", 5)] } },
    })
    draw(<WheelSettings title="Wheel" focus="smp/wheel:wheel-prizes.1.weight" />)

    const second = await screen.findByRole("option", { name: /Emerald/ })
    await waitFor(() => expect(second.getAttribute("aria-selected")).toBe("true"))
    await waitFor(() => expect(document.activeElement?.id).toBe("smp/wheel:wheel-prizes.1.weight"))
  })

  it("selects the prize again when a second jump names the field the first one did", async () => {
    backend({
      held: { "smp/wheel": { "wheel-prizes": [prize("minecraft:diamond", 3), prize("minecraft:emerald", 5)] } },
    })
    draw(<WheelSettings title="Wheel" focus="smp/wheel:wheel-prizes.0.weight" />)

    const first = await screen.findByRole("option", { name: /Diamond/ })
    const second = await screen.findByRole("option", { name: /Emerald/ })
    fireEvent.click(second)
    await waitFor(() => expect(second.getAttribute("aria-selected")).toBe("true"))
    act(() => requestFieldJump())

    await waitFor(() => expect(first.getAttribute("aria-selected")).toBe("true"))
  })

  it("imports a prize from the game with its in-game name and saves its data", async () => {
    const data = await itemData(
      stack("minecraft:emerald", { "minecraft:custom_name": compound({ text: text("Lucky Coin") }) }),
    )
    const puts = backend({
      held: { "smp/wheel": { "wheel-prizes": [prize("minecraft:diamond", 3)] } },
      takeIn: { item: "minecraft:emerald", data },
      game: catalogue,
    })
    draw(<WheelSettings title="Wheel" />)

    await screen.findByRole("option", { name: /Diamond/ })
    const item = await screen.findByLabelText("Item")
    fireEvent.click(item.closest("button") ?? item)
    fireEvent.click(await screen.findByRole("button", { name: "Import from game" }))
    expect(await screen.findByRole("option", { name: /Lucky Coin/ })).toBeTruthy()

    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "smp/wheel")).toEqual({ "wheel-prizes": [prize("minecraft:emerald", 3, data)] })
  })

  it("imports a prize from the game while no server has reported game data", async () => {
    const data = await itemData(stack("minecraft:emerald", {}))
    const puts = backend({
      held: { "smp/wheel": { "wheel-prizes": [prize("minecraft:diamond", 3)] } },
      takeIn: { item: "minecraft:emerald", data },
    })
    draw(<WheelSettings title="Wheel" />)

    fireEvent.click(await screen.findByRole("button", { name: "Import from game" }))
    await waitFor(() => expect(screen.getByText("1 changed")).toBeTruthy())
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "smp/wheel")).toEqual({ "wheel-prizes": [prize("minecraft:emerald", 3, data)] })
  })

  it("drops a prize's item data when another item is picked", async () => {
    const data = await itemData(stack("minecraft:diamond", {}))
    const puts = backend({
      held: { "smp/wheel": { "wheel-prizes": [prize("minecraft:diamond", 3, data)] } },
      game: catalogue,
    })
    draw(<WheelSettings title="Wheel" />)

    await screen.findByRole("option", { name: /Diamond/ })
    const item = await screen.findByLabelText("Item")
    fireEvent.click(item.closest("button") ?? item)
    const list = await screen.findByRole("list", { name: "Item" })
    fireEvent.click(within(list).getByRole("button", { name: /^Emerald$/ }))
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "smp/wheel")).toEqual({ "wheel-prizes": [prize("minecraft:emerald", 3)] })
  })

  it("flattens the prize preview and uses resolved names in duplicate and remove actions", async () => {
    backend({
      held: { "smp/wheel": { "wheel-prizes": [prize("minecraft:diamond", 3)] } },
      game: catalogue,
    })
    draw(<WheelSettings title="Wheel" />)

    await screen.findByRole("option", { name: /Diamond/ })
    expect(screen.getByRole("button", { name: "Duplicate Diamond" })).toBeTruthy()
    expect(screen.getByRole("button", { name: "Remove Diamond" })).toBeTruthy()
    expect(screen.getByRole("button", { name: "Details for Diamond" })).toBeTruthy()
  })

  it("names a failed resource pack build and asks for it again", async () => {
    const puts = backend({
      pack: {
        latest: { id: 2, state: "FAILED", started: "2026-12-01T10:00:00Z", error: "missing texture" },
        active: {
          id: 1,
          state: "ACTIVE",
          started: "2026-11-30T10:00:00Z",
          finished: "2026-11-30T10:01:00Z",
          sizeBytes: 2048,
        },
      },
    })
    draw(<WheelSettings title="Wheel" />)

    expect(await screen.findByText("Build failed: missing texture")).toBeTruthy()
    expect(screen.getByRole("button", { name: "Apply resource pack" })).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: "Try again" }))
    await waitFor(() => expect(puts).toEqual([{ group: "/api/pack/build", body: null }]))
  })
})
