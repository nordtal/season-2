import { readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"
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

describe("DataTable card-mode grid and row focus clearance", () => {
  it("marks labelled end cells for right-packing and keeps shared CSS rules for card-mode grid and focus clearance", () => {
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

    const countCell = document.querySelector('td[data-label="Count"]')
    expect(countCell?.getAttribute("data-phone")).toBe("end")
    expect(countCell?.hasAttribute("data-labelled")).toBe(true)

    const indexCssPath = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../index.css")
    const css = readFileSync(indexCssPath, "utf8")
    expect(css).toMatch(/\.steward-table\s+tbody\s+td\s*\{[^}]*padding-block:\s*(?!0\b)[^;]+;/s)
    expect(css).toMatch(
      /\.steward-table\s+td\[data-phone="end"\]\[data-labelled\]\s*\{[^}]*grid-template-columns:\s*auto\s+auto;[^}]*justify-content:\s*end;/s,
    )
  })
})
