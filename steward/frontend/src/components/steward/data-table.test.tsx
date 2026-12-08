import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, beforeAll, describe, expect, it, vi } from "vitest"

import { DataTable, type Column, type Sort } from "@/components/steward/data-table"

type Item = { id: string; name: string; count: number }

const COLUMNS: Column<Item>[] = [
  { head: "Name", sortKey: "name", phone: { line: 1, side: "start" }, render: (item) => item.name },
  { head: "Count", sortKey: "count", phone: { line: 1, side: "end" }, render: (item) => item.count },
]

const ROWS: Item[] = [
  { id: "1", name: "Alpha", count: 5 },
  { id: "2", name: "Beta", count: 2 },
]

beforeAll(() => {
  if (!Element.prototype.hasPointerCapture) Element.prototype.hasPointerCapture = () => false
  if (!Element.prototype.setPointerCapture) Element.prototype.setPointerCapture = () => {}
  if (!Element.prototype.releasePointerCapture) Element.prototype.releasePointerCapture = () => {}
  if (!Element.prototype.scrollIntoView) Element.prototype.scrollIntoView = () => {}
})

afterEach(cleanup)

describe("DataTable card-mode sorting", () => {
  it("renders narrow-screen sort controls that switch sort column and direction", () => {
    const onSortChange = vi.fn<(sort: Sort) => void>()
    render(
      <DataTable
        columns={COLUMNS}
        rows={ROWS}
        rowKey={(item) => item.id}
        sort={{ key: "name", descending: true }}
        onSortChange={onSortChange}
      />,
    )

    const sortBar = document.querySelector('[data-slot="table-card-sort"]')
    expect(sortBar).toBeTruthy()
    expect(sortBar?.className).toContain("@rows:hidden")

    const direction = screen.getByRole("button", { name: "Sort ascending" })
    fireEvent.click(direction)
    expect(onSortChange).toHaveBeenCalledWith({ key: "name", descending: false })

    const trigger = screen.getByRole("combobox", { name: "Sort by" })
    fireEvent.click(trigger)
    fireEvent.click(screen.getByRole("option", { name: "Count" }))
    expect(onSortChange).toHaveBeenCalledWith({ key: "count", descending: true })
  })

  it("omits card-mode sort controls when no column is sortable", () => {
    render(
      <DataTable
        columns={[{ head: "Name", phone: { line: 1, side: "start" }, render: (item) => item.name }]}
        rows={ROWS}
        rowKey={(item) => item.id}
      />,
    )

    expect(document.querySelector('[data-slot="table-card-sort"]')).toBeNull()
  })
})

describe("DataTable card-mode grid and uniform row height", () => {
  it("keeps body cells at the shared row height and marks labelled end cells for card-mode right-packing", () => {
    render(
      <DataTable
        columns={[
          { head: "Name", phone: { line: 1, side: "wide" }, render: (item) => item.name },
          { head: "Count", end: true, phone: { line: 2, side: "end", labelled: true }, render: (item) => item.count },
        ]}
        rows={ROWS}
        rowKey={(item) => item.id}
      />,
    )

    const nameCell = document.querySelector('td[data-label="Name"]')
    expect(nameCell?.className).toContain("h-(--row-height)")
    expect(nameCell?.className).toContain("py-0")

    const countCell = document.querySelector('td[data-label="Count"]')
    expect(countCell?.className).toContain("h-(--row-height)")
    expect(countCell?.getAttribute("data-phone")).toBe("end")
    expect(countCell?.hasAttribute("data-labelled")).toBe(true)
  })
})

