import { useState } from "react"
import { Link } from "@tanstack/react-router"
import { ArrowRightIcon } from "@/components/ui/icons"
import { ServiceName } from "@/components/steward/service-name"
import { TERM_ICON } from "@/components/steward/term-icons"
import { cn } from "@/lib/utils"
import { toast } from "sonner"

import type {
  AvailableChange,
  PlannedStep,
  UpdatePreview,
  UpdatePreviewBlockingReason,
  UpdatePreviewDisposition,
  UpdatePreviewItem,
} from "@/lib/api"
import { LOCALE, count, dateTime, relative } from "@/lib/format"
import { message, t } from "@/lib/texts"
import { shortHexDigest, workKeyOfChange } from "@/lib/update-preview"
import { versionJump } from "@/lib/version-jump"
import { alertsForPath, alertsUnavailableCause, currentAlerts } from "@/lib/alerts"
import { useAlerts, useCheckUpdates, useLastUpdateCheckError, useSchedule, useUpdatePreview } from "@/lib/queries"
import { useRunLock } from "@/lib/run-lock"
import { Panel } from "@/components/steward/panel"
import { RowActions } from "@/components/steward/row-actions"
import { RunRail } from "@/components/steward/run-rail"
import { SummaryCard } from "@/components/steward/stat"
import { AlertCue, AlertsUnavailableBadge, Status, StatusBadge, Tip } from "@/components/steward/status"
import { Empty, Failure, Skeleton } from "@/components/steward/query-state"
import { Button } from "@/components/ui/button"
import { DataTable, type Sort } from "@/components/steward/data-table"
import { AskButton } from "@/pages/operations"

/** Canonical planner diagnosis computed from one UpdatePreview so strip, banner, table and actions stay aligned. */
export type PreviewDiagnosis = {
  readyCount: number
  heldCount: number
  hasFailures: boolean
  hasWarnings: boolean
  onlySourceFailures: boolean
  diagnosticSteps: PlannedStep[]
}

