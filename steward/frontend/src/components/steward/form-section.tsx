import type { ReactNode } from "react"

import { RestartHoistedContext } from "@/components/steward/settings-kit/restart-context"
import { Badge } from "@/components/ui/badge"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/** Titled form section on a single shared grid so field columns align across rows. */
export function FormSection({
  title,
  actions,
  restartRequired = false,
  columns = 2,
  children,
  className,
}: {
  title?: ReactNode
  actions?: ReactNode
  /** Displays one section-level restart badge and suppresses repeated per-field restart notes inside. */
  restartRequired?: boolean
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

  const body = <div className={grid}>{children}</div>

  return (
    <section data-slot="form-section" className={cn("flex flex-col gap-3", className)}>
      {title || actions || restartRequired ? (
        <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border pb-2">
          <div className="flex flex-wrap items-center gap-2">
            {title ? (
              <h2 className="font-heading text-heading font-semibold tracking-tight text-foreground">{title}</h2>
            ) : null}
            {restartRequired ? (
              <Badge variant="outline" className="font-normal text-muted-foreground">
                {t("steward.settings-kit.restart-badge")}
              </Badge>
            ) : null}
          </div>
          {actions ? <div className="flex shrink-0 items-center gap-2">{actions}</div> : null}
        </div>
      ) : null}
      {restartRequired ? <RestartHoistedContext value={true}>{body}</RestartHoistedContext> : body}
    </section>
  )
}
