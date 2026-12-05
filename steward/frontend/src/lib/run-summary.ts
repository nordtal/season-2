import type { RunStage, RunSummary, StepNote, UpdateKind, UpdateStatus } from "@/lib/api"
import { choice, t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"

/** A run with the summary the server counted, as both the Journal and the Runs list receive it. */
export type SummarisedRun = { kind: UpdateKind; status: UpdateStatus; stage?: RunStage; summary: RunSummary }

/**
 * What a run did in words.
 *
 * @property result the completed work, absent while the run is open or when it did nothing worth a word
 * @property notes the failures and the warnings that change what the run means, at most three
 * @property more how many further notes only the run log names
 */
export type RunResult = { result?: string; notes: string[]; more: number }

const NOTE_LIMIT = 3
const SERVICE_LIMIT = 3

/** Returns what a run did, the one wording the Journal and the Runs list share. */
export function runResult(run: SummarisedRun): RunResult {
  if (run.status !== "DONE" && run.status !== "FAILED") return { notes: [], more: 0 }
  const { saved, services, artefacts, notes } = run.summary
  const facts: string[] = []
  if (saved > 0)
    facts.push(
      t(run.kind === "RESTORE" ? "steward.operations.saved-safety" : "steward.operations.saved", { count: saved }),
    )
  if (services > 0) facts.push(t("steward.operations.changed-services", { count: services }))
  if (artefacts > 0) facts.push(t("steward.operations.changed-artefacts", { count: artefacts }))
  const result = facts.length > 0 ? facts.join(", ") : run.status === "DONE" ? nothingDone(run) : undefined
  return {
    result,
    notes: notes.slice(0, NOTE_LIMIT).map(noteText),
    more: Math.max(0, notes.length - NOTE_LIMIT),
  }
}

function nothingDone(run: SummarisedRun): string | undefined {
  if (run.stage === "NOTHING_TO_DO") return t("steward.operations.nothing-to-do")
  if (run.kind === "BACKUP") return t("steward.operations.no-archives")
  if (run.kind === "UPDATE") return t("steward.operations.no-change")
  return undefined
}

function noteText(note: StepNote): string {
  const step = t("run.step-kind", { kind: choice(note.step) })
  const why = note.reason
    ? t("run.reason", { reason: choice(note.reason) })
    : t("run.outcome", { outcome: choice(note.outcome) })
  if (note.services.length === 0) return t("steward.operations.note", { step, why })
  const named = note.services.slice(0, SERVICE_LIMIT).map(serviceTitle)
  const rest = note.services.length - named.length
  return t("steward.operations.note-on", {
    step,
    why,
    services: rest > 0 ? [...named, t("steward.operations.more-services", { count: rest })] : named,
  })
}
