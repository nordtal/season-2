import { describe, expect, it } from "vitest"

import type { GateStatus, Router, Run, RunStep, Service, StepKind } from "@/lib/api"
import {
  gateOf,
  gateWord,
  maintenanceState,
  secondsBetween,
  serverState,
  switchStages,
  switchState,
} from "@/components/steward/router/router-state"

/** What the Router tab derives from the season's state: the status line, each server's word and the switch's stages. */

const NOW = Date.parse("2026-06-01T12:00:00Z")
const at = (offset: number) => new Date(NOW + offset).toISOString()

function season(over: Partial<Router> = {}): Router {
  return { opening: "LAUNCHED", launch: at(-86_400_000), maintenance: false, mode: "SMP", anchoredGrants: 0, ...over }
}

function step(kind: StepKind, over: Partial<RunStep> = {}): RunStep {
  return {
    seq: 1,
    step: kind,
    started: at(-60_000),
    finished: at(-60_000),
    outcome: "DONE",
    lines: [],
    changes: [],
    players: [],
    imagesRemoved: [],
    saved: [],
    pruned: [],
    ...over,
  }
}

function run(over: Partial<Run> = {}): Run {
  return {
    id: 7,
    kind: "SWITCH_MODE",
    status: "RUNNING",
    actorKind: "HOST",
    actorId: "",
    scope: [],
    recordedServices: [],
    requested: at(-120_000),
    scheduledFor: at(-120_000),
    moving: [],
    started: at(-120_000),
    steps: [],
    summary: { saved: 0, services: 0, artefacts: 0, notes: [] },
    ...over,
  }
}

const switching = (over: Partial<Run>, target: Router["mode"] = "HUNGER_GAMES") =>
  season({ lastSwitch: { target, run: run(over) } })

function service(name: string, state: string, over: Partial<Service> = {}): Service {
  return {
    service: name,
    containerId: name,
    state,
    hasConsole: true,
    group: "game",
    inTopology: true,
    drift: "UP_TO_DATE",
    ...over,
  }
}

