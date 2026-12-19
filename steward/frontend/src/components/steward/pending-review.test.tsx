import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import { PendingReview } from "@/components/steward/pending-review"
import { TooltipProvider } from "@/components/ui/tooltip"
import type { Service } from "@/lib/api"
import { draftValue, resetDrafts, setDraftValue } from "@/lib/drafts"
import { useAgent, useConfigs, useServices } from "@/lib/queries"
import { queryResult } from "@/lib/query-fixtures"
import { useRunLock } from "@/lib/run-lock"
import { locationOf } from "@/lib/setting-fixtures"
import { entryFile, unreadFile } from "@/lib/setting-groups"

const navigateSpy = vi.fn<(options: Record<string, unknown>) => void>()
vi.mock("@tanstack/react-router", () => ({ useNavigate: () => navigateSpy }))

vi.mock("@/lib/queries", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@/lib/queries")>()
  return {
    ...actual,
    useAgent: vi.fn<typeof useAgent>(),
    useConfigs: vi.fn<typeof useConfigs>(),
    useServices: vi.fn<typeof useServices>(),
  }
})

vi.mock("@/lib/run-lock", () => ({
  useRunLock: vi.fn<typeof useRunLock>(),
  touches: () => false,
  lockTitle: () => undefined,
}))

function serviceRow(service: string, overrides: Partial<Service> = {}): Service {
  return {
    service,
    containerId: `c-${service}`,
    state: "running",
    hasConsole: true,
    group: "game",
    inTopology: true,
    drift: "UP_TO_DATE",
    health: "healthy",
    ...overrides,
  }
}

function renderPending() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <TooltipProvider>
        <PendingReview />
      </TooltipProvider>
    </QueryClientProvider>,
  )
}

const fetchSpy = vi.fn<(url: string, init?: RequestInit) => Promise<Response>>()

beforeEach(() => {
  fetchSpy.mockResolvedValue(
    new Response(JSON.stringify({ id: 91, kind: "RECREATE", status: "PENDING" }), {
      status: 202,
      headers: { "Content-Type": "application/json" },
    }),
  )
  vi.stubGlobal("fetch", fetchSpy)
  vi.mocked(useAgent).mockReturnValue(queryResult({ available: true, reachable: true }))
  vi.mocked(useRunLock).mockReturnValue({ run: null, locked: false, title: undefined })
  vi.mocked(useConfigs).mockReturnValue(
    queryResult([
      { ...locationOf("smp/border", { "start-border-diameter": 250 }), live: false },
      locationOf("steward/steward"),
    ]),
  )
  vi.mocked(useServices).mockReturnValue(
    queryResult({
      services: [serviceRow("smp")],
      drift: { checkedAt: "2026-10-19T10:00:00Z", reached: true, unverifiable: [] },
    }),
  )
})

afterEach(() => {
  cleanup()
  resetDrafts()
  navigateSpy.mockClear()
  fetchSpy.mockClear()
  vi.unstubAllGlobals()
})

