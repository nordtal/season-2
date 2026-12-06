import { Children, isValidElement, use, type ReactNode } from "react"

import { RestartHoistedContext, StepUpHoistedContext } from "@/components/steward/settings-kit/restart-context"
import { Tip } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { requiresStepUp } from "@/lib/settings-registry"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

function groupMeta(candidate: unknown): { id: string; live: boolean } | null {
  if (typeof candidate !== "object" || candidate === null || !("group" in candidate) || !("id" in candidate)) {
    return null
  }
  const inner = candidate.group
  if (typeof candidate.id !== "string" || typeof inner !== "object" || inner === null || !("live" in inner)) {
    return null
  }
  return typeof inner.live === "boolean" ? { id: candidate.id, live: inner.live } : null
}

/** Collects the group id and `live` flag of every settings-kit control bound to a group inside `node`. */
function collectGroupMeta(node: ReactNode, found: { id: string; live: boolean }[]): void {
  Children.forEach(node, (child) => {
    if (!isValidElement<{ group?: unknown; children?: ReactNode }>(child)) return
    const meta = groupMeta(child.props.group)
    if (meta !== null) found.push(meta)
    if (child.props.children !== undefined) collectGroupMeta(child.props.children, found)
  })
}

/** Titled form section on a single shared grid so field columns align across rows. */
export function FormSection({
  title,
  actions,
  group,
  restartRequired = false,
  columns = 2,
  children,
  className,
}: {
  title?: ReactNode
  actions?: ReactNode
  /** Explicit owning group when a section can render controls without a settings-kit child (e.g. empty states). */
  group?: unknown
  /** Displays one section-level restart badge and suppresses repeated per-field restart notes inside. */
  restartRequired?: boolean
  columns?: 1 | 2 | 3
  children: ReactNode
  className?: string
}) {
  const parentHoisted = use(RestartHoistedContext)
  const stepUpHoisted = use(StepUpHoistedContext)
  const metas: { id: string; live: boolean }[] = []
  const explicitMeta = groupMeta(group)
  if (explicitMeta !== null) metas.push(explicitMeta)
  collectGroupMeta(children, metas)
  const autoRestart = metas.length > 0 && metas.every((meta) => !meta.live)
  const autoLive = !restartRequired && metas.length > 0 && metas.every((meta) => meta.live)
  const showRestart = !parentHoisted && (restartRequired || autoRestart)
  const showLive = !parentHoisted && autoLive
  const hoistsRestart = showRestart || showLive
  const showStepUp = !stepUpHoisted && metas.length > 0 && metas.every((meta) => requiresStepUp(meta.id))

  const grid =
    columns === 1
      ? "grid grid-cols-1 items-start gap-4"
      : columns === 3
        ? "grid grid-cols-1 items-start gap-x-6 gap-y-4 sm:grid-cols-2 lg:grid-cols-3"
        : "grid grid-cols-1 items-start gap-x-6 gap-y-4 sm:grid-cols-2"

  let body: ReactNode = <div className={grid}>{children}</div>
  if (hoistsRestart) body = <RestartHoistedContext value={true}>{body}</RestartHoistedContext>
  if (showStepUp) body = <StepUpHoistedContext value={true}>{body}</StepUpHoistedContext>

  return (
    <section data-slot="form-section" className={cn("flex flex-col gap-3", className)}>
      {title || actions || showRestart || showLive || showStepUp ? (
        <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border pb-2">
          <div className="flex flex-wrap items-center gap-2">
            {title ? (
              <h3 className="font-heading text-heading font-semibold tracking-tight text-foreground">{title}</h3>
            ) : null}
            {showStepUp ? (
              <Tip
                content={t("steward.settings-kit.permission-step-up-tip")}
                className="items-center pointer-coarse:min-h-control pointer-coarse:min-w-control pointer-coarse:justify-center"
              >
                <Badge variant="outline" className="font-normal text-muted-foreground">
                  {t("steward.settings-kit.permission-step-up")}
                </Badge>
              </Tip>
            ) : null}
            {showRestart ? (
              <Badge variant="outline" className="font-normal text-muted-foreground">
                {t("steward.settings-kit.restart-badge")}
              </Badge>
            ) : showLive ? (
              <Badge variant="outline" className="font-normal text-muted-foreground">
                {t("steward.settings-kit.live-badge")}
              </Badge>
            ) : null}
          </div>
          {actions ? <div className="flex shrink-0 items-center gap-2">{actions}</div> : null}
        </div>
      ) : null}
      {body}
    </section>
  )
}
