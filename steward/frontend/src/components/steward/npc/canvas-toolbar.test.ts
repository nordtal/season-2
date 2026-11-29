import { describe, expect, it } from "vitest"

import { clampViewportToNodes, fitDialogueViewport } from "@/components/steward/npc/canvas-toolbar"

describe("fitDialogueViewport", () => {
  const dialogue = {
    start: "step-1",
    steps: Array.from({ length: 6 }, (_, index) => ({
      id: `step-${index + 1}`,
      x: 24 + index * 264,
      y: index === 5 ? 650 : 24,
      pages: [],
      answers: [],
    })),
  }
  const sizes = new Map(dialogue.steps.map((step) => [step.id, { width: 224, height: 124 }]))
  const box = { width: 558, height: 550 }
  const fit = (selected: string | null) => fitDialogueViewport(dialogue, sizes, box, 56, selected, false)

  it("keeps the start step aligned when no step is selected", () => {
    const viewport = fit(null)

    expect(viewport.zoom).toBe(0.7)
    expect(viewport.x + dialogue.steps[0].x * viewport.zoom).toBeCloseTo(16)
  })

  it("keeps the start in view when a nearby step is selected", () => {
    expect(fit("step-2")).toEqual(fit(null))
  })

  it("pans just far enough to show the full selected step at the zoom floor", () => {
    const viewport = fit("step-6")
    const selected = dialogue.steps[5]

    expect(viewport.zoom).toBe(0.7)
    expect(viewport.x + (selected.x + 224) * viewport.zoom).toBeCloseTo(box.width - 16)
    expect(viewport.y + (selected.y + 124) * viewport.zoom).toBeCloseTo(box.height - 16)
  })
})

describe("clampViewportToNodes", () => {
  const freeArea = { left: 0, right: 1000, top: 60, bottom: 800 }
  const nodes = [
    { x: 24, y: 24, width: 260, height: 140 },
    { x: 744, y: 208, width: 260, height: 140 },
  ]

  it("returns null when at least one node intersects the free area by 48px", () => {
    expect(clampViewportToNodes({ x: 0, y: 60, zoom: 1 }, nodes, freeArea)).toBeNull()
  })

  it("clamps a diagonal top-right pan so the nearest node stays visible in the free area", () => {
    const clamped = clampViewportToNodes({ x: -1200, y: 1200, zoom: 1 }, nodes, freeArea)
    expect(clamped).not.toBeNull()
    const visible = nodes.some((node) => {
      const left = node.x * clamped!.zoom + clamped!.x
      const right = (node.x + node.width) * clamped!.zoom + clamped!.x
      const top = node.y * clamped!.zoom + clamped!.y
      const bottom = (node.y + node.height) * clamped!.zoom + clamped!.y
      const overlapX = Math.min(right, freeArea.right) - Math.max(left, freeArea.left)
      const overlapY = Math.min(bottom, freeArea.bottom) - Math.max(top, freeArea.top)
      return overlapX >= 47.5 && overlapY >= 47.5
    })
    expect(visible).toBe(true)
  })
})
