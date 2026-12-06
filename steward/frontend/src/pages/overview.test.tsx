import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { ActiveRunStrip } from "@/components/steward/active-run-strip"
import { OverviewPage, overviewSearch } from "@/pages/overview"
import { TooltipProvider } from "@/components/ui/tooltip"
import { NETWORK_MAP } from "@/lib/query-fixtures"
import { latestBackup } from "@/lib/backup-name"
import { tipOf } from "@/lib/test-elements"

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  })
}

const HOUR = 3_600_000

const HOST = {
  cpus: 6,
  cpuPercent: 12,
  memoryTotalBytes: 8_000_000_000,
  memoryAvailableBytes: 4_000_000_000,
  diskTotalBytes: 100_000_000_000,
  diskUsedBytes: 40_000_000_000,
}

const OPEN_SEASON = {
  opening: "LAUNCHED",
  maintenance: false,
  mode: "SMP",
  anchoredGrants: 0,
}

function service(over: Record<string, unknown> = {}) {
  return {
    service: "smp",
    containerId: "abc",
    image: "ghcr.io/nordtal/smp:1.4.0",
    state: "running",
    status: "Up 3 hours (healthy)",
    hasConsole: true,
    group: "game",
    inTopology: true,
    drift: "UP_TO_DATE",
    health: "healthy",
    startedAt: new Date(Date.now() - 3 * HOUR).toISOString(),
    cpuPercent: 2.5,
    memoryBytes: 2_000_000_000,
    ...over,
  }
}

function backup(hoursAgo: number, over: Record<string, unknown> = {}) {
  return {
    name: "nordtal-s2_mc-smp-20260912T044500Z.tar.zst",
    bytes: 1_500_000_000,
    human: "1.4 GiB",
    modified: new Date(Date.now() - hoursAgo * HOUR).toISOString(),
    partial: false,
    offsite: true,
    inBackup: true,
    ...over,
  }
}

function dump(hoursAgo: number) {
  return {
    name: "nordtal-20260912T024500Z.dump",
    bytes: 40_000_000,
    human: "38.1 MiB",
    modified: new Date(Date.now() - hoursAgo * HOUR).toISOString(),
    partial: false,
  }
}

function alert(subject: string, level: "warn" | "down", over: Record<string, unknown> = {}) {
  return {
    type: "service",
    level,
    subject,
    title: { key: "alert.not-running", args: { service: { kind: "text", value: subject } } },
    detail: [
      {
        key: "alert.docker-state",
        args: { service: { kind: "text", value: subject }, state: { kind: "text", value: "exited" } },
      },
    ],
    measured: [],
    path: `/services/${subject}`,
    ...over,
  }
}

function reading(alerts: Array<Record<string, unknown> & { level?: string }>, unreadable: string | null = null) {
  const level = alerts.some((item) => item.level === "down") ? "down" : alerts.length > 0 || unreadable ? "warn" : "ok"
  return { checkedAt: new Date().toISOString(), unreadable, level, alerts }
}

function backend(over: {
  services?: unknown[]
  backups?: unknown[]
  backupSummary?: Record<string, unknown>
  alerts?: () => Promise<unknown>
  season?: Record<string, unknown>
  gate?: Record<string, unknown>
  activeRun?: Record<string, unknown>
}) {
  return vi.fn<(url: string) => Promise<Response>>(async (url: string) => {
    if (url === "/api/services") {
      return json(200, {
        services: over.services ?? [service()],
        drift: { checkedAt: new Date().toISOString(), reached: true, unverifiable: [] },
      })
    }
    if (url === "/api/host") return json(200, HOST)
    if (url === "/api/topology") return json(200, NETWORK_MAP)
    if (url === "/api/backups") return json(200, over.backups ?? [backup(2), dump(2)])
    if (url === "/api/backups/summary") {
      return json(
        200,
        over.backupSummary ?? {
          latestAt: new Date(Date.now() - 2 * HOUR).toISOString(),
          totalBytes: 1_540_000_000,
          archiveCount: 2,
          offsite: "all",
        },
      )
    }
    if (url === "/api/alerts") return json(200, await (over.alerts?.() ?? Promise.resolve(reading([]))))
    if (url === "/api/season") return json(200, over.season ?? OPEN_SEASON)
    if (url === "/api/season/gate") return over.gate ? json(200, over.gate) : json(404, { error: "not mocked" })
    if (url === "/api/updates/active") return json(200, over.activeRun ?? {})
    if (url === "/api/agent") return json(200, { available: true })
    if (url.startsWith("/api/metrics")) return json(200, { points: [] })
    if (url.startsWith("/api/updates")) return json(200, [])
    throw new Error(`the page asked for ${url}, which this test did not expect`)
  })
}

