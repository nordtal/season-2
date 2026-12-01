import { cleanup, fireEvent, render, screen, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { NumberBox } from "@/components/steward/settings-kit/fields"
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

  it("keeps column headers in the accessibility tree and labels editable cells without wrapping preview cells", () => {
    const tiers = [
      { days: 30, cents: 500 },
      { days: 90, cents: 1300 },
    ]
    render(
      <TooltipProvider>
        <ListEditor
          label="Price tiers"
          rows={tiers}
          rowKey={(_, index) => String(index)}
          rowName={(row) => `${row.days} days`}
          empty="No tiers"
          columns={[
            {
              key: "days",
              header: "Days",
              track: "minmax(6rem,1fr)",
              render: (row, index) => (
                <NumberBox id={`tier-${index}-days`} value={row.days} whole onChange={() => {}} />
              ),
            },
            {
              key: "price-cents",
              header: "Price in cents",
              track: "minmax(7rem,1fr)",
              render: (row) => <input type="number" defaultValue={row.cents} />,
            },
            {
              key: "preview",
              header: "EUR",
              track: "minmax(5rem,auto)",
              render: (row, index) => (
                <span id={index === 0 ? "preview" : undefined}>{(row.cents / 100).toFixed(2)} €</span>
              ),
            },
          ]}
        />
      </TooltipProvider>,
    )

    const daysHeader = screen.getByRole("columnheader", { name: "Days" })
    expect(screen.getByRole("columnheader", { name: "Price in cents" })).toBeTruthy()
    expect(screen.getByRole("columnheader", { name: "EUR" })).toBeTruthy()
    expect(daysHeader.parentElement?.className).not.toMatch(/\bhidden\b/)

    const dataRows = screen.getAllByRole("row").slice(1)
    expect(dataRows).toHaveLength(2)

    const firstRow = within(dataRows[0])
    expect(firstRow.getByLabelText("Days")).toBe(firstRow.getByRole("textbox", { name: "Days" }))
    expect(firstRow.getByLabelText("Price in cents")).toBe(firstRow.getByRole("spinbutton", { name: "Price in cents" }))

    const secondRow = within(dataRows[1])
    expect(secondRow.getByLabelText("Days")).toBe(secondRow.getByRole("textbox", { name: "Days" }))
    expect(secondRow.getByLabelText("Price in cents")).toBe(
      secondRow.getByRole("spinbutton", { name: "Price in cents" }),
    )

    const previewCell = dataRows[0].querySelector('[data-cell="preview"]')
    expect(previewCell?.querySelector("#preview")).not.toBeNull()
    expect(previewCell?.querySelector("label")).toBeNull()
    expect(dataRows[1].querySelector('[data-cell="preview"] label')).toBeNull()
  })

  it("keeps position cells aligned with column headers and hides the mobile position badge from assistive tech", () => {
    draw()
    const [headerRow, firstDataRow] = screen.getAllByRole("row")
    expect(within(firstDataRow).getAllByRole("cell")).toHaveLength(
      within(headerRow).getAllByRole("columnheader").length,
    )
    const positionCell = within(firstDataRow).getAllByRole("cell")[0]
    expect(positionCell.className).toMatch(/\bmax-sm:sr-only\b/)
    expect(positionCell.className).not.toMatch(/\bhidden\b/)
    expect(within(firstDataRow).getByText("#1").getAttribute("aria-hidden")).toBe("true")
  })
})
