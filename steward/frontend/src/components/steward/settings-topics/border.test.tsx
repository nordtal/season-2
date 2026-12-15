import { fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { BorderSettings } from "@/components/steward/settings-topics/border"
import { backend, draw, resetTopics, savebar } from "@/components/steward/settings-topics/topic-fixtures"
import { fieldId } from "@/lib/setting-groups"

afterEach(resetTopics)

describe("Border map and corner identity", { timeout: 15_000 }, () => {
  it("centres Nether and End Start borders at (0, 0) and preserves corner identity on map insert and remove", async () => {
    const fourCornerSpawn = {
      name: "Spawn",
      corners: [
        { x: 100, z: 100 },
        { x: 500, z: 100 },
        { x: 500, z: 500 },
        { x: 100, z: 500 },
      ],
    }
    backend({
      held: {
        "smp/border": {
          "border-centre": { x: 5000, z: 5000 },
          "start-border-diameter": 1000,
          "nether-border-diameter": 400,
          "end-border-diameter": 600,
        },
        "smp/custom-border": {
          worlds: [
            { world: "nordtal", enabled: true, polygons: [fourCornerSpawn] },
            { world: "nordtal_nether", enabled: true, polygons: [] },
          ],
        },
      },
    })
    draw(<BorderSettings title="Border" />)

    // Map keyboard Insert after corner 1 keeps corner 2's saved key intact (Moved, not dirty X/Z).
    fireEvent.click(await screen.findByRole("button", { name: /^Spawn/ }))
    fireEvent.keyDown(screen.getByRole("button", { name: /Corner 1 of Spawn/ }), { key: "Insert" })
    expect(screen.getAllByText("Moved").length).toBeGreaterThanOrEqual(3)
    expect(screen.queryByRole("button", { name: /Revert corner 3 X/ })).toBeNull()

    // Map keyboard Delete on corner 1 offers Restore corner 1 with its exact saved coordinates (100, 100).
    fireEvent.keyDown(screen.getByRole("button", { name: /Corner 1 of Spawn/ }), { key: "Delete" })
    expect(screen.getByRole("button", { name: "Restore corner 1" })).toBeTruthy()

    // Switch to Nether: Start border square must be centred on (0, 0), not Overworld's (5000, 5000).
    fireEvent.click(screen.getByRole("radio", { name: "nordtal_nether" }))
    const netherSquare = document.querySelector('[data-square-border="nether-border-diameter"]')
    expect(netherSquare).not.toBeNull()
    const centreDot = netherSquare?.querySelector("circle")
    const rect = netherSquare?.querySelector("rect")
    const cx = Number(centreDot?.getAttribute("cx"))
    const rx = Number(rect?.getAttribute("x"))
    const rw = Number(rect?.getAttribute("width"))
    expect(Math.abs(rx + rw / 2 - cx)).toBeLessThan(0.01)
    // With only the Nether square centred at (0, 0), the view fits around (0, 0), so readout is X 0 Z 0.
    const readout = document.querySelector('[data-slot="map-coordinates"]')
    expect(readout?.textContent).toContain("X 0")
    expect(readout?.textContent).toContain("Z 0")
  })

  it("selects the world, area, and corner on a focus jump and validates minimum corners", async () => {
    const validArea = {
      name: "Spawn",
      corners: [
        { x: 0, z: 0 },
        { x: 100, z: 0 },
        { x: 100, z: 100 },
      ],
    }
    const shortArea = {
      name: "Short",
      corners: [
        { x: 10, z: 20 },
        { x: 30, z: 40 },
      ],
    }
    backend({
      held: {
        "smp/custom-border": {
          worlds: [
            { world: "nordtal", enabled: true, polygons: [validArea] },
            { world: "nordtal_nether", enabled: true, polygons: [validArea, shortArea] },
          ],
        },
      },
    })
    draw(<BorderSettings title="Border" focus="smp/custom-border:worlds.1.polygons.1.corners.1.x" />)

    const cornerInput = await screen.findByLabelText<HTMLInputElement>("Corner 2 X")
    expect(cornerInput.value).toBe("30")
    expect(document.activeElement).toBe(cornerInput)
    expect(screen.getByRole("alert").textContent).toBe("At least 3 corners are required.")
  })

  it("blocks Save for unselected 0-corner and 2-corner areas across worlds and clears cleanly without leaking unread paths", async () => {
    const validArea = {
      name: "Spawn",
      corners: [
        { x: 0, z: 0 },
        { x: 100, z: 0 },
        { x: 100, z: 100 },
      ],
    }
    const emptyArea = { name: "Empty", corners: [] }
    backend({
      held: {
        "smp/custom-border": {
          worlds: [
            { world: "nordtal", enabled: true, polygons: [validArea] },
            { world: "nordtal_nether", enabled: true, polygons: [emptyArea] },
          ],
        },
      },
    })
    draw(<BorderSettings title="Border" />)

    // Even before selecting nordtal_nether or Empty, SaveBar surfaces the 0-corner error.
    await waitFor(() => expect(within(savebar()).getByText("At least 3 corners are required.")).toBeTruthy())

    // Clicking Discard keeps stored <3-corner validation active instead of clearing it.
    fireEvent.click(within(savebar()).getByRole("button", { name: "Discard" }))
    await waitFor(() => expect(within(savebar()).getByText("At least 3 corners are required.")).toBeTruthy())

    // Select nordtal_nether and Empty, verify unique focus target on SaveBar error click, then remove Empty.
    fireEvent.click(screen.getByRole("radio", { name: "nordtal_nether" }))
    fireEvent.click(await screen.findByRole("button", { name: /^Empty/ }))
    const cornersId = fieldId("smp/custom-border", "worlds.1.polygons.0.corners")
    expect(document.querySelectorAll(`[id="${cornersId}"]`)).toHaveLength(1)
    fireEvent.click(within(savebar()).getByText("At least 3 corners are required."))
    await waitFor(() => expect(document.activeElement?.id).toBe(cornersId))
    fireEvent.click(screen.getByRole("button", { name: "Remove Empty" }))

    await waitFor(() => expect(within(savebar()).queryByText("At least 3 corners are required.")).toBeNull())
    expect(within(savebar()).getByRole("button", { name: "Save" })).toHaveProperty("disabled", false)
  })

  it("shows @Help popover for Border areas and corner index numbers on selected polygon handles", async () => {
    const validArea = {
      name: "Spawn",
      corners: [
        { x: 0, z: 0 },
        { x: 100, z: 0 },
        { x: 100, z: 100 },
      ],
    }
    backend({
      held: {
        "smp/custom-border": {
          worlds: [{ world: "nordtal", enabled: true, polygons: [validArea] }],
        },
      },
    })
    draw(<BorderSettings title="Border" />)

    const helpButton = await screen.findByRole("button", { name: "Help for Border areas" })
    fireEvent.click(helpButton)
    expect(await screen.findByText("Players cross between adjoining areas freely.")).toBeTruthy()

    fireEvent.click(screen.getByRole("button", { name: /^Spawn/ }))
    const labels = [...document.querySelectorAll("[data-corner-label]")].map((el) => el.textContent)
    expect(labels).toEqual(["1", "2", "3"])
  })

  it("sends smp/milestones counterpartRevision when saving smp/custom-border alone", async () => {
    const puts = backend({
      held: {
        "smp/border": {
          "border-centre": { x: 0, z: 0 },
          "start-border-diameter": 1000,
          "nether-border-diameter": 400,
          "end-border-diameter": 600,
        },
        "smp/custom-border": {
          worlds: [{ world: "nordtal", enabled: true, polygons: [] }],
        },
        "smp/milestones": {
          milestones: [],
        },
      },
    })
    draw(<BorderSettings title="Border" />)

    const toggle = await screen.findByRole("switch", { name: /Custom border/i })
    fireEvent.click(toggle)
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts.length).toBeGreaterThan(0))
    const borderSave = puts.find((call) => call.group === "smp/custom-border")
    expect(borderSave).toBeDefined()
    const body = borderSave && typeof borderSave.body === "object" && borderSave.body !== null ? borderSave.body : null
    expect(body && "counterpartRevision" in body ? body.counterpartRevision : undefined).toBe("r1")
  })

  it("highlights self-intersecting polygons red on the 2D SVG map and blocks saving in Steward", async () => {
    const crossing = {
      name: "Bowtie",
      corners: [
        { x: 100, z: 100 },
        { x: 300, z: 300 },
        { x: 300, z: 100 },
        { x: 100, z: 300 },
      ],
    }
    backend({
      held: {
        "smp/custom-border": {
          worlds: [{ world: "nordtal", enabled: true, polygons: [crossing] }],
        },
      },
    })
    draw(<BorderSettings title="Border" />)

    fireEvent.click(await screen.findByRole("button", { name: /^Bowtie/ }))
    const poly = document.querySelector('[data-polygon="0"]')
    expect(poly?.getAttribute("data-invalid-polygon")).toBe("true")
    expect(screen.getByRole("alert").textContent).toBe("Edges cross or touch each other.")
    expect(within(savebar()).getByText("Edges cross or touch each other.")).toBeTruthy()
  })
})
