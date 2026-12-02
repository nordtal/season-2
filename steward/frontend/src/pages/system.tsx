import { useMemo } from "react"
import { Link, useNavigate, useSearch } from "@tanstack/react-router"

import { DataTable, type Column } from "@/components/steward/data-table"
import { FilterBar, FilterOption, SearchField } from "@/components/steward/filter-bar"
import { PageHead } from "@/components/steward/page-head"
import { Empty, QueryState, SkeletonText } from "@/components/steward/query-state"
import { ServiceTable } from "@/components/steward/service-table"
import { DIALOGUE_FILE, ServiceSettings } from "@/components/steward/settings"
import { SystemEnvironmentCard } from "@/components/steward/system-environment-card"
import { AlertsUnavailableBadge, Hint } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Badge } from "@/components/ui/badge"
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs"
import { alertsUnavailableCause, currentAlerts } from "@/lib/alerts"
import type { ConfigLocation } from "@/lib/api"
import { useAlerts, useConfigs, useServices } from "@/lib/queries"
import { isInfrastructureService, servicePlace } from "@/lib/services"
import { embeddedHomes, settingHome } from "@/lib/setting-home"
import { topicOfGroup } from "@/lib/settings-registry"
import {
  breadcrumb,
  effectiveChangedCount,
  indexSettings,
  rankValue,
  searchAcross,
  searchValue,
  type ConfigSettingsHit,
} from "@/lib/settings-search"
import { t } from "@/lib/texts"
import { NO_VALUE } from "@/lib/format"
import { fileTitle, serviceTitle } from "@/lib/words"

export type SystemSearch = {
  tab?: "settings" | "index"
  file?: string
  /** The control of an open settings topic that a link leads to. */
  field?: string
  /** What the index of all settings is filtered by. */
  q?: string
  /** Whether the index lists only changed settings. */
  changed?: true
  /** Whether the index lists only environment-locked settings. */
  env?: true
}

export function systemSearch(search: Record<string, unknown>): SystemSearch {
  const answer: SystemSearch = {}
  if (search.tab === "settings" || search.tab === "index") answer.tab = search.tab
  if (typeof search.file === "string" && search.file !== "") answer.file = search.file
  if (typeof search.field === "string" && search.field !== "") answer.field = search.field
  if (typeof search.q === "string" && search.q !== "") answer.q = search.q
  if (search.changed === true) answer.changed = true
  if (search.env === true) answer.env = true
  return answer
}

type SystemTab = "services" | "settings" | "index"

export { settingHome }

function SettingHomeLink({
  location,
  fieldPath,
  label,
}: {
  location: ConfigLocation
  fieldPath?: string
  label?: string
}) {
  const home = settingHome(location, fieldPath)
  const text = label ?? groupTitle(location)
  const cls =
    "min-w-0 max-w-full truncate rounded-sm font-medium text-foreground outline-none hover:text-primary-text focus-visible:ring-2 focus-visible:ring-ring"
  if (home.to === "/npcs") {
    return (
      <Link to="/npcs" search={home.search} className={cls}>
        {text}
      </Link>
    )
  }
  if (home.to === "/network") {
    return (
      <Link to="/network" search={home.search} className={cls}>
        {text}
      </Link>
    )
  }
  if (home.to === "/system") {
    return (
      <Link to="/system" search={home.search} className={cls}>
        {text}
      </Link>
    )
  }
  return (
    <Link to="/services/$name" params={home.params} search={home.search} className={cls}>
      {text}
    </Link>
  )
}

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
      <span className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-0.5">
        <SettingHomeLink location={row} />
        {row.environment.length > 0 ? (
          <Hint tip={t("steward.settings.env-pinned-count", { count: row.environment.length })}>
            <Badge variant="outline" className="max-w-full truncate font-normal text-muted-foreground">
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
    render: (row) => {
      const embedded = embeddedHomes(row.path)
      return (
        <span className="inline-flex flex-wrap items-center gap-x-2 gap-y-0.5">
          <span>{homeTitle(row)}</span>
          {embedded.map((page) => (
            <Link
              key={page.to}
              to={page.to}
              search={page.search}
              hash={page.hash}
              onClick={(event) => event.stopPropagation()}
              className="text-caption text-primary-text hover:underline"
            >
              {t("steward.system.embedded-in", { page: page.label })}
            </Link>
          ))}
        </span>
      )
    },
  },
  {
    head: t("steward.system.changed"),
    end: true,
    phone: { line: 2, side: "end", labelled: true },
    className: "text-muted-foreground tnum",
    render: (row) => changedCount(row) || NO_VALUE,
  },
]

