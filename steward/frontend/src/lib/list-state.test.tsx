import { createMemoryHistory, createRootRoute, createRoute, createRouter, RouterProvider } from "@tanstack/react-router"
import { act, cleanup, render, screen, waitFor } from "@testing-library/react"
import { useEffect } from "react"
import { afterEach, describe, expect, it } from "vitest"

import { listSearch, useListState, type ListState } from "@/lib/list-state"

const FILTERS = ["world"] as const
const seen: { state?: ListState<"world"> } = {}

function List() {
  const state = useListState({ filters: FILTERS, sort: { key: "name", descending: false } })
  useEffect(() => {
    seen.state = state
  })
  return <p>{`${state.filter("world")}|${state.sort.key}|${state.sort.descending}|${state.pageIndex}`}</p>
}

function draw(at: string) {
  const root = createRootRoute()
  const page = createRoute({
    getParentRoute: () => root,
    path: "/list",
    component: List,
    validateSearch: (raw: Record<string, unknown>) => ({
      tab: raw.tab === "x" ? "x" : undefined,
      ...listSearch(raw, FILTERS),
    }),
  })
  const history = createMemoryHistory({ initialEntries: [at] })
  const router = createRouter({ routeTree: root.addChildren([page]), history })
  render(<RouterProvider router={router} />)
  return history
}

afterEach(() => {
  cleanup()
  seen.state = undefined
})

describe("listSearch", () => {
  it("keeps only the list's keys and reads a number the router parsed as text", () => {
    expect(listSearch({ q: 12, world: "nether", other: "x", sort: "" }, FILTERS)).toEqual({ q: "12", world: "nether" })
  })
})

describe("useListState", () => {
  it("opens on the filters, order and page the URL names", async () => {
    draw("/list?world=nether&sort=-version&after=c2")
    expect(await screen.findByText("nether|version|true|1")).toBeTruthy()
  })

  it("writes a filter and an order to the URL, keeps other keys and goes back to the first page", async () => {
    const history = draw("/list?tab=x&after=c2")
    await screen.findByText("|name|false|1")
    act(() => seen.state?.setFilter("world", "end"))
    await waitFor(() => expect(history.location.search).toBe("?tab=x&world=end"))
    expect(await screen.findByText("end|name|false|0")).toBeTruthy()

    act(() => seen.state?.setSort({ key: "name", descending: true }))
    await waitFor(() => expect(history.location.search).toBe("?tab=x&world=end&sort=-name"))
    act(() => seen.state?.setSort({ key: "name", descending: false }))
    await waitFor(() => expect(history.location.search).toBe("?tab=x&world=end"))
  })
})
