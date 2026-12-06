import { useState } from "react"
import { Link } from "@tanstack/react-router"
import { ArrowRightIcon } from "@/components/ui/icons"
import { ServiceName } from "@/components/steward/service-name"
import { TERM_ICON } from "@/components/steward/term-icons"
import { cn } from "@/lib/utils"
import { toast } from "sonner"

import type { AvailableChange } from "@/lib/api"
import { LOCALE, count, dateTime, relative, NO_VALUE } from "@/lib/format"
import { message, t } from "@/lib/texts"
import { versionJump } from "@/lib/version-jump"
import { alertsForPath, alertsUnavailableCause, currentAlerts } from "@/lib/alerts"
import { useAlerts, useAvailable, useRefreshAvailable, useSchedule } from "@/lib/queries"
import { useRunLock } from "@/lib/run-lock"
import { Panel } from "@/components/steward/panel"
import { RowActions } from "@/components/steward/row-actions"
import { RunRail } from "@/components/steward/run-rail"
import { SummaryCard } from "@/components/steward/stat"
import { AlertCue, AlertsUnavailableBadge, Status, StatusBadge, Tip } from "@/components/steward/status"
import { Failure, QueryState, Skeleton } from "@/components/steward/query-state"
import { Button } from "@/components/ui/button"
import { DataTable } from "@/components/steward/data-table"
import { AskButton } from "@/pages/operations"

/** State badges for the Available tab, hoisted into OperationsHub's PageHead. */
export function AvailableOperationsState() {
  const alerts = useAlerts()
  const alertsUnavailable = alertsUnavailableCause(alerts)
  const updateAlerts = alertsForPath("/updates", currentAlerts(alerts))
  if (alertsUnavailable) return <AlertsUnavailableBadge cause={alertsUnavailable} />
  if (updateAlerts.length > 0) return <AlertCue alerts={updateAlerts} />
  return null
}

/** Tab-level actions for the Available tab, hoisted into OperationsHub's PageHead. */
export function AvailableOperationsActions() {
  const available = useAvailable()
  const refresh = useRefreshAvailable()
  const lock = useRunLock()
  const [restartOpen, setRestartOpen] = useState(false)
  const hasUpdates = (available.data?.changes.filter((change) => change.work).length ?? 0) > 0

  return (
    <div className="flex flex-wrap items-center gap-2">
      <Button
        type="button"
        variant={hasUpdates ? "outline" : "default"}
        size="sm"
        /** Steward holds a reading for six hours and asks every source again here. */
        disabled={refresh.isPending}
        onClick={() =>
          refresh.mutate(undefined, {
            onError: (failure) =>
              toast.error(t("steward.updates.check-again-failed"), { description: failure.message }),
          })
        }
      >
        <TERM_ICON.checkForUpdates aria-hidden className={refresh.isPending ? "animate-spin" : undefined} />
        {t("steward.updates.check-again")}
      </Button>
      <AskButton
        kind="UPDATE"
        variant={hasUpdates ? "default" : "outline"}
        label={t("steward.updates.update-everything")}
        size="sm"
      />
      <RowActions
        triggerVariant="outline"
        size="sm"
        label={t("steward.updates.more-actions")}
        actions={[
          {
            key: "restart",
            label: t("steward.updates.restart-everything"),
            icon: <TERM_ICON.restart aria-hidden />,
            destructive: true,
            disabled: lock.locked,
            disabledReason: lock.locked ? lock.title : undefined,
            onSelect: () => setRestartOpen(true),
          },
        ]}
      />
      <AskButton
        kind="RESTART"
        label={t("steward.updates.restart-everything")}
        open={restartOpen}
        onOpenChange={setRestartOpen}
        trigger={false}
      />
    </div>
  )
}

/**
 * The updates panel: three numbers and the lists. `update.at` is empty by default and schedules the same request that
 * the button writes.
 */
export function AvailableOperations() {
  return (
    <div className="flex flex-col gap-6">
      <Summary />

      <Available />

      <PlanNotes />
    </div>
  )
}

function Summary() {
  const available = useAvailable()
  const schedule = useSchedule()
  const plan = available.data
  const waiting = plan ? plan.changes.filter((change) => change.work).length : undefined
  const unread = available.isError && !plan
  const next = schedule.data?.nextUpdateAt

  return (
    <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 sm:gap-4 lg:grid-cols-3">
      <SummaryCard
        label={t("steward.updates.available")}
        value={unread ? t("steward.operations.unavailable") : waiting === undefined ? undefined : count(waiting)}
        detail={unread ? t("steward.updates.status-unreadable") : undefined}
        curve={plan?.hasFailures ? <StatusBadge tone="warn">{t("steward.updates.source-silent")}</StatusBadge> : null}
      />
      <SummaryCard
        label={t("steward.updates.checked")}
        value={unread ? t("steward.operations.unavailable") : plan ? relative(plan.resolvedAt) : undefined}
        detail={unread ? t("steward.updates.status-unreadable") : plan ? dateTime(plan.resolvedAt) : undefined}
        curve={null}
      />
      <SummaryCard
        label={t("steward.updates.next")}
        value={
          schedule.isError
            ? t("steward.operations.unavailable")
            : schedule.data === undefined
              ? undefined
              : next
                ? relative(next)
                : t("steward.updates.not-scheduled")
        }
        detail={
          schedule.isError
            ? t("steward.operations.schedule-unreadable")
            : next && schedule.data
              ? `${schedule.data.updateAt} ${schedule.data.zone}`
              : undefined
        }
        curve={null}
      />
    </div>
  )
}

