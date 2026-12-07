import type { ReactNode } from "react"
import { cn } from "@/lib/utils"

/**
 * Splits a workspace into a primary pane beside a docked list or inspector panel, and an optional docked preview.
 * Reflows cleanly to a single column below `xl` (1280 px).
 */
export function SplitView({
  sidebar,
  children,
  inspector,
  className,
}: {
  sidebar?: ReactNode
  children: ReactNode
  inspector?: ReactNode
  className?: string
}) {
  return (
    <div
      data-slot="split-view"
      className={cn(
        "flex min-h-0 min-w-0 flex-1 flex-col overflow-hidden rounded-lg border border-border xl:flex-row",
        className,
      )}
    >
      {sidebar ? (
        <div className="flex min-h-0 shrink-0 flex-col border-b border-border bg-card xl:w-sidebar xl:border-r xl:border-b-0">
          {sidebar}
        </div>
      ) : null}
      <div className="flex min-h-0 min-w-0 flex-1 flex-col">{children}</div>
      {inspector ? (
        <div className="flex min-h-0 shrink-0 flex-col border-t border-border bg-card xl:border-t-0 xl:border-l">
          {inspector}
        </div>
      ) : null}
    </div>
  )
}
