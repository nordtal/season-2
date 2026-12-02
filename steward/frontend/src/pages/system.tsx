import { useMemo } from "react"
import { Link, useNavigate, useSearch } from "@tanstack/react-router"

import { DataTable, type Column } from "@/components/steward/data-table"
import { FilterBar, FilterOption, SearchField } from "@/components/steward/filter-bar"
import { PageHead } from "@/components/steward/page-head"
import { Empty, QueryState, SkeletonText } from "@/components/steward/query-state"
import { serviceGlyph } from "@/components/steward/service-name"
import { DIALOGUE_FILE, ServiceSettings } from "@/components/steward/settings"
import { SystemEnvironmentCard } from "@/components/steward/system-environment-card"
import { AlertCue, AlertsUnavailableBadge, DriftMark, Hint, ServiceState } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Badge } from "@/components/ui/badge"
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs"
import { alertsForService, alertsUnavailableCause, currentAlerts, partitionServiceAlerts } from "@/lib/alerts"
import type { Alert, ConfigLocation, Service } from "@/lib/api"
import { bytes, percent, NO_VALUE } from "@/lib/format"
import { useAlerts, useConfigs, useServices } from "@/lib/queries"
import { isInfrastructureService, servicePlace } from "@/lib/services"
import { settingHome } from "@/lib/setting-home"
import { topicOfGroup } from "@/lib/settings-registry"
import { breadcrumb, effectiveChangedCount, rankValue, searchAcross, searchValue } from "@/lib/settings-search"
import { since, t } from "@/lib/texts"
import { fileTitle, serviceTitle } from "@/lib/words"

export type SystemSearch = {
  tab?: "settings" | "index"
  file?: string
  /** The control of an open settings topic that a link leads to. */
  field?: string
  /** What the index of all settings is filtered by. */
  q?: string
  /** Whether the index lists only groups with a changed value. */
  changed?: true
}

export function systemSearch(search: Record<string, unknown>): SystemSearch {
  const answer: SystemSearch = {}
  if (search.tab === "settings" || search.tab === "index") answer.tab = search.tab
  if (typeof search.file === "string" && search.file !== "") answer.file = search.file
  if (typeof search.field === "string" && search.field !== "") answer.field = search.field
  if (typeof search.q === "string" && search.q !== "") answer.q = search.q
  if (search.changed === true) answer.changed = true
  return answer
}

type SystemTab = "services" | "settings" | "index"

export { settingHome }

function SettingHomeLink({ location }: { location: ConfigLocation }) {
  const home = settingHome(location)
  const cls =
    "truncate rounded-sm font-medium text-foreground outline-none hover:text-primary-text focus-visible:ring-2 focus-visible:ring-ring"
  if (home.to === "/npcs") {
    return (
      <Link to="/npcs" className={cls}>
        {groupTitle(location)}
      </Link>
    )
  }
  if (home.to === "/network") {
    return (
      <Link to="/network" search={home.search} className={cls}>
        {groupTitle(location)}
      </Link>
    )
  }
  if (home.to === "/system") {
    return (
      <Link to="/system" search={home.search} className={cls}>
        {groupTitle(location)}
      </Link>
    )
  }
  return (
    <Link to="/services/$name" params={home.params} search={home.search} className={cls}>
      {groupTitle(location)}
    </Link>
  )
}

