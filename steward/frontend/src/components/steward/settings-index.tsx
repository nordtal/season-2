import { useMemo } from "react"
import { useNavigate } from "@tanstack/react-router"

import { DraftDot } from "@/components/steward/draft-dot"
import { EmptyState } from "@/components/steward/empty-state"
import { FilterBar, SearchField } from "@/components/steward/filter-bar"
import { PlaceTrail } from "@/components/steward/place-trail"
import { QueryState, SkeletonText } from "@/components/steward/query-state"
import { Segmented, type SegmentedOption } from "@/components/steward/segmented"
import { ServiceIcon } from "@/components/steward/service-name"
import { OwnerBadge } from "@/components/steward/settings-kit/owner-badge"
import { CountBadge, StatusBadge } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { CaretRightIcon, LockIcon } from "@/components/ui/icons"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import type { ConfigLocation } from "@/lib/api"
import { useAllDrafts } from "@/lib/drafts"
import { useConfigs, useServices } from "@/lib/queries"
import type { SettingsIndexState, SettingsIndexView, SystemSearch } from "@/lib/route-search"
import { openSettingHome, settingHome, topicHome, type SettingTarget } from "@/lib/setting-home"
import {
  fieldOwner,
  ownerLabel,
  requiresStepUp,
  SETTINGS_SECTIONS,
  TOPICS,
  topicOfField,
  topicOwner,
  type SettingOwner,
  type SettingsTopic,
} from "@/lib/settings-registry"
import { indexSettings, rankHits, recordPath, type ConfigSettingsHit } from "@/lib/settings-search"
import { servicePlace } from "@/lib/services"
import { t } from "@/lib/texts"
import { fileTitle, serviceTitle } from "@/lib/words"

const ALL_VALUE = "__all__"

type StateFilter = "all" | SettingsIndexState

function isSettingOwner(value: string): value is SettingOwner {
  return value === "steward" || value === "provisioning" || value === "repository"
}

type TopicEntry = {
  topic: SettingsTopic
  target: SettingTarget
  sectionTitle: string
  owners: ReadonlySet<SettingOwner>
  displayOwner: SettingOwner
  changed: number
  envPinned: number
  draftChanges: number
  restartRequired: boolean
  restartPending: boolean
  stepUp: boolean
  matchesQuery: boolean
}

function sectionTitleOf(sectionId: SettingsTopic["section"]): string {
  const found = SETTINGS_SECTIONS.find((section) => section.id === sectionId)
  return found ? t(found.title) : sectionId
}

function topicOwners(topic: SettingsTopic): Set<SettingOwner> {
  const owners = new Set<SettingOwner>()
  for (const [groupId, fields] of Object.entries(topic.fields)) {
    for (const field of fields ?? []) owners.add(fieldOwner(groupId, field))
  }
  if (owners.size === 0) owners.add(topicOwner(topic))
  return owners
}

function topicDraftChanges(topic: SettingsTopic, drafts: ReadonlyMap<string, Record<string, unknown>>): number {
  let count = 0
  for (const groupId of Object.keys(topic.fields)) {
    const held = drafts.get(groupId)
    if (!held) continue
    for (const path of Object.keys(held)) {
      if (topicOfField(groupId, path)?.id === topic.id) count += 1
    }
  }
  return count
}

function isHitDrafted(hit: ConfigSettingsHit, drafts: ReadonlyMap<string, Record<string, unknown>>): boolean {
  const held = drafts.get(hit.location.path)
  return held !== undefined && Object.hasOwn(held, hit.entry.path)
}

function topicChangedCount(topic: SettingsTopic, matched: readonly ConfigLocation[]): number {
  let count = 0
  for (const loc of matched) {
    const pinned = new Set(loc.environment)
    for (const path of Object.keys(loc.overrides)) {
      if (!pinned.has(path) && topicOfField(loc.path, path)?.id === topic.id) count += 1
    }
  }
  return count
}

function topicEnvCount(topic: SettingsTopic, matched: readonly ConfigLocation[]): number {
  let count = 0
  for (const loc of matched) {
    for (const path of loc.environment) {
      if (topicOfField(loc.path, path)?.id === topic.id) count += 1
    }
  }
  return count
}

