import { useState, type MouseEvent, type ReactNode } from "react"
import { Link, useNavigate } from "@tanstack/react-router"
import { cn } from "@/lib/utils"

import { latestBackup } from "@/lib/backup-name"
import { bytes, count, percent, relative, NO_VALUE } from "@/lib/format"
import type { Alert, AlertLevel, JournalItem, MetricPoint, Service } from "@/lib/api"
import {
  useActiveRun,
  useAlerts,
  useAvatarBaseUrl,
  useBackups,
  useHost,
  useJournal,
  useMetrics,
  useSeasonRouter,
  useServices,
  useTopology,
} from "@/lib/queries"
import { runPath } from "@/lib/run-path"
import { servicePlace } from "@/lib/services"
import { choice, message, since, t, type MessageRef } from "@/lib/texts"
import { useNow } from "@/lib/use-now"
import { serviceTitle } from "@/lib/words"
import { actionIcon } from "@/components/steward/actions"
import { Actor } from "@/components/steward/entity"
import { MinecraftHead } from "@/components/steward/identity"
import { MetricChart, type MetricReading } from "@/components/steward/metric-chart"
import { useOnline, type Online } from "@/components/steward/online"
import { PageHead } from "@/components/steward/page-head"
import { Panel } from "@/components/steward/panel"
import { QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { ServiceName } from "@/components/steward/service-name"
import { UsageBar } from "@/components/steward/stat"
import { DriftMark, RunStatus, ServiceState, StatusBadge, Tip, runKind } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { When } from "@/components/steward/when"
import { Button } from "@/components/ui/button"
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table"
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip"
import { StageBadge } from "@/pages/operations"

const MAX_ATTENTION_ALERTS = 3
const MAX_OVERVIEW_ACTIONS = 5

/**
 * The landing page: network state, gate badge and online players in the head, conditional active run strip,
 * capped deduplicated alerts, four uniform stat cards, and a dense clickable services table beside compact
 * non-alert recent actions.
 */
export function OverviewPage() {
  const online = useOnline()
  const alerts = useAlerts()
  const season = useSeasonRouter()
  const activeRun = useActiveRun()

  return (
    <div className="flex flex-col gap-4">
      <PageHead
        title={t("steward.shell.page", { page: "overview" })}
        state={
          <>
            <NetworkStateBadge alerts={alerts} />
            <SeasonGateBadge season={season} />
          </>
        }
        actions={<OnlineSummary online={online} />}
      />

      <ActiveRunStrip active={activeRun} />

      <NeedsAttention alerts={alerts} />

      <MetricRow />

      <div className="grid grid-cols-1 gap-4 xl:grid-cols-12">
        <div className="min-w-0 xl:col-span-8">
          <ServicesPanel />
        </div>
        <div className="min-w-0 xl:col-span-4">
          <ActionsPanel />
        </div>
      </div>
    </div>
  )
}

function NetworkStateBadge({ alerts }: { alerts: ReturnType<typeof useAlerts> }) {
  const waiting = alerts.isPending || (alerts.data !== undefined && alerts.data.checkedAt === undefined)
  if (waiting && !alerts.error) {
    return <Skeleton className="h-5 w-16 rounded-full" />
  }
  if (alerts.error || alerts.data?.unreadable) {
    return <StatusBadge tone="warn">{t("steward.overview.network-state", { state: "warn" })}</StatusBadge>
  }
  const level: AlertLevel = alerts.data?.level ?? "ok"
  return <StatusBadge tone={level}>{t("steward.overview.network-state", { state: level })}</StatusBadge>
}

/** Shows a linked Maintenance or Closed badge only when the season gate is not open in normal operation. */
function SeasonGateBadge({ season }: { season: ReturnType<typeof useSeasonRouter> }) {
  const router = season.data
  if (!router) return null
  const closed = router.opening === "CLOSED" || router.opening === "COUNTDOWN"
  if (!closed && !router.maintenance) return null
  return (
    <Link
      to="/network"
      data-season-gate={closed ? "closed" : "maintenance"}
      className="rounded-full focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
    >
      <StatusBadge tone={closed ? "idle" : "warn"}>
        {t(closed ? "steward.router.closed" : "steward.router.maintenance")}
      </StatusBadge>
    </Link>
  )
}

/** Shows one compact row while an update, backup, restore or mode switch is running or counting down. */
function ActiveRunStrip({ active }: { active: ReturnType<typeof useActiveRun> }) {
  const run = active.data?.run
  if (!run) return null
  const icons = { Icon: actionIcon(run.kind) }
  return (
    <div
      data-active-run={run.id}
      className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border border-l-2 border-l-warning bg-card px-3 py-2"
    >
      <div className="flex min-w-0 flex-wrap items-center gap-2">
        <icons.Icon aria-hidden className="size-4 shrink-0 text-warning" />
        <span className="text-label font-medium text-foreground">{runKind(run.kind)}</span>
        {run.stage ? <StageBadge stage={run.stage} /> : <RunStatus status={run.status} />}
        <span className="text-caption text-muted-foreground tnum">
          {t("steward.operations.run", { id: String(run.id) })}
        </span>
      </div>
      <Button asChild variant="outline" size="xs" className="shrink-0">
        <Link {...runPath(run)}>{t("steward.overview.open-run")}</Link>
      </Button>
    </div>
  )
}

/** Shows online players as a figure in PageHead, without a leading dash when no count was reported. */
function OnlineSummary({ online }: { online: Online }) {
  const base = useAvatarBaseUrl().data

  if (online.pending) {
    return (
      <div className="flex items-center gap-2">
        <SkeletonText className="w-8 text-heading" />
        <SkeletonText className="w-24 text-caption" />
      </div>
    )
  }

  if (online.total === undefined) {
    return <span className="text-caption text-muted-foreground">{t("steward.overview.players-unreported")}</span>
  }

  const shown = online.roster.slice(0, 3)
  const rest = Math.max(online.total - shown.length, 0)
  const breakdown =
    online.servers.length > 0 ? (
      <ul className="flex flex-col gap-0.5 text-caption">
        {online.servers.map((row) => (
          <li key={row.service} className="flex items-center justify-between gap-3">
            <span className="text-muted-foreground">{serviceTitle(row.service)}</span>
            <span className="font-medium text-foreground tnum">{count(row.players)}</span>
          </li>
        ))}
      </ul>
    ) : null

  const figure = (
    <p className="flex items-baseline gap-1.5">
      <span className="text-heading font-semibold text-foreground tnum">{count(online.total)}</span>
      <span className="text-caption text-muted-foreground">
        {t("steward.network.players-online", { count: online.total })}
      </span>
    </p>
  )

  return (
    <div className="flex items-center gap-2">
      {online.total > 0 ? (
        <ul className="flex shrink-0 items-center -space-x-1.5">
          {shown.map((player, index) => (
            <li key={player.uuid ?? player.name ?? index} className="rounded-sm ring-2 ring-background">
              <Tooltip>
                <TooltipTrigger asChild>
                  <span>
                    <MinecraftHead mcUuid={player.uuid ?? ""} baseUrl={base} size="size-6" rounded="rounded-sm" />
                  </span>
                </TooltipTrigger>
                <TooltipContent>{player.name ?? t("steward.network.no-name")}</TooltipContent>
              </Tooltip>
            </li>
          ))}
          {rest > 0 ? (
            <li
              className="flex size-6 items-center justify-center rounded-sm bg-secondary text-badge font-medium text-foreground ring-2 ring-background tnum"
              role="img"
              aria-label={t("steward.network.more", { count: rest })}
            >
              +{count(rest)}
            </li>
          ) : null}
        </ul>
      ) : null}
      {breakdown ? <Tip content={breakdown}>{figure}</Tip> : figure}
    </div>
  )
}

const ALERT_EDGE: Record<AlertLevel, string> = {
  ok: "border-l-success",
  warn: "border-l-warning",
  down: "border-l-destructive",
}

/** Deduplicates open alerts by type, subject and title key so each open alert appears once. */
function deduplicateAlerts(items: readonly Alert[]): Alert[] {
  const seen = new Set<string>()
  const unique: Alert[] = []
  for (const item of items) {
    const key = `${item.type}:${item.subject}:${item.title.key}`
    if (seen.has(key)) continue
    seen.add(key)
    unique.push(item)
  }
  return unique
}

/** Renders an alert message ref with display titles instead of raw container IDs. */
function formatAlertMessage(ref: MessageRef): string {
  const serviceArg = ref.args?.service
  if (serviceArg?.kind === "text") {
    return message({
      ...ref,
      args: { ...ref.args, service: { kind: "text", value: serviceTitle(serviceArg.value) } },
    })
  }
  return message(ref)
}

function alertActionLabel(alert: Alert): string {
  if (alert.type === "service" && alert.subject) {
    return t("steward.overview.open-service", { service: serviceTitle(alert.subject) })
  }
  return t("steward.overview.alert-action", { type: choice(alert.type) })
}

const ALERT_TARGETS: Record<string, string> = {
  backup: "/backups",
  drift: "/updates",
  disk: "/system",
  memory: "/system",
  pack: "/network",
  payment: "/payments",
  bot: "/services/discord-bot",
}

function alertActionTarget(alert: Alert): string {
  if (alert.path && alert.path !== "/") return alert.path
  if (alert.type === "service") {
    return alert.subject === "proxy" ? "/network" : alert.subject ? `/services/${alert.subject}` : "/system"
  }
  return ALERT_TARGETS[alert.type] ?? "/journal"
}

/** Open alerts that need attention, deduplicated, capped at three rows with a link to the journal for overflow. */
function NeedsAttention({ alerts }: { alerts: ReturnType<typeof useAlerts> }) {
  const open = deduplicateAlerts(alerts.data?.alerts ?? [])
  const unreadable = alerts.data?.unreadable
  const failed = Boolean(alerts.error)

  if (open.length === 0 && !unreadable && !failed) return null

  const shown = open.slice(0, MAX_ATTENTION_ALERTS)
  const remaining = open.length - shown.length

  return (
    <section aria-label={t("steward.overview.needs-attention")} className="flex flex-col gap-2">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-caption font-medium font-heading text-muted-foreground">
          {t("steward.overview.needs-attention")}
        </h2>
        {remaining > 0 ? (
          <Link
            to="/journal"
            data-attention-overflow=""
            className="text-caption font-medium text-primary-text underline-offset-4 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
          >
            {t("steward.overview.more-alerts", { count: remaining })}
          </Link>
        ) : null}
      </div>
      <ul className="flex flex-col gap-1.5">
        {failed || unreadable ? (
          <li
            data-attention-error=""
            className={cn(
              "flex flex-col gap-1.5 rounded-md border border-border border-l-2 bg-card px-3 py-2 sm:flex-row sm:items-center sm:justify-between sm:gap-3",
              ALERT_EDGE.warn,
            )}
          >
            <div className="flex min-w-0 items-start gap-2 sm:items-center">
              <StatusBadge tone="warn" className="shrink-0">
                {t("alert.level", { level: "warn" })}
              </StatusBadge>
              <span className="min-w-0 text-label font-medium text-foreground break-words">
                {unreadable ?? t("steward.overview.unreadable")}
              </span>
            </div>
            <Button asChild variant="outline" size="xs" className="w-fit shrink-0">
              <Link to="/journal">{t("steward.overview.whole-journal")}</Link>
            </Button>
          </li>
        ) : null}
        {shown.map((alert) => {
          const target = alertActionTarget(alert)
          const firstDetail = alert.detail[0] ? formatAlertMessage(alert.detail[0]) : null
          return (
            <li
              key={`${alert.type}:${alert.subject}:${alert.title.key}`}
              data-attention-alert={alert.level}
              className={cn(
                "flex flex-col gap-1.5 rounded-md border border-border border-l-2 bg-card px-3 py-2 sm:flex-row sm:items-center sm:justify-between sm:gap-3",
                ALERT_EDGE[alert.level],
              )}
            >
              <div className="flex min-w-0 flex-1 flex-col gap-0.5 lg:flex-row lg:items-center lg:gap-2">
                <div className="flex min-w-0 items-start gap-2 lg:items-center">
                  <StatusBadge tone={alert.level} className="shrink-0">
                    {t("alert.level", { level: alert.level })}
                  </StatusBadge>
                  <span className="min-w-0 text-label font-medium text-foreground break-words lg:truncate">
                    {formatAlertMessage(alert.title)}
                  </span>
                </div>
                {firstDetail ? (
                  <span className="min-w-0 text-caption text-muted-foreground break-words lg:truncate">
                    {firstDetail}
                  </span>
                ) : null}
              </div>
              <Button asChild variant="outline" size="xs" className="w-fit shrink-0">
                <Link to={target}>{alertActionLabel(alert)}</Link>
              </Button>
            </li>
          )
        })}
      </ul>
    </section>
  )
}

const WAITING_HINT = <SkeletonText className="w-20 text-caption" />

/** Four uniform stat cards (CPU, Memory, Disk, Latest backup) on one aligned grid in Inter tabular figures. */
function MetricRow() {
  const host = useHost()
  const cpu = useMetrics("host", "cpu_percent", 360)
  const memory = useMetrics("host", "memory_used_bytes", 360)
  const backups = useBackups()

  const newest = latestBackup(backups.data)
  const unreadable = host.data?.unreadable
  const usedMemory = host.data?.memoryTotalBytes
    ? host.data.memoryTotalBytes - (host.data.memoryAvailableBytes ?? 0)
    : undefined

  return (
    <div data-overview-stats="" className="grid grid-cols-2 gap-4 xl:grid-cols-4">
      <MetricStatCard
        label={t("steward.service-page.cpu")}
        value={host.data ? percent(host.data.cpuPercent) : undefined}
        detail={host.data ? (unreadable ?? cores(host.data.cpus)) : WAITING_HINT}
        points={cpu.data?.points}
        format={percent}
        colour="var(--chart-1)"
        fallbackUsed={host.data?.cpuPercent}
        fallbackTotal={host.data ? 100 : undefined}
      />

      <MetricStatCard
        label={t("steward.overview.memory")}
        value={host.data ? memoryShare(host.data) : undefined}
        detail={
          host.data
            ? (unreadable ??
              (host.data.memoryTotalBytes
                ? t("steward.overview.used-of", { used: bytes(usedMemory), total: bytes(host.data.memoryTotalBytes) })
                : NO_VALUE))
            : WAITING_HINT
        }
        points={memory.data?.points}
        format={(used) => share(used, host.data?.memoryTotalBytes)}
        colour="var(--chart-2)"
        fallbackUsed={usedMemory}
        fallbackTotal={host.data?.memoryTotalBytes}
      />

      <OverviewStatCard
        label={t("steward.service-page.disk")}
        value={
          !host.data
            ? undefined
            : host.data.diskTotalBytes
              ? percent(((host.data.diskUsedBytes ?? 0) / host.data.diskTotalBytes) * 100, 0)
              : NO_VALUE
        }
        detail={
          host.data
            ? (unreadable ??
              (host.data.diskTotalBytes
                ? t("steward.overview.used-of", {
                    used: bytes(host.data.diskUsedBytes),
                    total: bytes(host.data.diskTotalBytes),
                  })
                : NO_VALUE))
            : WAITING_HINT
        }
        curve={
          !host.data ? (
            <div className="flex w-full items-center">
              <UsageBar />
            </div>
          ) : host.data.diskTotalBytes ? (
            <div className="flex w-full items-center">
              <UsageBar used={host.data.diskUsedBytes ?? 0} total={host.data.diskTotalBytes} />
            </div>
          ) : null
        }
      />

      <Link
        to="/backups"
        className="group block min-w-0 rounded-lg focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
      >
        <OverviewStatCard
          interactive
          label={t("steward.overview.latest-backup")}
          value={newest ? relative(newest.modified) : backups.data ? t("steward.overview.none") : undefined}
          tone={backups.data && !newest ? "down" : undefined}
          detail={newest ? newest.human : backups.data ? t("steward.overview.no-finished-backup") : WAITING_HINT}
          curve={null}
        />
      </Link>
    </div>
  )
}

function MetricStatCard({
  label,
  value,
  detail,
  points,
  format,
  colour,
  fallbackUsed,
  fallbackTotal,
}: {
  label: string
  value?: string
  detail: ReactNode
  points?: MetricPoint[]
  format: (value: number) => string
  colour: string
  fallbackUsed?: number
  fallbackTotal?: number
}) {
  const [reading, setReading] = useState<MetricReading | null>(null)
  const hasPoints = points !== undefined && points.length > 0
  const curve =
    points === undefined ? (
      <div className="w-full">
        <Skeleton className="h-7 w-full" />
      </div>
    ) : hasPoints ? (
      <div className="w-full">
        <MetricChart points={points} format={format} colour={colour} height={28} onReading={setReading} />
      </div>
    ) : fallbackTotal ? (
      <div className="flex w-full items-center">
        <UsageBar used={fallbackUsed ?? 0} total={fallbackTotal} />
      </div>
    ) : null

  return (
    <OverviewStatCard
      label={reading ? t("steward.service-page.reading", { metric: label, at: new Date(reading.at) }) : label}
      value={reading ? format(reading.value) : value}
      detail={detail}
      curve={curve}
    />
  )
}

/**
 * Uniform stat card shape: label, Inter tabular figure at one shared height/baseline, single-line detail,
 * and an optional 28 px curve/bar slot so every card on the grid aligns identically.
 */
function OverviewStatCard({
  label,
  value,
  detail,
  tone,
  curve,
  interactive = false,
}: {
  label: string
  value?: ReactNode
  detail?: ReactNode
  tone?: "ok" | "warn" | "down"
  curve: ReactNode
  interactive?: boolean
}) {
  return (
    <div
      data-stat-card=""
      className={cn(
        "flex h-full min-w-0 flex-col rounded-lg border border-border bg-card p-3",
        interactive && "transition-colors group-hover:border-input",
      )}
    >
      <span className="h-4 truncate font-heading text-caption leading-4 font-medium text-muted-foreground">
        {label}
      </span>
      <span
        data-stat-figure=""
        className={cn(
          "mt-1 h-8 truncate text-figure leading-8 font-semibold tnum",
          tone === "ok" && "text-success",
          tone === "warn" && "text-warning",
          tone === "down" && "text-destructive",
        )}
      >
        {value === undefined ? <SkeletonText width="short" className="h-6" /> : value}
      </span>
      <span className="mt-0.5 h-4 truncate text-caption leading-4 text-muted-foreground">{detail ?? "\u00A0"}</span>
      {curve ? <div className="mt-2 flex h-7 w-full items-end">{curve}</div> : null}
    </div>
  )
}

function serviceHref(name: string): string {
  return name === "proxy" ? "/network" : `/services/${name}`
}

function isInteractiveTarget(target: EventTarget | null): boolean {
  return target instanceof Element && Boolean(target.closest("a, button, [role='button']"))
}

function handleRowAuxClick(event: MouseEvent<HTMLTableRowElement>, name: string) {
  if (event.button !== 1 || isInteractiveTarget(event.target)) return
  window.open(serviceHref(name), "_blank", "noopener")
}

/**
 * Dense clickable table of the network's services: state with drift mark, CPU, memory and uptime.
 * Clicking any row opens its service page (or `/network` for `proxy`), preserving modifier-key behaviour.
 */
function ServicesPanel() {
  const services = useServices()
  const topology = useTopology()
  const navigate = useNavigate()

  const topologyNames = new Set((topology.data?.services ?? []).map((box) => box.name))
  const rows: Service[] = (services.data?.services ?? [])
    .filter((row) => topologyNames.size === 0 || topologyNames.has(row.service))
    .toSorted((one, other) => servicePlace(one.service) - servicePlace(other.service))
  const outdated = rows.filter((row) => row.drift === "OUTDATED")

  const handleRowClick = (event: MouseEvent<HTMLTableRowElement>, name: string) => {
    if (event.defaultPrevented || event.button !== 0 || isInteractiveTarget(event.target)) return
    if (window.getSelection()?.toString()) return
    if (event.metaKey || event.ctrlKey || event.shiftKey) {
      window.open(serviceHref(name), "_blank", "noopener")
      return
    }
    if (event.altKey) return
    if (name === "proxy") void navigate({ to: "/network" })
    else void navigate({ to: "/services/$name", params: { name } })
  }

  return (
    <Panel
      title={t("steward.overview.services")}
      action={
        outdated.length > 0 ? (
          <Link
            to="/updates"
            data-outdated-link=""
            className="rounded-full focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
          >
            <StatusBadge tone="warn">{t("steward.overview.outdated-count", { count: outdated.length })}</StatusBadge>
          </Link>
        ) : undefined
      }
    >
      <QueryState
        query={services}
        rows={6}
        isEmpty={() => rows.length === 0}
        empty={{ title: t("steward.network.no-service") }}
      >
        {() => (
          <div className="overflow-x-auto">
            <Table>
              <TableHeader>
                <TableRow className="h-row">
                  <TableHead className="px-2.5 text-caption">{t("steward.system.service")}</TableHead>
                  <TableHead className="px-2.5 text-caption">{t("steward.operations.state")}</TableHead>
                  <TableHead className="hidden px-2.5 text-right text-caption md:table-cell">
                    {t("steward.service-page.cpu")}
                  </TableHead>
                  <TableHead className="hidden px-2.5 text-right text-caption sm:table-cell">
                    {t("steward.service-page.ram")}
                  </TableHead>
                  <TableHead className="hidden px-2.5 text-right text-caption md:table-cell">
                    {t("steward.overview.uptime")}
                  </TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((row) => (
                  <TableRow
                    key={row.service}
                    data-service-row={row.service}
                    className="h-row cursor-pointer"
                    onClick={(event) => handleRowClick(event, row.service)}
                    onAuxClick={(event) => handleRowAuxClick(event, row.service)}
                  >
                    <TableCell className="px-2.5 py-0">
                      <div className="flex items-center gap-2">
                        {row.service === "proxy" ? (
                          <Link
                            to="/network"
                            onClick={(event) => event.stopPropagation()}
                            className="inline-flex min-w-0 items-center rounded-sm text-label font-medium text-foreground outline-none hover:text-primary-text focus-visible:ring-2 focus-visible:ring-ring"
                          >
                            <ServiceName service={row.service} />
                          </Link>
                        ) : (
                          <Link
                            to="/services/$name"
                            params={{ name: row.service }}
                            onClick={(event) => event.stopPropagation()}
                            className="inline-flex min-w-0 items-center rounded-sm text-label font-medium text-foreground outline-none hover:text-primary-text focus-visible:ring-2 focus-visible:ring-ring"
                          >
                            <ServiceName service={row.service} />
                          </Link>
                        )}
                        {row.players !== undefined ? (
                          <span className="inline-flex shrink-0 items-center gap-1 text-caption text-muted-foreground tnum">
                            <TERM_ICON.people className="size-3" aria-hidden />
                            <span className="sr-only">{t("steward.network.players")}</span>
                            <span>{count(row.players)}</span>
                          </span>
                        ) : null}
                      </div>
                    </TableCell>
                    <TableCell className="px-2.5 py-0">
                      <span className="inline-flex items-center gap-1.5">
                        <ServiceState service={row} />
                        <DriftMark drift={row.drift} image={row.image} localBuild={row.localBuild} />
                      </span>
                    </TableCell>
                    <TableCell className="hidden px-2.5 py-0 text-right text-label text-muted-foreground tnum md:table-cell">
                      {row.state === "running" ? percent(row.cpuPercent) : NO_VALUE}
                    </TableCell>
                    <TableCell className="hidden px-2.5 py-0 text-right text-label text-muted-foreground tnum sm:table-cell">
                      {row.state === "running" ? bytes(row.memoryBytes) : NO_VALUE}
                    </TableCell>
                    <TableCell className="hidden px-2.5 py-0 text-right text-caption text-muted-foreground tnum md:table-cell">
                      {row.state === "running" && row.startedAt ? since(row.startedAt) : NO_VALUE}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </QueryState>
    </Panel>
  )
}

function cores(cpus: number | undefined): string {
  return cpus === undefined ? NO_VALUE : t("steward.overview.cores", { count: cpus })
}

function memoryShare(host: { memoryTotalBytes?: number; memoryAvailableBytes?: number }) {
  if (!host.memoryTotalBytes) return NO_VALUE
  return share(host.memoryTotalBytes - (host.memoryAvailableBytes ?? 0), host.memoryTotalBytes)
}

function share(used: number, total: number | undefined): string {
  return total ? percent((used / total) * 100, 0) : bytes(used)
}

function compactActionDetail(item: JournalItem): string | null {
  if (item.entry && Object.keys(item.entry.line.args ?? {}).length > 0) {
    return message(item.entry.line)
  }
  if (item.run && item.run.services.length > 0) {
    return item.run.services.map(serviceTitle).join(", ")
  }
  if (item.run && item.run.why[0]) {
    return message(item.run.why[0])
  }
  return null
}

/** Shows up to five compact non-alert journal items, with Open journal in the panel header. */
function ActionsPanel() {
  const journal = useJournal("", 20)
  const now = useNow()
  const items = (journal.data?.pages.flatMap((page) => page.items) ?? [])
    .filter((item) => !item.alert)
    .slice(0, MAX_OVERVIEW_ACTIONS)

  return (
    <Panel
      title={t("steward.overview.latest-actions")}
      action={
        <Link
          to="/journal"
          className="text-caption font-medium text-primary-text underline-offset-4 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
        >
          {t("steward.overview.whole-journal")}
        </Link>
      }
    >
      <QueryState
        query={journal}
        rows={5}
        isEmpty={() => items.length === 0}
        empty={{ title: t("steward.overview.nothing-recorded") }}
      >
        {() => (
          <ul className="flex flex-col divide-y divide-border/60">
            {items.map((item) => {
              const icons = { Icon: actionIcon(item.run ? item.run.kind : (item.entry?.action ?? "")) }
              const title = item.run
                ? runKind(item.run.kind)
                : item.entry
                  ? t("journal.action", { action: choice(item.entry.action) })
                  : ""
              const detail = compactActionDetail(item)
              return (
                <li key={item.key} data-overview-action="" className="flex min-w-0 flex-col gap-0.5 py-2 first:pt-0">
                  <div className="flex items-center justify-between gap-2">
                    <div className="flex min-w-0 items-center gap-1.5">
                      <icons.Icon aria-hidden className="size-3.5 shrink-0 text-muted-foreground" />
                      {item.run ? (
                        <Link
                          {...runPath(item.run)}
                          className="min-w-0 truncate text-label font-medium text-foreground underline-offset-4 hover:text-primary-text hover:underline"
                        >
                          {title}
                        </Link>
                      ) : (
                        <span className="min-w-0 truncate text-label font-medium text-foreground">{title}</span>
                      )}
                      {item.run ? <RunStatus status={item.run.status} /> : null}
                    </div>
                    <span className="shrink-0 text-caption whitespace-nowrap text-muted-foreground tnum">
                      <When at={item.occurred} now={now} />
                    </span>
                  </div>
                  <div className="flex min-w-0 items-center gap-2 pl-5 text-caption text-muted-foreground">
                    {detail ? <span className="min-w-0 truncate">{detail}</span> : null}
                    <Actor
                      kind={item.actor.kind}
                      id={item.actor.person ?? ""}
                      className="shrink-0 text-caption text-muted-foreground"
                    />
                  </div>
                </li>
              )
            })}
          </ul>
        )}
      </QueryState>
    </Panel>
  )
}