describe("PendingReview", () => {
  it("shows one empty state when neither drafts nor pending restarts exist", () => {
    renderPending()
    expect(screen.getByText("No unsaved drafts or pending restarts.")).toBeTruthy()
    expect(screen.queryByRole("button", { name: /save all/i })).toBeNull()
  })

  it("shows setting diffs, opens exact editors, scopes shared-group discard, and never offers Save all", () => {
    setDraftValue("steward/steward", "bunq.poll-interval-seconds", 90)
    setDraftValue("steward/steward", "update.at", "04:30")
    setDraftValue(entryFile("steward/steward"), "bunq.poll-interval-seconds", "90")
    setDraftValue(unreadFile("steward/steward"), "u1", { path: "bunq.poll-interval-seconds", raw: "90" })
    setDraftValue("smp/border", "start-border-diameter", { reset: 100 })

    renderPending()

    expect(screen.queryByRole("button", { name: /save all/i })).toBeNull()
    expect(screen.getByText("Default on save: 100")).toBeTruthy()

    // Jump straight to one field
    fireEvent.click(screen.getByRole("button", { name: /start-border-diameter/ }))
    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/services/$name",
      params: { name: "smp" },
      search: { tab: "settings", file: "topic:border", field: "smp/border:start-border-diameter" },
    })

    // Discard only the Prices & bunq topic on the shared steward/steward group
    const pricesCard = screen.getByRole("heading", { name: "Prices & bunq" }).closest("article")!
    fireEvent.click(within(pricesCard).getByRole("button", { name: "Discard" }))

    expect(draftValue("steward/steward", "bunq.poll-interval-seconds")).toBeUndefined()
    expect(draftValue(entryFile("steward/steward"), "bunq.poll-interval-seconds")).toBeUndefined()
    expect(draftValue(unreadFile("steward/steward"), "u1")).toBeUndefined()
    expect(draftValue("steward/steward", "update.at")).toBe("04:30")
    expect(draftValue("smp/border", "start-border-diameter")).toEqual({ reset: 100 })
  })

  it("asks for confirmation before discarding all drafts", async () => {
    setDraftValue("smp/border", "start-border-diameter", 400)
    setDraftValue("texts", "smp/test", { en: ["hello"] })

    renderPending()
    fireEvent.click(screen.getByRole("button", { name: "Discard all drafts" }))

    const dialog = await screen.findByRole("alertdialog")
    expect(within(dialog).getByText("Discard all unsaved drafts?")).toBeTruthy()
    fireEvent.click(within(dialog).getByRole("button", { name: "Discard all drafts" }))

    expect(draftValue("smp/border", "start-border-diameter")).toBeUndefined()
    expect(draftValue("texts", "smp/test")).toBeUndefined()
  })

  it("lists pending restarts with clickable reasons, skip notes, and batch recreate for eligible services only", async () => {
    vi.mocked(useServices).mockReturnValue(
      queryResult({
        services: [
          serviceRow("smp", {
            players: 14,
            restartPending: {
              since: "2026-10-19T10:00:00Z",
              reasons: [
                { kind: "SETTING", key: "smp/border", markedAt: "2026-10-19T10:00:00Z" },
                { kind: "PLUGIN_FILE", key: "LuckPerms/config.yml", markedAt: "2026-10-19T10:01:00Z" },
              ],
            },
          }),
          serviceRow("steward-agent", {
            group: "infrastructure",
            restartPending: {
              since: "2026-10-19T09:50:00Z",
              reasons: [{ kind: "SETTING", key: "steward-agent/runs", markedAt: "2026-10-19T09:50:00Z" }],
            },
          }),
          serviceRow("hunger-games", {
            state: "exited",
            health: "none",
            inactiveMode: true,
            restartPending: {
              since: "2026-10-19T09:45:00Z",
              reasons: [{ kind: "SETTING", key: "hunger-games/config", markedAt: "2026-10-19T09:45:00Z" }],
            },
          }),
        ],
        drift: { checkedAt: "2026-10-19T10:05:00Z", reached: true, unverifiable: [] },
      }),
    )

    renderPending()

    expect(screen.getByText("14")).toBeTruthy()
    expect(screen.getByText("Restart the Steward agent on the host.")).toBeTruthy()
    expect(screen.getByText("Changes apply when this game mode starts.")).toBeTruthy()

    // Click PLUGIN_FILE reason and verify no nested focusable tooltip inside button
    const pluginReason = screen.getByRole("button", { name: /LuckPerms\/config\.yml/ })
    expect(pluginReason.querySelector("[tabindex]")).toBeNull()
    fireEvent.click(pluginReason)
    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/services/$name",
      params: { name: "smp" },
      search: { tab: "settings", file: "plugin:smp:LuckPerms/config.yml" },
    })

    // Batch recreate only targets the 1 eligible service (smp)
    fireEvent.click(screen.getByRole("button", { name: "Restart 1 service" }))
    const dialog = await screen.findByRole("alertdialog")
    fireEvent.click(within(dialog).getByRole("button", { name: "Recreate" }))
    await waitFor(() => expect(fetchSpy).toHaveBeenCalled())
    const [url, init] = fetchSpy.mock.calls[0]
    expect(url).toBe("/api/updates")
    expect(JSON.parse(typeof init?.body === "string" ? init.body : "{}")).toEqual({
      kind: "RECREATE",
      services: ["smp"],
    })
  })
})