const nothing = () => null

function draw(component = OverviewPage) {
  const root = createRootRoute()
  const routeTree = root.addChildren([
    createRoute({ getParentRoute: () => root, path: "/", component, validateSearch: overviewSearch }),
    createRoute({ getParentRoute: () => root, path: "/backups", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/backups/$id", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/operations", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/runs/$id", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/network", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/system", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/services/$name", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/journal", component: nothing }),
  ])
  const router = createRouter({
    routeTree,
    history: createMemoryHistory({ initialEntries: ["/"] }),
  })
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })

  return render(
    <QueryClientProvider client={queryClient}>
      <TooltipProvider>
        <RouterProvider router={router} />
      </TooltipProvider>
    </QueryClientProvider>,
  )
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

it("sorts services within their groups and keeps the service links", async () => {
  vi.stubGlobal(
    "fetch",
    backend({
      services: [
        service({ service: "smp", cpuPercent: 4 }),
        service({ service: "hunger-games", cpuPercent: 6 }),
        service({ service: "proxy", group: "network", cpuPercent: 8 }),
        service({ service: "postgres", group: "infrastructure", cpuPercent: 11 }),
        service({ service: "discord-bot", group: "community", cpuPercent: 1 }),
      ],
    }),
  )
  draw()
  await screen.findByRole("link", { name: "SMP" })
  const cpu = screen.getByRole("button", { name: "CPU" })
  fireEvent.click(cpu)
  await waitFor(() => expect(cpu.closest("th")?.getAttribute("aria-sort")).toBe("descending"))
  const rows = [...document.querySelectorAll("[data-service-row]")].map((row) => row.getAttribute("data-service-row"))
  expect(rows).toEqual(["proxy", "hunger-games", "smp", "discord-bot", "postgres"])
  expect(document.querySelector('[data-service-row="proxy"] a')?.getAttribute("href")).toBe("/network")
  expect(screen.getByRole("link", { name: "SMP" }).getAttribute("href")).toBe("/services/smp")
})

describe("OverviewPage - PageHead shows network state, gate badge and online players", () => {
  it("shows the player figure, network state and clickable Live gate badge during normal operation", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        services: [service(), service({ service: "proxy", group: "network", players: 7 })],
      }),
    )
    draw()

    await waitFor(() => expect(screen.getByText("players online").closest("p")?.textContent).toContain("7"))
    expect(screen.getByRole("heading", { level: 1, name: "Overview" })).toBeTruthy()
    expect(screen.getByText("Healthy")).toBeTruthy()
    const gateLink = document.querySelector<HTMLAnchorElement>('[data-season-gate="live"]')
    expect(gateLink?.getAttribute("href")).toBe("/network")
    expect(screen.queryByRole("heading", { name: "Needs attention" })).toBeNull()
    expect(screen.queryByRole("heading", { name: "Latest actions" })).toBeNull()
  })

  it("shows a Maintenance badge linking to /network when maintenance is on", async () => {
    vi.stubGlobal("fetch", backend({ season: { ...OPEN_SEASON, maintenance: true } }))
    draw()

    const link = await screen.findByRole("link", { name: "Maintenance" })
    expect(link.getAttribute("href")).toBe("/network")
  })

  it("shows the Waiting room badge while a running switch holds members and releases when a switch fails", async () => {
    const running = {
      id: 7,
      kind: "SWITCH_MODE",
      status: "RUNNING",
      actorKind: "HOST",
      actorId: "",
      scope: [],
      requested: "2026-06-01T11:58:00Z",
      scheduledFor: "2026-06-01T11:58:00Z",
      moving: [],
      started: "2026-06-01T11:58:00Z",
      steps: [],
    }
    vi.stubGlobal(
      "fetch",
      backend({ season: { ...OPEN_SEASON, lastSwitch: { target: "HUNGER_GAMES", run: running } } }),
    )
    draw()

    const link = await screen.findByRole("link", { name: "Waiting room" })
    expect(link.getAttribute("data-season-gate")).toBe("waiting")
    expect(link.querySelector("[data-slot=status-badge]")?.getAttribute("data-tone")).toBe("warn")

    cleanup()

    const failed = { ...running, status: "FAILED" }
    vi.stubGlobal("fetch", backend({ season: { ...OPEN_SEASON, lastSwitch: { target: "HUNGER_GAMES", run: failed } } }))
    draw()

    const liveLink = await screen.findByRole("link", { name: "Live" })
    expect(liveLink.getAttribute("data-season-gate")).toBe("live")
  })

  it("drops observedHold from the unavailable gate tooltip once paths.release expires", async () => {
    const expiredAt = new Date(Date.now() - 5_000).toISOString()
    vi.stubGlobal(
      "fetch",
      backend({
        season: { ...OPEN_SEASON, maintenance: true },
        gate: {
          proof: "UNAVAILABLE",
          effectiveGate: "MAINTENANCE",
          observedHold: "MAINTENANCE",
          configuredGate: "MAINTENANCE",
          maintenanceApplied: true,
          switchHoldActive: false,
          switchFailed: false,
          cachedPolicy: true,
          detail: "login_db_unreachable",
          evaluatedAt: new Date(Date.now() - 35_000).toISOString(),
          paths: {
            serverList: { state: "CONFIRMED", expiresAt: expiredAt, scopeProxies: 1 },
            knownLogin: { state: "FALLBACK_ONLY", expiresAt: expiredAt, scopeProxies: 1 },
            unknownLogin: { state: "BLOCKED", scopeProxies: 1 },
            release: { state: "CONFIRMED", expiresAt: expiredAt, scopeProxies: 1 },
            fallbackCache: { activeEntries: 5, windowSeconds: 900 },
          },
          presence: { state: "UNAVAILABLE", proxies: [], serverCounts: {}, roster: [] },
          waitingRoom: { state: "UNAVAILABLE", coveredRooms: [], missingRooms: ["limbo"] },
        },
      }),
    )
    draw()

    const link = await screen.findByRole("link", { name: "Gate unavailable" })
    const tip = tipOf(link)
    expect(tip).toContain("New logins cannot reach the database.")
    expect(tip).not.toContain("Maintenance hold active")
  })

  it("shows Transfer in progress popover without an unproved combined total during dual-proxy coverage", async () => {
    const now = new Date()
    const obs = new Date(now.getTime() - 2_000).toISOString()
    const exp = new Date(now.getTime() + 28_000).toISOString()
    vi.stubGlobal(
      "fetch",
      backend({
        gate: {
          proof: "CONFIRMED",
          effectiveGate: "LIVE",
          configuredGate: "LIVE",
          maintenanceApplied: false,
          switchHoldActive: false,
          switchFailed: false,
          cachedPolicy: false,
          evaluatedAt: now.toISOString(),
          expiresAt: exp,
          paths: {
            serverList: { state: "CONFIRMED", scopeProxies: 2 },
            knownLogin: { state: "CONFIRMED", scopeProxies: 2 },
            unknownLogin: { state: "CONFIRMED", scopeProxies: 2 },
            release: { state: "CONFIRMED", scopeProxies: 2 },
            fallbackCache: { activeEntries: 0, windowSeconds: 900 },
          },
          presence: {
            state: "TRANSFER",
            observedAt: obs,
            expiresAt: exp,
            proxies: [
              {
                service: "proxy",
                standby: false,
                players: 3,
                pendingHandshakes: 0,
                acceptingAdmissions: false,
                observedAt: obs,
                expiresAt: exp,
                fresh: true,
              },
              {
                service: "proxy-standby",
                standby: true,
                players: 7,
                pendingHandshakes: 0,
                acceptingAdmissions: true,
                observedAt: obs,
                expiresAt: exp,
                fresh: true,
              },
            ],
            serverCounts: {},
            roster: [],
          },
          waitingRoom: { state: "UNAVAILABLE", coveredRooms: [], missingRooms: ["limbo", "limbo-standby"] },
        },
      }),
    )
    draw()

    const trigger = await screen.findByRole("button", { name: "Transfer in progress" })
    expect(screen.queryByText(/10/)).toBeNull()
    fireEvent.click(trigger)
    expect(await screen.findByText("Proxy standby")).toBeTruthy()
    expect(screen.getAllByText("Proxy").length).toBeGreaterThanOrEqual(1)
  })

  it("shows a Closed badge linking to /network when the season is closed", async () => {
    vi.stubGlobal("fetch", backend({ season: { ...OPEN_SEASON, opening: "CLOSED" } }))
    draw()

    const link = await screen.findByRole("link", { name: "Closed" })
    expect(link.getAttribute("href")).toBe("/network")
  })

  it("reads the launch before maintenance and marks Closed with the door", async () => {
    vi.stubGlobal("fetch", backend({ season: { ...OPEN_SEASON, opening: "CLOSED", maintenance: true } }))
    draw()

    const link = await screen.findByRole("link", { name: "Closed" })
    expect(link.getAttribute("data-season-gate")).toBe("closed")
    expect(link.querySelector("svg")).toBeTruthy()
    expect(screen.queryByRole("link", { name: "Maintenance" })).toBeNull()
  })

  it("marks a checked network without alerts Healthy with the green dot", async () => {
    vi.stubGlobal("fetch", backend({ services: [service()] }))
    draw()

    const badge = (await screen.findByText("Healthy")).closest("[data-slot=status-badge]")
    expect(badge?.getAttribute("data-tone")).toBe("healthy")
  })

  it("never renders a dash before players online when no count was reported", async () => {
    vi.stubGlobal("fetch", backend({ services: [service()] }))
    draw()

    await waitFor(() => expect(screen.getByText("Player count unavailable")).toBeTruthy())
    expect(screen.queryByText("players online")).toBeNull()
  })
})

