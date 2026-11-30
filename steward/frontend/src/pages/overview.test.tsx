import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { act, cleanup, render, screen, waitFor, within } from "@testing-library/react"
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

function backend(over: { services?: unknown[]; backups?: unknown[]; alerts?: () => Promise<unknown> }) {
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
    if (url === "/api/agent") return json(200, { available: true })
    if (url.startsWith("/api/metrics")) return json(200, { points: [] })
    if (url.startsWith("/api/updates")) return json(200, [])
    if (url.startsWith("/api/journal")) return json(200, { items: [], terms: [] })
    throw new Error(`the page asked for ${url}, which this test did not expect`)
  })
}

const nothing = () => null
const noop = () => undefined

function draw() {
  const root = createRootRoute()
  const routeTree = root.addChildren([
    createRoute({ getParentRoute: () => root, path: "/", component: OverviewPage }),
    createRoute({ getParentRoute: () => root, path: "/backups", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/updates", component: nothing }),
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

function issuesCard(): HTMLElement | null {
  const label = screen.queryByText("Issues")
  return label?.closest("[data-stat-card]") ?? null
}

const said = () => issuesCard()?.textContent ?? ""
const COULD_NOT_READ = /could not/

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("OverviewPage - PageHead shows network state and online players without a leading dash", () => {
  it("shows the player figure and network state in PageHead", async () => {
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
  })

  it("never renders a dash before players online when no count was reported", async () => {
    vi.stubGlobal("fetch", backend({ services: [service()] }))
    draw()

    await waitFor(() => expect(screen.getByText("Player count unavailable")).toBeTruthy())
    expect(screen.queryByText("players online")).toBeNull()
  })
})

describe("OverviewPage - Needs attention deduplicates open alerts and provides actions", () => {
  it("lists each open alert once with its action button", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        alerts: () =>
          Promise.resolve(
            reading([
              alert("smp", "down", { path: "/services/smp" }),
              alert("smp", "down", { path: "/services/smp" }),
              alert("offsite", "warn", { type: "backup", path: "/backups" }),
            ]),
          ),
      }),
    )
    draw()

    await waitFor(() => expect(screen.getByRole("heading", { name: "Needs attention" })).toBeTruthy())
    const rows = document.querySelectorAll("[data-attention-alert]")
    expect(rows).toHaveLength(2)
    expect(screen.getByRole("link", { name: "Open SMP" }).getAttribute("href")).toBe("/services/smp")
    expect(screen.getByRole("link", { name: "Open backups" }).getAttribute("href")).toBe("/backups")
  })
})

describe("OverviewPage - the Issues stat card reflects what Steward judged", () => {
  it("names every alert's subject and is red when one is down", async () => {
    vi.stubGlobal(
      "fetch",
      backend({ alerts: () => Promise.resolve(reading([alert("smp", "down"), alert("bot", "warn")])) }),
    )
    draw()

    await waitFor(() => expect(said()).toContain("smp, bot"))
    expect(said()).toContain("2")
    expect(issuesCard()?.innerHTML).toContain("text-destructive")
    expect(said()).not.toMatch(COULD_NOT_READ)
  })

  it("keeps the card waiting while steward has not read the stack yet", async () => {
    vi.stubGlobal("fetch", backend({ alerts: () => Promise.resolve({ ...reading([]), checkedAt: undefined }) }))
    draw()

    await waitFor(() => expect(issuesCard()).not.toBeNull())
    await waitFor(() => expect(issuesCard()!.querySelector("[data-slot='skeleton-text']")).not.toBeNull())
    expect(said()).not.toContain("0")
  })

  it("says it could not read everything beside what it last knew", async () => {
    vi.stubGlobal(
      "fetch",
      backend({ alerts: () => Promise.resolve(reading([alert("bot", "warn")], "the agent did not answer")) }),
    )
    draw()

    await waitFor(() => expect(said()).toContain("bot"))
    expect(said()).toMatch(COULD_NOT_READ)
  })

  it("draws a dash, never a zero, when alerts could not be fetched", async () => {
    vi.stubGlobal("fetch", async (url: string) => {
      if (url === "/api/alerts") return json(503, { error: "Broken." })
      return backend({})(url)
    })
    draw()

    await waitFor(() => expect(said()).toMatch(COULD_NOT_READ))
    expect(said()).not.toContain("0")
  })

  it("shows a placeholder while reading, and a settled zero once a healthy stack answers", async () => {
    let answer: (value: unknown) => void = noop
    const held = new Promise<unknown>((resolve) => {
      answer = resolve
    })
    vi.stubGlobal("fetch", backend({ alerts: () => held }))
    draw()

    await waitFor(() => expect(issuesCard()).not.toBeNull())
    expect(said()).not.toContain("0")

    await act(async () => {
      answer(reading([]))
    })

    await waitFor(() => expect(said()).toContain("0"))
    expect(said()).not.toMatch(COULD_NOT_READ)
  })
})

describe("OverviewPage - six uniform stat cards on one grid", () => {
  it("renders CPU, Memory, Disk, Latest backup, Outdated services, and Issues in uniform cards", async () => {
    vi.stubGlobal("fetch", backend({}))
    draw()

    await waitFor(() => expect(screen.getByText("CPU")).toBeTruthy())
    const cards = [...document.querySelectorAll("[data-stat-card]")]
    expect(cards).toHaveLength(6)
    const labels = cards.map((card) => card.querySelector("span")?.textContent ?? "")
    expect(labels).toEqual(["CPU", "Memory", "Disk", "Latest backup", "Outdated services", "Issues"])
    const figures = [...document.querySelectorAll("[data-stat-figure]")]
    expect(figures).toHaveLength(6)
    for (const figure of figures) {
      expect(figure.className).toContain("text-figure")
      expect(figure.className).toContain("tnum")
      expect(figure.className).not.toContain("font-mono")
    }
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

describe("OverviewPage - dense clickable Services table and compact Network band", () => {
  it("renders clickable service rows with version, CPU, memory, and uptime alongside the network band", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        services: [
          service({ service: "smp", players: 3 }),
          service({ service: "postgres", image: "postgres:17-alpine" }),
          service({ service: "proxy", players: 3 }),
        ],
      }),
    )
    draw()

    await waitFor(() => expect(document.querySelector('[data-service-row="smp"]')).not.toBeNull())
    const smpRow = document.querySelector<HTMLElement>('[data-service-row="smp"]')!
    expect(within(smpRow).getByRole("link", { name: "SMP" }).getAttribute("href")).toBe("/services/smp")
    expect(smpRow.textContent).toContain("1.4.0")

    const proxyRow = document.querySelector<HTMLElement>('[data-service-row="proxy"]')!
    expect(within(proxyRow).getByRole("link", { name: "Proxy" }).getAttribute("href")).toBe("/network")

    await waitFor(() => expect(document.querySelector('[data-node="smp"]')).not.toBeNull())
    expect(screen.getByRole("heading", { name: "Network" })).toBeTruthy()
  })
})
