import { Children, isValidElement, use, type ReactNode } from "react"

import { RestartHoistedContext } from "@/components/steward/settings-kit/restart-context"
import { Badge } from "@/components/ui/badge"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

function groupLiveFlag(candidate: unknown): boolean | null {
  if (typeof candidate !== "object" || candidate === null || !("group" in candidate)) return null
  const inner = candidate.group
  if (typeof inner !== "object" || inner === null || !("live" in inner)) return null
  return typeof inner.live === "boolean" ? inner.live : null
}

/** Collects the `live` flags of every settings-kit control bound to a group inside `node`. */
function collectGroupLiveFlags(node: ReactNode, found: boolean[]): void {
  Children.forEach(node, (child) => {
    if (!isValidElement<{ group?: unknown; children?: ReactNode }>(child)) return
    const live = groupLiveFlag(child.props.group)
    if (live !== null) found.push(live)
    if (child.props.children !== undefined) collectGroupLiveFlags(child.props.children, found)
  })
}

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
  const parentHoisted = use(RestartHoistedContext)
  const liveFlags: boolean[] = []
  collectGroupLiveFlags(children, liveFlags)
  const autoRestart = liveFlags.length > 0 && liveFlags.every((live) => !live)
  const showRestart = !parentHoisted && (restartRequired || autoRestart)

  const grid =
    columns === 1
      ? "grid grid-cols-1 items-start gap-4"
      : columns === 3
        ? "grid grid-cols-1 items-start gap-x-6 gap-y-4 sm:grid-cols-2 lg:grid-cols-3"
        : "grid grid-cols-1 items-start gap-x-6 gap-y-4 sm:grid-cols-2"

  const body = <div className={grid}>{children}</div>

  return (
    <section data-slot="form-section" className={cn("flex flex-col gap-3", className)}>
      {title || actions || showRestart ? (
        <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border pb-2">
          <div className="flex flex-wrap items-center gap-2">
            {title ? (
              <h3 className="font-heading text-heading font-semibold tracking-tight text-foreground">{title}</h3>
            ) : null}
            {showRestart ? (
              <Badge variant="outline" className="font-normal text-muted-foreground">
                {t("steward.settings-kit.restart-badge")}
              </Badge>
            ) : null}
          </div>
          {actions ? <div className="flex shrink-0 items-center gap-2">{actions}</div> : null}
        </div>
      ) : null}
      {showRestart ? <RestartHoistedContext value={true}>{body}</RestartHoistedContext> : body}
    </section>
  )
}
