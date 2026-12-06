import { useEffect, useState, type ReactNode } from "react"
import { ArrowLeftIcon, ShieldWarningIcon } from "@/components/ui/icons"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Link, useNavigate } from "@tanstack/react-router"
import { toast } from "sonner"

import type { Run } from "@/lib/api"
import { dateTime, parseInstant, relative } from "@/lib/format"
import { useAskForRun, useAvailable, useCancelRun, useRetryRun, useRun, useServices } from "@/lib/queries"
import { useRunLock } from "@/lib/run-lock"
import { useListBack } from "@/lib/list-return"
import { runPath } from "@/lib/run-path"
import { choice, span, t } from "@/lib/texts"
import { useNow } from "@/lib/use-now"
import { cn } from "@/lib/utils"
import { serviceTitle } from "@/lib/words"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { PageHead } from "@/components/steward/page-head"
import { Panel } from "@/components/steward/panel"
import { Actor } from "@/components/steward/entity"
import { RestoreDialog } from "@/components/steward/restore-dialog"
import { RunRail } from "@/components/steward/run-rail"
import { Hint, RunState, runKind } from "@/components/steward/status"
import { Empty, Loading, QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { Alert, AlertTitle } from "@/components/ui/alert"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"

/**
 * The vocabulary of a run, shared by Updates, Backups and a service's page. A run is a row in Steward's inbox and never a call to a container.
 */

/** The four stages a run stops at. `NOTHING_TO_DO` is not a kind of "done". */
export const ENDINGS = new Set(["DONE", "NOTHING_TO_DO", "FAILED", "CANCELLED"])

export function runSeconds(run: Run, nowMs?: number): number | null {
  const started = parseInstant(run.started)
  if (started == null) return null
  const finished = parseInstant(run.finished)
  return ((finished ? finished.getTime() : (nowMs ?? Date.now())) - started.getTime()) / 1000
}

/** Ticks once per second while at least one visible run is actively running. */
export function useLiveSeconds(active: boolean): number {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    if (!active) return undefined
    const timer = window.setInterval(() => setNow(Date.now()), 1_000)
    return () => window.clearInterval(timer)
  }, [active])
  return now
}

/** Schedules a single wake-up when the earliest visible countdown deadline expires. */
export function useDeadlineTick(runs: readonly Run[] | undefined): number {
  const [now, setNow] = useState(() => Date.now())
  let earliest: number | null = null
  for (const run of runs ?? []) {
    if (run.status !== "RUNNING" || run.kind === "START") continue
    const moment = parseInstant(run.countdownEnd)
    if (moment === null) continue
    const time = moment.getTime()
    if (time > now && (earliest === null || time < earliest)) earliest = time
  }
  useEffect(() => {
    if (earliest === null) return undefined
    const delay = Math.max(0, earliest - Date.now()) + 20
    const timer = window.setTimeout(() => setNow(Date.now()), delay)
    return () => window.clearTimeout(timer)
  }, [earliest])
  return now
}

/**
 * Returns whether the backend would still take this row back, as `UpdateDirectory#cancelCountdown` does.
 */
export function cancellable(run: Run, now = new Date()): boolean {
  if (run.status === "PENDING") return true
  const moment = run.status === "RUNNING" && run.kind !== "START" ? parseInstant(run.countdownEnd) : null
  return moment !== null && moment.getTime() > now.getTime()
}

export type Kind = "UPDATE" | "BACKUP" | "RESTART" | "DOWN" | "START"

export const ASKS: Record<Kind, typeof TERM_ICON.recreate> = {
  /** Its own symbol, so it is not mistaken for Recreate. */
  UPDATE: TERM_ICON.update,
  BACKUP: TERM_ICON.backup,
  RESTART: TERM_ICON.restart,
  DOWN: TERM_ICON.down,
  START: TERM_ICON.start,
}

/**
 * One button and one confirmation: the action now, or Cancel. Every run stops servers, so the dialog names what will happen in at most two short lines.
 */
