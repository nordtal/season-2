import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { render } from "@testing-library/react"
import { vi } from "vitest"

import type { Person } from "@/lib/api"
import { OperationsHub, RunDetailPage, leaveLegacyTab, operationsSearch } from "@/pages/operations-hub"
import { TooltipProvider } from "@/components/ui/tooltip"
import { configSaved, runSummary } from "@/lib/query-fixtures"
import { documentOf } from "@/lib/setting-fixtures"

/** Stand-ins for the Backups tab and a backup run's page: runs, archives, the summary, the schedule and settings. */

export function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  })
}

export const FILE = "network/backup"
export const IDENTIFIER_PATTERN = /\b\d{17,20}\b/

export function backupConfig() {
  return documentOf(
    "network/backup",
    {
      at: "04:45",
      days: ["MONDAY", "THURSDAY"],
      retention: { daily: 14, weekly: 8, monthly: 6, "collapse-after-days": 3 },
    },
    "rev-1",
  )
}

export function run(over: Record<string, unknown> = {}) {
  return {
    id: 41,
    kind: "BACKUP",
    status: "FAILED",
    actorKind: "HOST",
    actorId: "",
    scope: [],
    recordedServices: [],
    requested: "2026-09-17T04:45:00Z",
    scheduledFor: "2026-09-17T04:45:00Z",
    countdownEnd: "2026-09-17T04:45:00Z",
    moving: [],
    started: "2026-09-17T04:45:02Z",
    finished: "2026-09-17T04:46:08Z",
    stage: "FAILED",
    steps: Array.from({ length: 12 }, (_, index) => saving(`nordtal-s2_volume-${index}`, [], "FAILED")),
    summary: runSummary(),
    ...over,
  }
}

/** A step that saved the archives it names, as the catalogue gives them back. */
export function saving(service: string, saved: Record<string, unknown>[], outcome = "DONE") {
  return { seq: 1, step: "SAVE_VOLUME", service, outcome, lines: [], changes: [], saved, pruned: [] }
}

export function archive(file: string, over: Record<string, unknown> = {}) {
  return { volume: "nordtal-s2_mc-smp", file, bytes: 1_500_000_000, tookMillis: 4000, stopVerified: true, ...over }
}

export function backup(over: Record<string, unknown> = {}) {
  return {
    name: "nordtal-s2_mc-smp-20260917T044500Z.tar.zst",
    bytes: 1_500_000_000,
    human: "1.4 GiB",
    modified: "2026-09-17T04:45:00Z",
    partial: false,
    offsite: true,
    inBackup: true,
    ...over,
  }
}

export function person(over: Partial<Person> = {}): Person {
  return {
    discordId: "300000000000000077",
    memberState: "ACTIVE",
    donor: false,
    admin: true,
    locale: "en",
    localeChosen: false,
    accessStatus: "NONE",
    updated: "2026-09-17T00:00:00Z",
    accessActive: true,
    online: false,
    aura: 0,
    spins: 0,
    ...over,
  }
}

export function backend(
  over: {
    config?: unknown
    put?: (body: unknown) => Response
    runs?: { id: number }[]
    /** The runs only `/api/updates/{id}` answers, as an old one beyond the list's limit. */
    one?: { id: number }[]
    backups?: unknown[]
    backupsDown?: boolean
    /** The answer of `/api/backups/summary`, a status code for a failure. */
    summary?: Record<string, unknown> | number
    scheduleDown?: boolean
    people?: Person[]
  } = {},
) {
  return vi.fn<(url: string, init?: { method?: string; body?: string }) => Promise<Response>>(async (url, init) => {
    if (url === "/api/setting-groups") {
      return json(200, [
        {
          service: "network",
          name: "backup",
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
      if (init?.method === "PUT") {
        return (over.put ?? (() => json(200, configSaved(backupConfig()))))(JSON.parse(init?.body ?? ""))
      }
      return json(200, over.config ?? backupConfig())
    }
    if (url === "/api/backups") {
      if (over.backupsDown) return json(500, { error: "The catalogue is not readable." })
      return json(200, over.backups ?? [backup()])
    }
    if (url === "/api/backups/summary") {
      if (typeof over.summary === "number") return json(over.summary, { error: "The disk is not readable." })
      if (over.summary) return json(200, over.summary)
      return json(200, {
        latestAt: "2026-09-17T04:45:00Z",
        totalBytes: 1_500_000_000,
        archiveCount: 1,
        offsite: "all",
        diskUsableBytes: 40_000_000_000,
        diskTotalBytes: 100_000_000_000,
      })
    }
    if (url.startsWith("/api/backups/") && init?.method === "POST") {
      return json(202, { id: 7, kind: "RESTORE", archive: url })
    }
    const one = /^\/api\/updates\/(\d+)$/.exec(url)
    if (one) {
      const found = (over.one ?? over.runs ?? [run()]).find((candidate) => String(candidate.id) === one[1])
      return found ? json(200, found) : json(404, { error: `There is no request ${one[1]}.` })
    }
    if (url.startsWith("/api/updates?")) return json(200, over.runs ?? [run()])
    if (url === "/api/backup-destinations") {
      return json(200, { offered: false, accounts: [], series: [], repositories: [] })
    }
    if (url === "/api/schedule") {
      if (over.scheduleDown) return json(500, { error: "The schedule is not readable." })
      return json(200, { backupAt: "04:45", zone: "Europe/Berlin", nextBackupAt: null })
    }
    if (url.startsWith("/api/people/lookup")) {
      return json(200, { items: over.people ?? [] })
    }
    if (url === "/api/me") return json(200, { signedIn: true, minecraftHeadBaseUrl: "" })
    throw new Error(`the page asked for ${url}, which this test did not expect`)
  })
}

export const nothing = () => null

export function draw(search = "?tab=backups") {
  const root = createRootRoute()
  const routeTree = root.addChildren([
    createRoute({
      getParentRoute: () => root,
      path: "/operations",
      component: OperationsHub,
      validateSearch: operationsSearch,
      beforeLoad: leaveLegacyTab,
    }),
    createRoute({ getParentRoute: () => root, path: "/runs/$id", component: nothing }),
  ])
  const history = createMemoryHistory({ initialEntries: [`/operations${search}`] })
  const router = createRouter({ routeTree, history })
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={queryClient}>
      <TooltipProvider>
        <RouterProvider router={router} />
      </TooltipProvider>
    </QueryClientProvider>,
  )
  return { history, client: queryClient }
}

export function drawDetail(id: string) {
  const root = createRootRoute()
  const routeTree = root.addChildren([
    createRoute({ getParentRoute: () => root, path: "/runs/$id", component: RunDetailPage }),
    createRoute({
      getParentRoute: () => root,
      path: "/operations",
      component: nothing,
      validateSearch: operationsSearch,
    }),
  ])
  const router = createRouter({
    routeTree,
    history: createMemoryHistory({ initialEntries: [`/runs/${id}`] }),
  })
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