/** A source that could not be asked sorts above ordinary work. */
const AVAILABLE_RANK: Record<string, number> = {
  UNRESOLVED: 0,
  MOUNT_MISSING: 0,
  OUTDATED: 1,
  MISSING: 2,
  UNSUPPORTED: 4,
  UP_TO_DATE: 5,
}

/**
 * Returns the rows this card draws: work, failures, and artefacts with no build for this platform, failures first.
 */
function worthShowing(changes: AvailableChange[]): AvailableChange[] {
  return changes
    .filter((change) => change.work || change.failure || change.status === "UNSUPPORTED")
    .toSorted(
      (left, right) =>
        (AVAILABLE_RANK[left.status] ?? 3) - (AVAILABLE_RANK[right.status] ?? 3) ||
        (left.service ?? "").localeCompare(right.service ?? "", LOCALE) ||
        left.artifact.localeCompare(right.artifact, LOCALE),
    )
}

/**
 * Shows one row's change in as few characters as possible, or `nothing → 1.6.0` for a fresh volume. An artefact with no pair gets a dash, with its reason on a tap or a hover.
 */
function Jump({ change }: { change: AvailableChange }) {
  const jump = versionJump(change.installed, change.fileName, change.version)
  if (jump) return <Pair from={jump.from} to={jump.to} exact={jump.exact} />

  const wanted = change.version ?? change.fileName
  if (wanted && !change.installed) {
    return <Pair from={t("steward.updates.nothing")} to={wanted} exact={change.version !== undefined} />
  }
  const shown = <span className="text-xs">{change.installed ?? NO_VALUE}</span>
  return change.reason ? <Tip content={message(change.reason)}>{shown}</Tip> : shown
}

function Pair({ from, to, exact }: { from: string; to: string; exact: boolean }) {
  const face = exact ? "tnum" : "font-mono max-md:break-all"
  return (
    <span className="flex flex-wrap items-baseline gap-1 text-xs md:flex-nowrap md:whitespace-nowrap">
      <span className={face}>{from}</span>
      <ArrowRightIcon aria-hidden className="size-3 shrink-0 self-center text-muted-foreground" />
      <span className={cn(face, "text-foreground")}>{to}</span>
    </span>
  )
}

/** Formats non-plugin platform artefacts consistently with service names. */
function artifactLabel(artifact: string): string {
  if (artifact === "resource-pack") return t("steward.updates.resource-pack")
  if (artifact === "paper") return "Paper"
  if (artifact === "velocity") return "Velocity"
  return artifact
}

/**
 * Shows what a run would install: rows with work, failures, and `UNSUPPORTED` artefacts. Hiding a failure would read as nothing to do.
 */
function Available() {
  const available = useAvailable()
  const refresh = useRefreshAvailable()

  return (
    <Panel title={t("steward.updates.available")}>
      {refresh.error ? <Failure error={refresh.error} write /> : null}
      <QueryState
        query={available}
        empty={{ title: t("steward.updates.nothing-to-install") }}
        isEmpty={(plan) => worthShowing(plan.changes).length === 0}
      >
        {(plan) => {
          const rows = plan ? worthShowing(plan.changes) : undefined
          return (
            <>
              {plan?.hasFailures ? (
                <p className="flex items-start gap-2 text-xs text-destructive">
                  <TERM_ICON.warning className="mt-0.5 size-3.5 shrink-0" aria-hidden />
                  {t("steward.updates.incomplete")}
                </p>
              ) : null}

              <DataTable
                rows={rows}
                waiting={6}
                rowKey={(change) => `${change.service ?? "-"}/${change.artifact}`}
                columns={[
                  {
                    head: t("steward.updates.service"),
                    phone: { line: 1, side: "start" },
                    className: "font-medium",
                    render: (change) =>
                      change.service ? (
                        <Link
                          to="/services/$name"
                          params={{ name: change.service }}
                          className="inline-flex min-w-0 underline-offset-4 tap-target hover:text-primary hover:underline"
                        >
                          <ServiceName service={change.service} />
                        </Link>
                      ) : (
                        <span className="inline-flex min-w-0 items-center gap-1.5">
                          <TERM_ICON.pack aria-hidden className="size-4 shrink-0 text-muted-foreground" />
                          <span className="truncate">{t("steward.updates.resource-pack")}</span>
                        </span>
                      ),
                  },
                  {
                    head: t("steward.updates.plugin"),
                    grow: true,
                    phone: { line: 2, side: "start" },
                    render: (change) => artifactLabel(change.artifact),
                  },
                  {
                    head: t("steward.updates.change"),
                    phone: { line: 2, side: "end" },
                    className: "text-muted-foreground md:whitespace-nowrap",
                    render: (change) => <Jump change={change} />,
                  },
                  {
                    head: t("steward.updates.state"),
                    end: true,
                    phone: { line: 1, side: "end" },
                    waiting: <Skeleton className="ml-auto h-5 w-20 rounded-full" />,
                    render: (change) => <Status domain="artifact" value={change.status} />,
                  },
                ]}
              />
            </>
          )
        }}
      </QueryState>
    </Panel>
  )
}

/**
 * What the last check noted, in its own panel because panels are not nested. A check that ended clean says nothing
 * here: Checked carries its time and the table its work.
 */
function PlanNotes() {
  const available = useAvailable()
  const plan = available.data
  if (!plan || plan.steps.length === 0) return null
  if (
    !plan.hasFailures &&
    plan.steps.every((step) => step.outcome === undefined || step.outcome === "DONE" || step.outcome === "SKIPPED")
  )
    return null
  return (
    <Panel title={t("steward.operations.notes")}>
      <RunRail steps={available.data.steps} kind="UPDATE" />
    </Panel>
  )
}