function serviceOrder(service: string): number {
  if (service === "network") return -1
  return servicePlace(service)
}

/** Browsable catalog of every canonical settings home and every individual setting across the stack. */
export function SettingsIndex({
  search,
  onSearchChange,
}: {
  search: SystemSearch
  onSearchChange: (next: SystemSearch) => void
}) {
  const navigate = useNavigate()
  const configs = useConfigs()
  const services = useServices()
  const allDrafts = useAllDrafts()

  const query = search.q ?? ""
  const serviceFilter = search.service ?? ""
  const ownerFilter = search.owner ?? ""
  const stateFilter: StateFilter = search.state ?? "all"
  const autoFields =
    query.trim() !== "" || stateFilter === "changed" || stateFilter === "env" || stateFilter === "draft"
  const view: SettingsIndexView = search.view ?? (autoFields ? "fields" : "topics")

  const configuredServices = useMemo(() => {
    const rows = services.data?.services ?? []
    return rows.length > 0 ? new Set(rows.map((row) => row.service)) : null
  }, [services.data])

  const pendingSettingGroups = useMemo(() => {
    const pending = new Set<string>()
    for (const row of services.data?.services ?? []) {
      for (const reason of row.restartPending?.reasons ?? []) {
        if (reason.kind === "SETTING") pending.add(reason.key)
      }
    }
    return pending
  }, [services.data])

  const locations = useMemo(() => {
    const all = configs.data ?? []
    return all.filter((location) => {
      const target = settingHome(location)
      if (target.to !== "/services/$name") return true
      if (services.isPending) return false
      return configuredServices === null || configuredServices.has(target.params.name)
    })
  }, [configs.data, configuredServices, services.isPending])

  const locationByPath = useMemo(() => new Map(locations.map((loc) => [loc.path, loc])), [locations])

  const allTopicEntries = useMemo<TopicEntry[]>(() => {
    const needle = query.trim().toLowerCase()
    const entries: TopicEntry[] = []
    for (const topic of TOPICS) {
      const groupIds = Object.keys(topic.fields)
      const matched = groupIds
        .map((id) => locationByPath.get(id))
        .filter((loc): loc is ConfigLocation => loc !== undefined)
      if (matched.length === 0) continue
      const target = topicHome(topic)
      const sectionTitle = sectionTitleOf(topic.section)
      const title = t(topic.title)
      const owners = topicOwners(topic)
      const displayOwner = topicOwner(topic)
      const changed = topicChangedCount(topic, matched)
      const envPinned = topicEnvCount(topic, matched)
      const draftChanges = topicDraftChanges(topic, allDrafts)
      const restartPending = matched.some((loc) => pendingSettingGroups.has(loc.path))
      const restartRequired = matched.some((loc) => !loc.live)
      const stepUp = groupIds.some((id) => requiresStepUp(id))
      const haystack = [title, target.label, sectionTitle, serviceTitle(topic.service), topic.service, ...groupIds]
        .join("\n")
        .toLowerCase()
      entries.push({
        topic,
        target,
        sectionTitle,
        owners,
        displayOwner,
        changed,
        envPinned,
        draftChanges,
        restartRequired,
        restartPending,
        stepUp,
        matchesQuery: needle === "" || haystack.includes(needle),
      })
    }
    return entries
  }, [allDrafts, locationByPath, pendingSettingGroups, query])

  const serviceOptions = useMemo(() => {
    const seen = new Set<string>()
    for (const entry of allTopicEntries) seen.add(entry.topic.service)
    return [...seen].toSorted((a, b) => serviceOrder(a) - serviceOrder(b) || a.localeCompare(b))
  }, [allTopicEntries])

  const topicEntries = useMemo(
    () =>
      allTopicEntries.filter((entry) => {
        if (!entry.matchesQuery) return false
        if (serviceFilter !== "" && entry.topic.service !== serviceFilter) return false
        if (ownerFilter !== "" && !entry.owners.has(ownerFilter)) return false
        if (stateFilter === "changed" && entry.changed === 0) return false
        if (stateFilter === "env" && entry.envPinned === 0) return false
        if (stateFilter === "draft" && entry.draftChanges === 0) return false
        if (stateFilter === "restart" && !entry.restartPending && !entry.restartRequired) return false
        return true
      }),
    [allTopicEntries, ownerFilter, serviceFilter, stateFilter],
  )

  const groupedTopics = useMemo(() => {
    const groups = new Map<string, TopicEntry[]>()
    for (const entry of topicEntries) {
      const list = groups.get(entry.topic.service)
      if (list) list.push(entry)
      else groups.set(entry.topic.service, [entry])
    }
    return [...groups.entries()].toSorted(([a], [b]) => serviceOrder(a) - serviceOrder(b) || a.localeCompare(b))
  }, [topicEntries])

  const fieldHits = useMemo(() => {
    if (view !== "fields") return []
    const base = indexSettings(locations, {
      query,
      changedOnly: stateFilter === "changed",
      envOnly: stateFilter === "env",
    })
    const filtered = base.filter((hit) => {
      const hitService = topicOfField(hit.location.path, hit.entry.path)?.service ?? hit.location.service
      if (serviceFilter !== "" && hitService !== serviceFilter) return false
      if (ownerFilter !== "" && (hit.entry.owner ?? "steward") !== ownerFilter) return false
      if (stateFilter === "changed" && !hit.entry.changed) return false
      if (stateFilter === "env" && !hit.entry.environmentOverridden) return false
      if (stateFilter === "draft" && !isHitDrafted(hit, allDrafts)) return false
      if (stateFilter === "restart" && hit.location.live && !pendingSettingGroups.has(hit.location.path)) return false
      return true
    })
    return query.trim() !== "" ? rankHits(filtered, query) : filtered
  }, [allDrafts, locations, ownerFilter, pendingSettingGroups, query, serviceFilter, stateFilter, view])

  // Wait for services before showing service-scoped rows so cached configs never flash an empty state.
  const indexQuery = {
    data: configs.data !== undefined && !services.isPending ? configs.data : undefined,
    error: configs.error,
    isPending: configs.isPending || services.isPending,
    fetchStatus:
      configs.fetchStatus === "fetching" || services.fetchStatus === "fetching"
        ? ("fetching" as const)
        : configs.fetchStatus,
    refetch: configs.refetch,
    dataUpdatedAt: configs.dataUpdatedAt,
  }

  const update = (patch: Partial<SystemSearch>) => {
    onSearchChange({
      ...search,
      ...patch,
      tab: "index",
    })
  }

  const hasActiveFilters = query !== "" || serviceFilter !== "" || ownerFilter !== "" || stateFilter !== "all"

  const clearFilters = () =>
    onSearchChange({
      tab: "index",
      view: search.view,
    })

  const stateOptions: readonly SegmentedOption<StateFilter>[] = [
    {
      value: "all",
      label: t("steward.system.index-state-all"),
      compactLabel: t("steward.system.index-state-all-compact"),
    },
    { value: "changed", label: t("steward.system.index-state-changed") },
    { value: "env", label: t("steward.settings.env-short") },
    { value: "draft", label: t("steward.system.index-state-draft") },
    { value: "restart", label: t("steward.system.index-state-restart") },
  ]

  const viewOptions: readonly SegmentedOption<SettingsIndexView>[] = [
    { value: "topics", label: t("steward.system.index-view-topics") },
    { value: "fields", label: t("steward.system.index-view-fields") },
  ]

  return (
    <div className="flex flex-col gap-4" data-slot="settings-index">
      <div className="flex flex-col gap-2">
        <FilterBar>
          <SearchField
            value={query}
            onValueChange={(next) => update({ q: next || undefined })}
            label={t("steward.system.index-search")}
            placeholder={t("steward.system.index-search")}
          />
          <Select
            value={serviceFilter || ALL_VALUE}
            onValueChange={(next) => update({ service: next === ALL_VALUE ? undefined : next })}
          >
            <SelectTrigger aria-label={t("steward.system.index-service-filter")} className="w-full sm:w-44">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value={ALL_VALUE}>{t("steward.system.index-all-services")}</SelectItem>
              {serviceOptions.map((service) => (
                <SelectItem key={service} value={service}>
                  {serviceTitle(service)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
          <Select
            value={ownerFilter || ALL_VALUE}
            onValueChange={(next) => update({ owner: next !== ALL_VALUE && isSettingOwner(next) ? next : undefined })}
          >
            <SelectTrigger aria-label={t("steward.system.index-owner-filter")} className="w-full sm:w-44">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value={ALL_VALUE}>{t("steward.system.index-all-owners")}</SelectItem>
              <SelectItem value="steward">{t("steward.system.index-owner-steward")}</SelectItem>
              <SelectItem value="provisioning">{ownerLabel("provisioning") ?? "Provisioning"}</SelectItem>
              <SelectItem value="repository">{ownerLabel("repository") ?? "Repository"}</SelectItem>
            </SelectContent>
          </Select>
          <Segmented
            value={view}
            options={viewOptions}
            onChange={(next) => update({ view: next })}
            ariaLabel={t("steward.system.index-view-label")}
          />
        </FilterBar>

        <div className="flex flex-wrap items-center justify-between gap-2">
          <Segmented
            value={stateFilter}
            options={stateOptions}
            onChange={(next) => update({ state: next === "all" ? undefined : next })}
            ariaLabel={t("steward.system.index-state-filter")}
          />
          <div className="flex items-center gap-2">
            {view === "fields" && indexQuery.data ? (
              <span className="text-caption text-muted-foreground tnum">
                {t("steward.system.index-field-count", { count: fieldHits.length })}
              </span>
            ) : null}
            {hasActiveFilters ? (
              <Button type="button" variant="ghost" size="xs" onClick={clearFilters}>
                {t("steward.texts.clear-filters")}
              </Button>
            ) : null}
          </div>
        </div>
      </div>

      <QueryState query={indexQuery} rows={6}>
        {(loaded) =>
          !loaded ? (
            <SkeletonText width="long" />
          ) : view === "topics" ? (
            groupedTopics.length === 0 ? (
              <EmptyState
                title={t("steward.system.index-empty")}
                action={
                  hasActiveFilters ? (
                    <Button type="button" variant="outline" onClick={clearFilters}>
                      {t("steward.texts.clear-filters")}
                    </Button>
                  ) : undefined
                }
              />
            ) : (
              <div className="flex flex-col gap-6">
                {groupedTopics.map(([service, entries]) => (
                  <section key={service} className="flex flex-col gap-2">
                    <div className="flex items-center gap-2">
                      <ServiceIcon service={service} className="size-3 shrink-0 text-muted-foreground" />
                      <h2 className="text-subhead text-foreground">{serviceTitle(service)}</h2>
                      <CountBadge count={entries.length} muted />
                    </div>
                    <ul className="divide-y divide-border overflow-hidden rounded-lg border border-border bg-card">
                      {entries.map((entry) => (
                        <li key={entry.topic.id}>
                          <button
                            type="button"
                            onClick={() => openSettingHome(navigate, entry.target)}
                            className="flex min-h-row w-full items-center gap-3 px-3 py-2 text-left transition-colors hover:bg-control/60 focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring focus-visible:outline-none pointer-coarse:min-h-control"
                          >
                            <span className="flex min-w-0 flex-1 flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
                              <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                                <span className="truncate text-body font-medium text-foreground">
                                  {t(entry.topic.title)}
                                </span>
                                <PlaceTrail places={[entry.target.label, entry.sectionTitle]} />
                              </span>
                              <span className="flex shrink-0 flex-wrap items-center gap-2">
                                {entry.stepUp ? (
                                  <LockIcon
                                    className="size-3 shrink-0 text-muted-foreground"
                                    aria-label={t("steward.settings-kit.permission-step-up")}
                                  />
                                ) : null}
                                {entry.displayOwner !== "steward" ? (
                                  <OwnerBadge owner={entry.displayOwner} tip={false} />
                                ) : null}
                                {entry.envPinned > 0 ? (
                                  <Badge variant="outline" className="shrink-0 font-normal text-muted-foreground">
                                    {t("steward.settings.env-short")}
                                  </Badge>
                                ) : null}
                                {entry.changed > 0 ? (
                                  <Badge variant="outline" className="shrink-0 font-normal text-primary-text tnum">
                                    {t("steward.settings.changed-count", { count: entry.changed })}
                                  </Badge>
                                ) : null}
                                {entry.draftChanges > 0 ? (
                                  <span className="inline-flex items-center gap-1.5 text-caption font-medium text-primary-text">
                                    <DraftDot label="" />
                                    <span>{t("steward.system.index-draft-badge")}</span>
                                  </span>
                                ) : null}
                                {entry.restartPending ? (
                                  <StatusBadge tone="warn">{t("steward.service-page.restart-pending")}</StatusBadge>
                                ) : entry.restartRequired ? (
                                  <Badge variant="outline" className="shrink-0 font-normal text-muted-foreground">
                                    {t("steward.settings-kit.restart-badge")}
                                  </Badge>
                                ) : null}
                              </span>
                            </span>
                            <CaretRightIcon className="size-3 shrink-0 text-muted-foreground" aria-hidden />
                          </button>
                        </li>
                      ))}
                    </ul>
                  </section>
                ))}
              </div>
            )
          ) : fieldHits.length === 0 ? (
            <EmptyState
              title={t("steward.system.index-empty")}
              action={
                hasActiveFilters ? (
                  <Button type="button" variant="outline" onClick={clearFilters}>
                    {t("steward.texts.clear-filters")}
                  </Button>
                ) : undefined
              }
            />
          ) : (
            <ul className="divide-y divide-border overflow-hidden rounded-lg border border-border bg-card">
              {fieldHits.map((hit) => {
                const targetPath = recordPath(hit.entry.path)
                const home = settingHome(hit.location, targetPath)
                const topicTitle = hit.entry.topicTitle ?? fileTitle(hit.location.name)
                const drafted = isHitDrafted(hit, allDrafts)
                const restartPending = pendingSettingGroups.has(hit.location.path)
                const stepUp = requiresStepUp(hit.location.path)
                return (
                  <li key={`${hit.location.path}:${hit.entry.path}`}>
                    <button
                      type="button"
                      onClick={() => openSettingHome(navigate, home)}
                      className="flex min-h-row w-full items-center gap-3 px-3 py-2 text-left transition-colors hover:bg-control/60 focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring focus-visible:outline-none pointer-coarse:min-h-control"
                    >
                      <span className="flex min-w-0 flex-1 flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
                        <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                          <span className="truncate text-body font-medium text-foreground">{hit.entry.label}</span>
                          <span className="break-all font-mono text-caption text-muted-foreground">
                            {`${hit.location.path} ${hit.entry.path}`}
                          </span>
                          <PlaceTrail places={[home.label, topicTitle, ...hit.entry.trail]} />
                        </span>
                        <span className="flex shrink-0 flex-wrap items-center gap-2">
                          {stepUp ? (
                            <LockIcon
                              className="size-3 shrink-0 text-muted-foreground"
                              aria-label={t("steward.settings-kit.permission-step-up")}
                            />
                          ) : null}
                          {hit.entry.owner ? <OwnerBadge owner={hit.entry.owner} tip={false} /> : null}
                          {hit.entry.environmentOverridden ? (
                            <Badge variant="outline" className="shrink-0 font-normal text-muted-foreground">
                              {hit.entry.envVariable
                                ? t("steward.system.index-env-var", { variable: hit.entry.envVariable })
                                : t("steward.settings.env-short")}
                            </Badge>
                          ) : null}
                          {hit.entry.changed ? (
                            <Badge variant="outline" className="shrink-0 font-normal text-primary-text">
                              {t("steward.system.index-state-changed")}
                            </Badge>
                          ) : null}
                          {drafted ? (
                            <span className="inline-flex items-center gap-1.5 text-caption font-medium text-primary-text">
                              <DraftDot label="" />
                              <span>{t("steward.system.index-draft-badge")}</span>
                            </span>
                          ) : null}
                          {restartPending ? (
                            <StatusBadge tone="warn">{t("steward.service-page.restart-pending")}</StatusBadge>
                          ) : !hit.location.live ? (
                            <Badge variant="outline" className="shrink-0 font-normal text-muted-foreground">
                              {t("steward.settings-kit.restart-badge")}
                            </Badge>
                          ) : null}
                        </span>
                      </span>
                      <CaretRightIcon className="size-3 shrink-0 text-muted-foreground" aria-hidden />
                    </button>
                  </li>
                )
              })}
            </ul>
          )
        }
      </QueryState>
    </div>
  )
}
