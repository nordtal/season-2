import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { ServicePage, offline, serviceSearch } from "@/pages/service"
import type { Run } from "@/lib/api"
import { asButton, tipOf } from "@/lib/test-elements"
import { urlOf, wideScreen } from "@/lib/query-fixtures"
import { TooltipProvider } from "@/components/ui/tooltip"

/**
 * Every service page has one head and up to three tabs. An empty tab is not shown, and the open one is in the URL.
 */

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  })
}

const row = (name: string, over: Record<string, unknown> = {}) => ({
  service: name,
  containerId: "abc123",
  image: "ghcr.io/nordtal/minecraft:latest",
  state: "running",
  status: "Up 3 hours (healthy)",
  hasConsole: name === "smp",
  drift: "NONE",
  health: "healthy",
  digests: [],
  ...over,
})

function backend(
  service: Record<string, unknown>,
  active: unknown = { run: null },
  alerts: Response = json(200, { checkedAt: new Date().toISOString(), level: "ok", alerts: [] }),
): typeof fetch {
  return vi.fn<typeof fetch>(async (input) => {
    const url = urlOf(input)
    if (url.startsWith("/api/services/")) return json(200, service)
    if (url === "/api/alerts") return alerts.clone()
    if (url === "/api/updates/active") return json(200, active)
    if (url === "/api/setting-groups") {
      return json(200, [
        {
          service: "smp",
          name: "worlds",
          path: "smp/worlds",
          label: "Worlds",
          live: false,
          readable: true,
          writable: true,
          overrides: {},
          environment: [],
          environmentOverrides: {},
        },
        {
          service: "smp",
          name: "border",
          path: "smp/border",
          label: "Border",
          live: true,
          readable: true,
          writable: true,
          overrides: {},
          environment: [],
          environmentOverrides: {},
        },
        {
          service: "smp",
          name: "wheel",
          path: "smp/wheel",
          label: "Wheel",
          live: true,
          readable: true,
          writable: true,
          overrides: {},
          environment: [],
          environmentOverrides: {},
        },
      ])
    }
    if (url === "/api/settings") return json(200, { minecraftHeadBaseUrl: "" })
    if (url === "/api/agent") return json(200, { available: true, reachable: true })
    if (url === "/api/schedule") return json(200, { nextBackupAt: null, backupAt: "", zone: "UTC" })
    if (url.startsWith("/api/pack")) {
      return json(200, {
        main: {
          publicationId: 1,
          sha1: "1111111111111111111111111111111111111111",
          url: "https://pack/1.zip",
          sizeBytes: 2048,
          builtAt: "2026-12-01T10:00:00Z",
          legacy: false,
        },
        apply: { eligible: true, reasons: [] },
        retry: { eligible: false, reasons: ["NO_FAILED_BUILD"] },
        unresolvedOffers: [],
        countdownSeconds: 30,
      })
    }
    return json(404, { error: `not stubbed: ${url}` })
  })
}

class SilentEventSource {
  static CLOSED = 2
  readyState = 0
  onmessage = null
  onerror = null
  onopen = null
  addEventListener() {}
  removeEventListener() {}
  close() {}
}