export function AskButton({
  kind,
  variant = "outline",
  services,
  label,
  size,
  labelClassName,
  className,
  open,
  onOpenChange,
  trigger = true,
}: {
  kind: Kind
  variant?: "default" | "outline"
  /** Left off for the whole network. */
  services?: string[]
  /** Overrides the button's word where "Update" alone would be ambiguous. */
  label?: string
  size?: "default" | "sm"
  /** Hides the word below a breakpoint. The button keeps it as its accessible name. */
  labelClassName?: string
  className?: string
  /** So the service page's ⋯ menu opens the same confirmation. */
  open?: boolean
  onOpenChange?: (open: boolean) => void
  /** `false` draws the dialog alone. */
  trigger?: boolean
}) {
  const ask = useAskForRun()
  const lock = useRunLock()
  const Icon = ASKS[kind]
  const title = t("steward.operations.ask", { kind: choice(kind) })
  const warning = t("steward.operations.ask-warning", { kind: choice(kind) })
  const scoped = services !== undefined && services.length > 0
  const serviceNames = services?.map(serviceTitle) ?? []
  const table = useServices(kind === "UPDATE")
  const available = useAvailable()
  const pendingUpdates =
    kind === "UPDATE" && Array.isArray(available.data?.changes)
      ? available.data.changes.filter(
          (change) => change.work && (!scoped || (change.service !== undefined && services.includes(change.service))),
        )
      : undefined
  const localBuilds =
    kind === "UPDATE"
      ? (table.data?.services ?? [])
          .filter((row) => row.localBuild && (!scoped || services.includes(row.service)))
          .map((row) =>
            row.localBuild?.jars.length
              ? `${serviceTitle(row.service)} (${row.localBuild.jars.join(", ")})`
              : serviceTitle(row.service),
          )
      : []

  const submit = () =>
    ask
      .mutateAsync({ kind, services, ...(localBuilds.length > 0 ? { replaceLocal: true } : {}) })
      .then((run) => toast.success(t("steward.operations.entered", { kind: runKind(kind), run: run.id })))

  return (
    <AskThenAct
      open={open}
      onOpenChange={onOpenChange}
      trigger={
        trigger ? (
          <Hint tip={lock.title}>
            <Button
              type="button"
              variant={variant}
              size={size}
              className={cn(className, lock.locked && "cursor-not-allowed opacity-50")}
              disabled={ask.isPending}
              aria-disabled={lock.locked || undefined}
              aria-label={labelClassName ? (label ?? runKind(kind)) : undefined}
              onClick={(event) => {
                if (lock.locked) event.preventDefault()
              }}
              onKeyDown={(event) => {
                if (lock.locked && (event.key === "Enter" || event.key === " ")) event.preventDefault()
              }}
            >
              <Icon aria-hidden />
              <span className={labelClassName}>{label ?? runKind(kind)}</span>
            </Button>
          </Hint>
        ) : null
      }
      title={scoped ? t("steward.operations.scoped", { ask: title, services: serviceNames }) : title}
      action={t("steward.operations.now", { kind: choice(kind) })}
      destructive={kind === "RESTART" || kind === "DOWN"}
      ariaDisabled={lock.locked}
      act={submit}
    >
      {lock.locked && lock.title ? (
        <Alert>
          <TERM_ICON.warning aria-hidden />
          <AlertTitle>{lock.title}</AlertTitle>
        </Alert>
      ) : null}
      {warning ? (
        <p className="flex items-start gap-2 text-sm text-warning">
          <TERM_ICON.warning className="mt-0.5 size-4 shrink-0" aria-hidden />
          {warning}
        </p>
      ) : null}
      {pendingUpdates !== undefined ? (
        <p className="text-sm text-muted-foreground">
          {pendingUpdates.length > 0
            ? t("steward.operations.update-summary", {
                count: pendingUpdates.length,
                artefacts: pendingUpdates
                  .map((change) =>
                    change.service ? `${serviceTitle(change.service)} ${change.artifact}` : change.artifact,
                  )
                  .join(", "),
              })
            : t("steward.operations.update-none-pending")}
        </p>
      ) : null}
      {localBuilds.length > 0 ? (
        <p className="flex items-start gap-2 text-sm text-warning">
          <TERM_ICON.localBuild className="mt-0.5 size-4 shrink-0" aria-hidden />
          {t("steward.operations.local-builds", { builds: localBuilds })}
        </p>
      ) : null}
    </AskThenAct>
  )
}

/**
 * Takes a run back from its row, with no confirmation because it undoes one. A 409 means that the countdown ran out first, and the backend's sentence is shown as it came.
 */