export function diagnosePreview(plan: UpdatePreview | undefined): PreviewDiagnosis {
  if (!plan) {
    return {
      readyCount: 0,
      heldCount: 0,
      hasFailures: false,
      hasWarnings: false,
      onlySourceFailures: false,
      diagnosticSteps: [],
    }
  }
  const items = Array.isArray(plan.items) ? plan.items : []
  const findings = Array.isArray(plan.findings) ? plan.findings : []
  const steps = Array.isArray(plan.steps) ? plan.steps : []
  const readyKeys = new Set(
    items
      .filter((item) => item.disposition === "READY" || item.disposition === "NEEDS_REPLACEMENT_CONFIRMATION")
      .map((item) => item.workKey),
  )
  const heldKeys = new Set(items.filter((item) => item.disposition === "HELD").map((item) => item.workKey))
  const failedFindings = findings.filter((finding) => finding.outcome === "FAILED")
  const warningFindings = findings.filter((finding) => finding.outcome === "WARNING")
  const failedSteps = steps.filter((step) => step.outcome === "FAILED")
  const warningSteps = steps.filter((step) => step.outcome === "WARNING")
  const hasFailures =
    plan.hasFailures || plan.coverage === "INCOMPLETE" || failedFindings.length > 0 || failedSteps.length > 0
  const hasWarnings = !hasFailures && (warningFindings.length > 0 || warningSteps.length > 0)
  const onlySourceFailures = failedFindings.length > 0 && failedFindings.every((finding) => finding.sourceFailure)

  const diagnosticSteps: PlannedStep[] =
    steps.length > 0
      ? steps
      : findings.map((finding) => ({
          step: "RESOLVE",
          service: finding.service,
          outcome: finding.outcome,
          reason: finding.reason,
          lines: finding.message ? [finding.message] : [],
        }))

  return {
    readyCount: readyKeys.size,
    heldCount: heldKeys.size,
    hasFailures,
    hasWarnings,
    onlySourceFailures,
    diagnosticSteps,
  }
}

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
  const preview = useUpdatePreview()
  const check = useCheckUpdates()
  const lock = useRunLock()
  const [restartOpen, setRestartOpen] = useState(false)
  const diagnosis = diagnosePreview(preview.data)
  const hasReadyUpdates = diagnosis.readyCount > 0
  const updateDisabledReason = lock.locked
    ? lock.title
    : !preview.data
      ? t("steward.updates.preview-unavailable")
      : !hasReadyUpdates
        ? t("steward.updates.no-eligible-updates")
        : undefined

  return (
    <div className="flex flex-wrap items-center gap-2">
      <Button
        type="button"
        variant={hasReadyUpdates ? "outline" : "default"}
        size="sm"
        disabled={check.isPending}
        onClick={() =>
          check.mutate(undefined, {
            onError: (failure) =>
              toast.error(t("steward.updates.check-again-failed"), { description: failure.message }),
          })
        }
      >
        <TERM_ICON.checkForUpdates aria-hidden className={check.isPending ? "motion-safe:animate-spin" : undefined} />
        {t("steward.updates.check-again")}
      </Button>
      <AskButton
        kind="UPDATE"
        variant={hasReadyUpdates ? "default" : "outline"}
        label={t("steward.updates.update-everything")}
        size="sm"
        disabled={!preview.data || !hasReadyUpdates}
        disabledReason={updateDisabledReason}
      />
      <RowActions
        triggerVariant="outline"
        size="sm"
        label={t("steward.updates.more-actions")}
        actions={[
          {
            key: "restart",
            label: t("steward.updates.restart-everything"),
            detail: lock.locked ? lock.title : undefined,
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
 * The updates panel: three summary cards, the table or empty state with diagnosis notice, and Last check notes when
 * warnings or failures occurred.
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
  const preview = useUpdatePreview()
  const schedule = useSchedule()
  const checkError = useLastUpdateCheckError()
  const plan = preview.data
  const diagnosis = diagnosePreview(plan)
  const unread = preview.isError && !plan
  const next = schedule.data?.nextUpdateAt

  const availableCue = !plan ? null : diagnosis.hasFailures ? (
    <StatusBadge tone="down">
      {diagnosis.onlySourceFailures ? t("steward.updates.source-silent") : t("steward.updates.check-incomplete-badge")}
    </StatusBadge>
  ) : diagnosis.hasWarnings ? (
    <StatusBadge tone="warn">{t("steward.updates.check-warnings-badge")}</StatusBadge>
  ) : diagnosis.readyCount === 0 && diagnosis.heldCount > 0 ? (
    <StatusBadge tone="idle">{t("steward.updates.held-badge")}</StatusBadge>
  ) : null

  return (
    <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 sm:gap-4 lg:grid-cols-3">
      <SummaryCard
        label={t("steward.updates.available")}
        value={unread ? t("steward.operations.unavailable") : plan ? count(diagnosis.readyCount) : undefined}
        detail={
          unread
            ? t("steward.updates.status-unreadable")
            : plan && diagnosis.heldCount > 0
              ? t("steward.updates.held-count", { count: diagnosis.heldCount })
              : undefined
        }
        curve={availableCue}
      />
      <SummaryCard
        label={t("steward.updates.checked")}
        value={unread ? t("steward.operations.unavailable") : plan ? relative(plan.resolvedAt) : undefined}
        detail={unread ? t("steward.updates.status-unreadable") : plan ? dateTime(plan.resolvedAt) : undefined}
        curve={
          checkError && plan ? (
            <StatusBadge tone="warn">{t("steward.updates.last-successful-check")}</StatusBadge>
          ) : null
        }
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

type PreviewRow = {
  key: string
  service?: string
  artifact: string
  isImage: boolean
  isRelease: boolean
  status: string
  installed?: string
  installedDigest?: string
  version?: string
  fileName?: string
  proposedDigest?: string
  disposition?: UpdatePreviewDisposition
  blockingReasons: UpdatePreviewBlockingReason[]
  reason?: AvailableChange["reason"]
}

function isImageKind(kind: UpdatePreviewItem["kind"]): boolean {
  return kind === "IMAGE" || kind === "FOREIGN_IMAGE" || kind === "AGENT_IMAGE"
}

function rowsOfPreview(plan: UpdatePreview): PreviewRow[] {
  const rowsByKey = new Map<string, PreviewRow>()
  const itemByKey = new Map<string, UpdatePreviewItem>()
  for (const item of plan.items ?? []) {
    itemByKey.set(item.workKey, item)
  }

  for (const change of plan.changes ?? []) {
    const key = workKeyOfChange(change)
    const item = itemByKey.get(key)
    const relevant = change.work || change.failure || change.status === "UNSUPPORTED" || item !== undefined
    if (!relevant) continue
    rowsByKey.set(key, {
      key,
      service: change.service,
      artifact: change.artifact,
      isImage: item ? isImageKind(item.kind) : false,
      isRelease: item?.kind === "RELEASE",
      status: change.status,
      installed: change.installed ?? item?.installed,
      installedDigest: item?.installedDigest,
      version: change.version ?? item?.proposed,
      fileName: change.fileName ?? item?.proposedFileName,
      proposedDigest: item?.proposedDigest,
      disposition: item?.disposition,
      blockingReasons: item?.blockingReasons ?? [],
      reason: change.reason ?? item?.reason,
    })
  }

  for (const item of plan.items ?? []) {
    if (rowsByKey.has(item.workKey)) continue
    const image = isImageKind(item.kind)
    const status =
      item.lookupStatus ?? (item.blockingReasons.includes("REGISTRY_UNAVAILABLE") ? "UNRESOLVED" : "OUTDATED")
    rowsByKey.set(item.workKey, {
      key: item.workKey,
      service: item.service,
      artifact: item.artifact,
      isImage: image,
      isRelease: item.kind === "RELEASE",
      status,
      installed: item.installed,
      installedDigest: item.installedDigest,
      version: item.proposed,
      fileName: item.proposedFileName,
      proposedDigest: item.proposedDigest,
      disposition: item.disposition,
      blockingReasons: item.blockingReasons,
      reason: item.reason,
    })
  }

  return [...rowsByKey.values()]
}

function rowRank(row: PreviewRow): number {
  if (row.status === "UNRESOLVED" || row.status === "MOUNT_MISSING") return 0
  if (row.disposition === "HELD") return 3
  return AVAILABLE_RANK[row.status] ?? 3
}

function compareDefaultSeverity(left: PreviewRow, right: PreviewRow): number {
  return (
    rowRank(left) - rowRank(right) ||
    (left.service ?? "").localeCompare(right.service ?? "", LOCALE) ||
    artifactLabel(left.artifact, left.isImage, left.isRelease).localeCompare(
      artifactLabel(right.artifact, right.isImage, right.isRelease),
      LOCALE,
    )
  )
}

function sortPreviewRows(rows: PreviewRow[], sort: Sort | undefined): PreviewRow[] {
  if (!sort) return rows.toSorted(compareDefaultSeverity)
  const dir = sort.descending ? -1 : 1
  return rows.toSorted((left, right) => {
    let primary = 0
    if (sort.key === "service") {
      primary = (left.service ?? "").localeCompare(right.service ?? "", LOCALE) * dir
    } else if (sort.key === "artifact") {
      primary =
        artifactLabel(left.artifact, left.isImage, left.isRelease).localeCompare(
          artifactLabel(right.artifact, right.isImage, right.isRelease),
          LOCALE,
        ) * dir
    } else if (sort.key === "status") {
      primary = (rowRank(left) - rowRank(right)) * dir
    }
    return primary || compareDefaultSeverity(left, right)
  })
}

/** Formats non-plugin platform artefacts consistently with service names. */
function artifactLabel(artifact: string, isImage: boolean, isRelease: boolean): string {
  if (isImage) return t("steward.updates.container-image")
  if (isRelease || artifact === "release") return "Release"
  if (artifact === "resource-pack") return t("steward.updates.resource-pack")
  if (artifact === "paper") return "Paper"
  if (artifact === "velocity") return "Velocity"
  return artifact
}

function heldReasonLabel(reasons: UpdatePreviewBlockingReason[]): string {
  if (reasons.includes("ADMINISTRATIVE_HOLD")) return t("steward.updates.held-down")
  return t("steward.updates.sibling-failed")
}

/**
 * Shows one row's change without decorative dashes. Image rows show explicit image identity or status wording; absent
 * installs say "Not installed"; failures carry their reason text in a focusable tooltip.
 */
const TECHNICAL_FACE = "font-mono max-md:break-all"

function Jump({ row }: { row: PreviewRow }) {
  if (row.isImage) {
    if (row.blockingReasons.includes("REGISTRY_UNAVAILABLE")) {
      const shown = (
        <span className="flex flex-col text-xs">
          <span>{t("steward.updates.image-could-not-check")}</span>
          {row.installed ? <span className={TECHNICAL_FACE}>{row.installed}</span> : null}
        </span>
      )
      return row.reason ? <Tip content={message(row.reason)}>{shown}</Tip> : shown
    }
    if (row.installed && row.version && row.installed !== row.version) {
      return <Pair from={row.installed} to={row.version} exact={false} />
    }
    const fromDigest = shortHexDigest(row.installedDigest)
    const toDigest = shortHexDigest(row.proposedDigest)
    const imageRef = row.version ?? row.installed
    if (fromDigest && toDigest && fromDigest !== toDigest) {
      return (
        <span className="flex flex-col text-xs">
          {imageRef ? <span className={TECHNICAL_FACE}>{imageRef}</span> : null}
          <Pair from={fromDigest} to={toDigest} exact={false} />
        </span>
      )
    }
    const shown = imageRef ? (
      <span className={cn(TECHNICAL_FACE, "text-xs")}>{imageRef}</span>
    ) : (
      <span className="text-xs">{t("steward.updates.image-update-available")}</span>
    )
    return row.reason ? <Tip content={message(row.reason)}>{shown}</Tip> : shown
  }

  const jump = versionJump(row.installed, row.fileName, row.version)
  if (jump) return <Pair from={jump.from} to={jump.to} exact={jump.exact} />

  const wanted = row.version ?? row.fileName
  if (wanted && !row.installed) {
    return <Pair from={t("steward.updates.nothing")} to={wanted} exact={row.version !== undefined} />
  }
  const fallback = row.installed
    ? row.installed
    : row.status === "UNRESOLVED" || row.status === "MOUNT_MISSING"
      ? t("steward.updates.check-incomplete-badge")
      : t("steward.updates.not-installed")
  const shown = <span className="text-xs">{fallback}</span>
  return row.reason ? <Tip content={message(row.reason)}>{shown}</Tip> : shown
}

function Pair({ from, to, exact }: { from: string; to: string; exact: boolean }) {
  const face = exact ? "tnum" : TECHNICAL_FACE
  return (
    <span className="flex flex-wrap items-baseline gap-1 text-xs md:flex-nowrap md:whitespace-nowrap">
      <span className={face}>{from}</span>
      <ArrowRightIcon aria-hidden className="size-3 shrink-0 self-center text-muted-foreground" />
      <span className={cn(face, "text-foreground")}>{to}</span>
    </span>
  )
}

function DiagnosticBanner({ diagnosis }: { diagnosis: PreviewDiagnosis }) {
  if (diagnosis.hasFailures) {
    return (
      <p className="flex items-start gap-2 text-xs text-destructive">
        <TERM_ICON.warning className="mt-0.5 size-3.5 shrink-0" aria-hidden />
        {diagnosis.onlySourceFailures ? t("steward.updates.incomplete") : t("steward.updates.check-incomplete-notice")}
      </p>
    )
  }
  if (diagnosis.hasWarnings) {
    return (
      <p className="flex items-start gap-2 text-xs text-warning">
        <TERM_ICON.warning className="mt-0.5 size-3.5 shrink-0" aria-hidden />
        {t("steward.updates.check-warnings-notice")}
      </p>
    )
  }
  return null
}

/**
 * Shows what a run would install: rows with work, failures, image-only updates, and `UNSUPPORTED` artefacts.
 * Renders diagnosis banners above both the table and the empty state so partial failures or warnings never read clean.
 */
function Available() {
  const preview = useUpdatePreview()
  const check = useCheckUpdates()
  const checkError = useLastUpdateCheckError()
  const [sort, setSort] = useState<Sort | undefined>(undefined)

  const plan = preview.data
  const diagnosis = diagnosePreview(plan)
  const rows = plan ? sortPreviewRows(rowsOfPreview(plan), sort) : undefined

  return (
    <Panel title={t("steward.updates.available")}>
      {checkError && plan ? <Failure error={checkError} write onRetry={() => check.mutate()} /> : null}
      {preview.isError && !plan ? (
        <Failure error={preview.error} onRetry={() => void preview.refetch()} />
      ) : (
        <>
          <DiagnosticBanner diagnosis={diagnosis} />
          {rows && rows.length === 0 ? (
            <Empty title={t("steward.updates.nothing-to-install")} />
          ) : (
            <div className="md:overflow-hidden md:rounded-lg md:border md:border-border [&_[data-slot=table-row]]:hover:bg-transparent">
              <DataTable
                rows={rows}
                waiting={4}
                sort={sort}
                onSortChange={setSort}
                rowKey={(row) => row.key}
                columns={[
                  {
                    head: t("steward.updates.service"),
                    sortKey: "service",
                    initialDirection: "asc",
                    phone: { line: 1, side: "start" },
                    className: "font-medium",
                    render: (row) =>
                      row.service ? (
                        <Link
                          to="/services/$name"
                          params={{ name: row.service }}
                          className="inline-flex min-w-0 underline-offset-4 tap-target hover:text-primary hover:underline"
                        >
                          <ServiceName service={row.service} />
                        </Link>
                      ) : row.artifact === "resource-pack" ? (
                        <span className="inline-flex min-w-0 items-center gap-1.5">
                          <TERM_ICON.pack aria-hidden className="size-4 shrink-0 text-muted-foreground" />
                          <span className="truncate">{t("steward.updates.resource-pack")}</span>
                        </span>
                      ) : (
                        <span className="inline-flex min-w-0 items-center gap-1.5">
                          <TERM_ICON.update aria-hidden className="size-4 shrink-0 text-muted-foreground" />
                          <span className="truncate">{t("steward.operations.network")}</span>
                        </span>
                      ),
                  },
                  {
                    head: t("steward.updates.plugin"),
                    sortKey: "artifact",
                    initialDirection: "asc",
                    grow: true,
                    phone: { line: 2, side: "start" },
                    render: (row) => artifactLabel(row.artifact, row.isImage, row.isRelease),
                  },
                  {
                    head: t("steward.updates.change"),
                    phone: { line: 2, side: "end" },
                    className: "text-muted-foreground md:whitespace-nowrap",
                    render: (row) => <Jump row={row} />,
                  },
                  {
                    head: t("steward.updates.state"),
                    sortKey: "status",
                    initialDirection: "asc",
                    end: true,
                    phone: { line: 1, side: "end" },
                    waiting: <Skeleton className="ml-auto h-5 w-20 rounded-full" />,
                    render: (row) => (
                      <span className="inline-flex flex-wrap items-center justify-end gap-2">
                        <Status domain="artifact" value={row.status} />
                        {row.disposition === "HELD" ? (
                          <StatusBadge tone="idle" tipContent={heldReasonLabel(row.blockingReasons)}>
                            {t("steward.updates.held-badge")}
                          </StatusBadge>
                        ) : null}
                        {row.disposition === "NEEDS_REPLACEMENT_CONFIRMATION" ? (
                          <StatusBadge tone="warn">{t("steward.updates.replacement-confirm-badge")}</StatusBadge>
                        ) : null}
                      </span>
                    ),
                  },
                ]}
              />
            </div>
          )}
        </>
      )}
    </Panel>
  )
}

/**
 * What the last check noted, shown whenever the check ended with warnings or failures (even if the table is empty).
 * Hidden when the check ended clean.
 */
function PlanNotes() {
  const preview = useUpdatePreview()
  const plan = preview.data
  if (!plan) return null
  const diagnosis = diagnosePreview(plan)
  if (!diagnosis.hasFailures && !diagnosis.hasWarnings) return null
  if (diagnosis.diagnosticSteps.length === 0) return null
  return (
    <Panel title={t("steward.operations.notes")}>
      <RunRail steps={diagnosis.diagnosticSteps} kind="UPDATE" revision={plan.previewRevision ?? plan.evaluatedAt} />
    </Panel>
  )
}