function draw(url: string) {
  const root = createRootRoute()
  const history = createMemoryHistory({ initialEntries: [url] })
  const routeTree = root.addChildren([
    createRoute({ getParentRoute: () => root, path: "/runs/$id", component: () => null }),
    createRoute({
      getParentRoute: () => root,
      path: "/services/$name",
      component: ServicePage,
      validateSearch: serviceSearch,
    }),
    createRoute({
      getParentRoute: () => root,
      path: "/announcements",
      component: () => <div>Announcements destination</div>,
    }),
  ])
  const router = createRouter({ routeTree, history })
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={queryClient}>
      <TooltipProvider>
        <RouterProvider router={router} />
      </TooltipProvider>
    </QueryClientProvider>,
  )
  return router
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("ServicePage - the head and the tabs", () => {
  it("gives smp three tabs and its own online line", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    vi.stubGlobal("fetch", backend(row("smp", { hasPlugins: true, players: 2 })))
    draw("/services/smp")

    expect(await screen.findByRole("tab", { name: /console/i })).toBeTruthy()
    expect(screen.getByRole("tab", { name: /settings/i })).toBeTruthy()
    expect(screen.getByRole("tab", { name: /plugins/i })).toBeTruthy()
    expect(screen.getByText("players online")).toBeTruthy()
  })

  it("shows the incident for an exited container and offers Start and Recreate", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    const base = backend(row("hunger-games", { state: "exited" }))
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      if (urlOf(input) === "/api/updates/failed/hunger-games") {
        return Promise.resolve(
          json(200, {
            failed: {
              id: 22,
              kind: "START",
              steps: [
                {
                  service: "hunger-games",
                  outcome: "FAILED",
                  lines: [{ key: "run.reason", args: { reason: { kind: "choice", value: "tool-failed" } } }],
                },
              ],
            },
            rollback: [],
          }),
        )
      }
      return base(input, init)
    })
    draw("/services/hunger-games")

    const incident = within(await screen.findByRole("region", { name: "Service incident" }))
    expect(incident.getByRole("button", { name: "Start" })).toBeTruthy()
    expect(incident.getByRole("button", { name: "Recreate" })).toBeTruthy()
    expect((await incident.findByRole("link", { name: "Run #22" })).getAttribute("href")).toBe("/runs/22")
    expect(screen.queryByText("Take down")).toBeNull()
  })

  it("shows actionable plugin drift in the header and offers Update in Plugins", async () => {
    const base = backend(row("smp", { hasPlugins: true, drift: "UP_TO_DATE" }))
    vi.stubGlobal("EventSource", SilentEventSource)
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      switch (urlOf(input)) {
        case "/api/updates/preview?service=smp":
        case "/api/updates/available":
          return Promise.resolve(
            json(200, {
              scope: ["smp"],
              evaluatedAt: "2026-09-24T00:00:00Z",
              resolvedAt: "2026-09-24T00:00:00Z",
              resolverRevision: "res-1",
              previewRevision: "prev-1",
              seasonPrerelease: false,
              coverage: "COMPLETE",
              hasWork: true,
              hasFailures: false,
              precondition: "plan-smp",
              items: [
                {
                  workKey: "artifact:smp:Chunky",
                  kind: "ARTIFACT",
                  service: "smp",
                  artifact: "Chunky",
                  disposition: "READY",
                  blockingReasons: [],
                  lookupStatus: "OUTDATED",
                },
              ],
              changes: [{ service: "smp", artifact: "Chunky", status: "OUTDATED", work: true, held: false }],
              findings: [],
              steps: [],
              localReplacements: [],
            }),
          )
        case "/api/services/smp/plugins":
          return Promise.resolve(json(200, { mounted: true, plugins: [] }))
        default:
          return base(input, init)
      }
    })
    draw("/services/smp?tab=plugins")

    const header = within(await screen.findByRole("banner"))
    expect(await header.findByText("plugin update available")).toBeTruthy()
    expect(header.queryByText("up to date")).toBeNull()

    const plugins = within(screen.getByRole("tabpanel", { name: "Plugins" }))
    expect(plugins.queryByRole("button", { name: "Update" })).toBeNull()
    fireEvent.click(header.getByRole("button", { name: "Update" }))
    expect(await screen.findByRole("alertdialog", { name: /Update.*SMP/i })).toBeTruthy()
  })

  it("keeps service-scoped Update in the Plugins toolbar during an incident only when a plugin is outdated", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    const base = backend(row("smp", { hasPlugins: true, state: "exited", drift: "UP_TO_DATE" }))
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      switch (urlOf(input)) {
        case "/api/updates/preview?service=smp":
        case "/api/updates/available":
          return Promise.resolve(
            json(200, {
              scope: ["smp"],
              evaluatedAt: "2026-09-24T00:00:00Z",
              resolvedAt: "2026-09-24T00:00:00Z",
              resolverRevision: "res-1",
              previewRevision: "prev-1",
              seasonPrerelease: false,
              coverage: "COMPLETE",
              hasWork: true,
              hasFailures: false,
              precondition: "plan-smp",
              items: [
                {
                  workKey: "artifact:smp:old-plugin",
                  kind: "RETIRE_PLUGIN",
                  service: "smp",
                  artifact: "old-plugin",
                  disposition: "READY",
                  blockingReasons: [],
                  lookupStatus: "OUTDATED",
                },
              ],
              changes: [{ service: "smp", artifact: "Chunky", status: "OUTDATED", work: true, held: false }],
              findings: [],
              steps: [],
              localReplacements: [],
            }),
          )
        case "/api/services/smp/plugins":
          return Promise.resolve(json(200, { mounted: true, plugins: [] }))
        default:
          return base(input, init)
      }
    })
    draw("/services/smp?tab=plugins")

    const header = within(await screen.findByRole("banner"))
    expect(await header.findByText("plugin update available")).toBeTruthy()
    expect(header.queryByRole("button", { name: "Update" })).toBeNull()

    const plugins = within(screen.getByRole("tabpanel", { name: "Plugins" }))
    const update = await plugins.findByRole("button", { name: "Update" })
    fireEvent.click(update)
    expect(await screen.findByRole("alertdialog", { name: /Update.*SMP/i })).toBeTruthy()

    cleanup()
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      switch (urlOf(input)) {
        case "/api/updates/preview?service=smp":
        case "/api/updates/available":
          return Promise.resolve(
            json(200, {
              scope: ["smp"],
              evaluatedAt: "2026-09-24T00:00:00Z",
              resolvedAt: "2026-09-24T00:00:00Z",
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
            }),
          )
        case "/api/services/smp/plugins":
          return Promise.resolve(json(200, { mounted: true, plugins: [] }))
        default:
          return base(input, init)
      }
    })
    draw("/services/smp?tab=plugins")

    await screen.findByRole("region", { name: "Service incident" })
    const cleanPlugins = within(screen.getByRole("tabpanel", { name: "Plugins" }))
    expect(cleanPlugins.queryByRole("button", { name: "Update" })).toBeNull()
  })

  it("shows the full incident report on Console and a compact summary with link on Settings", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    const stoppedSmp = row("smp", { state: "exited", health: undefined })
    const alertBody = json(200, {
      level: "down",
      alerts: [
        {
          type: "service",
          level: "down",
          subject: "smp",
          title: { key: "alert.not-running", args: { service: { kind: "text", value: "smp" } } },
          detail: [],
          measured: [],
          path: "/services/smp",
          target: { kind: "service", id: "smp" },
          actor: { kind: "STEWARD", name: "Steward" },
        },
      ],
    })
    vi.stubGlobal("fetch", backend(stoppedSmp, { run: null }, alertBody))
    draw("/services/smp?tab=settings")

    const summary = await waitFor(() => {
      const el = document.querySelector<HTMLElement>('[data-incident-summary="compact"]')
      expect(el).not.toBeNull()
      return el!
    })
    expect(screen.queryByRole("heading", { name: "Recent diagnostic output" })).toBeNull()
    fireEvent.click(within(summary).getByRole("button", { name: "Console" }))

    expect(await screen.findByRole("heading", { name: "Recent diagnostic output" })).toBeTruthy()
  })

  it("shows Alerts unavailable with cause in the head when /api/alerts is unreadable", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    vi.stubGlobal(
      "fetch",
      backend(
        row("smp"),
        { run: null },
        json(200, {
          level: "warn",
          unreadable: "docker socket refused",
          alerts: [],
        }),
      ),
    )
    draw("/services/smp")

    const badge = await screen.findByText("Alerts unavailable")
    expect(tipOf(badge)).toContain("docker socket refused")
  })

  it("omits Announcements from discord-bot tabs and redirects legacy announcement links to /announcements", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    vi.stubGlobal("fetch", backend(row("discord-bot", { hasPlugins: false })))
    draw("/services/discord-bot")

    expect(await screen.findByRole("tab", { name: /console/i })).toBeTruthy()
    expect(screen.queryByRole("tab", { name: /announcements/i })).toBeNull()

    cleanup()
    vi.stubGlobal("fetch", backend(row("discord-bot", { hasPlugins: false })))
    const router = draw("/services/discord-bot?tab=announcements&announcement=7")

    expect(await screen.findByText("Announcements destination")).toBeTruthy()
    expect(router.state.location.pathname).toBe("/announcements")
    expect(router.state.location.search).toEqual({ announcement: 7 })
  })

  it("gives postgres Console alone and no online line", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    vi.stubGlobal("fetch", backend(row("postgres", { hasPlugins: false })))
    draw("/services/postgres")

    expect(await screen.findByRole("tab", { name: /console/i })).toBeTruthy()
    expect(screen.queryByRole("tab", { name: /settings/i })).toBeNull()
    expect(screen.queryByRole("tab", { name: /plugins/i })).toBeNull()
    expect(screen.queryByText(/players? online/)).toBeNull()
  })

  it("opens the tab the URL names, so a reload stays where it was", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    vi.stubGlobal("fetch", backend(row("smp", { hasPlugins: true })))
    draw("/services/smp?tab=plugins")

    const plugins = await screen.findByRole("tab", { name: /plugins/i })
    expect(plugins.getAttribute("aria-selected")).toBe("true")
  })

  it("sends a tab the service does not have back to Console", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    vi.stubGlobal("fetch", backend(row("postgres", { hasPlugins: false })))
    const router = draw("/services/postgres?tab=plugins")

    await waitFor(() => expect(router.state.location.search).toEqual({}))
    const console = await screen.findByRole("tab", { name: /console/i })
    expect(console.getAttribute("aria-selected")).toBe("true")
  })

  it("draws Update as the visible header action and folds Take down and Recreate into the overflow menu", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    vi.stubGlobal("fetch", backend(row("smp", { hasPlugins: true })))
    draw("/services/smp")

    const update = await screen.findByRole("button", { name: "Update" })
    const more = screen.getByRole("button", { name: "More actions" })
    expect(update.querySelector("svg")).not.toBeNull()
    expect(more.querySelector("svg")).not.toBeNull()
    expect(screen.queryByRole("button", { name: "Take down" })).toBeNull()
    expect(screen.queryByRole("button", { name: "Recreate" })).toBeNull()
    expect(screen.queryByText("Put down")).toBeNull()
  })

  it("draws no action for a one-shot or a resting standby, which runs start by themselves", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    vi.stubGlobal(
      "fetch",
      backend(
        row("migrate", {
          state: "exited",
          health: undefined,
          oneShot: true,
          lastRun: { finishedAt: "2026-10-06T01:00:09Z", exitCode: 0 },
        }),
      ),
    )
    draw("/services/migrate")

    await screen.findByText("completed")
    for (const name of ["Update", "Take down", "Recreate", "More actions"]) {
      expect(screen.queryByRole("button", { name })).toBeNull()
    }
  })

  it("shows a clean missing-service state on 404 with no pulsing skeletons or hung console", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    const base = backend(row("smp"))
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      if (urlOf(input) === "/api/services/discord-bot") {
        return Promise.resolve(json(404, { error: "No such service discord-bot" }))
      }
      return base(input, init)
    })
    draw("/services/discord-bot")

    expect(await screen.findByText("Discord bot is not configured in this stack")).toBeTruthy()
    expect(screen.getByRole("link", { name: "Back to Overview" }).getAttribute("href")).toBe("/")
    expect(screen.queryAllByTestId("action-skeleton")).toHaveLength(0)
    expect(screen.queryByText(/Waiting for the log/)).toBeNull()
  })
})

