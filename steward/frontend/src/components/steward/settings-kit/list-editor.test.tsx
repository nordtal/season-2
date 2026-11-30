import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { ListEditor, moved } from "@/components/steward/settings-kit/list-editor"
import { TooltipProvider } from "@/components/ui/tooltip"

afterEach(cleanup)

const ROWS = ["Stone", "Iron", "Diamond"]

function draw(onMove = vi.fn<(from: number, to: number) => void>()) {
  render(
    <TooltipProvider>
      <ListEditor
        label="Awards"
        rows={ROWS}
        rowKey={(row) => row}
        rowName={(row) => row}
        empty="No awards"
        columns={[
          {
            key: "name",
            header: "Name",
            track: "minmax(0,1fr)",
            render: (row) => <input aria-label={row} defaultValue={row} />,
          },
        ]}
        onMove={onMove}
      />
    </TooltipProvider>,
  )
  return onMove
}

describe("the list editor", () => {
  it("moves an entry within the list", () => {
    expect(moved(ROWS, 0, 2)).toEqual(["Iron", "Diamond", "Stone"])
    expect(moved(ROWS, 2, 0)).toEqual(["Diamond", "Stone", "Iron"])
  })

  it("moves a row with Alt and an arrow key, and not past either end", () => {
    const onMove = draw()
    fireEvent.keyDown(screen.getByRole("textbox", { name: "Iron" }), { key: "ArrowDown", altKey: true })
    fireEvent.keyDown(screen.getByRole("textbox", { name: "Stone" }), { key: "ArrowUp", altKey: true })
    expect(onMove.mock.calls).toEqual([[1, 2]])
  })

  it("moves the keyboard down a column with Enter and up with Shift", () => {
    draw()
    const iron = screen.getByRole("textbox", { name: "Iron" })
    iron.focus()
    fireEvent.keyDown(iron, { key: "Enter" })
    expect(document.activeElement).toBe(screen.getByRole("textbox", { name: "Diamond" }))
    fireEvent.keyDown(screen.getByRole("textbox", { name: "Diamond" }), { key: "Enter", shiftKey: true })
    expect(document.activeElement).toBe(iron)
  })

  it("names each row's actions by the row, and disables a move past an end", () => {
    draw()
    expect(screen.getByRole("button", { name: "Move Stone up" })).toHaveProperty("disabled", true)
    expect(screen.getByRole("button", { name: "Move Diamond down" })).toHaveProperty("disabled", true)
    expect(screen.getByRole("button", { name: "Move Iron up" })).toHaveProperty("disabled", false)
  })
})
