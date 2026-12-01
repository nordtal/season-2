import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { fitView, gridStep, PlanView, type PlanPolygon } from "@/components/steward/settings-kit/plan-view"
import { TooltipProvider } from "@/components/ui/tooltip"

afterEach(cleanup)

const SQUARE: PlanPolygon = {
  id: "0",
  label: "Spawn",
  corners: [
    { x: 0, z: 0 },
    { x: 100, z: 0 },
    { x: 100, z: 100 },
    { x: 0, z: 100 },
  ],
}

describe("the plan's view", () => {
  it("centres on the shapes and scales the wider side into the frame less its padding", () => {
    const view = fitView(
      [
        { x: -100, z: 0 },
        { x: 300, z: 100 },
      ],
      { width: 896, height: 496 },
    )
    expect(view).toEqual({ x: 100, z: 50, scale: 2 })
    expect(fitView([], { width: 896, height: 496 })).toEqual({ x: 0, z: 0, scale: 1 })
  })

  it("spaces grid lines by 1, 2 or 5 times a power of ten, at least 64 pixels apart", () => {
    expect(gridStep(1)).toBe(100)
    expect(gridStep(2)).toBe(50)
    expect(gridStep(4)).toBe(20)
    expect(gridStep(0.05)).toBe(2000)
  })
})

function draw(handlers: Partial<Parameters<typeof PlanView>[0]> = {}) {
  const props = {
    onSelect: vi.fn<Parameters<typeof PlanView>[0]["onSelect"]>(),
    onMoveCorner: vi.fn<Parameters<typeof PlanView>[0]["onMoveCorner"]>(),
    onInsertCorner: vi.fn<Parameters<typeof PlanView>[0]["onInsertCorner"]>(),
    onRemoveCorner: vi.fn<Parameters<typeof PlanView>[0]["onRemoveCorner"]>(),
  }
  render(
    <TooltipProvider>
      <PlanView
        label="Plan of nordtal"
        circles={[]}
        polygons={[SQUARE]}
        selection={{ polygon: "0" }}
        {...props}
        {...handlers}
      />
    </TooltipProvider>,
  )
  return props
}

describe("the plan's corners", () => {
  it("move by one block with an arrow key and by ten with Shift", () => {
    const { onMoveCorner } = draw()
    const corner = screen.getByRole("button", { name: /Corner 2 of Spawn/ })
    fireEvent.keyDown(corner, { key: "ArrowRight" })
    fireEvent.keyDown(corner, { key: "ArrowUp", shiftKey: true })
    expect(onMoveCorner.mock.calls).toEqual([
      ["0", 1, { x: 101, z: 0 }],
      ["0", 1, { x: 100, z: -10 }],
    ])
  })

  it("add one halfway to the next corner with Insert and remove one with Delete", () => {
    const { onInsertCorner, onRemoveCorner } = draw()
    const corner = screen.getByRole("button", { name: /Corner 4 of Spawn/ })
    fireEvent.keyDown(corner, { key: "Insert" })
    fireEvent.keyDown(corner, { key: "Delete" })
    expect(onInsertCorner.mock.calls).toEqual([["0", 3, { x: 0, z: 50 }]])
    expect(onRemoveCorner.mock.calls).toEqual([["0", 3]])
  })

  it("stay where they are while the plan is read-only", () => {
    const { onMoveCorner } = draw({ disabled: true })
    fireEvent.keyDown(screen.getByRole("button", { name: /Corner 1 of Spawn/ }), { key: "ArrowRight" })
    expect(onMoveCorner).not.toHaveBeenCalled()
  })
})
