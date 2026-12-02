import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { fitView, gridStep, PlanView, polygonArea, type PlanPolygon } from "@/components/steward/settings-kit/plan-view"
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

  it("paints smaller polygons above a larger selected polygon and its corner hit targets", () => {
    const inner: PlanPolygon = {
      id: "inner",
      label: "Departure",
      corners: [
        { x: 20, z: 20 },
        { x: 40, z: 20 },
        { x: 40, z: 40 },
        { x: 20, z: 40 },
      ],
    }
    const outer: PlanPolygon = {
      id: "outer",
      label: "Expanse",
      corners: [
        { x: 0, z: 0 },
        { x: 200, z: 0 },
        { x: 200, z: 200 },
        { x: 0, z: 200 },
      ],
    }
    expect(polygonArea(outer.corners)).toBe(40000)
    expect(polygonArea(inner.corners)).toBe(400)
    const { onSelect } = draw({ polygons: [inner, outer], selection: { polygon: "outer" } })

    const layers = [...document.querySelectorAll("[data-polygon], [data-corners-for]")]
    expect(layers.map((el) => el.getAttribute("data-polygon") ?? el.getAttribute("data-corners-for"))).toEqual([
      "outer",
      "outer",
      "inner",
    ])
    const innerShape = document.querySelector('[data-polygon="inner"] polygon')
    if (!innerShape) throw new Error("Missing inner polygon")
    fireEvent.pointerDown(innerShape)
    expect(onSelect).toHaveBeenCalledWith({ polygon: "inner" })
  })

  it("ignores plain wheel scroll and zooms only on Ctrl+Wheel with preventDefault", () => {
    draw()
    const frame = document.querySelector('[data-slot="plan-view"]')
    if (!(frame instanceof HTMLElement)) throw new Error("plan-view frame missing")

    const plain = new WheelEvent("wheel", { deltaY: -100, cancelable: true })
    frame.dispatchEvent(plain)
    expect(plain.defaultPrevented).toBe(false)

    const zoom = new WheelEvent("wheel", { deltaY: -100, ctrlKey: true, cancelable: true })
    frame.dispatchEvent(zoom)
    expect(zoom.defaultPrevented).toBe(true)
  })

  it("separates close marker labels so Duels spawn markers do not collide", () => {
    draw({
      polygons: [],
      selection: null,
      markers: [
        { id: "a", label: "Fighter start (first)", at: { x: 0, z: 0 } },
        { id: "b", label: "Fighter start (second)", at: { x: 2, z: 0 } },
        { id: "c", label: "Exit", at: { x: 1, z: 2 } },
      ],
    })
    const texts = [...document.querySelectorAll("g[aria-label] > text")].map((el) => ({
      text: el.textContent,
      x: Number(el.getAttribute("x")),
      y: Number(el.getAttribute("y")),
    }))
    expect(texts).toHaveLength(3)
    const ys = texts.map((entry) => entry.y)
    expect(new Set(ys).size).toBeGreaterThan(1)
  })
})
