import { TERM_ICON } from "@/components/steward/term-icons"
import { useEffect, useState } from "react"
import { cn } from "@/lib/utils"
import { Link, useNavigate, useParams, useSearch } from "@tanstack/react-router"

import { bytes, dateTime, percent, relative, NO_VALUE } from "@/lib/format"
import { alertsForService, alertsUnavailableCause, currentAlerts, partitionServiceAlerts } from "@/lib/alerts"
import { useAlerts, useAvailable, useConfigs, useMetrics, useService } from "@/lib/queries"
import { ServiceConsole } from "@/components/steward/console"
import { NETWORK, NETWORK_PAGE, ServiceSettings } from "@/components/steward/settings"
import { RouterTab } from "@/components/steward/router/router-tab"
import { ServicePlugins } from "@/components/steward/plugins"
import { HungerGamesActions } from "@/components/steward/game-actions"
import { PageHead } from "@/components/steward/page-head"
import { Stat } from "@/components/steward/stat"
import { RecreateButton, useRecreateGate } from "@/components/steward/recreate"
import { ServiceOnlineLine } from "@/components/steward/online"
import { AskButton, CancelButton, ENDINGS, StageBadge, cancellable } from "@/pages/operations"
import { runPath } from "@/lib/run-path"
import {
  AlertCue,
  AlertsUnavailableBadge,
  DriftBadge,
  RunStatus,
  ServiceState,
  StatusBadge,
  restingMode,
  runKind,
  shownDrift,
} from "@/components/steward/status"
import type { Alert, Run } from "@/lib/api"
import { touches, useRunLock } from "@/lib/run-lock"
import { QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { RowActions, type RowAction } from "@/components/steward/row-actions"
import { MetricChart, type MetricReading, RangeSelect, type Range } from "@/components/steward/metric-chart"
import { Button } from "@/components/ui/button"
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs"
import { choice, since, t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"
import { IncidentBanner } from "@/components/steward/incident-banner"

/**
 * What `/services/$name` keeps in its URL. Console is the default and is never written.
 */
export type ServiceSearch = {
  tab?: "router" | "settings" | "plugins" | "announcements"
  file?: string
  /** The control of an open settings topic that a link leads to. */
  field?: string
  /** The announcement open on the Announcements tab. */
  announcement?: number
}

export function serviceSearch(search: Record<string, unknown>): ServiceSearch {
  const answer: ServiceSearch = {}
  if (
    search.tab === "router" ||
    search.tab === "settings" ||
    search.tab === "plugins" ||
    search.tab === "announcements"
  )
    answer.tab = search.tab
  if (typeof search.file === "string" && search.file !== "") answer.file = search.file
  if (typeof search.field === "string" && search.field !== "") answer.field = search.field
  if (typeof search.announcement === "number" && Number.isInteger(search.announcement) && search.announcement > 0) {
    answer.announcement = search.announcement
  } else if (typeof search.announcement === "string" && /^\d+$/.test(search.announcement)) {
    const parsed = Number(search.announcement)
    if (Number.isSafeInteger(parsed) && parsed > 0) answer.announcement = parsed
  }
  return answer
}

/** What `/network` keeps in its URL. Gate (`router`) is the default and is never written. */
export type NetworkSearch = {
  tab?: "console" | "router" | "settings" | "plugins"
  file?: string
  /** The control of an open settings topic that a link leads to. */
  field?: string
}

export function networkSearch(search: Record<string, unknown>): NetworkSearch {
  const answer: NetworkSearch = {}
  if (search.tab === "console" || search.tab === "router" || search.tab === "settings" || search.tab === "plugins")
    answer.tab = search.tab
  if (typeof search.file === "string" && search.file !== "") answer.file = search.file
  if (typeof search.field === "string" && search.field !== "") answer.field = search.field
  return answer
}

type Tab = "console" | "router" | "settings" | "plugins"

function isTab(value: string): value is Tab {
  return value === "console" || value === "router" || value === "settings" || value === "plugins"
}

/** Returns which tabs this service has, or `undefined` until they are known. */
export function useServiceTabs(name: string, gateFirst = false): Tab[] | undefined {
  const service = useService(name)
  const configs = useConfigs()
  if (service.isPending || configs.isPending) return undefined
  /** The proxy's page holds the gate and the network's settings. */
  const router = name === NETWORK_PAGE
  const settings =
    router ||
    configs.isError ||
    service.data?.hasPlugins === true ||
    (configs.data ?? []).some((file) => file.service === name)
  if (gateFirst) {
    return [
      "router",
      "console",
      ...(settings ? (["settings"] as const) : []),
      ...(service.data?.hasPlugins ? (["plugins"] as const) : []),
    ]
  }
  return [
    "console",
    ...(router ? (["router"] as const) : []),
    ...(settings ? (["settings"] as const) : []),
    ...(service.data?.hasPlugins ? (["plugins"] as const) : []),
  ]
}

/** The Network page (`/network`): Gate first, then Console, Settings and Plugins of the proxy. */
export function NetworkPage() {
  const search = useSearch({ from: "/network" })
  const navigate = useNavigate({ from: "/network" })
  return (
    <ServiceView
      name={NETWORK_PAGE}
      heading={t("steward.shell.page", { page: "network" })}
      defaultTab="router"
      gateFirst
      tab={search.tab ?? "router"}
      file={search.file}
      field={search.field}
      onTab={(next, previousFile) =>
        void navigate({
          search:
            next === "router"
              ? {}
              : next === "settings"
                ? { tab: "settings", file: previousFile }
                : { tab: next === "console" ? "console" : "plugins" },
          replace: true,
        })
      }
      onFile={(file, replace) =>
        void navigate({ search: file ? { tab: "settings", file } : { tab: "settings" }, replace })
      }
    />
  )
}

/** One service: a head with its state, actions and underlined tabs, then the active workspace. */
export function ServicePage() {
  const { name } = useParams({ from: "/services/$name" })
  const search = useSearch({ from: "/services/$name" })
  const navigate = useNavigate({ from: "/services/$name" })
  const redirectToAnnouncements = name === "discord-bot" && search.tab === "announcements"

  useEffect(() => {
    if (!redirectToAnnouncements) return
    void navigate({
      to: "/announcements",
      search: search.announcement !== undefined ? { announcement: search.announcement } : {},
      replace: true,
    })
  }, [redirectToAnnouncements, navigate, search.announcement])

  return (
    <ServiceView
      name={name}
      heading={serviceTitle(name)}
      defaultTab="console"
      gateFirst={false}
      tab={search.tab && isTab(search.tab) ? search.tab : "console"}
      file={search.file}
      field={search.field}
      onTab={(next, previousFile) =>
        void navigate({
          search:
            next === "console"
              ? {}
              : next === "settings"
                ? { tab: "settings", file: previousFile }
                : { tab: next === "router" ? "router" : "plugins" },
          replace: true,
        })
      }
      onFile={(file, replace) =>
        void navigate({ search: file ? { tab: "settings", file } : { tab: "settings" }, replace })
      }
    />
  )
}

function ServiceView({
  name,
  heading,
  defaultTab,
  gateFirst,
  tab,
  file,
  field,
  onTab,
  onFile,
}: {
  name: string
  heading: string
  defaultTab: Tab
  gateFirst: boolean
  tab: Tab
  file: string | undefined
  field: string | undefined
  onTab: (next: Tab, previousFile: string | undefined) => void
  onFile: (file: string | undefined, replace?: boolean) => void
}) {
  const service = useService(name)
  const alerts = useAlerts()
  const alertsUnavailable = alertsUnavailableCause(alerts)
  const serviceAlerts = alertsForService(name, currentAlerts(alerts))
  const { stateAlerts, extraAlerts } = partitionServiceAlerts(service.data, serviceAlerts)
  const current = service.data
  const incident =
    current &&
    !resting(current) &&
    !current.hold &&
    (stopped(current.state) ||
      current.health === "unhealthy" ||
      serviceAlerts.some((alert) => alert.type === "service"))
  const tabs = useServiceTabs(name, gateFirst)
  const available = useAvailable(service.data?.hasPlugins === true)
  const pluginUpdate =
    service.data?.hasPlugins === true &&
    !available.isError &&
    available.data?.changes.some(
      (change) => change.service === name && change.status === "OUTDATED" && !change.held,
    ) === true
  const { run } = useRunLock()

  /**
   * A tab that the service lacks goes back to its default tab and replaces the entry, so Back skips it.
   */
  useEffect(() => {
    if (tabs && !tabs.includes(tab)) {
      onTab(defaultTab, undefined)
    }
  }, [tabs, tab, defaultTab, onTab])

  const tabStrip = tabs ? (
    <TabsList variant="line">
      {tabs.map((each) => (
        <TabsTrigger key={each} value={each} className="px-2 sm:px-3 [&_svg]:max-sm:hidden">
          {each === "router" ? (
            <>
              <TERM_ICON.router aria-hidden />
              {gateFirst ? t("steward.shell.gate") : t("steward.router.tab")}
            </>
          ) : each === "console" ? (
            <>
              <TERM_ICON.console aria-hidden />
              {t("steward.service-page.console")}
            </>
          ) : each === "settings" ? (
            <>
              <TERM_ICON.settings aria-hidden />
              {t("steward.service-page.settings")}
            </>
          ) : (
            <>
              <TERM_ICON.plugins aria-hidden />
              {t("steward.service-page.plugins")}
            </>
          )}
        </TabsTrigger>
      ))}
    </TabsList>
  ) : (
    <div className="flex h-8 items-center gap-2">
      <Skeleton className="h-5 w-20" />
      <Skeleton className="h-5 w-20" />
    </div>
  )

  return (
    <Tabs
      value={tab}
      onValueChange={(next) => isTab(next) && onTab(next, file)}
      className={cn("gap-2", tab === "console" && "flex min-h-settings-workspace flex-col")}
    >
      <PageHead
        title={heading}
        state={
          <>
            <StateBadges
              service={service.data}
              alerts={stateAlerts}
              pluginUpdate={pluginUpdate}
              className="items-center"
            />
            {alertsUnavailable ? (
              <AlertsUnavailableBadge cause={alertsUnavailable} />
            ) : extraAlerts.length > 0 ? (
              <AlertCue alerts={extraAlerts} />
            ) : null}
          </>
        }
        actions={
          incident ? undefined : <ServiceActions name={name} service={service.data} pluginUpdate={pluginUpdate} />
        }
        tabs={tabStrip}
      />

      {incident ? <IncidentBanner name={name} alerts={serviceAlerts} /> : null}

      <TabsContent value="router" className="flex flex-col gap-4">
        <ActiveRunLine run={run} name={name} />
        <ServiceOnlineLine name={name} />
        {tabs?.includes("router") ? <RouterTab /> : null}
      </TabsContent>

      <TabsContent value="console" className="flex min-h-0 flex-1 flex-col gap-3">
        <ActiveRunLine run={run} name={name} />
        <ServiceOnlineLine name={name} />
        {/* An unknown service is a 404 from Steward. */}
        <QueryState query={service}>
          {(data) => <ServiceHead service={data} name={name} showState={false} />}
        </QueryState>
        <ServiceConsole
          name={name}
          hasConsole={service.data?.hasConsole ?? false}
          capacity={service.data?.logCapacity}
          offline={offline(run, name, service.data?.state)}
          active={
            service.data?.state !== "exited" && service.data?.state !== "dead" && service.data?.state !== "created"
          }
        />
        {/* Their own area under the console, because the header's actions are about the container. */}
        {name === "hunger-games" ? <HungerGamesActions /> : null}
      </TabsContent>

      <TabsContent value="settings">
        <ServiceSettings
          service={name}
          also={name === NETWORK_PAGE ? NETWORK : undefined}
          file={file}
          field={field}
          onFile={onFile}
        />
      </TabsContent>

      <TabsContent value="plugins" className="flex flex-col gap-6">
        <ServicePlugins
          service={name}
          onOpenFile={(fileId) => onTab("settings", fileId)}
          updateAction={pluginUpdate ? <AskButton kind="UPDATE" services={[name]} size="sm" /> : undefined}
        />
      </TabsContent>
    </Tabs>
  )
}

function stopped(state: string): boolean {
  return state === "exited" || state === "dead" || state === "created"
}

/**
 * Shows Update as the single visible header button (primary only when outdated), and folds Take down and Recreate into
 * the overflow menu on both desktop and phone. When held down, Start is shown in the header.
 */
function ServiceActions({
  name,
  service,
  pluginUpdate,
}: {
  name: string
  service?: NonNullable<ReturnType<typeof useService>["data"]>
  pluginUpdate: boolean
}) {
  const [dialog, setDialog] = useState<"hold" | "recreate" | null>(null)
  const gate = useRecreateGate(name)
  const lock = useRunLock()
  /** Stopped containers can be started even without an administrative hold. */
  const hold = service === undefined ? undefined : service.hold || stopped(service.state) ? "START" : "DOWN"
  const recreatable = name !== "steward-agent"
  const HoldIcon = hold === "START" ? TERM_ICON.start : TERM_ICON.down
  const holdLabel = hold ? t("steward.operations.ask", { kind: choice(hold) }) : ""
  const hasUpdate =
    pluginUpdate || (service !== undefined && shownDrift(service.drift, service.localBuild) === "OUTDATED")

  /** The inactive mode's server only starts while it rests, for admins. */
  if (service && restingMode(service)) {
    return <AskButton kind="START" services={[name]} variant="default" size="sm" />
  }
  /** A one-shot and a standby are started by runs alone. */
  if (service && resting(service)) return null

  if (service === undefined) {
    return (
      <div className="flex items-center gap-2" aria-hidden>
        <Skeleton data-testid="action-skeleton" className="h-7 w-7 sm:w-18" />
        <Skeleton data-testid="action-skeleton" className="size-7" />
      </div>
    )
  }

  return (
    <div className="flex items-center gap-2">
      {hold === "START" ? (
        <AskButton
          kind="START"
          services={[name]}
          label={holdLabel}
          variant="default"
          size="sm"
          open={dialog === "hold"}
          onOpenChange={(open) => setDialog(open ? "hold" : null)}
        />
      ) : null}
      {/* A run for this service alone. With nothing to install it ends at "nothing to do". */}
      <AskButton
        kind="UPDATE"
        services={[name]}
        label={t("steward.operations.ask", { kind: "update" })}
        variant={hasUpdate && hold !== "START" ? "default" : "outline"}
        size="sm"
        labelClassName="max-sm:hidden"
        className="max-sm:size-7 max-sm:px-0"
      />
      {hold === "DOWN" ? (
        <AskButton
          kind="DOWN"
          services={[name]}
          label={holdLabel}
          trigger={false}
          open={dialog === "hold"}
          onOpenChange={(open) => setDialog(open ? "hold" : null)}
        />
      ) : null}
      {recreatable ? (
        <RecreateButton
          service={name}
          trigger={false}
          open={dialog === "recreate"}
          onOpenChange={(open) => setDialog(open ? "recreate" : null)}
        />
      ) : null}
      {hold === "DOWN" || recreatable ? (
        <RowActions
          label={t("steward.service-page.more-actions")}
          triggerVariant="outline"
          size="sm"
          modal={false}
          actions={
            [
              ...(hold === "DOWN"
                ? [
                    {
                      key: "hold",
                      label: holdLabel,
                      icon: <HoldIcon aria-hidden />,
                      disabled: lock.locked,
                      onSelect: () => setDialog("hold"),
                    },
                  ]
                : []),
              ...(recreatable
                ? [
                    {
                      key: "recreate",
                      label: runKind("RECREATE"),
                      icon: <TERM_ICON.recreate aria-hidden />,
                      disabled: gate.unavailable,
                      onSelect: () => setDialog("recreate"),
                    },
                  ]
                : []),
            ] satisfies RowAction[]
          }
        />
      ) : null}
    </div>
  )
}

/** The open run on a page in its scope: its stage, and Cancel while the countdown runs. */
export function ActiveRunLine({ run, name }: { run: Run | null; name: string }) {
  if (!run || !touches(run, name)) return null
  const stage = run.stage && !ENDINGS.has(run.stage) ? run.stage : null
  const elsewhere = run.scope.length > 0 && !(run.scope.length === 1 && run.scope[0] === name)
  return (
    <div role="status" className="flex flex-wrap items-center gap-2 text-sm">
      <Link {...runPath(run)} className="font-medium underline-offset-4 tap-target hover:text-primary hover:underline">
        {runKind(run.kind)} #{run.id}
      </Link>
      {elsewhere ? <span className="text-muted-foreground">{run.scope.join(", ")}</span> : null}
      {stage ? <StageBadge stage={stage} /> : <RunStatus status={run.status} />}
      {cancellable(run) ? <CancelButton run={run} /> : null}
    </div>
  )
}

/** Returns why this service's log may end on purpose. See `ServiceConsole`'s `offline`. */
export function offline(run: Run | null, name: string, state: string | undefined): "going" | "gone" | undefined {
  if (run && run.kind !== "START" && run.status === "RUNNING" && touches(run, name)) {
    return "going"
  }
  return state !== undefined && state !== "running" ? "gone" : undefined
}

/**
 * Returns whether this service is not running on purpose: a one-shot, a standby or the inactive mode's server.
 */
export function resting(service: NonNullable<ReturnType<typeof useService>["data"]>): boolean {
  return ((service.oneShot === true || service.standby === true) && service.state !== "running") || restingMode(service)
}

/** Compact one-line inline metric strip above the console, with expandable charts on demand. */
export function ServiceHead({
  service,
  name,
  showState = true,
}: {
  service?: NonNullable<ReturnType<typeof useService>["data"]>
  name: string
  showState?: boolean
}) {
  const [chartsOpen, setChartsOpen] = useState(false)
  const [minutes, setMinutes] = useState<Range>(360)
  const [cpuReading, setCpuReading] = useState<MetricReading | null>(null)
  const [memoryReading, setMemoryReading] = useState<MetricReading | null>(null)
  const cpu = useMetrics(name, "cpu_percent", minutes, chartsOpen)
  const memory = useMetrics(name, "memory_bytes", minutes, chartsOpen)
  if (service && resting(service)) return <RestingHead service={service} showState={showState} />
  const measuredAge = diskAge(service?.diskMeasuredAt)
  const bothEmpty =
    cpu.data !== undefined &&
    memory.data !== undefined &&
    cpu.data.points.length === 0 &&
    memory.data.points.length === 0
  return (
    <section data-service-metrics="" className="flex flex-col gap-2">
      <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-1.5">
        <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-label tnum">
          {showState ? <StateBadges service={service} className="items-center" /> : null}
          <span className="font-medium text-foreground">
            {service ? service.startedAt ? since(service.startedAt) : NO_VALUE : <SkeletonText width="short" />}
          </span>
          <span className="inline-flex items-baseline gap-1.5">
            <span className="text-caption text-muted-foreground">{t("steward.service-page.cpu")}</span>
            <span className="font-medium text-foreground">
              {service ? percent(service.cpuPercent) : <SkeletonText width="short" />}
            </span>
          </span>
          <span className="inline-flex items-baseline gap-1.5">
            <span className="text-caption text-muted-foreground">{t("steward.service-page.ram")}</span>
            <span className="font-medium text-foreground">
              {service ? bytes(service.memoryBytes) : <SkeletonText width="short" />}
            </span>
          </span>
          {service?.diskBytes === undefined ? null : (
            <span className="inline-flex items-baseline gap-1.5">
              <span className="text-caption text-muted-foreground">{t("steward.service-page.disk")}</span>
              <span className="font-medium text-foreground">{bytes(service.diskBytes)}</span>
              {measuredAge ? <span className="text-caption text-muted-foreground">{measuredAge}</span> : null}
            </span>
          )}
        </div>
        <div className="flex items-center gap-2">
          {chartsOpen ? <RangeSelect minutes={minutes} onChange={setMinutes} /> : null}
          <Button
            type="button"
            variant="ghost"
            size="xs"
            aria-expanded={chartsOpen}
            onClick={() => setChartsOpen((open) => !open)}
          >
            {chartsOpen ? t("steward.service-page.hide-charts") : t("steward.service-page.charts")}
          </Button>
        </div>
      </div>
      {chartsOpen ? (
        bothEmpty ? (
          <div className="rounded-lg border border-border bg-card px-3 py-2 text-xs text-muted-foreground">
            {t("steward.service-page.no-readings")}
          </div>
        ) : (
          <div className="grid grid-cols-1 gap-4 rounded-lg border border-border bg-card p-3 sm:grid-cols-2">
            <div className="flex min-w-0 flex-col gap-1">
              <div className="flex items-baseline justify-between gap-2 text-caption text-muted-foreground tnum">
                <span>
                  {cpuReading
                    ? t("steward.service-page.reading", {
                        metric: t("steward.service-page.cpu"),
                        at: new Date(cpuReading.at),
                      })
                    : t("steward.service-page.cpu")}
                </span>
                {cpuReading ? <span className="font-medium text-foreground">{percent(cpuReading.value)}</span> : null}
              </div>
              <MetricChart
                points={cpu.data?.points}
                format={percent}
                colour="var(--chart-1)"
                empty={t("steward.service-page.no-readings")}
                onReading={setCpuReading}
              />
            </div>
            <div className="flex min-w-0 flex-col gap-1">
              <div className="flex items-baseline justify-between gap-2 text-caption text-muted-foreground tnum">
                <span>
                  {memoryReading
                    ? t("steward.service-page.reading", {
                        metric: t("steward.service-page.ram"),
                        at: new Date(memoryReading.at),
                      })
                    : t("steward.service-page.ram")}
                </span>
                {memoryReading ? (
                  <span className="font-medium text-foreground">{bytes(memoryReading.value)}</span>
                ) : null}
              </div>
              <MetricChart
                points={memory.data?.points}
                format={bytes}
                colour="var(--chart-2)"
                empty={t("steward.service-page.no-readings")}
                onReading={setMemoryReading}
              />
            </div>
          </div>
        )
      ) : null}
    </section>
  )
}

/** The state badges, on the line where the curves start. The hold is part of the state badge, as in the sidebar. */
function StateBadges({
  service,
  alerts,
  pluginUpdate = false,
  className = "items-start lg:min-h-10",
}: {
  service?: NonNullable<ReturnType<typeof useService>["data"]>
  alerts?: readonly Alert[]
  pluginUpdate?: boolean
  className?: string
}) {
  return (
    <div className={cn("flex flex-wrap gap-2", className)}>
      {service ? <ServiceState service={service} alerts={alerts} /> : <Skeleton className="h-5 w-20 rounded-full" />}
      {service && (!pluginUpdate || shownDrift(service.drift, service.localBuild) !== "UP_TO_DATE") ? (
        <DriftBadge drift={service.drift} image={service.image} localBuild={service.localBuild} />
      ) : null}
      {pluginUpdate ? <StatusBadge tone="warn">{t("steward.service-page.plugin-update-available")}</StatusBadge> : null}
    </div>
  )
}

/** The head of a one-shot or a standby: its state and, for a one-shot, when its last run ended and how. */
function RestingHead({
  service,
  showState = true,
}: {
  service: NonNullable<ReturnType<typeof useService>["data"]>
  showState?: boolean
}) {
  const { lastRun } = service
  if (!showState && !lastRun) return null
  return (
    <section className="flex flex-col gap-y-3 sm:flex-row sm:gap-x-10">
      {showState ? (
        <div className="flex shrink-0 flex-col">
          <span className={cn(NAME_LINE, "max-sm:sr-only")}>{t("steward.operations.state")}</span>
          {/* Nothing is drawn under a resting service, so its badges take the value line. */}
          <StateBadges service={service} className="items-center sm:h-8" />
        </div>
      ) : null}
      {lastRun ? (
        <div className="flex min-w-0 flex-col">
          <span className={NAME_LINE}>{t("steward.service-page.last-run")}</span>
          <div className="grid grid-cols-3 gap-x-4 sm:flex sm:gap-x-10">
            <div className="flex min-w-0 flex-col">
              <span className={cn(VALUE_LINE, "font-semibold")}>{relative(lastRun.finishedAt)}</span>
              <span className="text-xs text-muted-foreground">{dateTime(lastRun.finishedAt)}</span>
            </div>
            <Stat label={t("steward.service-page.exit-code")} value={String(lastRun.exitCode)} {...INLINE} />
          </div>
        </div>
      ) : null}
    </section>
  )
}

/** The name line of the head, as tall as the range select that shares it. */
const NAME_LINE = "flex h-6 items-center text-xs font-medium font-heading text-muted-foreground"

/** The value line of the head. Every value on it has one size, so all of them share a baseline. */
const VALUE_LINE = "flex h-8 items-baseline text-title whitespace-nowrap tnum max-sm:text-sm"

/** A `Stat` on the value line, its name before its value. */
const INLINE = {
  className: "h-8 flex-row items-baseline gap-1.5 whitespace-nowrap",
  valueClassName: "max-sm:text-sm",
}

function diskAge(measuredAt: string | undefined, now = Date.now()): string | undefined {
  if (!measuredAt) return undefined
  const at = new Date(measuredAt).getTime()
  return Number.isFinite(at) && now - at > 2 * 60 * 1000 ? relative(measuredAt, now) : undefined
}