export function CancelButton({ run, size = "sm" }: { run: Run; size?: "xs" | "sm" }) {
  const cancel = useCancelRun()

  return (
    <Button
      type="button"
      variant="outline"
      size={size}
      disabled={cancel.isPending}
      onClick={() =>
        cancel.mutate(run.id, {
          onSuccess: (cancelled) => {
            toast.success(t("steward.operations.cancelled", { run: cancelled.id }), {
              description: t("steward.operations.cancelled-note"),
            })
          },
          onError: (error) => {
            toast.error(t("steward.operations.not-cancelled", { run: run.id }), { description: error.message })
          },
        })
      }
    >
      <TERM_ICON.cancel aria-hidden />
      {t("steward.operations.cancel")}
    </Button>
  )
}

/** Shows the state, actions and report of one run. */
export function RunPage({ id, children }: { id: string; children?: (run: Run) => ReactNode }) {
  const numeric = /^\d+$/.test(id)
  const run = useRun(id, numeric)
  const now = useNow()
  const deadlineNow = useDeadlineTick(run.data ? [run.data] : undefined)
  const effectiveNow = Math.max(now, deadlineNow)
  const operationsBack = useListBack("/operations")
  const journalBack = useListBack("/journal")
  const fromJournal = journalBack.search !== undefined
  const back = fromJournal ? journalBack : operationsBack
  const backSearch = fromJournal
    ? back.search
    : { ...back.search, tab: back.search?.tab === "backups" ? ("backups" as const) : ("runs" as const) }
  const backLabel = fromJournal
    ? "steward.journal.title"
    : backSearch?.tab === "backups"
      ? "steward.backups.title"
      : "steward.backups.runs"

  return (
    <div className="flex flex-col gap-6">
      <PageHead
        title={
          !numeric
            ? t("steward.operations.a-run")
            : run.data?.kind === "BACKUP"
              ? t("steward.backups.backup", { id })
              : t("steward.operations.run", { id })
        }
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <Button asChild variant="outline">
              <Link to={fromJournal ? "/journal" : "/operations"} search={backSearch} onClick={back.onClick}>
                <ArrowLeftIcon aria-hidden />
                {t(backLabel)}
              </Link>
            </Button>
            {run.data && cancellable(run.data, new Date(effectiveNow)) ? <CancelButton run={run.data} /> : null}
            {run.data?.status === "FAILED" && run.data.kind !== "INSTALL" ? (
              <RetryRun key={run.data.id} run={run.data} />
            ) : null}
          </div>
        }
      />

      {!numeric ? (
        <Empty title={t("steward.operations.not-a-number")} />
      ) : (
        <QueryState query={run}>
          {(data) => <RunDetail run={data}>{data ? children?.(data) : null}</RunDetail>}
        </QueryState>
      )}
    </div>
  )
}

function RunDetail({ run, children }: { run?: Run; children?: ReactNode }) {
  const stage = run?.stage
  const finished = !run ? false : stage ? ENDINGS.has(stage) : run.status !== "PENDING" && run.status !== "RUNNING"

  return (
    <>
      <RunHeader run={run} finished={finished} />

      {run?.kind === "BACKUP" && finished && run.summary.saved === 0 ? (
        <Alert variant="destructive">
          <ShieldWarningIcon aria-hidden />
          <AlertTitle>{t("steward.operations.saved-nothing")}</AlertTitle>
        </Alert>
      ) : null}

      <Panel title={t("steward.operations.stages")}>
        {!run ? (
          <Loading rows={4} />
        ) : run.steps.length === 0 ? (
          <Empty title={t("steward.operations.nothing-written")} />
        ) : (
          <RunRail steps={run.steps} at={run.stage} kind={run.kind} />
        )}
      </Panel>

      {children}
    </>
  )
}

const KIND_ICON: Partial<Record<string, typeof TERM_ICON.recreate>> = {
  ...ASKS,
  RECREATE: TERM_ICON.recreate,
  RESTORE: TERM_ICON.restore,
  INSTALL: TERM_ICON.update,
}

