import { describe, expect, it } from "vitest"

import type { Run, RunStep } from "@/lib/api"
import { cancellable, summaryOf } from "@/pages/operations"

function row(over: Partial<Run> = {}): Run {
  return {
    id: 79,
    scope: [],
    kind: "RESTART",
    status: "PENDING",
    actorKind: "HOST",
    actorId: "",
    steps: [],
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

const step = (over: Partial<RunStep>): RunStep => ({
  seq: 1,
  step: "INSTALL",
  outcome: "DONE",
  lines: [],
  changes: [],
  players: [],
  imagesRemoved: [],
  saved: [],
  pruned: [],
  ...over,
})
const change = (artefact: string) => ({ artefact, from: "1", to: "2" })
const archive = (file: string) => ({ volume: "smp", file, bytes: 1, tookMillis: 1, stopVerified: true })

/** One fact per line, counted in the bundle's words. */
describe("summaryOf - what a run did, counted", () => {
  it("counts the services that moved and the files they moved, each in its own number", () => {
    const steps = [
      step({ service: "smp", changes: [change("smp")] }),
      step({ service: "proxy", changes: [change("proxy"), change("limbo")] }),
      step({ step: "START", service: "proxy", outcome: "FAILED" }),
    ]

    expect(summaryOf(row({ status: "DONE", stage: "FAILED", steps }))).toEqual([
      "2 services, 3 artefacts",
      "1 step failed",
    ])
  })

  it("counts saved archives per step and falls back to finished save steps before the catalogue", () => {
    const steps = [
      step({ step: "DUMP_DATABASE", saved: [archive("nordtal-1.dump")] }),
      step({
        step: "SAVE_VOLUME",
        service: "smp",
        saved: [archive("s2_mc-smp-1.tar.zst"), archive("s2_mc-smp-plugins-1.tar.zst")],
      }),
      step({ step: "SAVE_VOLUME", service: "limbo", outcome: "FAILED" }),
    ]

    expect(summaryOf(row({ kind: "BACKUP", status: "DONE", stage: "DONE", steps }))).toEqual([
      "3 archives saved",
      "1 step failed",
    ])

    const preCatalogue = [
      step({ step: "DUMP_DATABASE", saved: [archive("nordtal-1.dump")] }),
      step({ step: "SAVE_VOLUME", service: "smp" }),
    ]
    expect(summaryOf(row({ kind: "BACKUP", status: "DONE", stage: "DONE", steps: preCatalogue }))).toEqual([
      "2 archives saved",
    ])
  })

  it("says nothing was written before the first step, and no change once steps moved nothing", () => {
    expect(summaryOf(row())).toEqual(["No output yet"])
    expect(summaryOf(row({ status: "DONE", stage: "DONE", steps: [step({ step: "STOP" })] }))).toEqual(["no change"])
  })
})
