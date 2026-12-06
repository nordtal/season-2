import { fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { areaSeedFingerprint, writeSeedRecord } from "@/components/steward/game-groups/border-editor"
import { DuelsSettings } from "@/components/steward/settings-topics/duels"
import {
  backend,
  changesOf,
  draw,
  OPEN,
  resetTopics,
  savebar,
} from "@/components/steward/settings-topics/topic-fixtures"
import { compound, int, itemData, stack, text } from "@/lib/item-data-fixtures"
import { asInput } from "@/lib/test-elements"

afterEach(resetTopics)

/** A duel kit with one stack of bread. */
const kit = (name: string) => ({
  name,
  "name-de": name,
  icon: "minecraft:iron_sword",
  loadout: [{ item: "minecraft:bread", amount: 4, data: "" }],
})
describe("the Duels topic", { timeout: 15_000 }, () => {
  const corners = [
    { x: 0, z: 0 },
    { x: 40, z: 0 },
    { x: 20, z: 40 },
  ]
  const lobby = { name: "Lobby", world: "nordtal", "min-y": 60, "max-y": 80, corners }
  const pit = { name: "Pit", world: "nordtal", "min-y": 50, "max-y": 70, corners }
  const deep = { name: "Deep", world: "nether", "min-y": 30, "max-y": 50, corners }

  it("shows one world's areas and takes the game's draft into the chosen kind of area only", async () => {
    const hall = { name: "Hall", corners, bottom: 62, top: 75 }
    writeSeedRecord({
      draftId: "draft-duels-neg-1",
      purpose: "smp/duels/negotiation-areas",
      mode: "edit",
      world: "nordtal",
      seedFingerprint: areaSeedFingerprint([{ name: "Lobby", corners, bottom: 60, top: 80 }]),
      slots: [0],
    })
    const puts = backend({
      held: { "smp/duels": { "negotiation-area": [lobby], arena: [pit, deep], "duel-kits": [kit("Knight")] } },
      draft: {
        status: "ok",
        draftId: "draft-duels-neg-1",
        purpose: "smp/duels/negotiation-areas",
        mode: "edit",
        world: "nordtal",
        revision: 2,
        shapes: [hall],
      },
    })
    draw(<DuelsSettings title="Duels" />)

    expect(await screen.findByRole("button", { name: /^Pit/ })).toBeTruthy()
    expect(screen.queryByRole("button", { name: /^Deep/ })).toBeNull()

    await screen.findByText(OPEN)
    // Seeded negotiation area inspector fields are locked while its edit draft is open.
    expect(document.getElementById("smp/duels:negotiation-area.0.name")).toHaveProperty("disabled", true)
    expect(document.getElementById("smp/duels:negotiation-area.0.min-y")).toHaveProperty("disabled", true)
    expect(document.getElementById("smp/duels:negotiation-area.0.max-y")).toHaveProperty("disabled", true)

    fireEvent.click(
      within(screen.getByText(OPEN).closest("section") ?? document.body).getByRole("button", {
        name: "Apply to draft",
      }),
    )
    await waitFor(() => expect(screen.queryByText(OPEN)).toBeNull())
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "smp/duels")).toEqual({
      "negotiation-area": [{ name: "Hall", world: "nordtal", "min-y": 62, "max-y": 75, corners }],
    })
  })

  it("keeps the last kit", async () => {
    backend({ held: { "smp/duels": { "duel-kits": [kit("Knight")] } } })
    draw(<DuelsSettings title="Duels" />)

    await screen.findByRole("option", { name: /Knight/ })
    expect(screen.queryByRole("button", { name: "Remove Knight" })).toBeNull()
  })

  it("stops adding kits at four", async () => {
    backend({ held: { "smp/duels": { "duel-kits": ["A", "B", "C", "D"].map(kit) } } })
    draw(<DuelsSettings title="Duels" />)

    await screen.findByRole("option", { name: /^D/ })
    expect(screen.getByRole("button", { name: "Kit" })).toHaveProperty("disabled", true)
  })

  it("drops a new kit nobody touched when another kit is picked", async () => {
    backend({ held: { "smp/duels": { "duel-kits": [kit("Knight"), kit("Archer")] } } })
    draw(<DuelsSettings title="Duels" />)

    fireEvent.click(await screen.findByRole("button", { name: "Kit" }))
    await waitFor(() => expect(screen.getAllByRole("option")).toHaveLength(3))
    fireEvent.click(screen.getByRole("option", { name: /Archer/ }))

    await waitFor(() => expect(screen.getAllByRole("option")).toHaveLength(2))
    expect(screen.queryByText("1 changed")).toBeNull()
  })

  it("adds no second blank kit while the new one is untouched", async () => {
    backend({ held: { "smp/duels": { "duel-kits": [kit("Knight")] } } })
    draw(<DuelsSettings title="Duels" />)

    fireEvent.click(await screen.findByRole("button", { name: "Kit" }))
    await waitFor(() => expect(screen.getAllByRole("option")).toHaveLength(2))
    fireEvent.click(screen.getByRole("button", { name: "Kit" }))

    expect(screen.getAllByRole("option")).toHaveLength(2)
    expect(screen.getAllByRole("option")[1]?.getAttribute("aria-selected")).toBe("true")
  })

  it("imports a loadout item from the game with its name and saves its data", async () => {
    const data = await itemData(
      stack("minecraft:diamond_sword", { "minecraft:custom_name": compound({ text: text("Frostbite") }) }),
    )
    const puts = backend({
      held: { "smp/duels": { "duel-kits": [kit("Knight")] } },
      takeIn: { item: "minecraft:diamond_sword", data },
    })
    draw(<DuelsSettings title="Duels" />)

    const tile = await waitFor(() => {
      const found = document.getElementById("smp/duels:duel-kits.0.loadout.0.data")
      if (found === null) throw new Error("no loadout tile")
      return found
    })
    fireEvent.click(within(tile).getByRole("button", { name: "Import from game" }))
    expect(await within(tile).findByText("Frostbite")).toBeTruthy()

    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "smp/duels")).toEqual({
      "duel-kits": [{ ...kit("Knight"), loadout: [{ item: "minecraft:diamond_sword", amount: 4, data }] }],
    })
  })

  it("orders world tabs canonically as nordtal, nordtal_nether, nordtal_the_end with WorldIcon", async () => {
    backend({
      held: {
        "smp/worlds": {
          "world-end": "nordtal_the_end",
          "world-nether": "nordtal_nether",
          "world-nordtal": "nordtal",
        },
        "smp/duels": { "negotiation-area": [lobby], arena: [pit], "duel-kits": [kit("Knight")] },
      },
    })
    draw(<DuelsSettings title="Duels" />)

    await screen.findByRole("radio", { name: "nordtal" })
    const radios = screen.getAllByRole("radio").slice(0, 3)
    expect(radios.map((radio) => radio.querySelector("span.font-mono:not([aria-hidden])")?.textContent)).toEqual([
      "nordtal",
      "nordtal_nether",
      "nordtal_the_end",
    ])
    expect(
      radios.map((radio) => radio.querySelector("[data-icon-fallback]")?.getAttribute("data-icon-fallback")),
    ).toEqual(["minecraft:grass_block", "minecraft:netherrack", "minecraft:end_stone"])
    expect(screen.getAllByRole("button", { name: /Edit .* in the game/i })).toHaveLength(2)
  })

  it("locks negotiation-area independently when only negotiation-area is env-overridden", async () => {
    backend({
      held: { "smp/duels": { "negotiation-area": [lobby], arena: [pit], "duel-kits": [kit("Knight")] } },
      environment: { "smp/duels": ["negotiation-area"] },
    })
    draw(<DuelsSettings title="Duels" />)

    await screen.findByRole("button", { name: /^Pit/ })
    const addButtons = screen.getAllByRole("button", { name: "Add" })
    expect(addButtons[0]).toHaveProperty("disabled", true)
    expect(addButtons[1]).toHaveProperty("disabled", false)
  })

  it("focuses and highlights a loadout tile when a jump targets its item field", async () => {
    backend({ held: { "smp/duels": { "duel-kits": [kit("Knight")] } } })
    draw(<DuelsSettings title="Duels" focus="smp/duels:duel-kits.0.loadout.0.item" />)

    await waitFor(() => {
      const target = document.getElementById("smp/duels:duel-kits.0.loadout.0.item")
      expect(target).not.toBeNull()
      expect(document.activeElement).toBe(target)
      const tile = document.getElementById("smp/duels:duel-kits.0.loadout.0.data")
      expect(tile?.getAttribute("data-field-highlight")).toBe("true")
    })
    expect(document.getElementById("smp/duels:duel-kits.0.loadout.0.amount")).not.toBeNull()
  })

  it("drops an untouched added kit when a focus jump selects another kit", async () => {
    backend({ held: { "smp/duels": { "duel-kits": [kit("Knight"), kit("Archer")] } } })
    const { rerender } = draw(<DuelsSettings title="Duels" />)

    fireEvent.click(await screen.findByRole("button", { name: "Kit" }))
    await waitFor(() => expect(screen.getAllByRole("option")).toHaveLength(3))

    rerender(<DuelsSettings title="Duels" focus="smp/duels:duel-kits.1.name" />)
    await waitFor(() => expect(screen.getAllByRole("option")).toHaveLength(2))
    expect(screen.getAllByRole("option")[1]?.getAttribute("aria-selected")).toBe("true")
    expect(screen.queryByText("1 changed")).toBeNull()
  })

  it("shows leading size-5 artwork, empty-kit glyph, German placeholder, and reserved loadout reset slot", async () => {
    backend({
      held: {
        "smp/duels": {
          "duel-kits": [kit("Knight"), { name: "Empty", "name-de": "", icon: "", loadout: [] }],
        },
      },
    })
    draw(<DuelsSettings title="Duels" />)

    const emptyOption = await screen.findByRole("option", { name: /Empty/ })
    expect(emptyOption.querySelector("span.size-5 svg")).not.toBeNull()

    const deInput = asInput(document.getElementById("smp/duels:duel-kits.0.name-de"))
    expect(deInput.placeholder).toBe("Knight")
    expect(deInput.getAttribute("aria-describedby")).toBeTruthy()

    expect(document.querySelector('[data-slot="loadout-reset-slot"]')).not.toBeNull()
  })

  it("preserves unfinished numeric amount across kit switches and remounts, and clears it on discard or delete", async () => {
    backend({
      held: {
        "smp/duels": {
          "duel-kits": [
            {
              name: "Knight",
              "name-de": "Ritter",
              icon: "minecraft:iron_sword",
              loadout: [
                { item: "minecraft:bread", amount: 4, data: "" },
                { item: "minecraft:arrow", amount: 16, data: "" },
              ],
            },
            kit("Archer"),
          ],
        },
      },
    })
    const rendered = draw(<DuelsSettings title="Duels" />)

    const amount0 = await waitFor(() => asInput(document.getElementById("smp/duels:duel-kits.0.loadout.0.amount")))
    fireEvent.change(amount0, { target: { value: "12.5" } })
    expect(amount0.value).toBe("12.5")
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", true)

    // Switch to another kit and return: unfinished numeric value stays blocked and intact.
    fireEvent.click(screen.getByRole("option", { name: /Archer/ }))
    await waitFor(() => expect(document.getElementById("smp/duels:duel-kits.1.name")).not.toBeNull())
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", true)

    fireEvent.click(screen.getByRole("option", { name: /Knight/ }))
    const returnedAmount = await waitFor(() =>
      asInput(document.getElementById("smp/duels:duel-kits.0.loadout.0.amount")),
    )
    expect(returnedAmount.value).toBe("12.5")

    // Remount the topic completely: draft-persisted unfinished value still survives.
    rendered.unmount()
    draw(<DuelsSettings title="Duels" />)
    const remountedAmount = await waitFor(() =>
      asInput(document.getElementById("smp/duels:duel-kits.0.loadout.0.amount")),
    )
    expect(remountedAmount.value).toBe("12.5")

    // Reorder keeps the unfinished text attached to Bread as it moves to index 1.
    fireEvent.click(screen.getByRole("button", { name: "Move Bread down" }))
    await waitFor(() => {
      const movedInput = asInput(document.getElementById("smp/duels:duel-kits.0.loadout.1.amount"))
      expect(movedInput.value).toBe("12.5")
    })

    // Deleting the row clears its unfinished draft error and restores Save availability.
    fireEvent.click(screen.getByRole("button", { name: "Remove Bread" }))
    await waitFor(() =>
      expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", false),
    )
  })

  it("keeps unfinished numeric text bound to the right row after reorder and remount without orphaning unread entries", async () => {
    backend({
      held: {
        "smp/duels": {
          "duel-kits": [
            {
              name: "Knight",
              "name-de": "Ritter",
              icon: "minecraft:iron_sword",
              loadout: [
                { item: "minecraft:bread", amount: 4, data: "" },
                { item: "minecraft:arrow", amount: 16, data: "" },
              ],
            },
          ],
        },
      },
    })
    const first = draw(<DuelsSettings title="Duels" />)

    const amount0 = await waitFor(() => asInput(document.getElementById("smp/duels:duel-kits.0.loadout.0.amount")))
    fireEvent.change(amount0, { target: { value: "12.5" } })
    fireEvent.click(screen.getByRole("button", { name: "Move Bread down" }))
    await waitFor(() =>
      expect(asInput(document.getElementById("smp/duels:duel-kits.0.loadout.1.amount")).value).toBe("12.5"),
    )

    // Remount after reorder: Bread (now index 1) still holds "12.5", Arrow (index 0) still holds "16".
    first.unmount()
    draw(<DuelsSettings title="Duels" />)
    await waitFor(() => {
      expect(asInput(document.getElementById("smp/duels:duel-kits.0.loadout.0.amount")).value).toBe("16")
      expect(asInput(document.getElementById("smp/duels:duel-kits.0.loadout.1.amount")).value).toBe("12.5")
    })

    // Deleting Bread after remount clears its unread error and restores Save availability.
    fireEvent.click(screen.getByRole("button", { name: "Remove Bread" }))
    await waitFor(() =>
      expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", false),
    )
  })

  it("assigns unique row keys when appending to a kit that starts with more than ten loadout items", async () => {
    const loadout = Array.from({ length: 12 }, (_, idx) => ({
      item: `minecraft:item_${idx}`,
      amount: idx + 1,
      data: "",
    }))
    backend({
      held: {
        "smp/duels": {
          "duel-kits": [{ name: "Large", "name-de": "Gross", icon: "minecraft:chest", loadout }],
        },
      },
      game: {
        version: "26.2",
        datapacks: ["vanilla"],
        registries: { item: [{ id: "minecraft:apple", text: "Apple" }] },
        tags: {},
        worlds: {},
        servers: {
          smp: {
            version: "26.2",
            datapacks: ["vanilla"],
            registries: { item: [{ id: "minecraft:apple", text: "Apple" }] },
            tags: {},
            completeRegistries: ["item"],
          },
        },
      },
    })
    draw(<DuelsSettings title="Duels" />)

    fireEvent.click(await screen.findByRole("button", { name: "Item" }))
    const list = await screen.findByRole("list", { name: "Item" })
    fireEvent.click(within(list).getByRole("button", { name: /^Apple$/ }))

    await waitFor(() => {
      const keys = [...document.querySelectorAll<HTMLElement>("[data-loadout-row]")].map((el) =>
        el.getAttribute("data-loadout-row"),
      )
      expect(keys).toHaveLength(13)
      expect(new Set(keys).size).toBe(13)
    })
  })

  it("selects an unselected duel kit and focuses its offending field on SaveBar error click and Ctrl+S", async () => {
    backend({
      held: { "smp/duels": { "duel-kits": [kit("Knight"), kit("Archer")] } },
    })
    draw(<DuelsSettings title="Duels" />)

    fireEvent.click(await screen.findByRole("option", { name: /Archer/ }))
    const archerAmount = await waitFor(() => asInput(document.getElementById("smp/duels:duel-kits.1.loadout.0.amount")))
    fireEvent.change(archerAmount, { target: { value: "12.5" } })

    // Switch back to Knight so Archer's failing amount input is unmounted.
    fireEvent.click(screen.getByRole("option", { name: /Knight/ }))
    await waitFor(() => expect(document.getElementById("smp/duels:duel-kits.1.loadout.0.amount")).toBeNull())

    // Clicking the SaveBar error button selects Archer and focuses the offending input.
    fireEvent.click(within(savebar()).getByRole("button", { name: /whole number/i }))
    await waitFor(() => {
      const target = document.getElementById("smp/duels:duel-kits.1.loadout.0.amount")
      expect(target).not.toBeNull()
      expect(document.activeElement).toBe(target)
    })

    // Switch to Knight again and trigger Ctrl+S: must also select Archer and focus the offending input.
    fireEvent.click(screen.getByRole("option", { name: /Knight/ }))
    await waitFor(() => expect(document.getElementById("smp/duels:duel-kits.1.loadout.0.amount")).toBeNull())
    fireEvent.keyDown(window, { key: "s", ctrlKey: true })
    await waitFor(() => {
      const target = document.getElementById("smp/duels:duel-kits.1.loadout.0.amount")
      expect(target).not.toBeNull()
      expect(document.activeElement).toBe(target)
    })
  })

  it("recovers focus to an enabled control when deleting a loadout row while capture is blocked", async () => {
    backend({
      held: {
        "smp/duels": {
          "duel-kits": [
            {
              name: "Knight",
              "name-de": "Ritter",
              icon: "minecraft:iron_sword",
              loadout: [
                { item: "minecraft:bread", amount: 4, data: "" },
                { item: "minecraft:arrow", amount: 16, data: "" },
              ],
            },
          ],
        },
      },
    })
    const origFetch = globalThis.fetch
    vi.stubGlobal("fetch", async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.pathname : input.url
      if (url === "/api/smp/capture") {
        return new Response(JSON.stringify({ taker: "OFFLINE" }), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        })
      }
      return origFetch(input, init)
    })
    draw(<DuelsSettings title="Duels" />)

    const removeBread = await screen.findByRole("button", { name: "Remove Bread" })
    await waitFor(() => {
      const captureButtons = screen.getAllByRole("button", { name: "Import from game" })
      expect(captureButtons.every((button) => button.hasAttribute("disabled"))).toBe(true)
    })
    fireEvent.click(removeBread)
    await waitFor(() => {
      expect(document.activeElement).not.toBe(document.body)
      expect(document.activeElement?.hasAttribute("disabled")).toBe(false)
    })
  })

  it("wires aria-describedby for error/status and shows environment override note on loadout rows", async () => {
    backend({
      held: { "smp/duels": { "duel-kits": [kit("Knight")] } },
      environment: { "smp/duels": ["duel-kits"] },
      environmentOverrides: {
        "smp/duels": { "duel-kits": { variable: "NORDTAL_DUEL_KITS", value: null } },
      },
    })
    draw(<DuelsSettings title="Duels" />)

    const amount = await waitFor(() => asInput(document.getElementById("smp/duels:duel-kits.0.loadout.0.amount")))
    expect(amount.disabled).toBe(true)
    const describedBy = amount.getAttribute("aria-describedby") ?? ""
    expect(describedBy).toContain("smp/duels:duel-kits.0.loadout.0.amount-note")
    expect(document.getElementById("smp/duels:duel-kits.0.loadout.0.amount-note")?.textContent).toContain(
      "NORDTAL_DUEL_KITS",
    )
  })

  it("scopes captured loadout item enchantment details to smp rather than the unscoped union", async () => {
    const data = await itemData(
      stack("minecraft:diamond_sword", {
        "minecraft:enchantments": compound({
          "nordtal:custom_edge": int(2),
          "nordtal:other_server_only": int(1),
        }),
      }),
    )
    backend({
      held: {
        "smp/duels": {
          "duel-kits": [
            {
              name: "Knight",
              "name-de": "Ritter",
              icon: "minecraft:iron_sword",
              loadout: [{ item: "minecraft:diamond_sword", amount: 1, data }],
            },
          ],
        },
      },
      game: {
        version: "26.2",
        datapacks: ["vanilla"],
        registries: {
          item: [{ id: "minecraft:diamond_sword", text: "Diamond Sword" }],
          enchantment: [
            { id: "nordtal:custom_edge", text: "Union Edge" },
            { id: "nordtal:other_server_only", text: "Other Server Only" },
          ],
        },
        tags: {},
        worlds: {},
        servers: {
          smp: {
            version: "26.2",
            datapacks: ["vanilla"],
            registries: {
              item: [{ id: "minecraft:diamond_sword", text: "Diamond Sword" }],
              enchantment: [{ id: "nordtal:custom_edge", text: "SMP Edge" }],
            },
            tags: {},
            completeRegistries: ["item", "enchantment"],
          },
        },
      },
    })
    draw(<DuelsSettings title="Duels" />)

    expect(await screen.findByText("SMP Edge II")).toBeTruthy()
    expect(screen.queryByText("Union Edge II")).toBeNull()
    expect(screen.getByText("Other server only")).toBeTruthy()
    expect(screen.queryByText("Other Server Only")).toBeNull()
  })

  it("shows German fallback status when name-de is empty, kit count limit, and exit overlap warning", async () => {
    backend({
      held: {
        "smp/duels": {
          "negotiation-area": [lobby],
          arena: [pit, deep],
          exit: { world: "nordtal", x: 20, y: 65, z: 10, yaw: 0, pitch: 0 },
          "duel-kits": [{ name: "Knight", "name-de": "", icon: "minecraft:iron_sword", loadout: [] }],
        },
      },
    })
    draw(<DuelsSettings title="Duels" focus="smp/duels:arena.1.corners.2.z" />)

    expect(await screen.findByText("1 of 4 kits")).toBeTruthy()
    expect(screen.getByText("Uses the English name.")).toBeTruthy()
    expect(
      screen.getAllByText("The exit sits inside Lobby. Place it beside the negotiation area.").length,
    ).toBeGreaterThan(0)
    const cornerZ = await screen.findByLabelText<HTMLInputElement>("Corner 3 Z")
    expect(cornerZ.value).toBe("40")
    await waitFor(() => expect(document.activeElement).toBe(cornerZ))

    fireEvent.change(screen.getByLabelText("German name"), { target: { value: "Ritter" } })
    expect(screen.queryByText("Uses the English name.")).toBeNull()
  })

  it("floors exit coordinates to block coordinates for half-slab and edge-block negotiation overlap checks", async () => {
    const square = [
      { x: 0, z: 0 },
      { x: 10, z: 0 },
      { x: 10, z: 10 },
      { x: 0, z: 10 },
    ]
    const neg = { name: "Lobby", world: "nordtal", "min-y": 60, "max-y": 80, corners: square }

    // Half-slab at max-y + 0.5 and edge-block at (10.9, 80.5, 10.9) floor to (10, 80, 10) -> inside Lobby.
    backend({
      held: {
        "smp/duels": {
          "negotiation-area": [neg],
          arena: [pit],
          exit: { world: "nordtal", x: 10.9, y: 80.5, z: 10.9, yaw: 0, pitch: 0 },
          "duel-kits": [kit("Knight")],
        },
      },
    })
    const first = draw(<DuelsSettings title="Duels" />)
    expect(
      (await screen.findAllByText("The exit sits inside Lobby. Place it beside the negotiation area.")).length,
    ).toBeGreaterThan(0)
    first.unmount()
    resetTopics()

    // Negative fractional coordinate x = -0.2 floors to -1 -> outside [0..10].
    backend({
      held: {
        "smp/duels": {
          "negotiation-area": [neg],
          arena: [pit],
          exit: { world: "nordtal", x: -0.2, y: 65.5, z: 5.5, yaw: 0, pitch: 0 },
          "duel-kits": [kit("Knight")],
        },
      },
    })
    draw(<DuelsSettings title="Duels" />)
    await screen.findByRole("button", { name: /^Lobby/ })
    expect(screen.queryByText("The exit sits inside Lobby. Place it beside the negotiation area.")).toBeNull()
  })

  it("blocks Save for unselected 0-corner arena and clears unread error cleanly when removed", async () => {
    backend({
      held: {
        "smp/duels": {
          "negotiation-area": [lobby],
          arena: [{ name: "EmptyArena", world: "nether", "min-y": 50, "max-y": 70, corners: [] }],
          "duel-kits": [kit("Knight")],
        },
      },
    })
    draw(<DuelsSettings title="Duels" />)

    await waitFor(() => expect(within(savebar()).getByText("At least 3 corners are required.")).toBeTruthy())
    fireEvent.click(screen.getByRole("radio", { name: "nether" }))
    fireEvent.click(await screen.findByRole("button", { name: "Remove EmptyArena" }))
    await waitFor(() => expect(within(savebar()).queryByText("At least 3 corners are required.")).toBeNull())
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", false)
  })
})
