import { describe, expect, it } from "vitest"

import { EDGE_MARGIN, edgeDistance, shapesOf } from "@/components/steward/game-groups/border-editor"

describe("border-editor helpers", () => {
  it("measures a shape's distance to the nearest edge of the overworld's map", () => {
    const corners = [
      { x: 100, z: 500 },
      { x: 500, z: 500 },
      { x: 500, z: 10200 },
    ]
    expect(edgeDistance({ name: "Coast", corners, bottom: 0, top: 0 })).toBe(39)
    expect(EDGE_MARGIN).toBe(160)
  })

  it("validates draft shapes returned in a CommandRun with shapesOf", () => {
    const answer = { world: "nordtal", shapes: [{ name: "A", corners: [{ x: 1, z: 2 }], bottom: 0, top: 0 }] }
    expect(shapesOf({ id: "smp:1", status: "DONE", answer })).toEqual(answer)
    expect(shapesOf({ id: "smp:1", status: "DONE", answer: { world: "nordtal", shapes: ["bad"] } })).toBeUndefined()
  })
})
