import type { QueryObserverPendingResult, UseQueryResult } from "@tanstack/react-query"
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { GateStatus, Service } from "@/lib/api"
import { ServicePlayers, useOnline } from "@/components/steward/online"
import { useGateStatus, useService, useServices } from "@/lib/queries"
import { queryResult } from "@/lib/query-fixtures"

function emptyQuery<T>(): UseQueryResult<T> {
  const result: QueryObserverPendingResult<T> = {
    data: undefined,
    dataUpdatedAt: 0,
    error: null,
    errorUpdateCount: 0,
    errorUpdatedAt: 0,
    failureCount: 0,
    failureReason: null,
    fetchStatus: "idle",
    isEnabled: false,
    isError: false,
    isFetched: false,
    isFetchedAfterMount: false,
    isFetching: false,
    isInitialLoading: false,
    isLoading: false,
    isLoadingError: false,
    isPaused: false,
    isPending: true,
    isPlaceholderData: false,
    isRefetchError: false,
    isRefetching: false,
    isStale: false,
    isSuccess: false,
    refetch: vi.fn<() => Promise<UseQueryResult<T>>>(async () => result),
    status: "pending",
  }
  return result
}

/**
 * `pages/overview.tsx` must pass the roster of the `proxy` row to `useOnline`, whose default is `[]`.
 */
vi.mock("@/lib/queries", () => ({
  useServices: vi.fn<typeof useServices>(),
  useService: vi.fn<typeof useService>(),
  useGateStatus: vi.fn<typeof useGateStatus>(),
  useAvatarBaseUrl: () => ({ data: undefined }),
}))

function Probe() {
  const online = useOnline()
  return (
    <>
      <span data-testid="total">{String(online.total)}</span>
      <span data-testid="names">{online.roster.map((player) => player.name).join(",")}</span>
    </>
  )
}

function row(over: Partial<Service> & { service: string }): Service {
  return {
    containerId: "abc",
    image: "ghcr.io/nordtal/smp:1.4.0",
    state: "running",
    status: "Up 3 hours (healthy)",
    hasConsole: true,
    group: "game",
    inTopology: true,
    drift: "UP_TO_DATE",
    ...over,
  }
}

function services(rows: (Partial<Service> & { service: string })[]) {
  vi.mocked(useGateStatus).mockReturnValue(emptyQuery<GateStatus>())
  vi.mocked(useService).mockReturnValue(emptyQuery<Service>())
  vi.mocked(useServices).mockReturnValue(
    queryResult({
      services: rows.map(row),
      drift: { checkedAt: "2026-09-15T00:00:00Z", reached: true, unverifiable: [] },
    }),
  )
}

afterEach(() => {
  cleanup()
  vi.useRealTimers()
})

describe("useOnline - the roster comes from the same row the total does", () => {
  it("hands on the people proxy wrote down", () => {
    services([
      {
        service: "proxy",
        players: 1,
        roster: [{ uuid: "0a1b2c3d-4e5f-6a7b-8c9d-0e1f2a3b4c5d", name: "hmtill" }],
      },
    ])

    render(<Probe />)

    expect(screen.getByTestId("total").textContent).toBe("1")
    expect(screen.getByTestId("names").textContent).toBe("hmtill")
  })

  it("keeps an empty list when the row carries no roster at all - absence, not a guess", () => {
    services([{ service: "proxy", players: 4 }])

    render(<Probe />)

    expect(screen.getByTestId("total").textContent).toBe("4")
    expect(screen.getByTestId("names").textContent).toBe("")
  })
})

describe("ServicePlayers - scoped transfer state and 30s client expiry on Network and SMP heads", () => {
  it("shows Transfer in progress popover on Network head during dual-proxy transfer even when service row says 0", () => {
    vi.useFakeTimers()
    const base = Date.parse("2026-12-06T12:00:00Z")
    vi.setSystemTime(base)
    const obs = new Date(base - 2_000).toISOString()
    const exp = new Date(base + 28_000).toISOString()

    services([{ service: "proxy", players: 0, playersExpiresAt: exp }])
    vi.mocked(useService).mockReturnValue(queryResult(row({ service: "proxy", players: 0, playersExpiresAt: exp })))
    vi.mocked(useGateStatus).mockReturnValue(
      queryResult({
        proof: "CONFIRMED",
        effectiveGate: "LIVE",
        configuredGate: "LIVE",
        maintenanceApplied: false,
        switchHoldActive: false,
        switchFailed: false,
        cachedPolicy: false,
        evaluatedAt: new Date(base).toISOString(),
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
              players: 0,
              pendingHandshakes: 1,
              acceptingAdmissions: false,
              observedAt: obs,
              expiresAt: exp,
              fresh: true,
            },
            {
              service: "proxy-standby",
              standby: true,
              players: 4,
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
        waitingRoom: { state: "UNAVAILABLE", coveredRooms: [], missingRooms: ["limbo"] },
      } satisfies GateStatus),
    )

    render(<ServicePlayers name="proxy" />)
    const trigger = screen.getByRole("button", { name: "Transfer in progress" })
    expect(screen.queryByText("0")).toBeNull()
    fireEvent.click(trigger)
    expect(screen.getByText("Proxy standby")).toBeTruthy()
    expect(screen.getByText("1 handshake pending")).toBeTruthy()

    // Past 30s expiry degrades on screen to unavailable without network.
    act(() => {
      vi.advanceTimersByTime(29_000)
    })
    expect(screen.getByText("Player count unavailable")).toBeTruthy()
  })

  it("expires SMP service head player count automatically when playersExpiresAt passes", () => {
    vi.useFakeTimers()
    const base = Date.parse("2026-12-06T12:00:00Z")
    vi.setSystemTime(base)
    const exp = new Date(base + 10_000).toISOString()

    services([])
    vi.mocked(useService).mockReturnValue(queryResult(row({ service: "smp", players: 3, playersExpiresAt: exp })))

    render(<ServicePlayers name="smp" />)
    expect(screen.getByRole("button", { name: /3/ })).toBeTruthy()

    act(() => {
      vi.advanceTimersByTime(10_500)
    })
    expect(screen.getByText("Player count unavailable")).toBeTruthy()
  })
})
