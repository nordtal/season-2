import { describe, expect, it } from "vitest"

import type { GateStatus, Router } from "@/lib/api"
import { gateOf, gateWord, maintenanceState, secondsBetween } from "@/components/steward/router/router-state"

/** What the Router tab derives from the season's state: the status line, gate word and maintenance state. */

const NOW = Date.parse("2026-06-01T12:00:00Z")
const at = (offset: number) => new Date(NOW + offset).toISOString()

function season(over: Partial<Router> = {}): Router {
  return { opening: "LAUNCHED", launch: at(-86_400_000), maintenance: false, anchoredGrants: 0, ...over }
}

describe("gateOf", () => {
  it("is closed without a launch date, and names no routine admin entry", () => {
    const gate = gateOf(season({ opening: "CLOSED", launch: undefined }), NOW)
    expect(gate).toMatchObject({ now: "closed", tone: "idle", why: "no launch date", except: [] })
  })

  it("counts down to a date ahead", () => {
    expect(gateOf(season({ opening: "COUNTDOWN", launch: at(3_600_000) }), NOW)).toMatchObject({
      now: "countdown",
      state: "closed",
    })
  })

  it("holds members in the waiting room during maintenance, for as long as it has been on", () => {
    const gate = gateOf(
      season({ maintenance: true, lastMaintenance: { on: at(-600_000), byKind: "HOST", byId: "" } }),
      NOW,
    )
    expect(gate).toMatchObject({ now: "waiting", tone: "warn", state: "wait", except: [] })
    expect(gate.why).toMatch(/^maintenance for /)
  })

  it("opens to SMP once launched without maintenance", () => {
    expect(gateOf(season(), NOW)).toMatchObject({
      now: "SMP",
      tone: "ok",
      state: "open",
      except: ["no access without a period"],
    })
  })

  it("reads confirmed gateStatus.effectiveGate so gateOf agrees with gateWord when router is stale", () => {
    const confirmedMaintenance: GateStatus = {
      proof: "CONFIRMED",
      effectiveGate: "MAINTENANCE",
      observedHold: "MAINTENANCE",
      configuredGate: "MAINTENANCE",
      maintenanceApplied: true,
      cachedPolicy: false,
      evaluatedAt: at(0),
      expiresAt: at(25_000),
      paths: {
        serverList: { state: "CONFIRMED", scopeProxies: 1 },
        knownLogin: { state: "CONFIRMED", scopeProxies: 1 },
        unknownLogin: { state: "CONFIRMED", scopeProxies: 1 },
        release: { state: "CONFIRMED", scopeProxies: 1 },
        fallbackCache: { activeEntries: 0, windowSeconds: 900 },
      },
      presence: { state: "EXACT", total: 0, proxies: [], serverCounts: {}, roster: [] },
      waitingRoom: { state: "EXACT", players: 0, coveredRooms: ["limbo"], missingRooms: [] },
    }
    const staleRouter = season({ maintenance: false })
    expect(gateWord(staleRouter, confirmedMaintenance, NOW)).toBe("maintenance")
    expect(gateOf(staleRouter, NOW, confirmedMaintenance)).toMatchObject({ now: "waiting", state: "wait" })
  })

  it("names the concrete unavailable cause and preserves observedHold when unknown logins are blocked", () => {
    const blocked: GateStatus = {
      proof: "UNAVAILABLE",
      effectiveGate: "MAINTENANCE",
      observedHold: "MAINTENANCE",
      configuredGate: "MAINTENANCE",
      maintenanceApplied: true,
      cachedPolicy: true,
      detail: "login_db_unreachable",
      evaluatedAt: at(0),
      paths: {
        serverList: { state: "CONFIRMED", scopeProxies: 1 },
        knownLogin: { state: "FALLBACK_ONLY", scopeProxies: 1 },
        unknownLogin: { state: "BLOCKED", scopeProxies: 1 },
        release: { state: "CONFIRMED", scopeProxies: 1 },
        fallbackCache: { activeEntries: 5, windowSeconds: 900 },
      },
      presence: { state: "EXACT", total: 2, proxies: [], serverCounts: {}, roster: [] },
      waitingRoom: { state: "EXACT", players: 2, coveredRooms: ["limbo"], missingRooms: [] },
    }
    expect(gateOf(season({ maintenance: true }), NOW, blocked)).toMatchObject({
      now: "unavailable",
      tone: "warn",
      why: "New logins cannot reach the database.",
      except: ["Maintenance hold active"],
    })
  })

  it("drops observedHold and warn tone once paths.release expires while proof is UNAVAILABLE", () => {
    const expiredRelease: GateStatus = {
      proof: "UNAVAILABLE",
      effectiveGate: "MAINTENANCE",
      observedHold: "MAINTENANCE",
      configuredGate: "MAINTENANCE",
      maintenanceApplied: true,
      cachedPolicy: true,
      detail: "login_db_unreachable",
      evaluatedAt: at(-40_000),
      paths: {
        serverList: { state: "CONFIRMED", expiresAt: at(-10_000), scopeProxies: 1 },
        knownLogin: { state: "FALLBACK_ONLY", expiresAt: at(-10_000), scopeProxies: 1 },
        unknownLogin: { state: "BLOCKED", scopeProxies: 1 },
        release: { state: "CONFIRMED", expiresAt: at(-10_000), scopeProxies: 1 },
        fallbackCache: { activeEntries: 5, windowSeconds: 900 },
      },
      presence: { state: "UNAVAILABLE", proxies: [], serverCounts: {}, roster: [] },
      waitingRoom: { state: "UNAVAILABLE", coveredRooms: [], missingRooms: ["limbo"] },
    }
    expect(gateOf(season({ maintenance: true }), NOW, expiredRelease)).toMatchObject({
      now: "unavailable",
      tone: "idle",
      why: "New logins cannot reach the database.",
      except: [],
    })
  })

  it("names duplicate_proxy_container concretely instead of falling back to generic text", () => {
    const duplicate: GateStatus = {
      proof: "UNAVAILABLE",
      configuredGate: "LIVE",
      maintenanceApplied: false,
      cachedPolicy: false,
      detail: "duplicate_proxy_container",
      evaluatedAt: at(0),
      paths: {
        serverList: { state: "UNAVAILABLE", scopeProxies: 0 },
        knownLogin: { state: "UNAVAILABLE", scopeProxies: 0 },
        unknownLogin: { state: "UNAVAILABLE", scopeProxies: 0 },
        release: { state: "UNAVAILABLE", scopeProxies: 0 },
        fallbackCache: { activeEntries: 0, windowSeconds: 0 },
      },
      presence: { state: "UNAVAILABLE", proxies: [], serverCounts: {}, roster: [] },
      waitingRoom: { state: "UNAVAILABLE", coveredRooms: [], missingRooms: [] },
    }
    expect(gateOf(season(), NOW, duplicate).why).toBe("More than one container matched a proxy service.")
  })
})

describe("gateWord and maintenanceState", () => {
  it("reads the launch before maintenance, as the proxy does", () => {
    expect(gateWord(season({ opening: "CLOSED", maintenance: true }))).toBe("closed")
    expect(gateWord(season({ opening: "COUNTDOWN", maintenance: true }))).toBe("countdown")
    expect(gateWord(season({ maintenance: true }))).toBe("maintenance")
    expect(gateWord(season())).toBe("live")
  })

  it("arms maintenance before the launch and puts it in effect after it", () => {
    expect(maintenanceState(season({ opening: "COUNTDOWN", maintenance: true }))).toBe("armed")
    expect(maintenanceState(season({ opening: "CLOSED", maintenance: true }))).toBe("armed")
    expect(maintenanceState(season({ maintenance: true }))).toBe("on")
    expect(maintenanceState(season({ opening: "COUNTDOWN" }))).toBe("off")
  })
})

describe("secondsBetween", () => {
  it("counts up to now while the end is missing", () => {
    expect(secondsBetween(at(-90_000), undefined, NOW)).toBe(90)
    expect(secondsBetween(at(-90_000), at(-30_000), NOW)).toBe(60)
    expect(secondsBetween(undefined, undefined, NOW)).toBe(0)
  })
})
