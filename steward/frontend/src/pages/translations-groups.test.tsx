import { act, cleanup, fireEvent, screen, within } from "@testing-library/react"
import { afterEach, expect, it, vi } from "vitest"

import { backend, draw, listing, Page, text } from "@/pages/translations.fixtures"

afterEach(() => {
  cleanup()
  sessionStorage.clear()
  vi.unstubAllGlobals()
})

it("moves focus from a disclosure to its rows and restores saved collapse after searching", async () => {
  vi.stubGlobal("fetch", backend(listing([text({ key: "a", name: "Alpha" }), text({ key: "b", name: "Beta" })])))
  draw(<Page />)
  await screen.findByRole("button", { name: "Alpha" })
  const list = screen.getByRole("list", { name: "Translations" })
  const header = within(list).getByRole("button", { expanded: true })
  header.focus()
  fireEvent.keyDown(header, { key: "ArrowDown" })
  expect(document.activeElement).toBe(within(list).getByRole("button", { name: "Alpha" }))

  fireEvent.keyDown(header, { key: "ArrowLeft" })
  expect(header.getAttribute("aria-expanded")).toBe("false")
  expect(within(list).queryByRole("button", { name: "Alpha" })).toBeNull()

  const search = screen.getByRole("searchbox", { name: "Search the texts" })
  fireEvent.change(search, { target: { value: "Alpha" } })
  expect(await within(list).findByRole("button", { name: "Alpha" })).toBeDefined()
  fireEvent.change(search, { target: { value: "" } })
  expect(header.getAttribute("aria-expanded")).toBe("false")
})

it("offers independent search and scope resets when Blocks has no search results", async () => {
  vi.stubGlobal("fetch", backend(listing([text({ key: "a", name: "Alpha" })])))
  draw(<Page />)
  await screen.findByRole("button", { name: "Alpha" })
  fireEvent.click(screen.getByText("Blocks", { exact: true }))
  const search = screen.getByRole("searchbox", { name: "Search the texts" })
  fireEvent.change(search, { target: { value: "unmatched" } })
  fireEvent.click(await screen.findByRole("button", { name: "Show all" }))
  expect(document.activeElement).toBe(search)
  expect(search).toHaveProperty("value", "unmatched")
})

it("keeps a focused item mounted past the overscan and returns focus to its collapsed group", async () => {
  const many = Array.from({ length: 60 }, (_, index) =>
    text({ key: `row-${index}`, name: `Item ${index}`, section: ["Many"] }),
  )
  vi.stubGlobal("fetch", backend(listing(many)))
  const { container } = draw(<Page />)
  const row = await screen.findByRole("button", { name: "Item 0" })
  const header = within(screen.getByRole("list", { name: "Translations" })).getByRole("button", { expanded: true })
  act(() => row.focus())

  const viewport = container.querySelector('[data-slot="translations-virtual-list"]')
  if (!viewport) throw new Error("Missing list viewport")
  fireEvent.scroll(viewport, { target: { scrollTop: 1400 } })
  expect(document.activeElement).toBe(row)

  fireEvent.click(header)
  expect(document.activeElement).toBe(header)
  expect(header.getAttribute("aria-expanded")).toBe("false")
})