function serviceColumns(alerts: readonly Alert[] | undefined): Column<Service>[] {
  return [
    {
      head: t("steward.system.service"),
      grow: true,
      phone: { line: 1, side: "start" },
      waiting: <SkeletonText width="medium" />,
      render: (row) => {
        const Icon = serviceGlyph(row.service)
        return (
          <Link
            to="/services/$name"
            params={{ name: row.service }}
            className="inline-flex items-center gap-2 rounded-sm font-medium text-foreground outline-none hover:text-primary-text focus-visible:ring-2 focus-visible:ring-ring"
          >
            <Icon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
            <span className="truncate">{serviceTitle(row.service)}</span>
          </Link>
        )
      },
    },
    {
      head: t("steward.operations.state"),
      phone: { line: 1, side: "end" },
      render: (row) => {
        const rowAlerts = alertsForService(row.service, alerts)
        const { stateAlerts, extraAlerts } = partitionServiceAlerts(row, rowAlerts)
        return (
          <span className="inline-flex items-center gap-2 whitespace-nowrap">
            <ServiceState service={row} alerts={stateAlerts} />
            <DriftMark drift={row.drift} image={row.image} localBuild={row.localBuild} />
            {extraAlerts.length > 0 ? <AlertCue alerts={extraAlerts} /> : null}
          </span>
        )
      },
    },
    {
      head: t("steward.service-page.cpu"),
      end: true,
      phone: { line: 2, side: "start", labelled: true },
      className: "tnum",
      render: (row) => (row.state === "running" ? percent(row.cpuPercent) : NO_VALUE),
    },
    {
      head: t("steward.service-page.ram"),
      end: true,
      phone: { line: 2, side: "end", labelled: true },
      className: "tnum",
      render: (row) => (row.state === "running" ? bytes(row.memoryBytes) : NO_VALUE),
    },
    {
      head: t("steward.overview.uptime"),
      end: true,
      phone: { line: 3, side: "start", labelled: true },
      className: "text-muted-foreground tnum",
      render: (row) => (row.startedAt ? since(row.startedAt) : NO_VALUE),
    },
  ]
}

/** A group's name without its service, which the index shows in a column of its own. */
function groupTitle(location: ConfigLocation): string {
  return fileTitle(location.name)
}

/** How many values an admin changed in a group, excluding environment-pinned paths. */
export function changedCount(location: ConfigLocation): number {
  return effectiveChangedCount(location)
}

/** The page and topic that open a group, as the index names them. */
function homeTitle(location: ConfigLocation): string {
  const topic = location.path === DIALOGUE_FILE ? undefined : topicOfGroup(location.path)
  return breadcrumb([settingHome(location).label, topic ? t(topic.title) : undefined])
}

/**
 * Returns the groups of the index that `query` and `changedOnly` leave. A group is found by its name, service and home,
 * and by any setting it holds as the command palette finds one.
 */
export function indexRows(locations: readonly ConfigLocation[], query: string, changedOnly: boolean): ConfigLocation[] {
  return locations.filter((location) => {
    if (changedOnly && changedCount(location) === 0) return false
    if (!query.trim()) return true
    const value = searchValue(
      groupTitle(location),
      serviceTitle(location.service || "steward"),
      homeTitle(location),
      location.path,
    )
    return rankValue(value, query) > 0 || searchAcross([location], query).length > 0
  })
}

const INDEX_COLUMNS: Column<ConfigLocation>[] = [
  {
    head: t("steward.system.group"),
    grow: true,
    phone: { line: 1, side: "start" },
    waiting: <SkeletonText width="long" />,
    render: (row) => (
      <span className="inline-flex min-w-0 items-center gap-2">
        <SettingHomeLink location={row} />
        {row.environment.length > 0 ? (
          <Hint tip={t("steward.settings.env-pinned-count", { count: row.environment.length })}>
            <Badge variant="outline" className="shrink-0 font-normal text-muted-foreground">
              {t("steward.settings.env-short")}
            </Badge>
          </Hint>
        ) : null}
      </span>
    ),
  },
  {
    head: t("steward.system.service"),
    phone: { line: 2, side: "start", labelled: true },
    className: "text-muted-foreground",
    render: (row) => serviceTitle(row.service || "steward"),
  },
  {
    head: t("steward.system.home"),
    phone: { line: 1, side: "end" },
    className: "text-muted-foreground",
    render: (row) => homeTitle(row),
  },
  {
    head: t("steward.system.changed"),
    end: true,
    phone: { line: 2, side: "end", labelled: true },
    className: "text-muted-foreground tnum",
    render: (row) => changedCount(row) || NO_VALUE,
  },
]

