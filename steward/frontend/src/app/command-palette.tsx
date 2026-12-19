import { ClockCounterClockwiseIcon, GearIcon, GearSixIcon } from "@/components/ui/icons"
import { PlaceTrail } from "@/components/steward/place-trail"
import { TERM_ICON } from "@/components/steward/term-icons"
import * as React from "react"
import { useNavigate } from "@tanstack/react-router"

import {
  CommandDialog,
  CommandEmpty,
  CommandGroup,
  CommandInput,
  CommandItem,
  CommandList,
  CommandSeparator,
  CommandShortcut,
} from "@/components/ui/command"
import { matches, titleOf } from "@/lib/announcements"
import { ENGLISH } from "@/lib/message-text"
import { usePeoplePage, usePaymentsPage } from "@/lib/queries-access"
import { useAnnouncements } from "@/lib/queries-announcements"
import { useDebounced } from "@/lib/use-debounced"
import { personName } from "@/pages/access-person"
import { useNavigation } from "@/app/navigation"
import { RUN_KIND_SEARCH_TERMS } from "@/lib/run-search-terms.gen"
import type { ConfigLocation, PluginFile, Run, Service } from "@/lib/api"
import { npcPath } from "@/lib/npc-paths"
import { useNpcs } from "@/lib/queries-npcs"
import { runPath } from "@/lib/run-path"
import { dateTime, euros } from "@/lib/format"
import { useConfigs, usePluginFilesOf, useRunsPage, useServices, useTranslationSearch } from "@/lib/queries"
import { OwnerBadge } from "@/components/steward/settings-kit/owner-badge"
import { Skeleton, SkeletonText } from "@/components/steward/query-state"
import { topicOfField } from "@/lib/settings-registry"
import {
  entryHaystack,
  indexSettings,
  parseSettingsQuery,
  rankHits,
  rankValue,
  recordPath,
  searchValue,
  SETTINGS_FILTERS,
} from "@/lib/settings-search"
import { TranslationHits } from "@/app/translation-hits"
import { NETWORK_PAGE, openSettingHome, settingHome } from "@/lib/setting-home"
import { pluginFileId, pluginLabel } from "@/lib/settings-tree"
import { runKind, runStatus, Status, statusWord } from "@/components/steward/status"
import { hasOpenModal, useShortcut } from "@/lib/shortcuts"
import { DraftDot } from "@/components/steward/draft-dot"
import { draftPlaces, openDraftPlace } from "@/lib/draft-scope"
import { useAllDrafts } from "@/lib/drafts"
import { t } from "@/lib/texts"
import { fileTitle, serviceTitle } from "@/lib/words"

const WAITING_HITS = [0, 1, 2, 3]

const MAX_SETTINGS_HITS = 30

const NO_CONFIGS: ConfigLocation[] = []
const NO_SERVICES: Service[] = []

/** A plugin file is found by its plugin's name and its path, and by its service after them. */
function pluginFileValue(file: PluginFile): string {
  return searchValue(`${pluginLabel(file)} ${file.path}`, file.service)
}

/**
 * Returns the search text of a run. It uses `dateTime`, because a `relative` time changes between renders.
 */
function runSearchValue(run: Run): string {
  return searchValue(
    `run #${run.id}`,
    [
      runKind(run.kind),
      run.kind,
      runStatus(run.status),
      run.status,
      dateTime(run.requested),
      ...(RUN_KIND_SEARCH_TERMS[run.kind] ?? []),
    ].join(" "),
  )
}

const ROUTER_KEYWORDS = [
  "router",
  "season",
  "launch",
  "open",
  "close",
  "maintenance",
  "game mode",
  "switch",
  "smp",
  "hunger games",
  "gate",
]

/**
 * The search dialog on Ctrl+K and ⌘K. It fetches runs, configs and translations only while it is open.
 */
