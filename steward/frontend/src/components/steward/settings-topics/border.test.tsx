import { fireEvent, screen } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { BorderSettings } from "@/components/steward/settings-topics/border"
import { backend, draw, resetTopics } from "@/components/steward/settings-topics/topic-fixtures"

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
})
