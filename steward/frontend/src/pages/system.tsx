import { Link, useNavigate, useSearch } from "@tanstack/react-router"

import { DataTable, type Column } from "@/components/steward/data-table"
import { FilterBar, SearchField } from "@/components/steward/filter-bar"
import { PageHead } from "@/components/steward/page-head"
import { Empty, QueryState, SkeletonText } from "@/components/steward/query-state"
import { serviceGlyph } from "@/components/steward/service-name"
import { DIALOGUE_FILE, NETWORK, NETWORK_PAGE, ServiceSettings } from "@/components/steward/settings"
import { SystemEnvironmentCard } from "@/components/steward/system-environment-card"
import { AlertCue, AlertsUnavailableBadge, DriftBadge, ServiceState } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs"
import { alertsForService, alertsUnavailableCause, currentAlerts, partitionServiceAlerts } from "@/lib/alerts"
import type { Alert, ConfigLocation, Service } from "@/lib/api"
import { bytes, percent, NO_VALUE } from "@/lib/format"
import { useAlerts, useConfigs, useServices } from "@/lib/queries"
import { isInfrastructureService, servicePlace } from "@/lib/services"
import { isGroupId, leafPaths, nodeAt, settingGroup } from "@/lib/setting-groups"
import { topicFile, topicOfGroup } from "@/lib/settings-registry"
import { rankValue, searchValue } from "@/lib/settings-search"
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

type SettingTarget =
  | { label: string; to: "/npcs" }
  | { label: string; to: "/network"; search: { tab: "settings"; file: string } }
  | { label: string; to: "/system"; search: { tab: "settings"; file: string } }
  | { label: string; to: "/services/$name"; params: { name: string }; search: { tab: "settings"; file: string } }

export function settingHome(location: ConfigLocation): SettingTarget {
  if (location.path === DIALOGUE_FILE) {
    return { label: t("steward.shell.page", { page: "npcs" }), to: "/npcs" }
  }
  const service = location.service || "steward"
  const topic = topicOfGroup(location.path)
  const file = topic ? topicFile(topic.id) : location.path
  if (location.path === "network/backup") {
    return {
      label: t("steward.shell.page", { page: "system" }),
      to: "/system",
      search: { tab: "settings", file },
    }
  }
  if (service === NETWORK || service === NETWORK_PAGE) {
    return {
      label: t("steward.shell.page", { page: "network" }),
      to: "/network",
      search: { tab: "settings", file },
    }
  }
  if (service === "steward" || service === "steward-agent") {
    return {
      label: t("steward.shell.page", { page: "system" }),
      to: "/system",
      search: { tab: "settings", file },
    }
  }
  return {
    label: serviceTitle(service),
    to: "/services/$name",
    params: { name: service },
    search: { tab: "settings", file },
  }
}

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
          <span className="inline-flex flex-wrap items-center gap-2">
            <ServiceState service={row} alerts={stateAlerts} />
            <DriftBadge drift={row.drift} image={row.image} localBuild={row.localBuild} />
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
      head: t("steward.operations.started"),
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

/** How many values an admin changed in a group. */
export function changedCount(location: ConfigLocation): number {
  return Object.keys(location.overrides).length
}

/** The page and topic that open a group, as the index names them. */
function homeTitle(location: ConfigLocation): string {
  const topic = location.path === DIALOGUE_FILE ? undefined : topicOfGroup(location.path)
  return [settingHome(location).label, topic?.title()].filter(Boolean).join(" › ")
}

/** Returns the groups of the index that `query` and `changedOnly` leave, found by name, service, home and setting. */
export function indexRows(locations: readonly ConfigLocation[], query: string, changedOnly: boolean): ConfigLocation[] {
  return locations.filter((location) => {
    if (changedOnly && changedCount(location) === 0) return false
    if (!query.trim()) return true
    const schema = isGroupId(location.path) ? settingGroup(location.path).schema : undefined
    const settings = schema ? leafPaths(schema).map((path) => nodeAt(schema, path)?.label) : []
    const value = searchValue(
      groupTitle(location),
      serviceTitle(location.service || "steward"),
      homeTitle(location),
      location.path,
      ...settings,
    )
    return rankValue(value, query) > 0
  })
}

const INDEX_COLUMNS: Column<ConfigLocation>[] = [
  {
    head: t("steward.system.group"),
    grow: true,
    phone: { line: 1, side: "start" },
    waiting: <SkeletonText width="long" />,
    render: (row) => <SettingHomeLink location={row} />,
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
          <TabsList variant="line">
            <TabsTrigger value="services" className="px-3">
              <TERM_ICON.service aria-hidden />
              {t("steward.system.services")}
            </TabsTrigger>
            <TabsTrigger value="settings" className="px-3">
              <TERM_ICON.settings aria-hidden />
              {t("steward.system.settings")}
            </TabsTrigger>
            <TabsTrigger value="index" className="px-3">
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
          {(items) => {
            const rows = items ? indexRows(items, search.q ?? "", search.changed === true) : undefined
            const changed = items?.filter((row) => changedCount(row) > 0).length ?? 0
            return (
              <>
                <FilterBar>
                  <SearchField
                    value={search.q ?? ""}
                    onValueChange={(q) =>
                      void navigate({ search: (previous) => ({ ...previous, q: q || undefined }), replace: true })
                    }
                    label={t("steward.system.search")}
                    placeholder={t("steward.system.search")}
                  />
                  <Button
                    type="button"
                    variant={search.changed ? "secondary" : "outline"}
                    aria-pressed={search.changed === true}
                    onClick={() =>
                      void navigate({
                        search: (previous) => ({ ...previous, changed: previous.changed ? undefined : true }),
                        replace: true,
                      })
                    }
                  >
                    {t("steward.system.changed-only")}
                    <span className="text-muted-foreground tnum">{changed}</span>
                  </Button>
                </FilterBar>
                {rows?.length === 0 ? (
                  <Empty title={t("steward.settings.no-match")} />
                ) : (
                  <DataTable
                    columns={INDEX_COLUMNS}
                    rows={rows}
                    rowKey={(row) => row.path}
                    waiting={8}
                    onRowClick={openSetting}
                  />
                )}
              </>
            )
          }}
        </QueryState>
      </TabsContent>
    </Tabs>
  )
}
