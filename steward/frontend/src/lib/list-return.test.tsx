import {
  createBrowserHistory,
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
  RouterProvider,
} from "@tanstack/react-router"
import { act, cleanup, render, screen, waitFor } from "@testing-library/react"
import { useEffect, useState } from "react"
import { afterEach, describe, expect, it } from "vitest"

import { useListReturn } from "@/lib/list-return"

const control: { ready?: (ready: boolean) => void; mark?: (id: string) => void } = {}

function List() {
  const [ready, setReady] = useState(false)
  const returning = useListReturn(ready)
  useEffect(() => {
    control.ready = setReady
  }, [])
  useEffect(() => {
    control.mark = returning.mark
  })
  return (
    <main>
      <h1 tabIndex={-1}>Runs</h1>
      <div ref={returning.root} tabIndex={-1}>
        <input type="search" aria-label="Search" />
        <a href="/list" data-list-row="7" onClick={(event) => event.preventDefault()}>
          Run 7
        </a>
      </div>
    </main>
  )
}

function draw(row = "7") {
  const root = createRootRoute()
  const page = createRoute({ getParentRoute: () => root, path: "/list", component: List })
  const history = createMemoryHistory({ initialEntries: ["/list"] })
  if (row) history.replace("/list", { listRow: row })
  const router = createRouter({ routeTree: root.addChildren([page]), history })
  render(<RouterProvider router={router} />)
  return history
}

afterEach(() => {
  cleanup()
  control.ready = undefined
  control.mark = undefined
})

describe("useListReturn", () => {
  it("moves the focus from the page title the shell focused to the row that opened the detail", async () => {
    const history = draw()
    const title = await screen.findByRole("heading", { name: "Runs" })
    act(() => title.focus())
    act(() => control.ready?.(true))

    await waitFor(() => expect(document.activeElement).toBe(screen.getByRole("link", { name: "Run 7" })))
    expect(history.location.state.listRow).toBeUndefined()
  })

  it("keeps the focus on a field the operator focused while the list loaded", async () => {
    const history = draw()
    const search = await screen.findByRole("searchbox", { name: "Search" })
    act(() => search.focus())
    act(() => control.ready?.(true))

    await waitFor(() => expect(history.location.state.listRow).toBeUndefined())
    expect(document.activeElement).toBe(search)
  })

  it("keeps the row it marks on the list's entry for the return from the detail", async () => {
    const history = draw("")
    await screen.findByRole("heading", { name: "Runs" })
    act(() => control.ready?.(true))
    act(() => control.mark?.("7"))

    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(history.location.state.listRow).toBe("7")
  })

  it("writes the mark to the browser entry before a link pushes the detail in the same click", async () => {
    window.history.replaceState(null, "", "/list")
    const history = createBrowserHistory()
    const root = createRootRoute()
    const page = createRoute({ getParentRoute: () => root, path: "/list", component: List })
    const router = createRouter({ routeTree: root.addChildren([page]), history })
    render(<RouterProvider router={router} />)
    await screen.findByRole("heading", { name: "Runs" })

    act(() => {
      control.mark?.("7")
      history.push("/runs/7")
    })
    await waitFor(() => expect(window.location.pathname).toBe("/runs/7"))
    window.history.back()

    await waitFor(() => expect(window.location.pathname).toBe("/list"))
    expect(window.history.state.listRow).toBe("7")
    history.destroy()
  })
})
