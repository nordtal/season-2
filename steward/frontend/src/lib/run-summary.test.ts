import { describe, expect, it } from "vitest"

import type { RunSummary, StepNote } from "@/lib/api"
import { runResult, type SummarisedRun } from "@/lib/run-summary"

const counted = (over: Partial<RunSummary> = {}): RunSummary => ({
  saved: 0,
  services: 0,
  artefacts: 0,
  notes: [],
  ...over,
})

const run = (over: Partial<SummarisedRun> = {}): SummarisedRun => ({
  kind: "UPDATE",
  status: "DONE",
  summary: counted(),
  ...over,
})

const note = (over: Partial<StepNote> = {}): StepNote => ({
  step: "VERIFY",
  outcome: "FAILED",
  reason: "NOT_HEALTHY",
  services: [],
  ...over,
})

describe("runResult: what the Journal and the Runs list say a run did", () => {
  it("joins the completed work with commas", () => {
    expect(runResult(run({ summary: counted({ services: 1, artefacts: 2 }) })).result).toBe("1 service, 2 artefacts")
    expect(runResult(run({ kind: "BACKUP", summary: counted({ saved: 3 }) })).result).toBe("3 archives saved")
    expect(runResult(run({ kind: "RESTORE", summary: counted({ saved: 1 }) })).result).toBe("1 safety archive saved")
  })

  it("says a finished run that changed nothing in its own kind's words", () => {
    expect(runResult(run({ stage: "NOTHING_TO_DO" })).result).toBe("Nothing to do")
    expect(runResult(run()).result).toBe("No change")
    expect(runResult(run({ kind: "BACKUP" })).result).toBe("No archives saved")
    expect(runResult(run({ kind: "RESTART" })).result).toBeUndefined()
  })

  it("leaves an open or cancelled run without a result", () => {
    for (const status of ["PENDING", "RUNNING", "CANCELLED"] as const) {
      expect(runResult(run({ status, summary: counted({ services: 1, notes: [note()] }) }))).toEqual({
        notes: [],
        more: 0,
      })
    }
  })

  it("keeps the work a failed run finished, and names each kind of failure once with up to three services", () => {
    const answer = runResult(
      run({
        status: "FAILED",
        summary: counted({
          services: 1,
          notes: [
            note({ services: ["smp", "proxy", "limbo", "caddy", "postgres"] }),
            note({ step: "CLEANUP", reason: undefined, services: [] }),
          ],
        }),
      }),
    )
    expect(answer.result).toBe("1 service")
    expect(answer.notes).toEqual([
      "Wait until healthy on SMP, Proxy, Limbo and 2 more: No healthy report came in time.",
      "Remove unused images: failed",
    ])
    expect(answer.more).toBe(0)
  })

  it("names a failed run without finished work by its notes alone, and counts the notes past three", () => {
    const answer = runResult(run({ status: "FAILED", summary: counted({ notes: [note(), note(), note(), note()] }) }))
    expect(answer.result).toBeUndefined()
    expect(answer.notes).toHaveLength(3)
    expect(answer.more).toBe(1)
  })

  it("names players who did not come back on a finished run", () => {
    const lost = note({ step: "PLAYERS_BACK", outcome: "WARNING", reason: "PLAYERS_LOST" })
    expect(runResult(run({ summary: counted({ services: 2, notes: [lost] }) }))).toEqual({
      result: "2 services",
      notes: ["Bring the players back: Fewer players came back than were moved out."],
      more: 0,
    })
  })
})
