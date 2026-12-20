import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import { SettingsIndex } from "@/components/steward/settings-index"
import { TooltipProvider } from "@/components/ui/tooltip"
import type { Service } from "@/lib/api"
import { resetDrafts, setDraftValue } from "@/lib/drafts"
import { useConfigs, useServices } from "@/lib/queries"
import { pendingQueryResult, queryResult } from "@/lib/query-fixtures"
import type { SystemSearch } from "@/lib/route-search"
import { locationOf } from "@/lib/setting-fixtures"

const navigateSpy = vi.fn<(options: Record<string, unknown>) => void>()
vi.mock("@tanstack/react-router", () => ({ useNavigate: () => navigateSpy }))

vi.mock("@/lib/queries", () => ({
  useConfigs: vi.fn<typeof useConfigs>(),
  useServices: vi.fn<typeof useServices>(),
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

function renderIndex(search: SystemSearch = { tab: "index" }, onSearchChange = vi.fn<(next: SystemSearch) => void>()) {
  return {
    onSearchChange,
    ...render(
      <TooltipProvider>
        <SettingsIndex search={search} onSearchChange={onSearchChange} />
      </TooltipProvider>,
    ),
  }
}

beforeEach(() => {
  vi.mocked(useServices).mockReturnValue(
    queryResult({
      services: [
        serviceRow("smp", {
          restartPending: {
            since: "2026-10-19T10:00:00Z",
            reasons: [{ kind: "SETTING", key: "smp/worlds", markedAt: "2026-10-19T10:00:00Z" }],
          },
        }),
        serviceRow("steward", { group: "infrastructure" }),
        serviceRow("steward-agent", { group: "infrastructure" }),
      ],
      drift: { checkedAt: "2026-10-19T10:00:00Z", reached: true, unverifiable: [] },
    }),
  )
  vi.mocked(useConfigs).mockReturnValue(
    queryResult([
      locationOf("smp/border", { "start-border-diameter": 500 }),
      { ...locationOf("smp/worlds"), live: false },
      locationOf("steward/alerts"),
      {
        ...locationOf("steward/web"),
        environment: ["public-url"],
        environmentOverrides: { "public-url": { variable: "STEWARD_PUBLIC_URL", value: "https://example.test" } },
      },
      locationOf("steward/steward", { "bunq.poll-interval-seconds": 120 }),
      locationOf("steward-agent/runs"),
      locationOf("network/prices"),
    ]),
  )
})

afterEach(() => {
  cleanup()
  resetDrafts()
  navigateSpy.mockClear()
})

describe("SettingsIndex", () => {
  it("groups topics by service and routes shared-group topics to their own canonical pages", () => {
    renderIndex()

    fireEvent.click(screen.getByRole("button", { name: /Update schedule/ }))
    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/operations",
      search: { tab: "storage" },
    })

    navigateSpy.mockClear()
    fireEvent.click(screen.getByRole("button", { name: /Agent and runtime/ }))
    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/system",
      search: { tab: "settings", file: "topic:steward-agent" },
    })

    navigateSpy.mockClear()
    fireEvent.click(screen.getByRole("button", { name: /Prices & bunq/ }))
    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/payments",
      search: { tab: "settings" },
    })
  })

  it("shows every field in Settings view without a 30-item cap and jumps directly to the clicked field", () => {
    renderIndex({ tab: "index", view: "fields" })

    const countLabel = screen.getByText(/\d+ settings/)
    const match = /(\d+) settings/.exec(countLabel.textContent ?? "")
    expect(Number(match?.[1] ?? 0)).toBeGreaterThan(30)

    fireEvent.click(screen.getByRole("button", { name: /start-border-diameter/i }))
    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/services/$name",
      params: { name: "smp" },
      search: { tab: "settings", file: "topic:border", field: "smp/border:start-border-diameter" },
    })
  })

  it("switches to Settings view automatically when searching or filtering by changed, env, or draft", () => {
    setDraftValue("smp/border", "start-border-diameter", 420)
    renderIndex({ tab: "index", state: "draft" })

    expect(screen.getByText("1 setting")).toBeTruthy()
    expect(screen.getByRole("button", { name: /start-border-diameter/i })).toBeTruthy()
  })

  it("filters by environment override and owner", () => {
    renderIndex({ tab: "index", state: "env", owner: "provisioning" })

    expect(screen.getByText("1 setting")).toBeTruthy()
    expect(screen.getByRole("button", { name: /public-url/i })).toBeTruthy()
  })

  it("scopes shared-group changed counts to the topic that owns the changed field", () => {
    renderIndex({ tab: "index", state: "changed", view: "topics" })

    expect(screen.getByRole("button", { name: /Prices & bunq/ })).toBeTruthy()
    expect(screen.getByRole("button", { name: /Border/ })).toBeTruthy()
    expect(screen.queryByRole("button", { name: /Update schedule/ })).toBeNull()
    expect(screen.queryByRole("button", { name: /Agent and runtime/ })).toBeNull()
  })

  it("clears active filters back to the unfiltered index", () => {
    const onSearchChange = vi.fn<(next: SystemSearch) => void>()
    renderIndex({ tab: "index", q: "nomatch-xyz-999" }, onSearchChange)

    expect(screen.getByText("No matching settings.")).toBeTruthy()
    fireEvent.click(screen.getAllByRole("button", { name: "Clear filters" })[0])
    expect(onSearchChange).toHaveBeenCalledWith({ tab: "index", view: undefined })
  })

  it("does not duplicate list settings into record sub-fields on changed, env, or draft filters", () => {
    vi.mocked(useConfigs).mockReturnValue(
      queryResult([
        locationOf("network/prices", { tiers: [{ days: 30, euros: 5 }] }),
        {
          ...locationOf("steward/web"),
          environment: ["public-url"],
          environmentOverrides: { "public-url": { variable: "STEWARD_PUBLIC_URL", value: "https://example.test" } },
        },
      ]),
    )
    setDraftValue("network/prices", "tiers", [{ days: 60, euros: 9 }])

    const { rerender } = renderIndex({ tab: "index", state: "changed" })
    expect(screen.getByText("1 setting")).toBeTruthy()

    rerender(
      <TooltipProvider>
        <SettingsIndex
          search={{ tab: "index", state: "draft" }}
          onSearchChange={vi.fn<(next: SystemSearch) => void>()}
        />
      </TooltipProvider>,
    )
    expect(screen.getByText("1 setting")).toBeTruthy()
  })

  it("shows loading instead of an empty state on service-filtered links while services are pending", () => {
    vi.mocked(useServices).mockReturnValue(pendingQueryResult())

    renderIndex({ tab: "index", service: "smp" })
    expect(screen.queryByText("No matching settings.")).toBeNull()
    expect(screen.getByRole("status")).toBeTruthy()
  })
})
