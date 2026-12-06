import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { TooltipProvider } from "@/components/ui/tooltip"
import { asElement } from "@/lib/test-elements"
import { OperationsHub, leaveLegacyTab, operationsSearch } from "@/pages/operations-hub"
import { json, run } from "@/pages/backups.fixtures"

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

function drawRuns(search = "?tab=runs") {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const root = createRootRoute()
  const operations = createRoute({
    getParentRoute: () => root,
    path: "/operations",
    validateSearch: operationsSearch,
    beforeLoad: leaveLegacyTab,
    component: OperationsHub,
  })
  const detail = createRoute({
    getParentRoute: () => root,
    path: "/runs/$id",
    component: () => <div>Run detail</div>,
  })
  const history = createMemoryHistory({ initialEntries: [`/operations${search}`] })
  const router = createRouter({ routeTree: root.addChildren([operations, detail]), history })
  const view = render(
    <QueryClientProvider client={client}>
      <TooltipProvider>
        <RouterProvider router={router} />
      </TooltipProvider>
    </QueryClientProvider>,
  )
  return { ...view, history, client }
}

function makeBackend(
  onUpdates: (url: URL) => Response | Promise<Response>,
  services: string[] = ["smp", "limbo", "proxy"],
) {
  return vi.fn<typeof fetch>(async (input: string | URL | Request) => {
    const raw = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url
    const url = new URL(raw, window.location.origin)
    if (url.pathname === "/api/updates") return onUpdates(url)
    if (url.pathname === "/api/updates/active") return json(200, { run: null })
    if (url.pathname === "/api/services") {
      return json(200, {
        services: services.map((service) => ({
          service,
          containerId: service,
          state: "running",
          hasConsole: true,
          drift: "UP_TO_DATE",
        })),
      })
    }
    if (url.pathname === "/api/alerts") return json(200, { alerts: [], checkedAt: "2026-09-17T04:45:00Z" })
    return json(200, {})
  })
}

