import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { OverviewPage } from "@/pages/overview"
import { TooltipProvider } from "@/components/ui/tooltip"
import { NETWORK_MAP } from "@/lib/query-fixtures"
import { latestBackup } from "@/lib/backup-name"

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
    detail: [],
    measured: [],
    path: "/",
    ...over,
  }
}

function reading(alerts: Array<{ level?: string }>, unreadable: string | null = null) {
  const level = alerts.some((item) => item.level === "down") ? "down" : alerts.length > 0 || unreadable ? "warn" : "ok"
  return { checkedAt: new Date().toISOString(), unreadable, level, alerts }
}

function backend(over: {
  services?: unknown[]
  backups?: unknown[]
  alerts?: () => Promise<unknown>
  season?: Record<string, unknown>
  activeRun?: Record<string, unknown>
  journal?: unknown[]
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
    if (url === "/api/alerts") return json(200, await (over.alerts?.() ?? Promise.resolve(reading([]))))
    if (url === "/api/season") return json(200, over.season ?? OPEN_SEASON)
    if (url === "/api/updates/active") return json(200, over.activeRun ?? {})
    if (url === "/api/agent") return json(200, { available: true })
    if (url.startsWith("/api/metrics")) return json(200, { points: [] })
    if (url.startsWith("/api/updates")) return json(200, [])
    if (url.startsWith("/api/journal")) return json(200, { items: over.journal ?? [], terms: [] })
    throw new Error(`the page asked for ${url}, which this test did not expect`)
  })
}

const nothing = () => null

function draw() {
  const root = createRootRoute()
  const routeTree = root.addChildren([
    createRoute({ getParentRoute: () => root, path: "/", component: OverviewPage }),
    createRoute({ getParentRoute: () => root, path: "/backups", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/backups/$id", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/updates", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/updates/$id", component: nothing }),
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

describe("OverviewPage - PageHead shows network state, gate badge and online players", () => {
  it("shows the player figure and network state with no gate badge during normal operation", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        services: [service(), service({ service: "proxy", players: 7 })],
      }),
    )
    draw()

    await waitFor(() => expect(screen.getByText("players online").closest("p")?.textContent).toContain("7"))
    expect(screen.getByRole("heading", { level: 1, name: "Overview" })).toBeTruthy()
    expect(screen.getByText("Healthy")).toBeTruthy()
    expect(document.querySelector("[data-season-gate]")).toBeNull()
  })

  it("shows a Maintenance badge linking to /network when maintenance is on", async () => {
    vi.stubGlobal("fetch", backend({ season: { ...OPEN_SEASON, maintenance: true } }))
    draw()

    const link = await screen.findByRole("link", { name: "Maintenance" })
    expect(link.getAttribute("href")).toBe("/network")
  })

  it("shows a Closed badge linking to /network when the season is closed", async () => {
    vi.stubGlobal("fetch", backend({ season: { ...OPEN_SEASON, opening: "CLOSED" } }))
    draw()

    const link = await screen.findByRole("link", { name: "Closed" })
    expect(link.getAttribute("href")).toBe("/network")
  })

  it("never renders a dash before players online when no count was reported", async () => {
    vi.stubGlobal("fetch", backend({ services: [service()] }))
    draw()

    await waitFor(() => expect(screen.getByText("Player count unavailable")).toBeTruthy())
    expect(screen.queryByText("players online")).toBeNull()
  })
})

describe("OverviewPage - Active run strip", () => {
  it("renders nothing when no run is active and shows the active run with Open run when running", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        activeRun: {
          run: {
            id: 42,
            kind: "UPDATE",
            status: "RUNNING",
            actorKind: "ADMIN",
            actorId: "admin",
            scope: [],
            requested: new Date().toISOString(),
            scheduledFor: new Date().toISOString(),
            moving: [],
            stage: "INSTALLING",
            steps: [],
          },
        },
      }),
    )
    draw()

    const strip = await waitFor(() => {
      const el = document.querySelector<HTMLElement>('[data-active-run="42"]')
      expect(el).not.toBeNull()
      return el!
    })
    expect(strip.textContent).toContain("Update")
    expect(strip.textContent).toContain("installing")
    expect(within(strip).getByRole("link", { name: "Open run" }).getAttribute("href")).toBe("/updates/42")
  })
})