describe("Global active run strip", () => {
  it("shows a countdown and links to the active restore from another page", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        activeRun: {
          run: {
            id: 42,
            kind: "RESTORE",
            status: "RUNNING",
            actorKind: "ADMIN",
            actorId: "admin",
            scope: [],
            requested: new Date().toISOString(),
            scheduledFor: new Date().toISOString(),
            moving: [],
            stage: "COUNTDOWN",
            countdownEnd: new Date(Date.now() + 60_000).toISOString(),
            steps: [],
          },
        },
      }),
    )
    draw(() => <ActiveRunStrip className="" />)

    const strip = await waitFor(() => {
      const el = document.querySelector<HTMLElement>('[data-active-run="42"]')
      expect(el).not.toBeNull()
      return el!
    })
    expect(strip.textContent).toContain("Restore")
    expect(strip.textContent).toContain("countdown")
    expect(within(strip).getByRole("link", { name: "Open run" }).getAttribute("href")).toBe("/runs/42")
    expect(within(strip).getByRole("button", { name: "Cancel run" })).toBeTruthy()
  })

  it("shows formatted service scope on ActiveRunStrip when a run targets specific services", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        activeRun: {
          run: {
            id: 43,
            kind: "UPDATE",
            status: "RUNNING",
            actorKind: "ADMIN",
            actorId: "admin",
            scope: ["smp", "limbo"],
            requested: new Date().toISOString(),
            scheduledFor: new Date().toISOString(),
            moving: [],
            steps: [],
          },
        },
      }),
    )
    draw(() => <ActiveRunStrip className="" />)

    const strip = await waitFor(() => {
      const el = document.querySelector<HTMLElement>('[data-active-run="43"]')
      expect(el).not.toBeNull()
      return el!
    })
    expect(strip.textContent).toContain("SMP, Limbo")
  })
})