describe("switchState", () => {
  it("reads each run status, and a switch that had nothing to do as none", () => {
    expect(switchState(season())).toBe("none")
    expect(switchState(switching({ status: "PENDING" }))).toBe("queued")
    expect(switchState(switching({ status: "RUNNING" }))).toBe("running")
    expect(switchState(switching({ status: "FAILED" }))).toBe("failed")
    expect(switchState(switching({ status: "DONE" }))).toBe("done")
    expect(switchState(switching({ status: "DONE", stage: "NOTHING_TO_DO" }))).toBe("none")
  })
})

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

  it("holds admins too while a switch has not verified its target", () => {
    const gate = gateOf(switching({ steps: [step("STOP", { service: "smp" })] }), NOW)
    expect(gate).toMatchObject({ now: "waiting", why: "Switching game mode; waiting for Hunger Games" })
    expect(gate.except).toEqual(["Admins must wait too", "Admins can use /server"])
  })

  it("is open again once target VERIFY resolves with DONE, WARNING or SKIPPED", () => {
    for (const outcome of ["DONE", "WARNING", "SKIPPED"] as const) {
      const gate = gateOf(switching({ steps: [step("VERIFY", { service: "hunger-games", outcome })] }), NOW)
      expect(gate).toMatchObject({ now: "SMP", state: "open" })
    }
  })

  it("sends admins to the target during maintenance once target VERIFY resolves", () => {
    const router = {
      ...switching({ steps: [step("VERIFY", { service: "hunger-games", outcome: "DONE" })] }),
      maintenance: true,
    }
    expect(gateOf(router, NOW).except).toEqual(["admins go to Hunger Games"])
  })

  it("reports a failed switch without falsely holding members in the waiting room", () => {
    expect(gateOf(switching({ status: "FAILED" }), NOW)).toMatchObject({
      now: "SMP",
      state: "open",
      why: "Switch failed: Hunger Games did not start",
    })
  })

  it("names a queued switch on an open gate", () => {
    expect(gateOf(switching({ status: "PENDING" }), NOW)).toMatchObject({
      now: "SMP",
      why: "Switch to Hunger Games queued",
    })
  })

  it("does not claim admins wait during maintenance when a switch is only queued", () => {
    const router = { ...switching({ status: "PENDING" }), maintenance: true }
    expect(gateOf(router, NOW).except).toEqual([])
  })

  it("reads confirmed gateStatus.effectiveGate so gateOf agrees with gateWord when router is stale", () => {
    const confirmedMaintenance: GateStatus = {
      proof: "CONFIRMED",
      effectiveGate: "MAINTENANCE",
      observedHold: "MAINTENANCE",
      configuredGate: "MAINTENANCE",
      maintenanceApplied: true,
      switchHoldActive: false,
      switchFailed: false,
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
      switchHoldActive: false,
      switchFailed: false,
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
      switchHoldActive: false,
      switchFailed: false,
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
      switchHoldActive: false,
      switchFailed: false,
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

describe("serverState", () => {
  it("shows the inactive server resting, or started by hand while it runs", () => {
    expect(serverState(season(), "HUNGER_GAMES", service("hunger-games", "exited"))).toBe("resting")
    expect(serverState(season(), "HUNGER_GAMES", service("hunger-games", "running"))).toBe("by-hand")
    expect(serverState(season(), "SMP", service("smp", "running"))).toBe("running")
  })

  it("shows the target starting while the switch brings it up", () => {
    const router = switching({
      steps: [step("START", { service: "hunger-games", finished: undefined, outcome: undefined })],
    })
    expect(serverState(router, "HUNGER_GAMES", service("hunger-games", "exited"))).toBe("starting")
  })

  it("shows a server failed on an alert or an unhealthy container", () => {
    expect(serverState(season(), "SMP", service("smp", "running", { health: "unhealthy" }))).toBe("failed")
    expect(serverState(season(), "SMP", service("smp", "exited", { alert: "down" }))).toBe("failed")
  })

  it("disables a start by hand on a stopped server while a switch holds", () => {
    expect(serverState(switching({ status: "FAILED" }), "HUNGER_GAMES", service("hunger-games", "exited"))).toBe(
      "stopped",
    )
    expect(serverState(switching({ status: "FAILED" }), "SMP", service("smp", "exited"))).toBe("failed")
  })
})

describe("switchStages", () => {
  it("sorts the steps into four stages and marks the ones not yet reached", () => {
    const stages = switchStages(
      run({
        steps: [
          step("PLAYERS_MOVED", { players: [{ from: "smp", to: "limbo", moved: 10, returned: 0 }] }),
          step("STOP", { service: "smp" }),
          step("START", { service: "hunger-games", finished: undefined, outcome: undefined }),
        ],
      }),
      "HUNGER_GAMES",
      false,
    )
    expect(stages.map((stage) => [stage.name, stage.verdict])).toEqual([
      ["Move players to the waiting room", "done"],
      ["Stop SMP", "done"],
      ["Start Hunger Games", "running"],
      ["Move players to Hunger Games", "planned"],
    ])
    expect(stages[0].pills.map((pill) => pill.text)).toEqual(["10 / 10 arrived"])
  })

  it("counts the players left behind only once the run has finished", () => {
    const back = step("PLAYERS_BACK", { players: [{ from: "limbo", to: "smp", moved: 10, returned: 6 }] })
    const running = switchStages(run({ steps: [back] }), "SMP", false)
    expect(running[3].pills.map((pill) => pill.text)).toEqual(["6 / 10 players returned"])
    const done = switchStages(run({ status: "DONE", finished: at(0), steps: [back] }), "SMP", true)
    expect(done[3].pills.map((pill) => pill.text)).toEqual([
      "6 / 10 players returned",
      "4 players in the waiting room for maintenance",
    ])
    expect(done[0].verdict).toBe("skipped")
  })

  it("marks a failed step's stage failed with its reason", () => {
    const stages = switchStages(
      run({ steps: [step("START", { service: "smp", outcome: "FAILED", reason: "NOT_HEALTHY" })] }),
      "SMP",
      false,
    )
    expect(stages[2].verdict).toBe("failed")
    expect(stages[2].pills.some((pill) => pill.tone === "down")).toBe(true)
  })
})

describe("gateWord and maintenanceState", () => {
  it("reads the launch before maintenance, as the proxy does", () => {
    expect(gateWord(season({ opening: "CLOSED", maintenance: true }))).toBe("closed")
    expect(gateWord(season({ opening: "COUNTDOWN", maintenance: true }))).toBe("countdown")
    expect(gateWord(season({ maintenance: true }))).toBe("maintenance")
    expect(gateWord(season())).toBe("live")
  })

  it("names a running switch hold the waiting room and releases on target VERIFY or failed run", () => {
    expect(gateWord(switching({}))).toBe("waiting")
    expect(gateWord(switching({ status: "FAILED" }))).toBe("live")
    expect(gateWord(switching({ steps: [step("VERIFY", { service: "hunger-games", outcome: "SKIPPED" })] }))).toBe(
      "live",
    )
    expect(gateWord(switching({ status: "PENDING" }))).toBe("live")
    expect(gateWord({ ...switching({}), maintenance: true })).toBe("maintenance")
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
