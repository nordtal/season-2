import { Link } from "@tanstack/react-router"

import { runPath } from "@/lib/run-path"
import { runResult, type SummarisedRun } from "@/lib/run-summary"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/** What a run did: its completed work, then its failures, with a link to the run log for the ones past three. */
export function RunResult({ run, className }: { run: SummarisedRun & { id: number }; className?: string }) {
  const { result, notes, more } = runResult(run)
  if (result === undefined && notes.length === 0) return null
  return (
    <div className={cn("flex min-w-0 flex-col gap-0.5", className)}>
      {result === undefined ? null : <span>{result}</span>}
      {notes.map((note, index) => (
        <span key={index} className="break-words text-muted-foreground">
          {note}
        </span>
      ))}
      {more > 0 ? (
        <Link
          {...runPath(run)}
          className="w-fit text-muted-foreground underline-offset-4 tap-target hover:text-primary hover:underline"
          onClick={(event) => event.stopPropagation()}
        >
          {t("steward.operations.more-notes", { count: more })}
        </Link>
      ) : null}
    </div>
  )
}
