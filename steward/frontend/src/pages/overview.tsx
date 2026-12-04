import { useState, type ReactNode } from "react"
import { listSearch, useListState } from "@/lib/list-state"
import { Link } from "@tanstack/react-router"
import { cn } from "@/lib/utils"

import {
  alertsForBackups,
  alertsForHostMetric,
  alertsUnavailableCause,
  currentAlerts,
  deduplicateAlerts,
} from "@/lib/alerts"
import { bytes, count, percent, relative, NO_VALUE } from "@/lib/format"
import type { Alert, AlertLevel, MetricPoint, Service } from "@/lib/api"
import {
  useAlerts,
  useAvatarBaseUrl,
  useBackupSummary,
  useHost,
  useMetrics,
  useSeasonRouter,
  useServices,
} from "@/lib/queries"
import { isInfrastructureService, isOverviewService, servicePlace } from "@/lib/services"
import { t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"
import { MinecraftHead } from "@/components/steward/identity"
import { MetricChart, type MetricReading } from "@/components/steward/metric-chart"
import { useOnline, type Online } from "@/components/steward/online"
import { PageHead } from "@/components/steward/page-head"
import { Panel } from "@/components/steward/panel"
import { QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { ServiceTable, type ServiceGroup } from "@/components/steward/service-table"
import { UsageBar } from "@/components/steward/stat"
import {
  AlertCue,
  AlertDot,
  AlertsUnavailableBadge,
  AlertTooltipContent,
  Hint,
  StatusBadge,
  Tip,
  shownDrift,
  type Tone,
} from "@/components/steward/status"
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip"
import { SERVICE_ICON, TERM_ICON, type Glyph } from "@/components/steward/term-icons"
import { LIMBO, gateWord, switchState, type GateWord } from "@/components/steward/router/router-state"

/**
 * The landing page: network state, gate badge and online players in the head, four uniform stat cards, and a full-width clickable services table with problem rows marked.
 */
export function OverviewPage() {
  const online = useOnline()
  const alerts = useAlerts()
  const season = useSeasonRouter()
  const openAlerts = currentAlerts(alerts)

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

      <MetricRow alerts={openAlerts} />

      <ServicesPanel alerts={openAlerts} />
    </div>
  )
}

function NetworkStateBadge({ alerts }: { alerts: ReturnType<typeof useAlerts> }) {
  const unavailableCause = alertsUnavailableCause(alerts)
  if (unavailableCause) {
    return <AlertsUnavailableBadge cause={unavailableCause} />
  }
  const waiting = alerts.isPending || (alerts.data !== undefined && alerts.data.checkedAt === undefined)
  if (waiting) {
    return <Skeleton className="h-5 w-16 rounded-full" />
  }
  const level: AlertLevel = alerts.data?.level ?? "ok"
  const openAlerts = deduplicateAlerts(alerts.data?.alerts ?? [])
  if (level === "down") {
    const downAlerts = openAlerts.filter((item) => item.level === "down")
    if (downAlerts.length > 0) {
      const allServices = downAlerts.every((item) => item.type === "service")
      const label = allServices
        ? t("steward.overview.services-down", { count: downAlerts.length })
        : t("steward.overview.outages", { count: downAlerts.length })
      const target =
        downAlerts.length === 1 && downAlerts[0].path && downAlerts[0].path !== "/" ? downAlerts[0].path : "/journal"
      return (
        <Hint tip={<AlertTooltipContent alerts={downAlerts} />}>
          <Link
            to={target}
            data-network-outage=""
            className="inline-flex min-h-control max-w-full items-center rounded-md px-1.5 focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
          >
            <StatusBadge tone="down">{label}</StatusBadge>
          </Link>
        </Hint>
      )
    }
  }
  if (level === "warn" && openAlerts.length > 0) {
    return (
      <StatusBadge tone="warn" tipContent={<AlertTooltipContent alerts={openAlerts} />}>
        {t("steward.overview.network-state", { state: "warn" })}
      </StatusBadge>
    )
  }
  if (level === "ok") {
    return (
      <StatusBadge tone="healthy" tipContent={t("steward.overview.healthy-tip", { at: alerts.data?.checkedAt ?? "" })}>
        {t("steward.overview.network-state", { state: level })}
      </StatusBadge>
    )
  }
  return <StatusBadge tone={level}>{t("steward.overview.network-state", { state: level })}</StatusBadge>
}

const GATE_TONE: Record<GateWord, Tone> = {
  closed: "idle",
  countdown: "idle",
  maintenance: "warn",
  waiting: "warn",
  live: "idle",
}

/**
 * The effective gate as a badge that opens the Gate on Network. Its tooltip says what members meet now, on hover
 * and on keyboard focus, and a touch opens the Gate itself.
 */
function SeasonGateBadge({ season }: { season: ReturnType<typeof useSeasonRouter> }) {
  const router = season.data
  if (!router) return null
  const gate = gateWord(router)
  const label =
    gate === "maintenance"
      ? t("steward.router.maintenance")
      : gate === "live"
        ? t("steward.overview.season-live")
        : t("steward.router.now", { now: gate })
  const Icon = gate === "live" ? null : GATE_ICON[gate]
  return (
    <Hint tip={t("steward.overview.gate-tip", { gate, at: router.launch ?? "" })}>
      <Link
        to="/network"
        data-season-gate={gate}
        className="inline-flex min-h-control max-w-full items-center rounded-md px-1.5 focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
      >
        <StatusBadge tone={gate === "waiting" && switchState(router) === "failed" ? "down" : GATE_TONE[gate]}>
          {Icon ? <Icon aria-hidden /> : null}
          <span className="min-w-0 overflow-hidden text-ellipsis">{label}</span>
        </StatusBadge>
      </Link>
    </Hint>
  )
}

const GATE_ICON: Record<Exclude<GateWord, "live">, Glyph> = {
  closed: TERM_ICON.closed,
  countdown: TERM_ICON.countdown,
  maintenance: TERM_ICON.maintenance,
  waiting: SERVICE_ICON[LIMBO],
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

const WAITING_HINT = <SkeletonText className="w-20 text-caption" />

/** Four uniform stat cards (CPU, Memory, Disk, Latest backup) on one aligned grid in Inter tabular figures. */
function MetricRow({ alerts }: { alerts?: readonly Alert[] }) {
  const host = useHost()
  const cpu = useMetrics("host", "cpu_percent", 360)
  const memory = useMetrics("host", "memory_used_bytes", 360)
  const backupSummary = useBackupSummary()

  const summary = backupSummary.data
  const hasLatest = Boolean(summary?.latestAt)
  const unreadable = host.data?.unreadable
  const hostFailed = Boolean(host.error) && !host.data
  const backupsFailed = Boolean(backupSummary.error) && !summary
  const usedMemory = host.data?.memoryTotalBytes
    ? host.data.memoryTotalBytes - (host.data.memoryAvailableBytes ?? 0)
    : undefined

  const memoryAlerts = alertsForHostMetric(alerts, "memory")
  const diskAlerts = alertsForHostMetric(alerts, "disk")
  const backupAlerts = alertsForBackups(alerts, "all")

  return (
    <div data-overview-stats="" className="grid grid-cols-2 gap-4 xl:grid-cols-4">
      <MetricStatCard
        label={t("steward.service-page.cpu")}
        value={host.data ? percent(host.data.cpuPercent) : hostFailed ? NO_VALUE : undefined}
        detail={
          host.data
            ? (unreadable ?? cores(host.data.cpus))
            : hostFailed
              ? t("steward.overview.host-unavailable")
              : WAITING_HINT
        }
        points={cpu.data?.points}
        metricsFailed={Boolean(cpu.error) || hostFailed}
        format={percent}
        colour="var(--chart-1)"
        fallbackUsed={host.data?.cpuPercent}
        fallbackTotal={host.data ? 100 : undefined}
      />

      <MetricStatCard
        label={t("steward.overview.memory")}
        value={host.data ? memoryShare(host.data) : hostFailed ? NO_VALUE : undefined}
        detail={
          host.data
            ? (unreadable ??
              (host.data.memoryTotalBytes
                ? t("steward.overview.used-of", { used: bytes(usedMemory), total: bytes(host.data.memoryTotalBytes) })
                : NO_VALUE))
            : hostFailed
              ? t("steward.overview.host-unavailable")
              : WAITING_HINT
        }
        alerts={hostFailed ? undefined : memoryAlerts}
        points={memory.data?.points}
        metricsFailed={Boolean(memory.error) || hostFailed}
        format={(used) => share(used, host.data?.memoryTotalBytes)}
        colour="var(--chart-2)"
        fallbackUsed={usedMemory}
        fallbackTotal={host.data?.memoryTotalBytes}
      />

      <OverviewStatCard
        label={t("steward.service-page.disk")}
        value={
          hostFailed
            ? NO_VALUE
            : !host.data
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
            : hostFailed
              ? t("steward.overview.host-unavailable")
              : WAITING_HINT
        }
        alerts={hostFailed ? undefined : diskAlerts}
        curve={
          hostFailed ? null : !host.data ? (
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
        to="/operations"
        search={{ tab: "backups" }}
        className="group block min-w-0 rounded-lg focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
      >
        <OverviewStatCard
          interactive
          label={t("steward.overview.latest-backup")}
          value={
            backupsFailed
              ? NO_VALUE
              : summary?.latestAt
                ? relative(summary.latestAt)
                : summary
                  ? t("steward.overview.none")
                  : undefined
          }
          tone={summary && !hasLatest ? "down" : undefined}
          detail={
            backupsFailed
              ? t("steward.overview.backups-unavailable")
              : summary?.latestAt
                ? t("steward.overview.backup-run", { size: bytes(summary.totalBytes), count: summary.archiveCount })
                : summary
                  ? t("steward.overview.no-finished-backup")
                  : WAITING_HINT
          }
          curve={
            !backupsFailed && (backupAlerts.length > 0 || summary?.latestAt) ? (
              <div className="flex flex-wrap items-center gap-2">
                {summary?.latestAt ? (
                  <span className="text-caption text-muted-foreground">
                    {t("steward.backups.offsite-state", { offsite: summary.offsite })}
                  </span>
                ) : null}
                {backupAlerts.length > 0 ? <AlertCue alerts={backupAlerts} /> : null}
              </div>
            ) : null
          }
        />
      </Link>
    </div>
  )
}

function MetricStatCard({
  label,
  value,
  detail,
  alerts,
  points,
  metricsFailed,
  format,
  colour,
  fallbackUsed,
  fallbackTotal,
}: {
  label: string
  value?: string
  detail: ReactNode
  alerts?: readonly Alert[]
  points?: MetricPoint[]
  metricsFailed: boolean
  format: (value: number) => string
  colour: string
  fallbackUsed?: number
  fallbackTotal?: number
}) {
  const [reading, setReading] = useState<MetricReading | null>(null)
  const hasPoints = points !== undefined && points.length > 0
  const curve =
    points === undefined && !metricsFailed ? (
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
      alerts={alerts}
      curve={curve}
    />
  )
}

/**
 * Uniform stat card shape: label with optional alert dot, Inter tabular figure at one shared height/baseline,
 * single-line detail, and an optional 28 px curve/bar slot so every card on the grid aligns identically.
 */
function OverviewStatCard({
  label,
  value,
  detail,
  tone,
  alerts,
  curve,
  interactive = false,
}: {
  label: string
  value?: ReactNode
  detail?: ReactNode
  tone?: "ok" | "warn" | "down"
  alerts?: readonly Alert[]
  curve: ReactNode
  interactive?: boolean
}) {
  const hasAlerts = Boolean(alerts && alerts.length > 0)
  return (
    <div
      data-stat-card=""
      className={cn(
        "flex h-full min-w-0 flex-col rounded-lg border border-border bg-card p-3",
        interactive && "transition-colors group-hover:border-input",
      )}
    >
      <div className="flex h-4 items-center justify-between gap-2">
        <span className="truncate font-heading text-caption leading-4 font-medium text-muted-foreground">{label}</span>
        {hasAlerts && alerts ? <AlertDot alerts={alerts} tip /> : null}
      </div>
      <span
        data-stat-figure=""
        className={cn(
          "mt-1 h-8 truncate text-figure leading-8 font-semibold tnum",
          tone === "warn" && "text-warning",
          tone === "down" && "text-destructive",
        )}
      >
        {value === undefined ? <SkeletonText width="short" className="h-6" /> : value}
      </span>
      <span className="mt-0.5 min-h-4 text-caption leading-4 text-muted-foreground">{detail ?? "\u00A0"}</span>
      {curve ? <div className="mt-2 flex min-h-7 w-full items-end">{curve}</div> : null}
    </div>
  )
}

const SERVICE_FILTERS = [] as const

export function overviewSearch(raw: Record<string, unknown>) {
  return listSearch(raw, SERVICE_FILTERS)
}

function ServicesPanel({ alerts }: { alerts?: readonly Alert[] }) {
  const services = useServices()
  const list = useListState({ filters: SERVICE_FILTERS })

  const rows: Service[] = (services.data?.services ?? [])
    .filter((row) => isOverviewService(row))
    .toSorted((one, other) => servicePlace(one.service) - servicePlace(other.service))
  const gameAndCommunity = rows.filter((row) => !isInfrastructureService(row))
  const infrastructure = rows.filter((row) => isInfrastructureService(row))
  const groups: ServiceGroup[] = [
    { id: "game-and-community", label: t("steward.overview.game-and-community"), rows: gameAndCommunity },
    { id: "infrastructure", label: t("steward.overview.infrastructure"), rows: infrastructure },
  ].filter((group) => group.rows.length > 0)
  const outdated = rows.filter((row) => shownDrift(row.drift, row.localBuild) === "OUTDATED")

  return (
    <Panel
      title={t("steward.overview.services")}
      action={
        outdated.length > 0 ? (
          <Link
            to="/operations"
            data-outdated-link=""
            className="inline-flex min-h-control max-w-full items-center rounded-md px-1.5 focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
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
        {() => <ServiceTable groups={groups} alerts={alerts} sort={list.sort} onSortChange={list.setSort} />}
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
