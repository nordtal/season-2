import { describe, expect, it } from "vitest"

import type { Run } from "@/lib/api"
import { cancellable } from "@/pages/operations"

function row(over: Partial<Run> = {}): Run {
  return {
    id: 79,
    scope: [],
    recordedServices: [],
    kind: "RESTART",
    status: "PENDING",
    actorKind: "HOST",
    actorId: "",
    steps: [],
    summary: { saved: 0, services: 0, artefacts: 0, notes: [] },
    requested: "2026-09-20T20:00:00Z",
    scheduledFor: "2026-09-20T20:01:00Z",
    countdownEnd: "2026-09-20T20:01:00Z",
    moving: [],
    started: "",
    finished: "",
    ...over,
  }
}

/**
 * A copy of `UpdateDirectory#cancelCountdown`: PENDING until claimed or RUNNING before its countdown ends.
 */
describe("cancellable - the window the backend would still take a row back in", () => {
  const now = new Date("2026-09-20T20:00:30Z")

  it("says yes to a countdown that is still running", () => {
    expect(cancellable(row(), now)).toBe(true)
    expect(cancellable(row({ status: "RUNNING" }), now)).toBe(true)
  })

  it("says yes to the row entered for tonight, hours before anything happens", () => {
    expect(cancellable(row({ scheduledFor: "2026-09-21T04:00:00Z" }), now)).toBe(true)
  })

  it("says no once the moment has arrived, which is the run that is actually stopping things", () => {
    expect(cancellable(row({ status: "RUNNING", countdownEnd: "2026-09-20T20:00:00Z" }), now)).toBe(false)
    expect(cancellable(row({ scheduledFor: "2026-09-20T20:00:30Z" }), now)).toBe(true)
  })

  it("says no to a run that is over, whatever its moment was", () => {
    for (const status of ["DONE", "FAILED", "CANCELLED"] as const) {
      expect(cancellable(row({ status, scheduledFor: "2026-09-21T04:00:00Z" }), now)).toBe(false)
    }
  })

  it("allows cancels before claim even for a run with no countdown", () => {
    expect(cancellable(row({ kind: "START" }), now)).toBe(true)
    expect(cancellable(row({ kind: "START", status: "RUNNING" }), now)).toBe(false)
    for (const kind of ["RESTART", "UPDATE", "BACKUP", "DOWN"] as const) {
      expect(cancellable(row({ kind }), now)).toBe(true)
    }
  })

  it("only needs a countdown time for a claimed run", () => {
    /** A running row resolves before it counts down. */
    expect(cancellable(row({ status: "RUNNING", countdownEnd: undefined }), now)).toBe(false)
    expect(cancellable(row({ scheduledFor: "" }), now)).toBe(true)
    expect(cancellable(row({ scheduledFor: "not a time" }), now)).toBe(true)
  })
})
