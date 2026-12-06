import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { GateStatus, Router } from "@/lib/api"
import { TooltipProvider } from "@/components/ui/tooltip"
import { GateBar } from "@/components/steward/router/gate-bar"

const BASE = Date.parse("2026-12-06T12:00:00Z")
const iso = (offsetMs: number) => new Date(BASE + offsetMs).toISOString()

function router(over: Partial<Router> = {}): Router {
  return {
    opening: "LAUNCHED",
    launch: iso(-3_600_000),
    maintenance: true,
    mode: "SMP",
    anchoredGrants: 0,
    lastMaintenance: { on: iso(-60_000), byKind: "HOST", byId: "" },
    ...over,
  }
}

function gateStatus(over: Partial<GateStatus> = {}): GateStatus {
  return {
    proof: "CONFIRMED",
    effectiveGate: "MAINTENANCE",
    observedHold: "MAINTENANCE",
    configuredGate: "MAINTENANCE",
    maintenanceApplied: true,
    switchHoldActive: false,
    switchFailed: false,
    cachedPolicy: false,
    evaluatedAt: iso(0),
    expiresAt: iso(25_000),
    paths: {
      serverList: { state: "CONFIRMED", observedAt: iso(-5_000), expiresAt: iso(25_000), scopeProxies: 1 },
      knownLogin: { state: "CONFIRMED", observedAt: iso(-5_000), expiresAt: iso(25_000), scopeProxies: 1 },
      unknownLogin: { state: "CONFIRMED", observedAt: iso(-5_000), expiresAt: iso(25_000), scopeProxies: 1 },
      release: { state: "CONFIRMED", observedAt: iso(-5_000), expiresAt: iso(25_000), scopeProxies: 1 },
      fallbackCache: { activeEntries: 4, windowSeconds: 900 },
    },
    presence: {
      state: "EXACT",
      total: 5,
      observedAt: iso(-5_000),
      expiresAt: iso(25_000),
      proxies: [],
      serverCounts: { limbo: 2, "limbo-standby": 3 },
      roster: [],
    },
    waitingRoom: {
      state: "EXACT",
      players: 5,
      coveredRooms: ["limbo", "limbo-standby"],
      missingRooms: [],
      observedAt: iso(-5_000),
      expiresAt: iso(25_000),
    },
    ...over,
  }
}

function drawGate(r: Router, g: GateStatus) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <TooltipProvider>
        <GateBar router={r} gateStatus={g} now={BASE} />
      </TooltipProvider>
    </QueryClientProvider>,
  )
}

afterEach(() => {
  cleanup()
  vi.useRealTimers()
})

describe("GateBar proxy-applied proof and expiry", () => {
  it("shows combined limbo + limbo-standby waiting count when confirmed and degrades automatically at 30s expiry", () => {
    vi.useFakeTimers()
    vi.setSystemTime(BASE)
    drawGate(router(), gateStatus())

    expect(screen.getByText("5 in the waiting room")).toBeTruthy()
    const maintBadge = screen.getByText("on").closest("[data-slot=status-badge]")
    expect(maintBadge?.getAttribute("data-tone")).toBe("warn")

    // Advance past expiresAt (+25s): degrades to Gate unavailable, neutral maintenance tone, waiting count unavailable.
    act(() => {
      vi.advanceTimersByTime(26_000)
    })
    expect(screen.getByText("Gate unavailable")).toBeTruthy()
    expect(screen.getByText("Proxy status reading expired.")).toBeTruthy()
    expect(screen.getByText("Waiting room count unavailable")).toBeTruthy()
    expect(screen.getByText("on").closest("[data-slot=status-badge]")?.getAttribute("data-tone")).toBe("idle")
  })

  it("shows Gate updating and suppresses amber maintenance until proxy applies it", () => {
    vi.useFakeTimers()
    vi.setSystemTime(BASE)
    drawGate(
      router(),
      gateStatus({
        proof: "UPDATING",
        effectiveGate: "LIVE",
        observedHold: undefined,
        maintenanceApplied: false,
        paths: {
          serverList: { state: "UPDATING", scopeProxies: 1 },
          knownLogin: { state: "CONFIRMED", scopeProxies: 1 },
          unknownLogin: { state: "CONFIRMED", scopeProxies: 1 },
          release: { state: "UPDATING", scopeProxies: 1 },
          fallbackCache: { activeEntries: 0, windowSeconds: 900 },
        },
        waitingRoom: {
          state: "UNAVAILABLE",
          coveredRooms: ["limbo"],
          missingRooms: ["limbo-standby"],
        },
      }),
    )

    expect(screen.getByText("Gate updating")).toBeTruthy()
    expect(screen.getByText("Waiting room count unavailable")).toBeTruthy()
    expect(screen.getByText("on").closest("[data-slot=status-badge]")?.getAttribute("data-tone")).toBe("idle")
  })

  it("renders separated server list, known/new login and release paths while keeping proven maintenance hold visible", () => {
    vi.useFakeTimers()
    vi.setSystemTime(BASE)
    drawGate(
      router(),
      gateStatus({
        proof: "UNAVAILABLE",
        effectiveGate: "MAINTENANCE",
        observedHold: "MAINTENANCE",
        maintenanceApplied: true,
        cachedPolicy: true,
        detail: "login_db_unreachable",
        expiresAt: undefined,
        paths: {
          serverList: { state: "CONFIRMED", observedAt: iso(-2_000), expiresAt: iso(28_000), scopeProxies: 1 },
          knownLogin: { state: "FALLBACK_ONLY", observedAt: iso(-2_000), expiresAt: iso(28_000), scopeProxies: 1 },
          unknownLogin: { state: "BLOCKED", observedAt: iso(-120_000), scopeProxies: 1 },
          release: { state: "CONFIRMED", observedAt: iso(-2_000), expiresAt: iso(28_000), scopeProxies: 1 },
          fallbackCache: { activeEntries: 7, windowSeconds: 900 },
        },
      }),
    )

    expect(screen.getByText("Gate unavailable")).toBeTruthy()
    expect(screen.getByText("New logins cannot reach the database.")).toBeTruthy()
    expect(screen.getByText("Maintenance hold active")).toBeTruthy()
    expect(screen.getByText("on").closest("[data-slot=status-badge]")?.getAttribute("data-tone")).toBe("warn")

    fireEvent.click(screen.getByRole("button", { name: "Gate details" }))
    expect(screen.getByText("Server list")).toBeTruthy()
    expect(screen.getByText("Known players")).toBeTruthy()
    expect(screen.getByText("Fallback cache only")).toBeTruthy()
    expect(screen.getByText("7 cached accounts, 15 min window")).toBeTruthy()
    expect(screen.getByText("New players")).toBeTruthy()
    expect(screen.getByText("Blocked")).toBeTruthy()
    expect(screen.getByText("Waiting room release")).toBeTruthy()
    expect(screen.getAllByText("Maintenance hold active").length).toBeGreaterThanOrEqual(2)

    // Advance past paths.release.expiresAt (+28s): observedHold must expire in both the gate bar and details popover.
    act(() => {
      vi.advanceTimersByTime(29_000)
    })
    expect(screen.queryByText("Maintenance hold active")).toBeNull()
    expect(screen.getByText("on").closest("[data-slot=status-badge]")?.getAttribute("data-tone")).toBe("idle")
  })
})