describe("OverviewPage - four uniform stat cards with failure states", () => {
  it("renders CPU, Memory, Disk and Latest backup in uniform cards without Issues or Outdated cards", async () => {
    vi.stubGlobal("fetch", backend({}))
    draw()

    await waitFor(() => expect(screen.getByText("CPU")).toBeTruthy())
    const cards = [...document.querySelectorAll("[data-stat-card]")]
    expect(cards).toHaveLength(4)
    const labels = cards.map((card) => card.querySelector("span")?.textContent ?? "")
    expect(labels).toEqual(["CPU", "Memory", "Disk", "Latest backup"])
    const figures = [...document.querySelectorAll("[data-stat-figure]")]
    expect(figures).toHaveLength(4)
    for (const figure of figures) {
      expect(figure.className).toContain("text-figure")
      expect(figure.className).toContain("tnum")
      expect(figure.className).not.toContain("font-mono")
    }
    await waitFor(() => {
      expect(cards[0].querySelector('[role="meter"]')).not.toBeNull()
      expect(cards[1].querySelector('[role="meter"]')).not.toBeNull()
      expect(cards[2].querySelector('[role="meter"]')).not.toBeNull()
    })
    expect(cards[3].querySelector('[role="meter"]')).toBeNull()
  })

  it("shows failure details with no stuck skeletons when /api/host, /api/backups/summary and /api/metrics fail", async () => {
    vi.stubGlobal("fetch", async (url: string) => {
      if (url === "/api/host") return json(500, { error: "host down" })
      if (url === "/api/backups/summary") return json(500, { error: "backups down" })
      if (url.startsWith("/api/metrics")) return json(500, { error: "metrics down" })
      return backend({})(url)
    })
    draw()

    await waitFor(() => expect(screen.getAllByText("Host data could not be read.")).toHaveLength(3))
    expect(screen.getByText("Backups could not be read.")).toBeTruthy()
    const cards = [...document.querySelectorAll("[data-stat-card]")]
    for (const card of cards) {
      expect(card.querySelectorAll('[data-slot="skeleton"], .animate-pulse')).toHaveLength(0)
    }
  })

  it("links Latest backup to /backups and displays total bytes and archive count from /api/backups/summary", async () => {
    const sameTime = new Date(Date.now() - 2 * HOUR).toISOString()
    const small = backup(2, {
      name: "nordtal-s2_mc-hunger-games-plugins-20260912T044500Z.tar.zst",
      bytes: 5_055_659,
      human: "4.8 MiB",
      modified: sameTime,
    })
    const large = backup(2, {
      name: "nordtal-s2_mc-hunger-games-20260912T044500Z.tar.zst",
      bytes: 379_662_880,
      human: "362.1 MiB",
      modified: sameTime,
    })
    expect(latestBackup([small, large])?.human).toBe("362.1 MiB")
    expect(latestBackup([large, small])?.human).toBe("362.1 MiB")

    vi.stubGlobal(
      "fetch",
      backend({
        backupSummary: {
          latestAt: sameTime,
          totalBytes: 5_022_292_023,
          archiveCount: 5,
          offsite: "none",
        },
      }),
    )
    draw()

    const label = await screen.findByText("Latest backup")
    const card = label.closest("[data-stat-card]")
    await waitFor(() => expect(card?.textContent).toContain("4.7 GiB, 5 archives"))
    const anchor = label.closest("a")
    expect(anchor?.getAttribute("href")).toBe("/operations?tab=backups")
  })
})