/** Infrastructure and non-primary services, Steward's own settings, and the index of all setting groups. */
export function SystemPage() {
  const search = useSearch({ from: "/system" })
  const navigate = useNavigate({ from: "/system" })
  const services = useServices()
  const alerts = useAlerts()
  const alertsUnavailable = alertsUnavailableCause(alerts)
  const configs = useConfigs()
  const tab: SystemTab = search.tab ?? "services"
  const filteredIndex = useMemo(
    () => (configs.data ? indexRows(configs.data, search.q ?? "", search.changed === true) : undefined),
    [configs.data, search.q, search.changed],
  )
  const changedGroups = useMemo(() => configs.data?.filter((row) => changedCount(row) > 0).length ?? 0, [configs.data])

  const allInfra = services.data
    ? services.data.services
        .filter((row) => isInfrastructureService(row))
        .toSorted((one, other) => servicePlace(one.service) - servicePlace(other.service))
    : undefined

  const openSetting = (row: ConfigLocation) => {
    const home = settingHome(row)
    if (home.to === "/npcs") void navigate({ to: "/npcs" })
    else if (home.to === "/network") void navigate({ to: "/network", search: home.search })
    else if (home.to === "/system") void navigate({ to: "/system", search: home.search })
    else void navigate({ to: "/services/$name", params: home.params, search: home.search })
  }

  return (
    <Tabs
      value={tab}
      onValueChange={(next) =>
        void navigate({
          search: (previous) =>
            next === "services"
              ? {}
              : next === "settings"
                ? { tab: "settings", file: previous.file }
                : { tab: "index", q: previous.q, changed: previous.changed },
          replace: true,
        })
      }
      className="flex flex-col gap-2"
    >
      <PageHead
        title={t("steward.shell.page", { page: "system" })}
        state={alertsUnavailable ? <AlertsUnavailableBadge cause={alertsUnavailable} /> : undefined}
        tabs={
          <TabsList variant="line" className="max-sm:flex-wrap max-sm:justify-start max-sm:data-[variant=line]:h-auto">
            <TabsTrigger value="services" className="px-2 max-sm:h-8 max-sm:flex-none sm:px-3 [&_svg]:max-sm:hidden">
              <TERM_ICON.service aria-hidden />
              {t("steward.system.services")}
            </TabsTrigger>
            <TabsTrigger value="settings" className="px-2 max-sm:h-8 max-sm:flex-none sm:px-3 [&_svg]:max-sm:hidden">
              <TERM_ICON.settings aria-hidden />
              {t("steward.system.settings")}
            </TabsTrigger>
            <TabsTrigger value="index" className="px-2 max-sm:h-8 max-sm:flex-none sm:px-3 [&_svg]:max-sm:hidden">
              <TERM_ICON.journal aria-hidden />
              {t("steward.system.settings-index")}
            </TabsTrigger>
          </TabsList>
        }
      />

      <TabsContent value="services" className="flex flex-col gap-4">
        <QueryState query={services}>
          {() => (
            <DataTable
              columns={serviceColumns(currentAlerts(alerts))}
              rows={allInfra}
              rowKey={(row) => row.service}
              waiting={5}
              onRowClick={(row) => void navigate({ to: "/services/$name", params: { name: row.service } })}
            />
          )}
        </QueryState>
        <SystemEnvironmentCard />
      </TabsContent>

      <TabsContent value="settings">
        <ServiceSettings
          service="steward"
          also="steward-agent"
          file={search.file}
          field={search.field}
          onFile={(file, replace) =>
            void navigate({ search: file ? { tab: "settings", file } : { tab: "settings" }, replace })
          }
        />
      </TabsContent>

      <TabsContent value="index" className="flex flex-col gap-3">
        <QueryState query={configs} isEmpty={(items) => items.length === 0} empty={{ title: t("steward.system.none") }}>
          {() => (
            <>
              <FilterBar>
                <SearchField
                  value={search.q ?? ""}
                  onValueChange={(q) =>
                    void navigate({ search: (previous) => ({ ...previous, q: q || undefined }), replace: true })
                  }
                  label={t("steward.system.search")}
                />
                <FilterOption
                  icon={TERM_ICON.settings}
                  pressed={search.changed === true}
                  onPressedChange={(pressed) =>
                    void navigate({
                      search: (previous) => ({ ...previous, changed: pressed ? true : undefined }),
                      replace: true,
                    })
                  }
                >
                  {t("steward.system.changed-only")} <span className="text-muted-foreground tnum">{changedGroups}</span>
                </FilterOption>
              </FilterBar>
              {filteredIndex?.length === 0 ? (
                <Empty title={t("steward.settings.no-match")} />
              ) : (
                <DataTable
                  columns={INDEX_COLUMNS}
                  rows={filteredIndex}
                  rowKey={(row) => row.path}
                  waiting={8}
                  onRowClick={openSetting}
                />
              )}
            </>
          )}
        </QueryState>
      </TabsContent>
    </Tabs>
  )
}
