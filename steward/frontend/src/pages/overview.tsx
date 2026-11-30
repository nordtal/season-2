import type { ReactNode } from "react"
import { Link, useNavigate } from "@tanstack/react-router"
import { cn } from "@/lib/utils"

import { latestBackup } from "@/lib/backup-name"
import { bytes, count, percent, relative, NO_VALUE } from "@/lib/format"
import type { Alert, AlertLevel, MetricPoint, Service } from "@/lib/api"
import { useAlerts, useAvatarBaseUrl, useBackups, useHost, useMetrics, useServices, useTopology } from "@/lib/queries"
import { servicePlace } from "@/lib/services"
import { choice, message, since, t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"
import { MinecraftHead } from "@/components/steward/identity"
import { NetworkPanel } from "@/components/steward/network/view"
import { DriftMark } from "@/components/steward/network/node"
import { imageTag } from "@/components/steward/network/topology"
import { useOnline, type Online } from "@/components/steward/online"
import { MetricChart } from "@/components/steward/metric-chart"
import { UsageBar } from "@/components/steward/stat"
import { QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { PageHead } from "@/components/steward/page-head"
import { Panel } from "@/components/steward/panel"
import { ServiceName } from "@/components/steward/service-name"
import { ServiceState, StatusBadge, Tip } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table"
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip"
import { JournalStream } from "@/pages/journal"

/**
 * The landing page: network state and online players in the head, deduplicated alerts that need attention,
 * six uniform stat cards on one baseline, a dense clickable services table beside latest actions on the same
 * six-column grid, and a compact network diagram band below.
 */
export function OverviewPage() {
  const online = useOnline()
  const alerts = useAlerts()

  return (
    <div className="flex flex-col gap-4">
      <PageHead
        title={t("steward.shell.page", { page: "overview" })}
        state={<NetworkStateBadge alerts={alerts} />}
        actions={<OnlineSummary online={online} />}
      />

      <NeedsAttention alerts={alerts} />

      <MetricRow />

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-6">
        <div className="min-w-0 lg:col-span-4">
          <ServicesPanel />
        </div>
        <div className="min-w-0 lg:col-span-2">
          <ActionsPanel />
        </div>
      </div>

      <NetworkPanel />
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

function alertActionLabel(alert: Alert): string {
  if (alert.type === "service" && alert.subject) {
    return t("steward.overview.open-service", { service: serviceTitle(alert.subject) })
  }
  return t("steward.overview.alert-action", { type: choice(alert.type) })
}

function alertActionTarget(alert: Alert): string {
  if (alert.path && alert.path !== "/") return alert.path
  switch (alert.type) {
    case "service":
      return alert.subject === "proxy" ? "/network" : alert.subject ? `/services/${alert.subject}` : "/system"
    case "backup":
      return "/backups"
    case "drift":
      return "/updates"
    case "disk":
    case "memory":
      return "/system"
    case "pack":
      return "/network"
    case "payment":
      return "/payments"
    case "bot":
      return "/services/discord-bot"
    default:
      return "/journal"
  }
}

/** Open alerts that need attention, deduplicated, each once with its direct action. */
function NeedsAttention({ alerts }: { alerts: ReturnType<typeof useAlerts> }) {
  const open = deduplicateAlerts(alerts.data?.alerts ?? [])
  const unreadable = alerts.data?.unreadable
  const failed = Boolean(alerts.error)

  if (open.length === 0 && !unreadable && !failed) return null

  return (
    <section aria-label={t("steward.overview.needs-attention")} className="flex flex-col gap-2">
      <h2 className="text-caption font-medium font-heading text-muted-foreground">
        {t("steward.overview.needs-attention")}
      </h2>
      <ul className="flex flex-col gap-1.5">
        {failed || unreadable ? (
          <li
            className={cn(
              "flex flex-wrap items-center justify-between gap-2 rounded-md border border-border border-l-2 bg-card px-3 py-2",
              ALERT_EDGE.warn,
            )}
          >
            <div className="flex min-w-0 items-center gap-2">
              <StatusBadge tone="warn">{t("alert.level", { level: "warn" })}</StatusBadge>
              <span className="truncate text-label font-medium text-foreground">
                {unreadable ?? t("steward.overview.unreadable")}
              </span>
            </div>
            <Button asChild variant="outline" size="xs">
              <Link to="/journal">{t("steward.overview.whole-journal")}</Link>
            </Button>
          </li>
        ) : null}
        {open.map((alert) => {
          const target = alertActionTarget(alert)
          const firstDetail = alert.detail[0] ? message(alert.detail[0]) : null
          return (
            <li
              key={`${alert.type}:${alert.subject}:${alert.title.key}`}
              data-attention-alert={alert.level}
              className={cn(
                "flex flex-wrap items-center justify-between gap-2 rounded-md border border-border border-l-2 bg-card px-3 py-2",
                ALERT_EDGE[alert.level],
              )}
            >
              <div className="flex min-w-0 flex-1 items-center gap-2">
                <StatusBadge tone={alert.level}>{t("alert.level", { level: alert.level })}</StatusBadge>
                <span className="truncate text-label font-medium text-foreground">{message(alert.title)}</span>
                {firstDetail ? (
                  <span className="hidden min-w-0 truncate text-caption text-muted-foreground md:inline">
                    {firstDetail}
                  </span>
                ) : null}
              </div>
              <Button asChild variant="outline" size="xs">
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

/**
 * Six uniform stat cards (label, figure, detail, curve) on one aligned six-column grid in Inter tabular figures.
 */
function MetricRow() {
  const host = useHost()
  const cpu = useMetrics("host", "cpu_percent", 360)
  const memory = useMetrics("host", "memory_used_bytes", 360)
  const services = useServices()
  const backups = useBackups()
  const alerts = useAlerts()

  const serviceList = services.data?.services ?? []
  const outdated = serviceList.filter((service) => service.drift === "OUTDATED")
  const newest = latestBackup(backups.data)

  const unreadable = host.data?.unreadable
  const usedMemory = host.data?.memoryTotalBytes
    ? host.data.memoryTotalBytes - (host.data.memoryAvailableBytes ?? 0)
    : undefined

  const openAlerts = deduplicateAlerts(alerts.data?.alerts ?? [])
  const alertsWaiting = alerts.isPending || (alerts.data !== undefined && alerts.data.checkedAt === undefined)
  const alertsFailed = Boolean(alerts.error ?? alerts.data?.unreadable)

  return (
    <div data-overview-stats="" className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-6">
      <MetricStatCard
        label={t("steward.service-page.cpu")}
        value={host.data ? percent(host.data.cpuPercent) : undefined}
        detail={host.data ? (unreadable ?? cores(host.data.cpus)) : WAITING_HINT}
        points={cpu.data?.points}
        format={percent}
        colour="var(--chart-1)"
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
          <div className="flex w-full items-center">
            {!host.data ? (
              <UsageBar />
            ) : host.data.diskTotalBytes ? (
              <UsageBar used={host.data.diskUsedBytes ?? 0} total={host.data.diskTotalBytes} />
            ) : (
              <StatusBar tone="idle" />
            )}
          </div>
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
          curve={
            <div className="flex w-full items-center">
              {!backups.data ? (
                <Skeleton className="h-1.5 w-full rounded-full" />
              ) : (
                <StatusBar tone={newest ? "ok" : "down"} />
              )}
            </div>
          }
        />
      </Link>

      <Link
        to="/updates"
        className="group block min-w-0 rounded-lg focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
      >
        <OverviewStatCard
          interactive
          label={t("steward.overview.behind")}
          value={services.data ? count(outdated.length) : undefined}
          tone={outdated.length > 0 ? "warn" : undefined}
          detail={
            !services.data
              ? WAITING_HINT
              : outdated.length > 0
                ? outdated.map((service) => service.service).join(", ")
                : t("steward.overview.all-current")
          }
          curve={
            <div className="flex w-full items-center">
              {!services.data ? (
                <Skeleton className="h-1.5 w-full rounded-full" />
              ) : (
                <UsageBar used={outdated.length} total={Math.max(serviceList.length, 1)} warnAt={1} dangerAt={101} />
              )}
            </div>
          }
        />
      </Link>

      <Link
        to="/journal"
        className="group block min-w-0 rounded-lg focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
      >
        <IssuesCard alerts={openAlerts} waiting={alertsWaiting} failed={alertsFailed} />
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
}: {
  label: string
  value?: string
  detail: ReactNode
  points?: MetricPoint[]
  format: (value: number) => string
  colour: string
}) {
  return (
    <OverviewStatCard
      label={label}
      value={value}
      detail={detail}
      curve={
        <div className="w-full">
          <MetricChart points={points} format={format} colour={colour} height={28} />
        </div>
      }
    />
  )
}

function IssuesCard({ alerts, waiting, failed }: { alerts: Alert[]; waiting: boolean; failed: boolean }) {
  if (alerts.length === 0) {
    if (waiting && !failed) {
      return (
        <OverviewStatCard
          interactive
          label={t("steward.overview.issues")}
          value={undefined}
          detail={WAITING_HINT}
          curve={
            <div className="flex w-full items-center">
              <Skeleton className="h-1.5 w-full rounded-full" />
            </div>
          }
        />
      )
    }
    if (failed) {
      return (
        <OverviewStatCard
          interactive
          label={t("steward.overview.issues")}
          value={NO_VALUE}
          tone="warn"
          detail={t("steward.overview.unreadable")}
          curve={
            <div className="flex w-full items-center">
              <StatusBar tone="warn" />
            </div>
          }
        />
      )
    }
    return (
      <OverviewStatCard
        interactive
        label={t("steward.overview.issues")}
        value={count(0)}
        detail={t("steward.overview.all-healthy")}
        curve={
          <div className="flex w-full items-center">
            <StatusBar tone="ok" />
          </div>
        }
      />
    )
  }

  const worst = alerts.some((alert) => alert.level === "down") ? "down" : "warn"
  const names = alerts.map((alert) => alert.subject).join(", ")
  const detail = failed ? `${names}, ${t("steward.overview.partly-unreadable")}` : names

  return (
    <OverviewStatCard
      interactive
      label={t("steward.overview.issues")}
      value={count(alerts.length)}
      tone={worst}
      detail={detail}
      curve={
        <div className="flex w-full items-center">
          <StatusBar tone={worst} />
        </div>
      }
    />
  )
}

/**
 * Uniform stat card shape: label, Inter tabular figure at one shared height/baseline, single-line detail,
 * and a 28 px curve/bar slot so every card on the grid aligns identically.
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
      <div className="mt-2 flex h-7 w-full items-end">{curve}</div>
    </div>
  )
}

function StatusBar({ tone }: { tone: "ok" | "warn" | "down" | "idle" }) {
  return (
    <div
      aria-hidden
      className={cn(
        "h-1.5 w-full rounded-full",
        tone === "ok" && "bg-success/50",
        tone === "warn" && "bg-warning/70",
        tone === "down" && "bg-destructive/80",
        tone === "idle" && "bg-secondary",
      )}
    />
  )
}

/**
 * Dense clickable table of the network's services: state, version, CPU, memory and uptime.
 * Clicking any row opens its service page (or `/network` for `proxy`).
 */
function ServicesPanel() {
  const services = useServices()
  const topology = useTopology()
  const navigate = useNavigate()

  const topologyNames = new Set((topology.data?.services ?? []).map((box) => box.name))
  const rows: Service[] = (services.data?.services ?? [])
    .filter((row) => topologyNames.size === 0 || topologyNames.has(row.service))
    .toSorted((one, other) => servicePlace(one.service) - servicePlace(other.service))

  const openService = (name: string) => {
    if (name === "proxy") void navigate({ to: "/network" })
    else void navigate({ to: "/services/$name", params: { name } })
  }

  return (
    <Panel title={t("steward.overview.services")}>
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
                  <TableHead className="hidden px-2.5 text-caption sm:table-cell">
                    {t("steward.overview.version")}
                  </TableHead>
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
                    onClick={() => openService(row.service)}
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
                    <TableCell className="hidden px-2.5 py-0 text-caption text-muted-foreground tnum sm:table-cell">
                      <span className="block max-w-28 truncate">{imageTag(row.image)}</span>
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

/** Shows the newest five items of the journal, aligned on the same six-column grid as the stats. */
function ActionsPanel() {
  return (
    <Panel title={t("steward.overview.latest-actions")}>
      <JournalStream q="" days={false} limit={5} paged={false} empty={t("steward.overview.nothing-recorded")} />
      <Button asChild variant="ghost" size="sm" className="-ml-3 w-fit text-primary-text hover:text-primary-text">
        <Link to="/journal">{t("steward.overview.whole-journal")}</Link>
      </Button>
    </Panel>
  )
}
