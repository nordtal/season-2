import { Link } from "@tanstack/react-router"

import { Tip } from "@/components/steward/status"
import { runPath } from "@/lib/run-path"
import { runResult, type SummarisedRun } from "@/lib/run-summary"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/** What a run did: its completed work, then its failures, with a link to the run log for the ones past three. */
export function RunResult({
  run,
  compact = false,
  className,
}: {
  run: SummarisedRun & { id: number }
  compact?: boolean
  className?: string
}) {
  const { result, notes, more } = runResult(run)
  if (result === undefined && notes.length === 0) return null
  if (compact) {
    const headline = result ?? notes[0]
    const hasExtra = (result !== undefined && notes.length > 0) || notes.length > 1 || more > 0
    const line = (
      <span
        className={cn(
          "block min-w-0 max-w-44 xl:max-w-64 2xl:max-w-80 truncate",
          !result && "text-muted-foreground",
          className,
        )}
      >
        {headline}
      </span>
    )
    if (!hasExtra) return line
    return (
      <Tip
        content={
          <div className="flex flex-col gap-0.5 text-caption">
            {result ? <span className="font-medium text-foreground">{result}</span> : null}
            {notes.map((note, index) => (
              <span key={index} className="text-muted-foreground">
                {note}
              </span>
            ))}
            {more > 0 ? (
              <span className="text-muted-foreground">{t("steward.operations.more-notes", { count: more })}</span>
            ) : null}
          </div>
        }
      >
        {line}
      </Tip>
    )
  }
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
