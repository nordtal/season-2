import { Link, useLocation } from "@tanstack/react-router"
import { actionIcon } from "@/components/steward/actions"
import { RunState, runKind } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import type { Run } from "@/lib/api"
import { dateTime, parseInstant } from "@/lib/format"
import { useActiveRun } from "@/lib/queries"
import { runPath } from "@/lib/run-path"
import { t } from "@/lib/texts"
import { useNow } from "@/lib/use-now"
import { cn } from "@/lib/utils"
import { serviceTitle } from "@/lib/words"
import { CancelButton, cancellable, useDeadlineTick } from "@/pages/operations"

/** Shows one compact row while an update, backup, restore or mode switch is running or counting down. */
export function ActiveRunStrip({ className }: { className: string }) {
  const run = useActiveRun().data?.run
  return run ? <ActiveRunHeader run={run} className={className} /> : null
}

function ActiveRunHeader({ run, className }: { run: Run; className: string }) {
  const now = useNow()
  const deadlineNow = useDeadlineTick([run])
  const effectiveNow = Math.max(now, deadlineNow)
  const onRunPage = useLocation({ select: (location) => location.pathname === `/runs/${run.id}` })
  const due = parseInstant(run.countdownEnd ?? (run.status === "PENDING" ? run.scheduledFor : undefined))
  const icons = { Icon: actionIcon(run.kind) }
  return (
    <header
      data-active-run={run.id}
      className={cn(
        "flex shrink-0 flex-wrap items-center justify-between gap-2 border-b border-border bg-card px-4 py-2",
        className,
      )}
    >
      <div className="flex min-w-0 flex-wrap items-center gap-2">
        <icons.Icon aria-hidden className="size-4 shrink-0 text-warning" />
        <span className="text-label font-medium text-foreground">{runKind(run.kind)}</span>
        <RunState run={run} />
        <span className="text-caption text-muted-foreground tnum">
          {t("steward.operations.run", { id: String(run.id) })}
        </span>
        {run.scope.length > 0 ? (
          <span className="text-caption text-muted-foreground">{run.scope.map(serviceTitle).join(", ")}</span>
        ) : null}
        {due && due.getTime() > effectiveNow ? (
          <span className="text-caption text-muted-foreground tnum">
            {t("steward.operations.run-starts", { at: dateTime(due) })}
          </span>
        ) : null}
      </div>
      <div className="flex flex-wrap items-center gap-2">
        {!onRunPage ? (
          <Button asChild variant="outline" size="xs">
            <Link {...runPath(run)}>{t("steward.overview.open-run")}</Link>
          </Button>
        ) : null}
        {!onRunPage && cancellable(run, new Date(effectiveNow)) ? <CancelButton run={run} size="xs" /> : null}
      </div>
    </header>
  )
}
