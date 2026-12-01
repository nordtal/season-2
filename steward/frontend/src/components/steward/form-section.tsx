import type { ReactNode } from "react"
import { cn } from "@/lib/utils"

/** Titled form section on a single shared grid so field columns align across rows. */
export function FormSection({
  title,
  actions,
  columns = 2,
  children,
  className,
}: {
  title?: ReactNode
  actions?: ReactNode
  columns?: 1 | 2 | 3
  children: ReactNode
  className?: string
}) {
  const grid =
    columns === 1
      ? "grid grid-cols-1 items-start gap-4"
      : columns === 3
        ? "grid grid-cols-1 items-start gap-x-6 gap-y-4 sm:grid-cols-2 lg:grid-cols-3"
        : "grid grid-cols-1 items-start gap-x-6 gap-y-4 sm:grid-cols-2"

  return (
    <section data-slot="form-section" className={cn("flex flex-col gap-3", className)}>
      {title || actions ? (
        <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border pb-2">
          {title ? (
            <h2 className="font-heading text-heading font-semibold tracking-tight text-foreground">{title}</h2>
          ) : null}
          {actions ? <div className="flex shrink-0 items-center gap-2">{actions}</div> : null}
        </div>
      ) : null}
      <div className={grid}>{children}</div>
    </section>
  )
}
