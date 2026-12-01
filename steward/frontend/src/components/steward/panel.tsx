import type { ReactNode } from "react"
import { cn } from "@/lib/utils"

/** It never gets a border or shadow. A section that needs one is a `Card`. */
export function Panel({
  title,
  action,
  ariaLabel,
  children,
  className,
}: {
  title: string
  action?: ReactNode
  ariaLabel?: string
  children: ReactNode
  className?: string
}) {
  return (
    <section aria-label={ariaLabel} className={cn("flex flex-col gap-3", className)}>
      {action ? (
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 className="text-xs font-medium text-muted-foreground">{title}</h2>
          {action}
        </div>
      ) : (
        <h2 className="text-xs font-medium text-muted-foreground">{title}</h2>
      )}
      {children}
    </section>
  )
}