const SETTING_INDEX_COLUMNS: Column<ConfigSettingsHit>[] = [
  {
    head: t("steward.system.setting"),
    grow: true,
    phone: { line: 1, side: "wide" },
    waiting: <SkeletonText width="long" />,
    render: (row) => (
      <span className="flex min-w-0 flex-col gap-0.5">
        <span className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-0.5 max-sm:flex-col max-sm:items-start">
          <SettingHomeLink location={row.location} fieldPath={row.entry.path} label={row.entry.label} />
          {row.entry.environmentOverridden ? (
            <Hint
              tip={
                row.entry.envVariable
                  ? t("steward.settings.env-override-var-tip", { variable: row.entry.envVariable })
                  : t("steward.settings.env-override-tip")
              }
            >
              <Badge variant="outline" className="max-w-full truncate font-normal text-muted-foreground">
                {row.entry.envVariable || t("steward.settings.env-short")}
              </Badge>
            </Hint>
          ) : null}
        </span>
        <span className="truncate text-caption text-muted-foreground">
          {breadcrumb([row.entry.topicTitle ?? groupTitle(row.location), ...row.entry.trail])}
        </span>
      </span>
    ),
  },
  {
    head: t("steward.system.service"),
    phone: { line: 2, side: "start", labelled: true },
    className: "text-muted-foreground",
    render: (row) => serviceTitle(row.location.service || "steward"),
  },
  {
    head: t("steward.system.value"),
    end: true,
    phone: { line: 2, side: "end", labelled: true },
    className: "max-w-52 truncate text-xs text-muted-foreground tnum",
    render: (row) => row.entry.valueText || NO_VALUE,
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
  const queryText = search.q ?? ""
  const changedOnly = search.changed === true
  const envOnly = search.env === true
  const showIndividualSettings = queryText.trim() !== "" || changedOnly || envOnly
  const filteredIndex = useMemo(
    () => (configs.data ? indexRows(configs.data, queryText, changedOnly) : undefined),
    [configs.data, queryText, changedOnly],
  )
  const filteredSettings = useMemo(
    () =>
      configs.data && showIndividualSettings
        ? indexSettings(configs.data, { query: queryText, changedOnly, envOnly })
        : undefined,
    [configs.data, showIndividualSettings, queryText, changedOnly, envOnly],
  )
  const changedCountTotal = useMemo(
    () => configs.data?.reduce((sum, row) => sum + changedCount(row), 0) ?? 0,
    [configs.data],
  )
  const envLockedCountTotal = useMemo(
    () => configs.data?.reduce((sum, row) => sum + row.environment.length, 0) ?? 0,
    [configs.data],
  )

  const allInfra = services.data
    ? services.data.services
        .filter((row) => isInfrastructureService(row))
        .toSorted((one, other) => servicePlace(one.service) - servicePlace(other.service))
    : undefined

  const openSetting = (row: ConfigLocation, fieldPath?: string) => {
    const home = settingHome(row, fieldPath)
    if (home.to === "/npcs") void navigate({ to: "/npcs", search: home.search })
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
                : { tab: "index", q: previous.q, changed: previous.changed, env: previous.env },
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
          {(answer) =>
            answer ? (
              <ServiceTable groups={[{ id: "infrastructure", rows: allInfra ?? [] }]} alerts={currentAlerts(alerts)} />
            ) : (
              <SkeletonText width="long" />
            )
          }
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
                  pressed={changedOnly}
                  onPressedChange={(pressed) =>
                    void navigate({
                      search: (previous) => ({ ...previous, changed: pressed ? true : undefined }),
                      replace: true,
                    })
                  }
                >
                  {t("steward.system.changed-only")}{" "}
                  <span className="text-muted-foreground tnum">{changedCountTotal}</span>
                </FilterOption>
                <FilterOption
                  icon={TERM_ICON.service}
                  pressed={envOnly}
                  onPressedChange={(pressed) =>
                    void navigate({
                      search: (previous) => ({ ...previous, env: pressed ? true : undefined }),
                      replace: true,
                    })
                  }
                >
                  {t("steward.system.env-locked")}{" "}
                  <span className="text-muted-foreground tnum">{envLockedCountTotal}</span>
                </FilterOption>
              </FilterBar>
              {showIndividualSettings ? (
                filteredSettings?.length === 0 ? (
                  <Empty title={t("steward.settings.no-match")} />
                ) : (
                  <DataTable
                    columns={SETTING_INDEX_COLUMNS}
                    rows={filteredSettings}
                    rowKey={(row) => `${row.location.path}:${row.entry.path}`}
                    waiting={8}
                    onRowClick={(row) => openSetting(row.location, row.entry.path)}
                  />
                )
              ) : filteredIndex?.length === 0 ? (
                <Empty title={t("steward.settings.no-match")} />
              ) : (
                <DataTable
                  columns={INDEX_COLUMNS}
                  rows={filteredIndex}
                  rowKey={(row) => row.path}
                  waiting={8}
                  onRowClick={(row) => openSetting(row)}
                />
              )}
            </>
          )}
        </QueryState>
      </TabsContent>
    </Tabs>
  )
}
