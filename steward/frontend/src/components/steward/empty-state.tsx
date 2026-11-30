import type { ReactNode } from "react"
import { cn } from "@/lib/utils"

/** Quiet single-line empty state with an optional note and action, without a dashed box. */
export function EmptyState({
  title,
  note,
  action,
  className,
}: {
  title: string
  note?: string
  action?: ReactNode
  className?: string
}) {
  return (
    <div
      data-slot="empty-state"
      className={cn(
        "flex flex-wrap items-center justify-between gap-3 py-3 text-body text-muted-foreground",
        className,
      )}
    >
      <div className="flex min-w-0 flex-col gap-0.5">
        <p className="text-body text-muted-foreground">{title}</p>
        {note ? <p className="text-caption text-muted-foreground">{note}</p> : null}
      </div>
      {action ? <div className="shrink-0">{action}</div> : null}
    </div>
  )
}