describe("RunsTable keyset contract, filters, chips and live updates", () => {
  it("requests paginate=keyset with default when desc sort and displays extra recordedServices in Scope", async () => {
    const requests: URL[] = []
    vi.stubGlobal(
      "fetch",
      makeBackend((url) => {
        requests.push(url)
        return new Response(
          JSON.stringify([
            run({
              id: 88,
              kind: "UPDATE",
              status: "DONE",
              stage: "DONE",
              scope: ["smp"],
              recordedServices: ["smp", "proxy"],
              started: null,
              finished: null,
            }),
          ]),
          {
            status: 200,
            headers: {
              "Content-Type": "application/json",
              "X-Runs-Offset": "0",
            },
          },
        )
      }),
    )

    drawRuns("?tab=runs")

    const link = await screen.findByRole("link", { name: "#88" })
    const row = asElement(link.closest("tr"))
    expect(within(row).getByText("SMP")).toBeTruthy()
    expect(within(row).getByText("Includes Proxy")).toBeTruthy()
    expect(within(row).getByText("Not started")).toBeTruthy()
    expect(screen.getByText("1 run")).toBeTruthy()

    const first = requests[0]
    expect(first.searchParams.get("paginate")).toBe("keyset")
    expect(first.searchParams.get("sort")).toBe("when")
    expect(first.searchParams.get("dir")).toBe("desc")
    expect(first.searchParams.get("limit")).toBe("20")
  })

  it("renders removable filter chips and clears structured filters separately from search", async () => {
    const requests: URL[] = []
    vi.stubGlobal(
      "fetch",
      makeBackend((url) => {
        requests.push(url)
        return json(200, [])
      }),
    )

    const { history } = drawRuns("?tab=runs&kind=UPDATE&status=FAILED&q=smp")

    expect(await screen.findByRole("button", { name: "Remove Update filter" })).toBeTruthy()
    expect(screen.getByRole("button", { name: "Remove failed filter" })).toBeTruthy()

    // Toolbar Clear filters clears kind & status while keeping search q.
    const clearButtons = screen.getAllByRole("button", { name: "Clear filters" })
    fireEvent.click(clearButtons[0])

    await waitFor(() => {
      expect(history.location.search).toContain("q=smp")
      expect(history.location.search).not.toContain("kind=")
      expect(history.location.search).not.toContain("status=")
    })

    // Empty-state Clear filters clears search q too.
    const emptyClear = await screen.findByRole("button", { name: "Clear filters" })
    fireEvent.click(emptyClear)

    await waitFor(() => {
      expect(history.location.search).not.toContain("q=")
    })
  })

  it("recovers from 409 STALE_RUNS_CURSOR back to page 1 with a status announcement", async () => {
    let calls = 0
    vi.stubGlobal(
      "fetch",
      makeBackend((url) => {
        calls++
        if (url.searchParams.get("after") === "stale-token") {
          return json(409, {
            code: "STALE_RUNS_CURSOR",
            message: "The runs list changed while paging. Return to page 1.",
          })
        }
        return json(200, [run({ id: 99, kind: "BACKUP", status: "DONE", stage: "DONE" })])
      }),
    )

    const { history } = drawRuns("?tab=runs&after=stale-token&page=2")

    expect(await screen.findByRole("link", { name: "#99" })).toBeTruthy()
    expect(await screen.findByText("Returned to page 1 after live update.")).toBeTruthy()
    expect(history.location.search).not.toContain("after=")
    expect(calls).toBeGreaterThanOrEqual(2)
  })

  it("preserves recovery announcement when a shared cursor without page returns an empty page at a later offset", async () => {
    vi.stubGlobal(
      "fetch",
      makeBackend((url) => {
        if (url.searchParams.get("after") === "exhausted-cursor") {
          return new Response(JSON.stringify([]), {
            status: 200,
            headers: {
              "Content-Type": "application/json",
              "X-Runs-Offset": "40",
            },
          })
        }
        return new Response(JSON.stringify([run({ id: 99, kind: "BACKUP", status: "DONE", stage: "DONE" })]), {
          status: 200,
          headers: {
            "Content-Type": "application/json",
            "X-Runs-Offset": "0",
          },
        })
      }),
    )

    const { history } = drawRuns("?tab=runs&after=exhausted-cursor")

    expect(await screen.findByRole("link", { name: "#99" })).toBeTruthy()
    expect(await screen.findByText("Returned to page 1 after live update.")).toBeTruthy()
    expect(history.location.search).not.toContain("after=")
    expect(history.location.search).not.toContain("page=")
  })

  it("ticks running run duration once per second without refetching", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    vi.setSystemTime(new Date("2026-09-17T04:45:10Z"))
    vi.stubGlobal(
      "fetch",
      makeBackend(() =>
        json(200, [
          run({
            id: 77,
            kind: "UPDATE",
            status: "RUNNING",
            stage: "INSTALLING",
            started: "2026-09-17T04:45:00Z",
            finished: null,
          }),
        ]),
      ),
    )

    drawRuns("?tab=runs")

    const link = await screen.findByRole("link", { name: "#77" })
    const row = asElement(link.closest("tr"))
    expect(within(row).getByText("10s")).toBeTruthy()

    await act(async () => {
      vi.advanceTimersByTime(2_000)
    })

    expect(within(row).getByText("12s")).toBeTruthy()
  })

  it("restores focus to Filters or Search when Clear filters is clicked in the filtered-empty state", async () => {
    vi.stubGlobal(
      "fetch",
      makeBackend(() => json(200, [])),
    )

    drawRuns("?tab=runs&kind=UPDATE")
    const emptyClearFilter = await screen.findByRole("button", { name: "Clear filters" })
    fireEvent.click(emptyClearFilter)
    expect(document.activeElement).toBe(screen.getByRole("button", { name: /Filters/ }))

    cleanup()
    drawRuns("?tab=runs&q=missing")
    const emptyClearSearch = await screen.findByRole("button", { name: "Clear filters" })
    fireEvent.click(emptyClearSearch)
    expect(document.activeElement).toBe(screen.getByRole("searchbox", { name: "Search runs" }))
  })

  it("shows an accessible tooltip for extra recorded services overflow and orders Service filter options by servicePlace", async () => {
    vi.stubGlobal(
      "fetch",
      makeBackend(
        () =>
          json(200, [
            run({
              id: 91,
              kind: "UPDATE",
              status: "DONE",
              stage: "DONE",
              scope: ["smp"],
              recordedServices: ["smp", "proxy", "limbo", "caddy", "postgres"],
            }),
          ]),
        ["postgres", "smp", "caddy", "proxy", "limbo"],
      ),
    )

    drawRuns("?tab=runs")

    const link = await screen.findByRole("link", { name: "#91" })
    const row = asElement(link.closest("tr"))
    expect(within(row).getByText("Includes Proxy, Limbo")).toBeTruthy()
    const overflowBadge = within(row).getByText("+2")
    const tipTrigger = overflowBadge.closest("[tabindex='0']")
    expect(tipTrigger).toBeTruthy()

    fireEvent.click(screen.getByRole("button", { name: "Filters" }))
    const serviceGroup = await screen.findByRole("group", { name: "Service" })
    const labels = within(serviceGroup)
      .getAllByRole("button")
      .map((button) => (button.textContent ?? "").trim())
    expect(labels).toEqual(["Caddy", "Proxy", "Limbo", "SMP", "Postgres"])
  })

  it("renders 6 loading skeleton rows and places the Cancel column on phone line 6 wide", async () => {
    vi.stubGlobal(
      "fetch",
      makeBackend(() => new Promise<Response>(() => {})),
    )

    drawRuns("?tab=runs")
    await waitFor(() => expect(document.querySelectorAll("tbody tr")).toHaveLength(6))

    cleanup()
    vi.stubGlobal(
      "fetch",
      makeBackend(() =>
        json(200, [
          run({
            id: 95,
            kind: "UPDATE",
            status: "PENDING",
            stage: undefined,
            started: null,
            finished: null,
          }),
        ]),
      ),
    )

    drawRuns("?tab=runs")
    const cancel = await screen.findByRole("button", { name: "Cancel run" })
    const cell = asElement(cancel.closest("td"))
    expect(cell.getAttribute("data-phone")).toBe("wide")
    expect(cell.style.getPropertyValue("--phone-line")).toBe("6")
  })
})