describe("DataTable keyboard", () => {
  it("walks the rows with J and K and opens the selected one with Enter", () => {
    const onRowClick = vi.fn<(item: Item) => void>()
    render(<DataTable columns={COLUMNS} rows={ROWS} rowKey={(item) => item.id} onRowClick={onRowClick} keyboard={{}} />)

    fireEvent.keyDown(document.body, { key: "j" })
    fireEvent.keyDown(document.activeElement ?? document.body, { key: "j" })
    const beta = screen.getByText("Beta").closest("tr")
    expect(beta?.hasAttribute("data-selected")).toBe(true)
    expect(document.activeElement).toBe(beta)

    fireEvent.keyDown(document.activeElement ?? document.body, { key: "k" })
    expect(screen.getByText("Alpha").closest("tr")?.hasAttribute("data-selected")).toBe(true)

    fireEvent.keyDown(document.activeElement ?? document.body, { key: "Enter" })
    expect(onRowClick).toHaveBeenCalledWith(ROWS[0])
  })

  it("leaves the keys alone on a table that is not the page's main list", () => {
    const onRowClick = vi.fn<(item: Item) => void>()
    render(<DataTable columns={COLUMNS} rows={ROWS} rowKey={(item) => item.id} onRowClick={onRowClick} />)

    fireEvent.keyDown(document.body, { key: "j" })
    expect(document.querySelector("[data-selected]")).toBeNull()
  })

  it("adopts the clamped row key and restores focus when the focused selected row vanishes on live refetch", () => {
    const onRowClick = vi.fn<(item: Item) => void>()
    const three: Item[] = [
      { id: "1", name: "Alpha", count: 5 },
      { id: "2", name: "Beta", count: 2 },
      { id: "3", name: "Gamma", count: 9 },
    ]
    const view = render(
      <DataTable columns={COLUMNS} rows={three} rowKey={(item) => item.id} onRowClick={onRowClick} keyboard={{}} />,
    )

    fireEvent.keyDown(document.body, { key: "j" })
    fireEvent.keyDown(document.activeElement ?? document.body, { key: "j" })
    const beta = screen.getByText("Beta").closest("tr")
    expect(beta?.hasAttribute("data-selected")).toBe(true)
    expect(document.activeElement).toBe(beta)

    // Beta vanishes on live refetch -> selection clamps to Gamma and restores focus there.
    view.rerender(
      <DataTable
        columns={COLUMNS}
        rows={[three[0], three[2]]}
        rowKey={(item) => item.id}
        onRowClick={onRowClick}
        keyboard={{}}
      />,
    )
    const gamma = screen.getByText("Gamma").closest("tr")
    expect(gamma?.hasAttribute("data-selected")).toBe(true)
    expect(document.activeElement).toBe(gamma)

    // If Beta reappears in a later refetch, selection stays on the adopted Gamma row.
    view.rerender(
      <DataTable columns={COLUMNS} rows={three} rowKey={(item) => item.id} onRowClick={onRowClick} keyboard={{}} />,
    )
    expect(screen.getByText("Gamma").closest("tr")?.hasAttribute("data-selected")).toBe(true)
    expect(screen.getByText("Beta").closest("tr")?.hasAttribute("data-selected")).toBe(false)
  })

  it("does not steal focus when the selected row vanishes while focus is elsewhere", () => {
    const onRowClick = vi.fn<(item: Item) => void>()
    const view = render(
      <div>
        <input aria-label="Outside" />
        <DataTable columns={COLUMNS} rows={ROWS} rowKey={(item) => item.id} onRowClick={onRowClick} keyboard={{}} />
      </div>,
    )

    fireEvent.keyDown(document.body, { key: "j" })
    const outside = screen.getByLabelText("Outside")
    outside.focus()
    expect(document.activeElement).toBe(outside)

    view.rerender(
      <div>
        <input aria-label="Outside" />
        <DataTable
          columns={COLUMNS}
          rows={[ROWS[1]]}
          rowKey={(item) => item.id}
          onRowClick={onRowClick}
          keyboard={{}}
        />
      </div>,
    )
    expect(screen.getByText("Beta").closest("tr")?.hasAttribute("data-selected")).toBe(true)
    expect(document.activeElement).toBe(outside)
  })
})