const openRun = (over: Partial<Run> = {}): Run => ({
  id: 41,
  kind: "DOWN",
  status: "PENDING",
  actorKind: "HOST",
  actorId: "",
  steps: [],
  summary: { saved: 0, services: 0, artefacts: 0, notes: [] },
  scope: ["smp"],
  recordedServices: ["smp"],
  requested: "2026-09-24T20:00:00Z",
  scheduledFor: new Date(Date.now() + 60_000).toISOString(),
  countdownEnd: new Date(Date.now() + 60_000).toISOString(),
  moving: [],
  ...over,
})

describe("ServicePage - a run that is open", () => {
  it("locks service actions without rendering a duplicate per-service ActiveRunLine", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    vi.stubGlobal("fetch", backend(row("limbo"), { run: openRun({ scope: ["smp", "limbo"] }) }))
    draw("/services/limbo")

    await waitFor(() => {
      expect(screen.getByRole("button", { name: "Update" }).getAttribute("aria-disabled")).toBe("true")
    })
    expect(screen.queryByRole("link", { name: /#41/ })).toBeNull()
    expect(screen.queryByRole("button", { name: "Cancel run" })).toBeNull()
  })

  it("locks Update while a whole-network run is open", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    vi.stubGlobal("fetch", backend(row("limbo"), { run: openRun({ kind: "UPDATE", scope: [] }) }))
    draw("/services/limbo")

    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Update" }).getAttribute("aria-disabled")).toBe("true"),
    )
    expect(screen.queryByRole("link", { name: /#41/ })).toBeNull()
  })

  it("leaves the actions alone when no run is open", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    vi.stubGlobal("fetch", backend(row("smp")))
    draw("/services/smp")

    const update = await screen.findByRole("button", { name: "Update" })
    await waitFor(() => expect(screen.queryByRole("link", { name: /#\d+/ })).toBeNull())
    expect(asButton(update).disabled).toBe(false)
  })
})

describe("offline", () => {
  const running = openRun({ status: "RUNNING" })
  it("reads a run taking this service down as going offline", () => {
    expect(offline(running, "smp", "running")).toBe("going")
    expect(offline(openRun({ status: "RUNNING", scope: [] }), "limbo", "running")).toBe("going")
  })
  it("does not for a run elsewhere, one still counting down, or a Start", () => {
    expect(offline(running, "limbo", "running")).toBeUndefined()
    expect(offline(openRun(), "smp", "running")).toBeUndefined()
    expect(offline(openRun({ status: "RUNNING", kind: "START" }), "smp", "running")).toBeUndefined()
  })
  it("reads a stopped container as offline", () => {
    expect(offline(null, "smp", "exited")).toBe("gone")
    expect(offline(null, "smp", undefined)).toBeUndefined()
  })
})

function noop(): void {}

describe("ServicePage - the actions arrive together", () => {
  it("draws no action button until the service is known, and a skeleton in each place", async () => {
    vi.stubGlobal("EventSource", SilentEventSource)
    let answer: (response: Response) => void = noop
    const pending = new Promise<Response>((resolve) => (answer = resolve))
    const served = backend(row("smp", { hasPlugins: true }))
    vi.stubGlobal(
      "fetch",
      vi.fn((url: string) => (url.startsWith("/api/services/") ? pending : served(url))),
    )
    draw("/services/smp")

    const slots = await screen.findAllByTestId("action-skeleton")
    expect(slots.length).toBeGreaterThanOrEqual(2)
    expect(screen.queryByRole("button", { name: "Update" })).toBeNull()
    expect(screen.queryByRole("button", { name: "More actions" })).toBeNull()

    answer(json(200, row("smp", { hasPlugins: true })))
    expect(await screen.findByRole("button", { name: "Update" })).toBeTruthy()
    expect(screen.getByRole("button", { name: "More actions" })).toBeTruthy()
    expect(screen.queryAllByTestId("action-skeleton")).toHaveLength(0)
  })
})

describe("ServicePage - leaving Settings on a wide screen", () => {
  it("opens Console from Settings, although Settings shows its first file by itself", async () => {
    wideScreen()
    vi.stubGlobal("EventSource", SilentEventSource)
    vi.stubGlobal("fetch", backend(row("smp", { hasPlugins: true })))
    const router = draw("/services/smp?tab=settings")

    await screen.findByRole("button", { name: /worlds/i })
    await waitFor(() => expect(router.state.location.search).toEqual({ tab: "settings" }))

    const console = screen.getByRole("tab", { name: /console/i })
    fireEvent.mouseDown(console)
    fireEvent.click(console)
    await waitFor(() => expect(router.state.location.search).toEqual({}))
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(router.state.location.search).toEqual({})
    expect(screen.getByRole("tab", { name: /console/i }).getAttribute("aria-selected")).toBe("true")
  })

  it("leaves Settings for another service", async () => {
    wideScreen()
    vi.stubGlobal("EventSource", SilentEventSource)
    vi.stubGlobal("fetch", backend(row("smp", { hasPlugins: true })))
    const router = draw("/services/smp?tab=settings")

    await screen.findByRole("button", { name: /worlds/i })
    await router.navigate({ to: "/services/$name", params: { name: "proxy" }, search: {} })
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(router.state.location.pathname).toBe("/services/proxy")
    expect(router.state.location.search).toEqual({})
  })
})

describe("serviceSearch", () => {
  it("keeps the two tabs it knows and a file, and drops everything else", () => {
    expect(serviceSearch({ tab: "plugins" })).toEqual({ tab: "plugins" })
    expect(serviceSearch({ tab: "settings", file: "smp/config.yml" })).toEqual({
      tab: "settings",
      file: "smp/config.yml",
    })
    expect(serviceSearch({ tab: "console" })).toEqual({})
    expect(serviceSearch({ tab: "nonsense", file: "" })).toEqual({})
  })
})
