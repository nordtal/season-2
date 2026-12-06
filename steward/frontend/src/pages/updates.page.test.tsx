import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { toast } from "sonner"
import { afterEach, describe, expect, it, vi } from "vitest"

import { OperationsHub, RunDetailPage, operationsSearch } from "@/pages/operations-hub"
import { clearDraft, draftValue, setDraftValue } from "@/lib/drafts"
import { runPath } from "@/lib/run-path"
import { TooltipProvider } from "@/components/ui/tooltip"
import { changesOf, configSaved, runSummary, words } from "@/lib/query-fixtures"
import { documentOf } from "@/lib/setting-fixtures"
import { asInput } from "@/lib/test-elements"

/**
 * The Updates page saves `update.*`, lists only UPDATE, RESTART and INSTALL runs, and "Next" is the update clock's, off unless set.
 */

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  })
}

const FILE = "steward/steward"

function stewardConfig() {
  return documentOf("steward/steward", { update: { at: "", days: ["SUNDAY"] } }, "rev-1")
}

function run(id: number, kind: string) {
  return {
    id,
    kind,
    status: "DONE",
    actorKind: "HOST",
    actorId: "",
    scope: [],
    requested: "2026-09-24T10:00:00Z",
    scheduledFor: "2026-09-24T10:00:00Z",
    countdownEnd: "2026-09-24T10:00:00Z",
    moving: [],
    started: "2026-09-24T10:00:00Z",
    finished: "2026-09-24T10:01:00Z",
    steps: [],
    summary: runSummary(),
  }
}

function backend(
  over: {
    config?: unknown
    schedule?: unknown
    put?: (body: unknown) => Response
    runs?: ReturnType<typeof run>[]
  } = {},
) {
  return vi.fn<(url: string, init?: { method?: string; body?: string }) => Promise<Response>>(async (url, init) => {
    if (url === "/api/setting-groups") {
      return json(200, [
        {
          service: "steward",
          name: "steward",
          path: FILE,
          label: "",
          live: true,
          readable: true,
          writable: true,
          overrides: {},
        },
      ])
    }
    if (url === `/api/setting-groups/${FILE}`) {
      if (init?.method === "PUT")
        return (over.put ?? (() => json(200, configSaved(stewardConfig()))))(JSON.parse(init?.body ?? ""))
      return json(200, over.config ?? stewardConfig())
    }
    if (url.startsWith("/api/updates/preview") || url.startsWith("/api/updates/available")) {
      const now = new Date().toISOString()
      return json(200, {
        scope: [],
        evaluatedAt: now,
        resolvedAt: now,
        resolverRevision: "res-1",
        previewRevision: "prev-1",
        seasonPrerelease: false,
        coverage: "COMPLETE",
        hasWork: false,
        hasFailures: false,
        precondition: "plan-empty",
        items: [],
        changes: [],
        findings: [],
        steps: [],
        localReplacements: [],
      })
    }
    if (url.startsWith("/api/updates")) {
      const params = new URL(url, "http://localhost").searchParams
      const kinds = params.getAll("kind")
      const after = params.get("after") ? Number(params.get("after")) : undefined
      const limit = params.get("limit") ? Number(params.get("limit")) : 20
      const allMatching = (over.runs ?? []).filter((item) => kinds.length === 0 || kinds.includes(item.kind))
      const matching = allMatching.filter((item) => after === undefined || item.id < after)
      const offset = allMatching.length - matching.length
      const page = matching.slice(0, limit)
      const headers: Record<string, string> = {
        "Content-Type": "application/json",
        "X-Runs-Offset": String(offset),
      }
      if (matching.length > limit && page.length > 0) {
        headers["X-Next-Cursor"] = String(page[page.length - 1].id)
      }
      return new Response(JSON.stringify(page), { status: 200, headers })
    }
    if (url === "/api/services") {
      return json(200, {
        services: [],
        drift: { checkedAt: new Date().toISOString(), reached: true, unverifiable: [] },
      })
    }
    if (url === "/api/schedule") {
      return json(
        200,
        over.schedule ?? {
          backupAt: "04:45",
          zone: "Europe/Berlin",
          nextBackupAt: null,
          updateAt: null,
          nextUpdateAt: null,
        },
      )
    }
    throw new Error(`the page asked for ${url}, which this test did not expect`)
  })
}

/** A route this test only routes to. */
const nothing = () => null

