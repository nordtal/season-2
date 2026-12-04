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
  return (
    <>
      <p>{`${state.filter("world")}|${state.sort.key}|${state.sort.descending}|${state.pageIndex}`}</p>
      <p>{`typed:${state.q}|settled:${state.settled}|after:${state.after ?? ""}`}</p>
    </>
  )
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
  return { history, router }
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
    const { history } = draw("/list?tab=x&after=c2")
    await screen.findByText("|name|false|1")
    act(() => seen.state?.setFilter("world", "end"))
    await waitFor(() => expect(history.location.search).toBe("?tab=x&world=end"))
    expect(await screen.findByText("end|name|false|0")).toBeTruthy()

    act(() => seen.state?.setSort({ key: "name", descending: true }))
    await waitFor(() => expect(history.location.search).toBe("?tab=x&world=end&sort=-name"))
    act(() => seen.state?.setSort({ key: "name", descending: false }))
    await waitFor(() => expect(history.location.search).toBe("?tab=x&world=end"))
  })

  it("follows a query and a cursor that a navigation brings, and keeps them in the URL", async () => {
    const { history } = draw("/list?q=old")
    await screen.findByText("typed:old|settled:old|after:")
    act(() => history.push("/list?q=new&after=c2"))
    expect(await screen.findByText("typed:new|settled:new|after:c2")).toBeTruthy()
    await new Promise((resolve) => setTimeout(resolve, 400))
    expect(history.location.search).toBe("?q=new&after=c2")
    expect(screen.getByText("typed:new|settled:new|after:c2")).toBeTruthy()
  })

  it("keeps the page's number and earlier cursors across a reload, so Previous goes back one page", async () => {
    const { history } = draw("/list")
    await screen.findByText("|name|false|0")
    act(() => seen.state?.nextPage("c1"))
    await screen.findByText("|name|false|1")
    act(() => seen.state?.nextPage("c2"))
    await screen.findByText("|name|false|2")
    expect(history.location.search).toBe("?after=c2&page=3")

    const reloaded = history.location
    cleanup()
    const again = createMemoryHistory({ initialEntries: [reloaded.href] })
    again.replace(reloaded.href, reloaded.state)
    const root = createRootRoute()
    const page = createRoute({
      getParentRoute: () => root,
      path: "/list",
      component: List,
      validateSearch: (raw: Record<string, unknown>) => listSearch(raw, FILTERS),
    })
    render(<RouterProvider router={createRouter({ routeTree: root.addChildren([page]), history: again })} />)
    await screen.findByText("|name|false|2")
    act(() => seen.state?.previousPage())
    await screen.findByText("|name|false|1")
    expect(again.location.search).toBe("?after=c1&page=2")
  })

  it("starts over at the first page on Previous from a shared link that names no earlier cursors", async () => {
    const { history } = draw("/list?after=c2&page=3")
    await screen.findByText("|name|false|2")
    act(() => seen.state?.previousPage())
    await screen.findByText("|name|false|0")
    expect(history.location.search).toBe("")
  })

  it("clears facets without losing a pending search", async () => {
    const { history } = draw("/list?q=old&world=end&sort=-name&after=c2")
    await screen.findByText("typed:old|settled:old|after:c2")
    act(() => seen.state?.setQ("new"))
    act(() => seen.state?.clearFilters())
    await waitFor(() => expect(history.location.search).toBe("?q=new&sort=-name"))
  })

  it("clears a pending and committed search immediately, keeping facets and order", async () => {
    const { history } = draw("/list?q=old&world=end&sort=-name&after=c2")
    await screen.findByText("typed:old|settled:old|after:c2")
    act(() => seen.state?.setQ("new"))
    act(() => seen.state?.setQ(""))
    expect(history.location.search).toBe("?world=end&sort=-name")
    await screen.findByText("typed:|settled:|after:")
    await new Promise((resolve) => setTimeout(resolve, 200))
    expect(history.location.search).toBe("?world=end&sort=-name")
  })
})
