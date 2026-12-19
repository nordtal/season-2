import { describe, expect, it } from "vitest"

import type { Run, Service } from "@/lib/api"
import { isRestartPending, pendingRestartServices, recreatablePendingServices } from "@/lib/restart-pending"

function serviceRow(name: string, over: Partial<Service> = {}): Service {
  return {
    service: name,
    containerId: `id-${name}`,
    state: "running",
    hasConsole: name === "smp",
    group: "game",
    inTopology: true,
    drift: "UP_TO_DATE",
    ...over,
  }
}

const pending = {
  since: "2026-08-01T10:00:00Z",
  reasons: [{ kind: "SETTING" as const, key: "smp/worlds", markedAt: "2026-08-01T10:00:00Z" }],
}

describe("restart-pending selectors", () => {
  it("reads pending state directly from the server row", () => {
    expect(isRestartPending(undefined)).toBe(false)
    expect(isRestartPending(serviceRow("smp"))).toBe(false)
    expect(isRestartPending(serviceRow("smp", { restartPending: pending }))).toBe(true)
  })

  it("filters services with server-side restart marks", () => {
    const smp = serviceRow("smp", { restartPending: pending })
    const proxy = serviceRow("proxy")
    expect(pendingRestartServices([smp, proxy])).toEqual([smp])
    expect(pendingRestartServices(undefined)).toEqual([])
  })

  it("splits eligible pending services from agent, resting and locked services", () => {
    const smp = serviceRow("smp", { restartPending: pending })
    const proxy = serviceRow("proxy", { restartPending: pending })
    const agent = serviceRow("steward-agent", { restartPending: pending })
    const resting = serviceRow("hunger-games", { state: "exited", inactiveMode: true, restartPending: pending })
    const activeRun: Run = {
      id: 42,
      kind: "RECREATE",
      status: "RUNNING",
      actorKind: "PERSON",
      actorId: "1",
      scope: ["proxy"],
      recordedServices: ["proxy"],
      requested: "2026-08-01T10:01:00Z",
      scheduledFor: "2026-08-01T10:01:00Z",
      moving: ["proxy"],
      steps: [],
      summary: { saved: 0, services: 1, artefacts: 0, notes: [] },
    }

    const result = recreatablePendingServices([smp, proxy, agent, resting], activeRun)

    expect(result.eligible).toEqual([smp])
    expect(result.skipped).toEqual([
      { service: proxy, reason: "locked" },
      { service: agent, reason: "agent" },
      { service: resting, reason: "resting" },
    ])
  })
})