/** The run in one glance: its kind, its outcome and what it was for, then who asked, when it ran and how long. */
function RunHeader({ run, finished }: { run?: Run; finished: boolean }) {
  const services = useServices()
  const liveNow = useLiveSeconds(Boolean(run && run.status === "RUNNING" && run.started && !run.finished))
  if (!run) {
    return (
      <div className="flex flex-col gap-3">
        <Skeleton className="h-6 w-40" />
        <SkeletonText width="long" />
      </div>
    )
  }
  const Icon = KIND_ICON[run.kind]
  const requested = parseInstant(run.requested)
  const scheduled = parseInstant(run.scheduledFor)
  // Steward does not pick the row up before this, which is worth a line only when someone asked for later.
  const later = requested && scheduled && Math.abs(scheduled.getTime() - requested.getTime()) >= 1000
  const displayedServices = run.recordedServices && run.recordedServices.length > 0 ? run.recordedServices : run.scope
  const knownServices = services.data ? new Set(services.data.services.map((row) => row.service)) : null

  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center gap-2">
        {Icon ? <Icon aria-hidden className="size-5 shrink-0 text-muted-foreground" /> : null}
        <span className="font-heading text-heading font-medium">{runKind(run.kind)}</span>
        <RunState run={run} />
        {displayedServices.map((service) =>
          knownServices === null || knownServices.has(service) ? (
            <Badge asChild key={service} variant="outline" className="font-normal">
              <Link to="/services/$name" params={{ name: service }}>
                <TERM_ICON.service aria-hidden className="size-3 text-muted-foreground" />
                {serviceTitle(service)}
              </Link>
            </Badge>
          ) : (
            <Badge key={service} variant="outline" className="font-normal text-muted-foreground">
              <TERM_ICON.service aria-hidden className="size-3 text-muted-foreground" />
              {serviceTitle(service)}
            </Badge>
          ),
        )}
      </div>
      <dl className="flex flex-wrap gap-x-8 gap-y-3">
        <Fact label={t("steward.operations.requested-by")} hint={dateTime(run.requested)}>
          <Actor kind={run.actorKind} id={run.actorId} name={run.actor?.name} />
        </Fact>
        {later ? <Fact label={t("steward.operations.no-earlier-than")}>{dateTime(run.scheduledFor)}</Fact> : null}
        <Fact label={t("steward.operations.started")} hint={run.started ? relative(run.started) : undefined}>
          {run.started ? dateTime(run.started) : t("steward.operations.not-started")}
        </Fact>
        <Fact
          label={t("steward.operations.duration")}
          hint={finished ? dateTime(run.finished) : run.started ? t("steward.operations.still-running") : undefined}
        >
          {run.started
            ? span(runSeconds(run, run.status === "RUNNING" && !run.finished ? liveNow : undefined))
            : t("steward.operations.not-started")}
        </Fact>
      </dl>
    </div>
  )
}

function RetryRun({ run }: { run: Run }) {
  const lock = useRunLock()
  const retry = useRetryRun()
  const navigate = useNavigate()
  const [restoreOpen, setRestoreOpen] = useState(false)
  const label = t("steward.operations.run-again")
  if (run.kind === "RESTORE") {
    return run.restoreArchive ? (
      <RestoreDialog
        open={restoreOpen}
        chosen={run.restoreArchive}
        onOpenChange={setRestoreOpen}
        triggerLabel={label}
      />
    ) : null
  }

  return (
    <AskThenAct
      trigger={
        <Hint tip={lock.title}>
          <Button
            type="button"
            disabled={retry.isPending}
            aria-disabled={lock.locked || undefined}
            className={lock.locked ? "cursor-not-allowed opacity-50" : undefined}
            onClick={(event) => {
              if (lock.locked) event.preventDefault()
            }}
            onKeyDown={(event) => {
              if (lock.locked && (event.key === "Enter" || event.key === " ")) event.preventDefault()
            }}
          >
            <TERM_ICON.restart aria-hidden />
            {label}
          </Button>
        </Hint>
      }
      title={t("steward.operations.run-again-title", { id: String(run.id) })}
      description={t("steward.operations.ask-warning", { kind: choice(run.kind) }) || undefined}
      action={label}
      ariaDisabled={lock.locked}
      act={async () => {
        const requested = await retry.mutateAsync(run.id)
        toast.success(t("steward.operations.entered", { kind: runKind(requested.kind), run: requested.id }))
        void navigate(runPath(requested))
      }}
    >
      {lock.locked && lock.title ? (
        <Alert>
          <TERM_ICON.warning aria-hidden />
          <AlertTitle>{lock.title}</AlertTitle>
        </Alert>
      ) : null}
    </AskThenAct>
  )
}

function Fact({ label, hint, children }: { label: string; hint?: string; children: ReactNode }) {
  return (
    <div className="flex min-w-0 flex-col gap-0.5">
      <dt className="font-heading text-xs font-medium text-muted-foreground">{label}</dt>
      <dd className="flex min-w-0 flex-col text-sm tnum">
        {children}
        {hint ? <span className="text-xs text-muted-foreground">{hint}</span> : null}
      </dd>
    </div>
  )
}
