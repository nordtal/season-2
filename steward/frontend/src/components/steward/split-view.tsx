import type { ReactNode } from "react"
import { cn } from "@/lib/utils"

/**
 * Splits a workspace into a primary pane beside a docked list or inspector panel, and an optional docked preview.
 * Reflows cleanly to a single column below `lg`.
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
      className={cn("flex min-h-0 min-w-0 flex-1 flex-col overflow-hidden lg:flex-row", className)}
    >
      {sidebar ? (
        <div className="flex min-h-0 shrink-0 flex-col border-b border-border lg:border-r lg:border-b-0">{sidebar}</div>
      ) : null}
      <div className="flex min-h-0 min-w-0 flex-1 flex-col">{children}</div>
      {inspector ? (
        <div className="flex min-h-0 shrink-0 flex-col border-t border-border lg:border-t-0 lg:border-l">
          {inspector}
        </div>
      ) : null}
    </div>
  )
}