function draw(search = "", runDetails: () => React.ReactNode = nothing) {
  const root = createRootRoute()
  const routeTree = root.addChildren([
    createRoute({
      getParentRoute: () => root,
      path: "/operations",
      component: OperationsHub,
      validateSearch: operationsSearch,
    }),
    createRoute({ getParentRoute: () => root, path: "/runs/$id", component: runDetails }),
    createRoute({ getParentRoute: () => root, path: "/services/$name", component: nothing }),
  ])
  const router = createRouter({
    routeTree,
    history: createMemoryHistory({ initialEntries: [`/operations${search}`] }),
  })
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={queryClient}>
      <TooltipProvider>
        <RouterProvider router={router} />
      </TooltipProvider>
    </QueryClientProvider>,
  )
  return { history: router.history }
}

afterEach(() => {
  cleanup()
  clearDraft(FILE)
  vi.unstubAllGlobals()
})

describe("Operations Runs list", () => {
  it("ignores stale rows while the next page loads", async () => {
    const first = run(10, "UPDATE")
    let finishNext: (() => void) | undefined
    const fallback = backend()
    vi.stubGlobal(
      "fetch",
      vi.fn<(url: string) => Promise<Response>>(async (url) => {
        if (!url.startsWith("/api/updates?")) return fallback(url)
        const params = new URL(url, "http://localhost").searchParams
        if (!params.has("after")) {
          return Response.json([first], { headers: { "X-Next-Cursor": "10", "X-Runs-Offset": "0" } })
        }
        await new Promise<void>((resolve) => (finishNext = resolve))
        return Response.json([run(2, "UPDATE")], { headers: { "X-Runs-Offset": "20" } })
      }),
    )
    const { history } = draw("?tab=runs")
    const staleLink = await screen.findByRole("link", { name: "#10" })
    fireEvent.click(screen.getByRole("button", { name: "Next" }))
    await waitFor(() => expect(finishNext).toBeDefined())

    fireEvent.click(staleLink.closest("tr")!)
    expect(history.location.pathname).toBe("/operations")
    fireEvent.click(staleLink)
    expect(history.location.pathname).toBe("/operations")
    expect(history.location.state.listRow).toBeUndefined()
    expect(history.location.state.listOrigin).toBeUndefined()

    finishNext?.()
    const currentLink = await screen.findByRole("link", { name: "#2" })
    fireEvent.click(currentLink)
    await waitFor(() => expect(history.location.pathname).toBe("/runs/2"))
    expect(history.location.state.listOrigin).toContain("page=2")
  })

  it("returns to a usable later page after the opened run disappears, then recovers an exhausted page", async () => {
    const first = run(39, "UPDATE")
    const picked = run(41, "UPDATE")
    const remaining = run(42, "UPDATE")
    let later = [picked, remaining]
    let delayReturn = false
    let finishReturn: (() => void) | undefined
    const fallback = backend()
    const fetch = vi.fn<(url: string) => Promise<Response>>(async (url) => {
      if (url === "/api/updates/41") return Response.json(picked)
      if (url === "/api/updates/42") return Response.json(remaining)
      if (!url.startsWith("/api/updates?")) return fallback(url)
      const params = new URL(url, "http://localhost").searchParams
      if (params.has("after")) {
        if (delayReturn) await new Promise<void>((resolve) => (finishReturn = resolve))
        return Response.json(later, { headers: { "X-Runs-Offset": "20" } })
      }
      return Response.json([first], { headers: { "X-Next-Cursor": "39", "X-Runs-Offset": "0" } })
    })
    vi.stubGlobal("fetch", fetch)
    const { history } = draw("?tab=runs&kind=UPDATE&q=smp&sort=id", RunDetailPage)
    fireEvent.click(await screen.findByRole("button", { name: "Next" }))
    const link = await screen.findByRole("link", { name: "#41" })
    const laterPage = history.location.href
    expect(new URLSearchParams(history.location.search).get("page")).toBe("2")
    fireEvent.click(link)
    const back = await screen.findByRole("link", { name: "Runs" })
    later = [remaining]
    fireEvent.click(back)
    await screen.findByRole("link", { name: "#42" })
    await waitFor(() => expect(screen.queryByRole("link", { name: "#41" })).toBeNull())
    await waitFor(() => expect(document.activeElement).toBe(screen.getByRole("searchbox", { name: "Search runs" })))
    expect(history.location.href).toBe(laterPage)
    expect(fetch.mock.calls.some(([url]) => url.includes("q=smp") && url.includes("dir=asc"))).toBe(true)

    fireEvent.click(screen.getByRole("link", { name: "#42" }))
    await screen.findByRole("link", { name: "Runs" })
    later = []
    delayReturn = true
    act(() => history.back())
    fireEvent.click(await screen.findByRole("button", { name: "Filters 1" }))
    const clear = within(await screen.findByRole("dialog")).getByRole("button", { name: "Clear filters" })
    clear.focus()
    await waitFor(() => expect(finishReturn).toBeDefined())
    finishReturn?.()
    await waitFor(() => expect(history.location.search).toBe("?tab=runs&kind=UPDATE&q=smp&sort=id"))
    expect(await screen.findByText("Returned to page 1 after live update.")).toBeTruthy()
    expect(document.activeElement).toBe(clear)
  })
})