export function CommandPalette() {
  const [open, setOpen] = React.useState(false)
  /**
   * The palette controls the search state itself, because the Settings group needs the typed text. The other groups use cmdk's filter.
   */
  const [search, setSearch] = React.useState("")
  const navigate = useNavigate()
  const groups = useNavigation()
  const runs =
    useRunsPage({ kind: "", status: "", service: "", q: "", sort: "when", dir: "desc", limit: 20 }, open).data?.items ??
    []
  const npcs = useNpcs(open).data ?? []
  const lookup = useDebounced(search.trim(), 180)
  const paymentQuery = /^NT-[A-Z0-9]*$/i.test(lookup)
  const people = usePeoplePage({ q: lookup, limit: 10 }, open && lookup.length >= 2 && !paymentQuery)
  const payments = usePaymentsPage({ q: lookup, limit: 10 }, open && paymentQuery)
  const announcements = useAnnouncements(open && lookup.length >= 2)
  const announcementHits =
    lookup.length >= 2 && announcements.data
      ? [...announcements.data.drafts, ...announcements.data.sent]
          .filter((each) => matches(each.document, lookup))
          .slice(0, 10)
      : []

  const configs = useConfigs(open)
  const servicesQuery = useServices(open)
  const services = servicesQuery.data?.services ?? NO_SERVICES
  const configuredServices = React.useMemo(
    () => (services.length > 0 ? new Set(services.map((service) => service.service)) : null),
    [services],
  )
  const locations = React.useMemo(() => {
    const all = configs.data ?? NO_CONFIGS
    return all.filter((location) => {
      const target = settingHome(location)
      if (target.to !== "/services/$name") return true
      if (servicesQuery.isPending) return false
      return configuredServices === null || configuredServices.has(target.params.name)
    })
  }, [configs.data, configuredServices, servicesQuery.isPending])

  const withPlugins = React.useMemo(
    () => services.filter((service) => service.hasPlugins).map((service) => service.service),
    [services],
  )
  const pluginFiles = usePluginFilesOf(withPlugins, open && search.trim().length > 0)

  const translations = useTranslationSearch(search, open)

  const reading =
    open &&
    search.trim().length > 0 &&
    (configs.isPending ||
      servicesQuery.isPending ||
      translations.isPending ||
      pluginFiles.some((query) => query.isPending))

  const allDrafts = useAllDrafts()
  const unsaved = React.useMemo(() => draftPlaces(allDrafts), [allDrafts])
  const settingsQuery = React.useMemo(() => parseSettingsQuery(search), [search])
  const settingsHits = React.useMemo(() => {
    const { text, changedOnly, envOnly } = settingsQuery
    if (!text && !changedOnly && !envOnly) return []
    return rankHits(indexSettings(locations, { query: text, changedOnly, envOnly }), text)
  }, [locations, settingsQuery])

  const pluginHits = React.useMemo(
    () =>
      search.trim()
        ? pluginFiles
            .flatMap((query) => query.data?.files ?? [])
            .filter((file) => file.readable && rankValue(pluginFileValue(file), search) > 0)
        : [],
    [pluginFiles, search],
  )

  /** The key listener is registered once, so it reads `open` through a ref. */
  const openRef = React.useRef(open)
  React.useEffect(() => {
    openRef.current = open
  }, [open])

  /** Clears the old query on reopening during render, because the component never unmounts. */
  const [wasOpen, setWasOpen] = React.useState(open)
  if (wasOpen !== open) {
    setWasOpen(open)
    if (!open) setSearch("")
  }

  useShortcut({
    id: "global.command-palette",
    keys: "Mod+K",
    label: t("steward.shell.command-palette"),
    scope: "Global",
    allowInInput: true,
    allowInModal: true,
    // Works from inside a field too, unless the field claimed the keys for itself first.
    when: (event) => openRef.current || (!hasOpenModal() && !event.defaultPrevented),
    run: () => setOpen((previous) => !previous),
  })

  return (
    <CommandDialog
      open={open}
      onOpenChange={setOpen}
      title={t("steward.shell.search")}
      description={t("steward.shell.jump")}
      label={t("steward.shell.search-label")}
      // Ranks pages and unsaved actions ahead of settings on equal matches while letting exact names beat fuzzy hits.
      filter={(value, query, keywords) => {
        if (value === "index-overflow-settings") return 0.1
        const parsed = parseSettingsQuery(query)
        if (parsed.changedOnly || parsed.envOnly) return value.startsWith("setting-") ? 1 : 0
        if (value.startsWith("translation-")) return 0.2
        const score = rankValue(keywords?.join("\n") ?? value, query)
        if (score === 0) return 0
        return value.startsWith("page-") || value.startsWith("unsaved-") ? score : score * 0.95
      }}
      // Applies to the dialog only. On a phone the sheet is full width at the bottom edge.
      className="sm:top-1/5 sm:w-[calc(100%-(--spacing(8)))] sm:max-w-2xl sm:translate-y-0"
    >
      <CommandInput
        autoFocus
        value={search}
        onValueChange={setSearch}
        placeholder={t("steward.shell.search-placeholder")}
      />
      <CommandList className="sm:max-h-88">
        <CommandEmpty>{reading ? t("steward.shell.still-reading") : t("steward.shell.nothing-found")}</CommandEmpty>
        {unsaved.length > 0 ? (
          <>
            <CommandGroup heading={t("steward.shell.unsaved-group", { count: unsaved.length })}>
              {unsaved.map((place) => (
                <CommandItem
                  key={`unsaved-${place.file}-${place.href}-${place.label}`}
                  value={`unsaved-${place.file}-${place.href}-${place.label}`}
                  keywords={[searchValue(place.label, "unsaved draft changes")]}
                  onSelect={() => {
                    setOpen(false)
                    openDraftPlace(navigate, place)
                  }}
                  className="min-h-control gap-2.5"
                >
                  <DraftDot label="" className="mx-1" />
                  <span className="min-w-0 flex-1 truncate">{place.label}</span>
                  <HitDetail text={t("steward.shell.unsaved", { count: place.changes })} />
                </CommandItem>
              ))}
            </CommandGroup>
            <CommandSeparator />
          </>
        ) : null}
        {groups.map((group, index) => (
          <React.Fragment key={group.id}>
            {index > 0 ? <CommandSeparator /> : null}
            <CommandGroup heading={group.label}>
              {group.entries.map((entry) => {
                const Icon = entry.icon
                return (
                  <CommandItem
                    key={entry.id}
                    value={`page-${group.id}-${entry.id}`}
                    keywords={[
                      searchValue(
                        entry.label,
                        [group.label, entry.note, ...(entry.keywords ?? [])].filter(Boolean).join(" "),
                      ),
                    ]}
                    onSelect={() => {
                      setOpen(false)
                      void navigate({ to: entry.to, params: entry.params })
                    }}
                    className="min-h-control gap-2.5"
                  >
                    <Icon aria-hidden className="size-3 text-muted-foreground" />
                    <span className="min-w-0 flex-1 truncate">{entry.label}</span>
                  </CommandItem>
                )
              })}
              {group.entries.some((entry) => entry.id === "network") ? (
                <CommandItem
                  value={`page-${group.id}-router`}
                  keywords={[searchValue(t("steward.shell.gate"), ROUTER_KEYWORDS.join(" "))]}
                  onSelect={() => {
                    setOpen(false)
                    void navigate({ to: "/network" })
                  }}
                  className="min-h-control gap-2.5"
                >
                  <TERM_ICON.season aria-hidden className="size-3 text-muted-foreground" />
                  <span className="min-w-0 flex-1 truncate">{t("steward.shell.gate")}</span>
                  <CommandShortcut className="truncate">{t("steward.shell.page", { page: "network" })}</CommandShortcut>
                </CommandItem>
              ) : null}
            </CommandGroup>
          </React.Fragment>
        ))}
        <CommandSeparator />
        <CommandGroup heading={t("steward.shell.account")}>
          <CommandItem
            value="page-account"
            keywords={[
              searchValue(
                t("steward.shell.page", { page: "account" }),
                t("steward.shell.note", { page: "account" }),
                "security keys passkey authenticator notifications sign out",
              ),
            ]}
            onSelect={() => {
              setOpen(false)
              void navigate({ to: "/account" })
            }}
            className="min-h-control gap-2.5"
          >
            <GearIcon aria-hidden className="size-3 text-muted-foreground" />
            <span className="min-w-0 flex-1 truncate">{t("steward.shell.page", { page: "account" })}</span>
          </CommandItem>
        </CommandGroup>
        {lookup.length >= 2 && !paymentQuery && people.data?.items.length ? (
          <CommandGroup heading={t("steward.shell.page", { page: "people" })}>
            {people.data.items.map((person) => (
              <CommandItem
                key={person.discordId}
                value={`person-${person.discordId}`}
                keywords={[
                  searchValue(
                    personName(person),
                    [person.discordUsername, person.mcName, person.discordId].filter(Boolean).join(" "),
                  ),
                ]}
                onSelect={() => {
                  setOpen(false)
                  void navigate({ to: "/users/$id", params: { id: person.discordId } })
                }}
              >
                <TERM_ICON.people aria-hidden className="size-3 text-muted-foreground" />
                <span className="min-w-0 flex-1 truncate">{personName(person)}</span>
                {person.mcName ? <HitDetail text={person.mcName} /> : null}
              </CommandItem>
            ))}
          </CommandGroup>
        ) : null}
        {paymentQuery && payments.data?.items.length ? (
          <CommandGroup heading={t("steward.shell.page", { page: "payments" })}>
            {payments.data.items
              .filter((payment) => payment.reference.startsWith(lookup.toUpperCase()))
              .map((payment) => {
                const personLabel = payment.discordDisplayName ?? payment.discordUsername ?? payment.mcName ?? undefined
                const amountLabel = euros(
                  payment.status === "PAID" && payment.matchedCents != null
                    ? payment.matchedCents
                    : payment.amountCents,
                )
                const statusLabel = statusWord("payment", payment.status)
                return (
                  <CommandItem
                    key={payment.id}
                    value={`payment-${payment.id}`}
                    keywords={[
                      searchValue(payment.reference, [personLabel, amountLabel, statusLabel].filter(Boolean).join(" ")),
                    ]}
                    onSelect={() => {
                      setOpen(false)
                      void navigate({ to: "/payments", search: { q: payment.reference } })
                    }}
                    className="min-h-control gap-2.5"
                  >
                    <TERM_ICON.payments aria-hidden className="size-3 text-muted-foreground" />
                    <span className="flex min-w-0 flex-1 items-center gap-2">
                      <span className="shrink-0 font-medium">{payment.reference}</span>
                      {personLabel ? (
                        <>
                          {" "}
                          <span className="min-w-0 truncate text-caption text-muted-foreground group-data-selected/command-item:text-foreground">
                            {personLabel}
                          </span>
                        </>
                      ) : null}
                    </span>{" "}
                    <span className="flex shrink-0 items-center gap-2">
                      <span className="text-caption whitespace-nowrap tabular-nums">{amountLabel}</span>{" "}
                      <Status domain="payment" value={payment.status} />
                    </span>
                  </CommandItem>
                )
              })}
          </CommandGroup>
        ) : null}
        {announcementHits.length ? (
          <CommandGroup heading={t("steward.shell.page", { page: "announcements" })}>
            {announcementHits.map((announcement) => {
              const title = titleOf(announcement.document, ENGLISH) || t("steward.announcements.untitled")
              return (
                <CommandItem
                  key={announcement.id}
                  value={`announcement-${announcement.id}`}
                  keywords={[searchValue(title, lookup)]}
                  onSelect={() => {
                    setOpen(false)
                    void navigate({ to: "/announcements", search: { announcement: announcement.id } })
                  }}
                >
                  <TERM_ICON.announcement aria-hidden className="size-3 text-muted-foreground" />
                  <span className="min-w-0 truncate">{title}</span>
                </CommandItem>
              )
            })}
          </CommandGroup>
        ) : null}
        <CommandSeparator />
        <CommandGroup heading={t("steward.shell.settings")}>
          {SETTINGS_FILTERS.map((filter) => (
            <CommandItem
              key={filter.token}
              value={`settings-filter-${filter.token}`}
              keywords={[searchValue(t(filter.label), filter.token)]}
              onSelect={() => setSearch(`${filter.token} `)}
              className="min-h-control gap-2.5"
            >
              <TERM_ICON.settings aria-hidden className="size-3 text-muted-foreground" />
              <span className="min-w-0 flex-1 truncate">{t(filter.label)}</span>
              <CommandShortcut>{filter.token}</CommandShortcut>
            </CommandItem>
          ))}
        </CommandGroup>
        {npcs.length > 0 ? (
          <>
            <CommandSeparator />
            <CommandGroup heading={t("steward.npcs.title")}>
              {npcs.map((view) => {
                const name = view.npc.name.en.trim() || view.npc.name.de.trim() || t("steward.npcs.unnamed")
                const german = view.npc.name.de.trim()
                const world = view.npc.place.world.trim()
                return (
                  <CommandItem
                    key={`npc-${view.npc.id}`}
                    value={`npc-${view.npc.id}`}
                    keywords={[
                      searchValue(name, [german !== name ? german : "", world, "npc"].filter(Boolean).join(" ")),
                    ]}
                    onSelect={() => {
                      setOpen(false)
                      void navigate(npcPath(view.npc.id))
                    }}
                    className="min-h-control gap-2.5"
                  >
                    <TERM_ICON.npc aria-hidden className="size-3 text-muted-foreground" />
                    <span className="min-w-0 flex-1 truncate">{name}</span>
                    {world !== "" ? <HitDetail text={world} /> : null}
                  </CommandItem>
                )
              })}
            </CommandGroup>
          </>
        ) : null}
        {runs.length > 0 ? (
          <>
            <CommandSeparator />
            <CommandGroup heading={t("steward.shell.runs")}>
              {runs.map((run) => (
                <CommandItem
                  key={`run-${run.id}`}
                  value={`run-${run.id}`}
                  keywords={[runSearchValue(run)]}
                  onSelect={() => {
                    setOpen(false)
                    void navigate(runPath(run))
                  }}
                  className="min-h-control gap-2.5"
                >
                  <ClockCounterClockwiseIcon aria-hidden className="text-muted-foreground" />
                  <span className="min-w-0 flex-1 truncate">
                    {t("steward.shell.run-hit", { run: run.id, kind: runKind(run.kind) })}
                  </span>
                  <CommandShortcut className="truncate">
                    {t("steward.shell.run-when", { status: runStatus(run.status), requested: run.requested })}
                  </CommandShortcut>
                </CommandItem>
              ))}
            </CommandGroup>
          </>
        ) : null}
        {/* These are plain divs outside any group, because cmdk filters out a placeholder `CommandItem`. */}
        {reading && settingsHits.length === 0 && pluginHits.length === 0 ? (
          <>
            <CommandSeparator />
            <div className="p-1">
              <div className="px-2 py-1.5 text-caption font-medium text-muted-foreground">
                {t("steward.shell.settings")}
              </div>
              {WAITING_HITS.map((index) => (
                <div key={index} className="flex min-h-control items-center gap-2.5 px-2">
                  <Skeleton className="size-4 shrink-0 rounded-sm" />
                  <SkeletonText width="long" className="min-w-0 flex-1" />
                </div>
              ))}
            </div>
          </>
        ) : null}
        {settingsHits.length > 0 || pluginHits.length > 0 ? (
          <>
            <CommandSeparator />
            {/* Settings hits and plugin files share one group. */}
            <CommandGroup heading={t("steward.shell.settings")}>
              {pluginHits.slice(0, MAX_SETTINGS_HITS).map((file) => (
                <CommandItem
                  key={`plugin-file-${file.service}-${pluginFileId(file)}`}
                  value={`plugin-file-${file.service}-${pluginFileId(file)}`}
                  keywords={[pluginFileValue(file)]}
                  onSelect={() => {
                    setOpen(false)
                    if (file.service === NETWORK_PAGE) {
                      void navigate({
                        to: "/network",
                        search: { tab: "settings", file: pluginFileId(file) },
                      })
                      return
                    }
                    void navigate({
                      to: "/services/$name",
                      params: { name: file.service },
                      search: { tab: "settings", file: pluginFileId(file) },
                    })
                  }}
                  className="min-h-control gap-2.5"
                >
                  <GearSixIcon aria-hidden className="text-muted-foreground" />
                  <span className="min-w-0 flex-1 truncate">{pluginLabel(file)}</span>
                  <HitDetail where={serviceTitle(file.service)} text={file.path} />
                </CommandItem>
              ))}
              {(settingsQuery.changedOnly || settingsQuery.envOnly
                ? settingsHits
                : settingsHits.slice(0, MAX_SETTINGS_HITS)
              ).map((hit) => {
                const service = hit.location.service || "steward"
                const topic = topicOfField(hit.location.path, hit.entry.path)
                const group = topic ? t(topic.title) : fileTitle(hit.location.name)
                return (
                  <CommandItem
                    key={`setting-${hit.location.path}-${hit.entry.path}`}
                    value={`setting-${hit.location.path}-${hit.entry.path}`}
                    keywords={[entryHaystack(hit.entry)]}
                    onSelect={() => {
                      setOpen(false)
                      openSettingHome(navigate, settingHome(hit.location, recordPath(hit.entry.path)))
                    }}
                    className="min-h-control gap-2.5"
                  >
                    <TERM_ICON.settings aria-hidden className="text-muted-foreground" />
                    <span className="flex min-w-0 flex-1 items-center gap-2">
                      <span className="truncate">{hit.entry.label}</span>
                      {hit.entry.owner ? <OwnerBadge owner={hit.entry.owner} tip={false} /> : null}
                    </span>
                    <CommandShortcut className="max-w-9/20 truncate text-caption tracking-normal text-muted-foreground">
                      <PlaceTrail places={[serviceTitle(service), group, ...hit.entry.trail]} />
                    </CommandShortcut>
                  </CommandItem>
                )
              })}
              {settingsHits.length > MAX_SETTINGS_HITS ? (
                <CommandItem
                  value="index-overflow-settings"
                  keywords={[
                    searchValue(t("steward.shell.show-all-settings", { count: settingsHits.length }), "index"),
                  ]}
                  onSelect={() => {
                    setOpen(false)
                    void navigate({
                      to: "/system",
                      search: {
                        tab: "index",
                        q: settingsQuery.text || undefined,
                        state: settingsQuery.changedOnly ? "changed" : settingsQuery.envOnly ? "env" : undefined,
                        view: "fields",
                      },
                    })
                  }}
                  className="min-h-control gap-2.5 text-primary-text"
                >
                  <TERM_ICON.settings aria-hidden className="text-primary-text" />
                  <span className="min-w-0 flex-1 truncate">
                    {t("steward.shell.show-all-settings", { count: settingsHits.length })}
                  </span>
                </CommandItem>
              ) : null}
            </CommandGroup>
          </>
        ) : null}
        <TranslationHits search={search} open={open} onDone={() => setOpen(false)} />
      </CommandList>
    </CommandDialog>
  )
}

function HitDetail({ where, text }: { where?: string; text: string | null | undefined }) {
  const flat = (text ?? "").replace(/\s+/g, " ").trim()
  const short = flat.length > 40 ? `${flat.slice(0, 39)}…` : flat
  return (
    <CommandShortcut className="max-w-9/20 truncate text-caption tracking-normal text-muted-foreground max-sm:hidden">
      {[where, short].filter(Boolean).join(" ")}
    </CommandShortcut>
  )
}