describe("OverviewPage - full-width Services table with problem cues and shownDrift count", () => {
  it("renders 5-column Services table, marks problem rows, excludes local builds from outdated count, and preserves Ctrl+click", async () => {
    const openSpy = vi.fn<(url?: string, target?: string, features?: string) => Window | null>()
    vi.stubGlobal("open", openSpy)
    vi.stubGlobal(
      "fetch",
      backend({
        services: [
          service({ service: "smp", players: 3, drift: "OUTDATED", localBuild: { image: "local-smp:dev", jars: [] } }),
          service({ service: "postgres", image: "postgres:17-alpine" }),
          service({ service: "proxy", players: 3, drift: "OUTDATED" }),
          service({ service: "hunger-games", state: "exited", alert: "down" }),
        ],
        alerts: () => Promise.resolve(reading([alert("hunger-games", "down")])),
      }),
    )
    draw()

    await waitFor(() => expect(document.querySelector('[data-service-row="smp"]')).not.toBeNull())
    expect(screen.queryByRole("columnheader", { name: "Version" })).toBeNull()
    expect(screen.queryByRole("heading", { name: "Needs attention" })).toBeNull()
    expect(screen.queryByRole("heading", { name: "Latest actions" })).toBeNull()

    // Overview head names what is down and links to it instead of showing a blanket Down.
    const downLink = screen.getByRole("link", { name: "1 service down" })
    expect(downLink.getAttribute("href")).toBe("/services/hunger-games")
    expect(screen.queryByText("Down")).toBeNull()

    // Only proxy counts as outdated; smp has a localBuild so shownDrift is LOCAL.
    const outdatedLink = screen.getByRole("link", { name: "1 outdated" })
    expect(outdatedLink.getAttribute("href")).toBe("/operations")

    // Down service shows its state once without a second red AlertCue.
    const hgRow = document.querySelector<HTMLElement>('[data-service-row="hunger-games"]')!
    expect(hgRow.getAttribute("data-service-problem")).toBe("down")
    expect(hgRow.querySelector('[data-slot="status-badge"][data-tone="down"]')).not.toBeNull()
    expect(hgRow.querySelector("[data-alert-cue]")).toBeNull()

    const smpRow = document.querySelector<HTMLElement>('[data-service-row="smp"]')!
    expect(within(smpRow).getByRole("link", { name: "SMP" }).getAttribute("href")).toBe("/services/smp")
    fireEvent.click(smpRow, { ctrlKey: true })
    expect(openSpy).toHaveBeenCalledWith("/services/smp", "_blank", "noopener")

    const proxyRow = document.querySelector<HTMLElement>('[data-service-row="proxy"]')!
    expect(within(proxyRow).getByRole("link", { name: "Proxy" }).getAttribute("href")).toBe("/network")
  })

  it("keeps Memory and Disk GiB detail with warning dots and shows plain backup alert headline", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        alerts: () =>
          Promise.resolve(
            reading([
              {
                type: "memory",
                level: "warn",
                subject: "memory",
                title: { key: "alert.memory", args: {} },
                detail: [
                  {
                    key: "alert.memory-use",
                    args: { percent: { kind: "number", value: 88 }, threshold: { kind: "number", value: 85 } },
                  },
                ],
                measured: [],
                path: "/",
              },
              {
                type: "disk",
                level: "warn",
                subject: "disk",
                title: { key: "alert.disk", args: {} },
                detail: [
                  {
                    key: "alert.disk-use",
                    args: { percent: { kind: "number", value: 92 }, threshold: { kind: "number", value: 85 } },
                  },
                ],
                measured: [],
                path: "/",
              },
              {
                type: "backup",
                level: "warn",
                subject: "offsite copy",
                title: { key: "alert.no-offsite", args: {} },
                detail: [{ key: "alert.missing", args: { subject: { kind: "text", value: "offsite copy" } } }],
                measured: [],
                path: "/backups",
              },
            ]),
          ),
      }),
    )
    draw()

    await waitFor(() => expect(screen.getByText("No offsite copy yet")).toBeTruthy())
    expect(document.body.textContent).not.toContain("offsite copy: there is none yet.")

    const cards = [...document.querySelectorAll<HTMLElement>("[data-stat-card]")]
    expect(cards[1].textContent).toContain("GiB")
    expect(cards[1].querySelector('[data-alert-dot="warn"]')).not.toBeNull()
    expect(cards[2].textContent).toContain("GiB")
    expect(cards[2].querySelector('[data-alert-dot="warn"]')).not.toBeNull()
  })

  it("hides standby and one-shot services before topology answers and when topology fails", async () => {
    const services = [
      service({ service: "smp" }),
      service({ service: "limbo-standby", state: "exited", standby: true }),
      service({ service: "proxy-standby", state: "exited", standby: true }),
      service({ service: "migrate", state: "exited", oneShot: true }),
    ]

    vi.stubGlobal("fetch", (url: string) => {
      if (url === "/api/topology") return new Promise<Response>(() => {})
      return backend({ services })(url)
    })
    draw()

    await waitFor(() => expect(document.querySelector('[data-service-row="smp"]')).not.toBeNull())
    expect(document.querySelector('[data-service-row="limbo-standby"]')).toBeNull()
    expect(document.querySelector('[data-service-row="proxy-standby"]')).toBeNull()
    expect(document.querySelector('[data-service-row="migrate"]')).toBeNull()

    cleanup()

    vi.stubGlobal("fetch", (url: string) => {
      if (url === "/api/topology") return Promise.resolve(json(500, { title: "topology down" }))
      return backend({ services })(url)
    })
    draw()

    await waitFor(() => expect(document.querySelector('[data-service-row="smp"]')).not.toBeNull())
    expect(document.querySelector('[data-service-row="limbo-standby"]')).toBeNull()
    expect(document.querySelector('[data-service-row="proxy-standby"]')).toBeNull()
    expect(document.querySelector('[data-service-row="migrate"]')).toBeNull()
  })

  it("shows Alerts unavailable with cause on error and hides stale alerts when unreadable", async () => {
    vi.stubGlobal("fetch", (url: string) => {
      if (url === "/api/alerts") return Promise.resolve(json(500, { title: "alert store offline" }))
      return backend({})(url)
    })
    draw()

    const badge = await screen.findByText("Alerts unavailable")
    expect(screen.queryByText("Warning")).toBeNull()
    expect(tipOf(badge)).toContain("alert store offline")

    cleanup()

    vi.stubGlobal(
      "fetch",
      backend({
        services: [service({ service: "smp" }), service({ service: "hunger-games", state: "exited", alert: "down" })],
        alerts: () =>
          Promise.resolve(
            reading(
              [
                alert("hunger-games", "down"),
                {
                  type: "backup",
                  level: "warn",
                  subject: "offsite copy",
                  title: { key: "alert.no-offsite", args: {} },
                  detail: [],
                  measured: [],
                  path: "/backups",
                },
              ],
              "docker socket refused",
            ),
          ),
      }),
    )
    draw()

    const unreadableBadge = await screen.findByText("Alerts unavailable")
    expect(screen.queryByText("Warning")).toBeNull()
    expect(tipOf(unreadableBadge)).toContain("docker socket refused")
    expect(screen.queryByText("No offsite copy yet")).toBeNull()
    const hgRow = await waitFor(() => document.querySelector<HTMLElement>('[data-service-row="hunger-games"]')!)
    expect(hgRow.getAttribute("data-service-problem")).toBeNull()
  })

  it("shows Alerts unavailable instead of a skeleton when the first reading is unreadable without checkedAt", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        alerts: () =>
          Promise.resolve({
            level: "warn",
            unreadable: "docker socket refused",
            alerts: [],
          }),
      }),
    )
    draw()

    const badge = await screen.findByText("Alerts unavailable")
    expect(tipOf(badge)).toContain("docker socket refused")
  })
})