describe("UpdatesPage - its own schedule", () => {
  it("saves the picked time and days from the inline update schedule panel", async () => {
    let sent: unknown
    vi.stubGlobal(
      "fetch",
      backend({
        put: (body) => {
          sent = body
          return json(200, configSaved(stewardConfig()))
        },
      }),
    )
    draw("?tab=storage")

    const region = await screen.findByRole("region", { name: "Update schedule" })
    expect(region.className).not.toContain("lg:h-settings-workspace")
    expect(screen.queryByRole("button", { name: "Schedule" })).toBeNull()

    const panel = within(region)
    expect((await panel.findByRole("button", { name: "Sun" })).getAttribute("aria-pressed")).toBe("true")
    expect(panel.getByRole("button", { name: "Mon" }).getAttribute("aria-pressed")).toBe("false")

    fireEvent.change(asInput(panel.getByPlaceholderText(/03:30/)), { target: { value: "03:30" } })
    fireEvent.click(panel.getByRole("button", { name: "Wed" }))
    fireEvent.click(panel.getByRole("button", { name: "Save" }))

    await waitFor(() => expect(sent).toBeTruthy())
    expect(changesOf(sent)).toEqual({ "update.at": "03:30", "update.days": ["WEDNESDAY", "SUNDAY"] })
  })

  it("announces how the service applies a saved schedule and shows the restart band", async () => {
    const info = vi.spyOn(toast, "info")
    vi.stubGlobal(
      "fetch",
      backend({
        put: () =>
          json(200, {
            ...configSaved(stewardConfig()),
            reload: { status: "RESTART_REQUIRED", message: words("Restart steward.") },
          }),
      }),
    )
    draw("?tab=storage")

    const panel = within(await screen.findByRole("region", { name: "Update schedule" }))
    fireEvent.click(await panel.findByRole("button", { name: "Wed" }))
    fireEvent.click(panel.getByRole("button", { name: "Save" }))

    await waitFor(() => expect(info).toHaveBeenCalledWith("One setting saved.", { description: "Restart steward." }))
    await waitFor(() => expect(panel.getByRole("status")).toBeTruthy())
    info.mockRestore()
  })

  it("shows a refused save error inline inside the update schedule panel", async () => {
    vi.stubGlobal("fetch", backend({ put: () => json(409, { error: "steward/steward changed since it was read." }) }))
    draw("?tab=storage")

    const panel = within(await screen.findByRole("region", { name: "Update schedule" }))
    fireEvent.click(await panel.findByRole("button", { name: "Wed" }))
    fireEvent.click(panel.getByRole("button", { name: "Save" }))

    await waitFor(() =>
      expect(panel.getByRole("alert").textContent).toContain("steward/steward changed since it was read."),
    )
  })

  it("ignores unrelated steward/steward drafts on dirty state, save, and discard", async () => {
    let sent: unknown
    vi.stubGlobal(
      "fetch",
      backend({
        put: (body) => {
          sent = body
          return json(200, configSaved(stewardConfig()))
        },
      }),
    )
    setDraftValue(FILE, "http-timeout-seconds", 45)
    draw("?tab=storage")

    const panel = within(await screen.findByRole("region", { name: "Update schedule" }))
    await panel.findByRole("button", { name: "Sun" })
    expect(panel.queryByRole("button", { name: "Save" })).toBeNull()

    fireEvent.change(asInput(panel.getByPlaceholderText(/03:30/)), { target: { value: "04:00" } })
    fireEvent.click(panel.getByRole("button", { name: "Discard" }))
    expect(draftValue(FILE, "http-timeout-seconds")).toBe(45)
    expect(draftValue(FILE, "update.at")).toBeUndefined()

    fireEvent.change(asInput(panel.getByPlaceholderText(/03:30/)), { target: { value: "04:00" } })
    fireEvent.click(panel.getByRole("button", { name: "Save" }))

    await waitFor(() => expect(sent).toBeTruthy())
    expect(changesOf(sent)).toEqual({ "update.at": "04:00" })
    expect(draftValue(FILE, "http-timeout-seconds")).toBe(45)
  })

  it("warns when an update time is set without any selected weekday", async () => {
    vi.stubGlobal("fetch", backend())
    draw("?tab=storage")

    const panel = within(await screen.findByRole("region", { name: "Update schedule" }))
    expect(await panel.findByText("Scheduled updates are off.")).toBeTruthy()
    fireEvent.change(asInput(await panel.findByPlaceholderText(/03:30/)), { target: { value: "03:30" } })
    expect(panel.queryByText("Select a day to schedule updates.")).toBeNull()

    fireEvent.click(panel.getByRole("button", { name: "Sun" }))
    expect(panel.getByText("Select a day to schedule updates.")).toBeTruthy()

    fireEvent.click(panel.getByRole("button", { name: "Mon" }))
    expect(panel.queryByText("Select a day to schedule updates.")).toBeNull()
  })

  it("warns when stored update days contain only unrecognized weekday names", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        config: documentOf("steward/steward", { update: { at: "03:30", days: ["FUNDAY"] } }, "rev-1"),
      }),
    )
    draw("?tab=storage")

    const panel = within(await screen.findByRole("region", { name: "Update schedule" }))
    expect(await panel.findByText("Select a day to schedule updates.")).toBeTruthy()
  })

  it("says there is no schedule when the update clock is off", async () => {
    vi.stubGlobal("fetch", backend())
    draw()

    expect(await screen.findByText("Not scheduled")).toBeTruthy()
  })

  it("says when the next update runs once one is scheduled", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        schedule: {
          backupAt: "04:45",
          zone: "Europe/Berlin",
          nextBackupAt: null,
          updateAt: "03:30",
          updateDays: ["SUNDAY"],
          nextUpdateAt: new Date(Date.now() + 3 * 60 * 60 * 1000).toISOString(),
        },
      }),
    )
    draw()

    expect(await screen.findByText("03:30 Europe/Berlin")).toBeTruthy()
    expect(screen.queryByText("Not scheduled")).toBeNull()
  })
})

