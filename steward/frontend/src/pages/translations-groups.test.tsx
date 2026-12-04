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

it("walks rows and group headers by keyboard and jumps straight to the next group", async () => {
  vi.stubGlobal(
    "fetch",
    backend(
      listing([
        text({ key: "first.a", name: "Alpha", section: ["First", "One"] }),
        text({ key: "first.b", name: "Beta", section: ["First", "One"] }),
        text({ key: "second.c", name: "Gamma", section: ["Second", "Two"] }),
      ]),
    ),
  )
  draw(<Page />)
  const list = await screen.findByRole("list", { name: "Translations" })
  const alpha = await within(list).findByRole("button", { name: "Alpha" })
  const [first, second] = within(list).getAllByRole("button", { expanded: true })

  act(() => alpha.focus())
  fireEvent.keyDown(alpha, { key: "ArrowDown" })
  const beta = within(list).getByRole("button", { name: "Beta" })
  expect(document.activeElement).toBe(beta)
  expect(beta.getAttribute("aria-current")).toBe("true")

  fireEvent.keyDown(beta, { key: "ArrowLeft" })
  expect(document.activeElement).toBe(first)

  fireEvent.keyDown(first, { key: "ArrowDown", altKey: true })
  expect(document.activeElement).toBe(second)
  expect(beta.getAttribute("aria-current")).toBe("true")

  fireEvent.keyDown(second, { key: "ArrowRight" })
  const gamma = within(list).getByRole("button", { name: "Gamma" })
  expect(document.activeElement).toBe(gamma)
  expect(gamma.getAttribute("aria-current")).toBe("true")

  fireEvent.keyDown(gamma, { key: "Home" })
  expect(document.activeElement).toBe(first)
  fireEvent.keyDown(first, { key: "ArrowUp", altKey: true })
  expect(document.activeElement).toBe(first)
})
