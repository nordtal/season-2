import { cleanup, fireEvent, render, screen, within } from "@testing-library/react"
import { useState } from "react"
import { afterEach, describe, expect, it } from "vitest"

import { CornersEditor } from "@/components/steward/settings-kit/corners-editor"
import type { PlanPoint } from "@/components/steward/settings-kit/plan-view"
import { TooltipProvider } from "@/components/ui/tooltip"

afterEach(() => {
  cleanup()
  window.sessionStorage.clear()
})

const SAVED: PlanPoint[] = [
  { x: 100, z: 200 },
  { x: 300, z: 200 },
  { x: 300, z: 400 },
  { x: 100, z: 400 },
]

function Harness({
  initial = SAVED,
  saved = SAVED,
  scopeKey = "test-area",
  revision = "r1",
  importToken = 0,
}: {
  initial?: PlanPoint[]
  saved?: PlanPoint[]
  scopeKey?: string
  revision?: string
  importToken?: number
}) {
  const [rows, setRows] = useState<PlanPoint[]>(initial)
  const [selected, setSelected] = useState<number | undefined>(0)
  return (
    <TooltipProvider>
      <CornersEditor
        selected={selected}
        onSelect={setSelected}
        corners={{
          id: "corners-test",
          scopeKey,
          revision,
          savedRows: saved,
          importToken,
          label: "Corners",
          rows,
          disabled: false,
          cornerId: (idx, axis) => `corner-${idx}-${axis}`,
          cornerError: () => undefined,
          onCornerChange: (idx, axis, value) =>
            setRows((prev) => prev.map((row, i) => (i === idx ? { ...row, [axis]: value } : row))),
          onCornerProblem: () => {},
          onChange: setRows,
          onStart: () => setRows(SAVED),
        }}
      />
    </TooltipProvider>
  )
}

describe("CornersEditor per-axis undo, keys and restore", () => {
  it("shows no marker on saved non-default corners until edited, then reverts one axis only", () => {
    render(<Harness />)

    expect(screen.queryByRole("button", { name: /Revert corner/ })).toBeNull()
    expect(screen.queryByText("Moved")).toBeNull()

    const x2 = screen.getByRole("textbox", { name: "Corner 2 X" })
    const z2 = screen.getByRole("textbox", { name: "Corner 2 Z" })
    fireEvent.change(x2, { target: { value: "350" } })
    fireEvent.change(z2, { target: { value: "250" } })

    const revertX = screen.getByRole("button", { name: "Revert corner 2 X to 300" })
    expect(screen.getByRole("button", { name: "Revert corner 2 Z to 200" })).toBeTruthy()

    fireEvent.click(revertX)
    expect(x2).toHaveProperty("value", "300")
    expect(z2).toHaveProperty("value", "250")
    expect(screen.queryByRole("button", { name: "Revert corner 2 X to 300" })).toBeNull()
    expect(screen.getByRole("button", { name: "Revert corner 2 Z to 200" })).toBeTruthy()
  })

  it("tracks stable keys across move and sessionStorage reload, showing Moved and restoring removed corners", () => {
    const { unmount } = render(<Harness />)

    // Move corner 2 up to position 1 via Alt+ArrowUp inside its input.
    const x2 = screen.getByRole("textbox", { name: "Corner 2 X" })
    fireEvent.keyDown(x2, { key: "ArrowUp", altKey: true })

    expect(screen.getAllByText("Moved")).toHaveLength(2)
    // Edit the moved corner 2 (now at index 0, originally X=300) and reload the component.
    const x1AfterMove = screen.getByRole("textbox", { name: "Corner 1 X" })
    expect(x1AfterMove).toHaveProperty("value", "300")
    fireEvent.change(x1AfterMove, { target: { value: "399" } })
    expect(screen.getByRole("button", { name: "Revert corner 1 X to 300" })).toBeTruthy()

    const movedRows = [
      { x: 399, z: 200 },
      { x: 100, z: 200 },
      { x: 300, z: 400 },
      { x: 100, z: 400 },
    ]
    unmount()

    render(<Harness initial={movedRows} />)
    expect(screen.getAllByText("Moved")).toHaveLength(2)
    const revertAfterReload = screen.getByRole("button", { name: "Revert corner 1 X to 300" })
    fireEvent.click(revertAfterReload)
    expect(screen.getByRole("textbox", { name: "Corner 1 X" })).toHaveProperty("value", "300")
  })

  it("shows Restore for a removed saved corner and reinserts it after its nearest surviving predecessor", () => {
    render(<Harness />)

    // Add a new corner so row 3 can be removed (kept >= 3 corners).
    fireEvent.click(screen.getByRole("button", { name: "Add" }))
    expect(screen.getByLabelText("New corner 5")).toBeTruthy()

    // Remove saved corner 3 (index 2, x=300, z=400) via keyboard Delete inside its cell or RowActions.
    const table = screen.getByRole("table", { name: "Corners" })
    const rows = within(table).getAllByRole("row")
    // Header + 5 data rows; row index 3 is saved corner 3.
    const actionsBtn = within(rows[3]).getByRole("button", { name: "Actions" })
    fireEvent.pointerDown(actionsBtn, { button: 0 })
    fireEvent.click(screen.getByRole("menuitem", { name: "Remove Corner 3" }))

    const restoreBtn = screen.getByRole("button", { name: "Restore corner 3" })
    fireEvent.click(restoreBtn)

    // Saved corner 3 (300, 400) should be reinserted right after saved corner 2 (index 2 again).
    expect(screen.getByRole("textbox", { name: "Corner 3 X" })).toHaveProperty("value", "300")
    expect(screen.getByRole("textbox", { name: "Corner 3 Z" })).toHaveProperty("value", "400")
    expect(screen.queryByRole("button", { name: "Restore corner 3" })).toBeNull()
  })

  it("shows Revert area after an in-game import and restores the saved polygon", () => {
    const imported: PlanPoint[] = [
      { x: 10, z: 20 },
      { x: 50, z: 20 },
      { x: 50, z: 60 },
    ]
    function ImportHarness() {
      const [rows, setRows] = useState<PlanPoint[]>(SAVED)
      const [token, setToken] = useState(0)
      return (
        <TooltipProvider>
          <button
            type="button"
            onClick={() => {
              setRows(imported)
              setToken((n) => n + 1)
            }}
          >
            Simulate import
          </button>
          <CornersEditor
            selected={0}
            onSelect={() => {}}
            corners={{
              id: "corners-import",
              scopeKey: "test-import",
              revision: "r1",
              savedRows: SAVED,
              importToken: token,
              label: "Corners",
              rows,
              disabled: false,
              cornerId: (idx, axis) => `imp-${idx}-${axis}`,
              cornerError: () => undefined,
              onCornerChange: () => {},
              onCornerProblem: () => {},
              onChange: setRows,
              onStart: () => setRows(SAVED),
            }}
          />
        </TooltipProvider>
      )
    }

    render(<ImportHarness />)
    fireEvent.click(screen.getByRole("button", { name: "Simulate import" }))

    const revertArea = screen.getByRole("button", { name: "Revert area" })
    expect(screen.queryByRole("button", { name: /Revert corner/ })).toBeNull()

    fireEvent.click(revertArea)
    expect(screen.getByRole("textbox", { name: "Corner 1 X" })).toHaveProperty("value", "100")
    expect(screen.getByRole("textbox", { name: "Corner 4 Z" })).toHaveProperty("value", "400")
  })
})