describe("UpdatesPage - the runs and the buttons", () => {
  it("lists all run kinds together", async () => {
    vi.stubGlobal(
      "fetch",
      backend({ runs: [run(5, "UPDATE"), run(4, "BACKUP"), run(3, "RESTART"), run(2, "DOWN"), run(1, "START")] }),
    )
    draw("?tab=runs")

    expect(await screen.findByRole("link", { name: "#5" })).toBeTruthy()
    expect(screen.getByRole("link", { name: "#3" })).toBeTruthy()
    expect(screen.queryByRole("link", { name: "#4" })).toBeTruthy()
    expect(screen.queryByRole("link", { name: "#2" })).toBeTruthy()
    expect(screen.queryByRole("link", { name: "#1" })).toBeTruthy()
  })

  it("lists the start-up install beside the updates, since it installs jars as they do", async () => {
    vi.stubGlobal("fetch", backend({ runs: [run(6, "INSTALL"), run(4, "BACKUP")] }))
    draw("?tab=runs")

    expect(await screen.findByRole("link", { name: "#6" })).toBeTruthy()
    expect(screen.getByText("Start-up install")).toBeTruthy()
  })

  it("pages through runs using the server's X-Next-Cursor header", async () => {
    const twentyTwoRuns = Array.from({ length: 22 }, (_, idx) => run(22 - idx, "UPDATE"))
    vi.stubGlobal("fetch", backend({ runs: twentyTwoRuns }))
    draw("?tab=runs")

    expect(await screen.findByRole("link", { name: "#22" })).toBeTruthy()
    expect(screen.queryByRole("link", { name: "#2" })).toBeNull()

    fireEvent.click(screen.getByRole("button", { name: "Next" }))
    expect(await screen.findByRole("link", { name: "#2" })).toBeTruthy()
    expect(screen.getByRole("link", { name: "#1" })).toBeTruthy()
    expect(screen.getByRole("button", { name: "Next" })).toHaveProperty("disabled", true)
    expect(screen.queryByRole("link", { name: "#22" })).toBeNull()
    fireEvent.click(screen.getByRole("button", { name: "Previous" }))
    expect(await screen.findByRole("link", { name: "#22" })).toBeTruthy()
  })

  it("makes check again primary when zero updates exist and keeps restart everything in the overflow menu", async () => {
    vi.stubGlobal("fetch", backend())
    draw()

    const checkAgain = await screen.findByRole("button", { name: "Check again" })
    const updateEverything = screen.getByRole("button", { name: /update everything/i })
    expect(checkAgain.getAttribute("data-variant")).toBe("default")
    expect(updateEverything.getAttribute("data-variant")).toBe("outline")
    expect(screen.queryByRole("button", { name: /restart everything/i })).toBeNull()

    const more = screen.getByRole("button", { name: "More actions" })
    fireEvent.pointerDown(more)
    expect(await screen.findByRole("menuitem", { name: /restart everything/i })).toBeTruthy()
  })
})

describe("runPath", () => {
  it("sends every kind to Runs", () => {
    expect(runPath({ id: 7, kind: "BACKUP" })).toEqual({ to: "/runs/$id", params: { id: "7" } })
    expect(runPath({ id: 8, kind: "DOWN" })).toEqual({ to: "/runs/$id", params: { id: "8" } })
  })
})
