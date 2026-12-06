import type { ReactNode } from "react"

import { Button } from "@/components/ui/button"
import type { CursorRecoveryReason, ListState } from "@/lib/list-state"
import { t } from "@/lib/texts"

export function ListPagination({
  list,
  next,
  waiting,
  summary,
}: {
  list: Pick<ListState<string>, "pageIndex" | "previousPage" | "nextPage">
  next?: string
  waiting: boolean
  /** Visible range or single-page count rendered alongside pagination controls. */
  summary?: ReactNode
}) {
  const hasControls = list.pageIndex > 0 || next !== undefined
  if (!hasControls && !summary) return null
  return (
    <div className="flex flex-wrap items-center justify-between gap-2">
      {summary ? <span className="text-caption text-muted-foreground tnum">{summary}</span> : null}
      {hasControls ? (
        <div className="flex items-center gap-2">
          <Button type="button" variant="outline" size="sm" disabled={list.pageIndex === 0} onClick={list.previousPage}>
            {t("steward.people.previous")}
          </Button>
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={waiting || next === undefined}
            onClick={() => {
              if (next !== undefined) list.nextPage(next)
            }}
          >
            {t("steward.people.next")}
          </Button>
        </div>
      ) : null}
    </div>
  )
}

export function ListPosition({
  recovered,
  reason,
  staleText,
  invalidText,
}: {
  recovered: boolean
  reason?: CursorRecoveryReason
  staleText?: string
  invalidText?: string
}) {
  const text = !recovered
    ? null
    : reason === "invalid" && invalidText
      ? invalidText
      : reason === "stale" && staleText
        ? staleText
        : t("steward.shell.first-list-page")
  return (
    <div role="status" className={recovered ? "text-caption text-muted-foreground" : "sr-only"}>
      {text}
    </div>
  )
}