describe("OverviewPage - Needs attention deduplicates, caps at 3 and formats service titles", () => {
  it("deduplicates alerts, uses serviceTitle, caps at 3 rows and links overflow to /journal", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        alerts: () =>
          Promise.resolve(
            reading([
              alert("hunger-games", "down", { path: "/services/hunger-games" }),
              alert("hunger-games", "down", { path: "/services/hunger-games" }),
              alert("offsite", "warn", { type: "backup", path: "/backups" }),
              alert("smp", "down", { path: "/services/smp" }),
              alert("disk", "warn", { type: "disk", path: "/system" }),
            ]),
          ),
      }),
    )
    draw()

    await waitFor(() => expect(screen.getByRole("heading", { name: "Needs attention" })).toBeTruthy())
    const rows = document.querySelectorAll("[data-attention-alert]")
    expect(rows).toHaveLength(3)
    expect(rows[0].textContent).toContain("Hunger Games is not running")
    expect(screen.getByRole("link", { name: "Open Hunger Games" }).getAttribute("href")).toBe("/services/hunger-games")
    const overflow = screen.getByRole("link", { name: "1 more in journal" })
    expect(overflow.getAttribute("href")).toBe("/journal")
  })

  it("shows a complete subject-bearing sentence when /api/alerts fails", async () => {
    vi.stubGlobal("fetch", async (url: string) => {
      if (url === "/api/alerts") return json(503, { error: "Broken." })
      return backend({})(url)
    })
    draw()

    await waitFor(() => expect(screen.getByText("Alerts could not be read.")).toBeTruthy())
  })
})

describe("OverviewPage - four uniform stat cards with usage bar fallbacks", () => {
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
    // CPU, Memory and Disk render usage bars when metrics have no points; Latest backup has no bar.
    await waitFor(() => {
      expect(cards[0].querySelector('[role="meter"]')).not.toBeNull()
      expect(cards[1].querySelector('[role="meter"]')).not.toBeNull()
      expect(cards[2].querySelector('[role="meter"]')).not.toBeNull()
    })
    expect(cards[3].querySelector('[role="meter"]')).toBeNull()
  })

  it("links Latest backup to /backups and picks the deterministic newest archive", async () => {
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

    vi.stubGlobal("fetch", backend({ backups: [small, large] }))
    draw()

    const label = await screen.findByText("Latest backup")
    const card = label.closest("[data-stat-card]")
    await waitFor(() => expect(card?.textContent).toContain("362.1 MiB"))
    const anchor = label.closest("a")
    expect(anchor?.getAttribute("href")).toBe("/backups")
  })
})

describe("OverviewPage - Services table, outdated link, and non-alert Latest actions", () => {
  it("renders 5-column Services table without Version or Network diagram, shows N outdated link, and preserves Ctrl+click", async () => {
    const openSpy = vi.fn<(url?: string, target?: string, features?: string) => Window | null>()
    vi.stubGlobal("open", openSpy)
    vi.stubGlobal(
      "fetch",
      backend({
        services: [
          service({ service: "smp", players: 3, drift: "OUTDATED" }),
          service({ service: "postgres", image: "postgres:17-alpine" }),
          service({ service: "proxy", players: 3, drift: "OUTDATED" }),
        ],
      }),
    )
    draw()

    await waitFor(() => expect(document.querySelector('[data-service-row="smp"]')).not.toBeNull())
    expect(screen.queryByRole("columnheader", { name: "Version" })).toBeNull()
    expect(screen.queryByRole("heading", { name: "Network" })).toBeNull()

    const outdatedLink = screen.getByRole("link", { name: "2 outdated" })
    expect(outdatedLink.getAttribute("href")).toBe("/updates")

    const smpRow = document.querySelector<HTMLElement>('[data-service-row="smp"]')!
    expect(within(smpRow).getByRole("link", { name: "SMP" }).getAttribute("href")).toBe("/services/smp")
    expect(smpRow.textContent).not.toContain("1.4.0")

    fireEvent.click(smpRow, { ctrlKey: true })
    expect(openSpy).toHaveBeenCalledWith("/services/smp", "_blank", "noopener")

    const proxyRow = document.querySelector<HTMLElement>('[data-service-row="proxy"]')!
    expect(within(proxyRow).getByRole("link", { name: "Proxy" }).getAttribute("href")).toBe("/network")
  })

  it("filters out alert entries from Latest actions and places Open journal in the panel header", async () => {
    const now = new Date().toISOString()
    vi.stubGlobal(
      "fetch",
      backend({
        journal: [
          {
            key: "alert-1",
            occurred: now,
            actor: { kind: "SYSTEM" },
            alert: alert("smp", "down"),
          },
          {
            key: "entry-1",
            occurred: now,
            actor: { kind: "ADMIN", person: "admin" },
            entry: {
              action: "KEY_ADDED",
              line: { key: "journal.action", args: { action: { kind: "choice", value: "key-added" } } },
            },
          },
        ],
      }),
    )
    draw()

    await waitFor(() => expect(document.querySelectorAll("[data-overview-action]")).toHaveLength(1))
    const actionsSection = screen.getByRole("heading", { name: "Latest actions" }).closest("section")!
    expect(within(actionsSection).getByRole("link", { name: "Open journal" }).getAttribute("href")).toBe("/journal")
    expect(actionsSection.textContent).not.toContain("is not running")
  })
})
