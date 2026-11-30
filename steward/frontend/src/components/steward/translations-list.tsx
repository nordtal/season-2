import { useEffect, useMemo, useRef, useState, type KeyboardEvent, type ReactNode, type RefObject } from "react"
import { CaretRightIcon } from "@/components/ui/icons"

import type { BlockUses, Document, DocumentPart, TranslationStatus } from "@/lib/api"
import { documentId, documentOf, sharedPartId, type PageCard } from "@/lib/documents"
import { ENGLISH, overrideOf, packagedOf, type Language } from "@/lib/message-text"
import { isBuildingBlock, type TextGroup } from "@/lib/text-places"
import { documentWords, type Area, type Item, type Section } from "@/lib/translation-items"
import { choice, t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { ComponentCount, DocumentMarks } from "@/components/steward/document-editor"
import { EmptyState } from "@/components/steward/empty-state"
import { SearchField } from "@/components/steward/filter-bar"
import { ListRow } from "@/components/steward/list-row"
import type { MessageDraft } from "@/components/steward/message-editor/message-editor"
import { DraftDot } from "@/components/steward/settings-view"
import { ServiceName } from "@/components/steward/service-name"
import { Hint, StatusBadge } from "@/components/steward/status"
import { SERVICE_ICON, TERM_ICON } from "@/components/steward/term-icons"
import { Pills, type TextsModel } from "@/components/steward/texts"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Switch } from "@/components/ui/switch"

/** A translation item with its area, section, kind, and computed status flags. */
export type WorkspaceItem = Item & {
  area: Area
  section: Section
  surface: TextGroup
  services: string[]
  itemKind: "TEXT" | "DOCUMENT" | "BLOCK"
  status: ItemStatusFlags
  haystack: string
}

export type ItemStatusFlags = {
  changed: boolean
  missing: boolean
  identical: boolean
  fallenBack: boolean
  draft: boolean
}

export type StatusFilter = "CHANGED" | "MISSING" | "IDENTICAL" | "FALLEN_BACK" | "DRAFT"
export type KindFilter = "TEXT" | "DOCUMENT" | "BLOCK"

export type ListFilters = {
  includeSteward: boolean
  surface: TextGroup | undefined
  kind: KindFilter | undefined
  status: StatusFilter | undefined
}

/** Fixed 32 px row height for virtualised list items and section heads. */
const ROW_HEIGHT = 32
const OVERSCAN = 6
const DEFAULT_VIEWPORT_HEIGHT = 640

type FlatRow = { kind: "section"; id: string; label: string; count: number } | { kind: "item"; item: WorkspaceItem }

/** Combines server status metadata with local draft state for one item. */
export function statusFlagsOf(
  server: TranslationStatus | undefined,
  draft: boolean,
  fallbackFromApi: boolean,
  missingFallback: boolean,
): ItemStatusFlags {
  return {
    changed: server?.changed ?? false,
    missing: server ? server.missing : missingFallback,
    identical: server?.identical ?? false,
    fallenBack: server ? server.fallenBack : fallbackFromApi,
    draft,
  }
}

export function matchesStatus(flags: ItemStatusFlags, filter: StatusFilter): boolean {
  if (filter === "CHANGED") return flags.changed
  if (filter === "MISSING") return flags.missing
  if (filter === "IDENTICAL") return flags.identical
  if (filter === "FALLEN_BACK") return flags.fallenBack
  return flags.draft
}

/** Highlights case-insensitive query occurrences inside a single-line title. */
function Highlighted({ text, query }: { text: string; query: string }) {
  const needle = query.trim()
  if (!needle) return <>{text}</>
  const lower = text.toLowerCase()
  const lowerNeedle = needle.toLowerCase()
  const parts: ReactNode[] = []
  let cursor = 0
  let matchIndex = lower.indexOf(lowerNeedle, cursor)
  while (matchIndex >= 0) {
    if (matchIndex > cursor) parts.push(text.slice(cursor, matchIndex))
    parts.push(
      <mark key={matchIndex} className="rounded-sm bg-control-hover px-0.5 font-medium text-foreground">
        {text.slice(matchIndex, matchIndex + needle.length)}
      </mark>,
    )
    cursor = matchIndex + needle.length
    matchIndex = lower.indexOf(lowerNeedle, cursor)
  }
  if (cursor < text.length) parts.push(text.slice(cursor))
  return <>{parts}</>
}

function SurfaceIcon({ surface }: { surface: TextGroup }) {
  const Icon =
    surface === "GAME"
      ? SERVICE_ICON.smp
      : surface === "DISCORD"
        ? SERVICE_ICON["discord-bot"]
        : surface === "STEWARD"
          ? SERVICE_ICON.steward
          : TERM_ICON.item
  return <Icon aria-hidden className="size-3.5 text-muted-foreground" />
}

function StatusDots({ flags }: { flags: ItemStatusFlags }) {
  const dots: { key: string; label: string; color: string }[] = []
  if (flags.draft) {
    dots.push({
      key: "draft",
      label: t("steward.texts.status", { status: choice("DRAFT") }),
      color: "bg-primary",
    })
  }
  if (flags.fallenBack) {
    dots.push({
      key: "fallen-back",
      label: t("steward.texts.status", { status: choice("FALLEN_BACK") }),
      color: "bg-destructive",
    })
  }
  if (flags.missing) {
    dots.push({
      key: "missing",
      label: t("steward.texts.status", { status: choice("MISSING") }),
      color: "bg-warning",
    })
  }
  if (flags.identical) {
    dots.push({
      key: "identical",
      label: t("steward.texts.status", { status: choice("IDENTICAL") }),
      color: "bg-muted-foreground",
    })
  }
  if (flags.changed && !flags.draft && !flags.fallenBack) {
    dots.push({
      key: "changed",
      label: t("steward.texts.status", { status: choice("CHANGED") }),
      color: "bg-muted-foreground",
    })
  }
  if (dots.length === 0) return null
  return (
    <span className="flex shrink-0 items-center gap-1">
      {dots.map((dot) => (
        <Hint key={dot.key} tip={dot.label}>
          <span role="img" aria-label={dot.label} className={cn("size-2 rounded-full", dot.color)} />
        </Hint>
      ))}
    </span>
  )
}

function FilterChip({
  active,
  label,
  count,
  onClick,
}: {
  active: boolean
  label: ReactNode
  count: number
  onClick: () => void
}) {
  return (
    <button
      type="button"
      aria-pressed={active}
      onClick={onClick}
      className={cn(
        "inline-flex h-6 items-center gap-1 rounded-md border px-1.5 text-badge font-medium transition-colors focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none",
        active
          ? "border-primary bg-control text-foreground"
          : "border-border bg-card text-muted-foreground hover:bg-control hover:text-foreground",
      )}
    >
      <span className="truncate">{label}</span>
      <span className="tabular-nums opacity-80">{count}</span>
    </button>
  )
}

/**
 * Virtualised 32 px translations list with instant `/` search, Steward UI scope toggle, filter chips with counts,
 * and sticky section headers. Renders at most ~30 DOM rows regardless of total item count.
 */
export function TranslationsList({
  scopedItems,
  filteredItems,
  availableServices,
  service,
  onService,
  stewardCount,
  selectedId,
  query,
  onQuery,
  filters,
  onFilters,
  onSelect,
  onSearchKeyDown,
  searchInputRef,
  listContainerRef,
}: {
  scopedItems: WorkspaceItem[]
  filteredItems: WorkspaceItem[]
  availableServices: string[]
  service: string | undefined
  onService: (next: string | undefined) => void
  stewardCount: number
  selectedId: string | undefined
  query: string
  onQuery: (next: string) => void
  filters: ListFilters
  onFilters: (next: ListFilters) => void
  onSelect: (item: WorkspaceItem) => void
  onSearchKeyDown?: (event: KeyboardEvent<HTMLInputElement>) => void
  searchInputRef: RefObject<HTMLInputElement | null>
  listContainerRef: RefObject<HTMLDivElement | null>
}) {
  const scrollRef = useRef<HTMLDivElement>(null)
  const [scrollTop, setScrollTop] = useState(0)
  const [viewportHeight, setViewportHeight] = useState(0)

  useEffect(() => {
    const element = scrollRef.current
    if (!element) return undefined
    const update = () => setViewportHeight(element.clientHeight)
    update()
    if (typeof ResizeObserver === "undefined") return undefined
    const observer = new ResizeObserver(update)
    observer.observe(element)
    return () => observer.disconnect()
  }, [])

  // Flatten filtered items into sticky section heads + 32 px item rows.
  const flatRows = useMemo<FlatRow[]>(() => {
    const rows: FlatRow[] = []
    let currentGroupKey: string | null = null
    let groupStartIndex = -1
    let groupCount = 0

    const flush = () => {
      if (groupStartIndex >= 0) {
        const header = rows[groupStartIndex]
        if (header && header.kind === "section") header.count = groupCount
      }
    }

    for (const item of filteredItems) {
      const label = item.section.label || item.area.label
      const key = `${item.area.id}:${label}`
      if (key !== currentGroupKey) {
        flush()
        currentGroupKey = key
        groupStartIndex = rows.length
        groupCount = 0
        rows.push({ kind: "section", id: key, label, count: 0 })
      }
      rows.push({ kind: "item", item })
      groupCount++
    }
    flush()
    return rows
  }, [filteredItems])

  // Keep the selected row scrolled into view when navigating by keyboard or jumping from the command palette.
  const previousSelected = useRef<string | undefined>(undefined)
  useEffect(() => {
    if (!selectedId || previousSelected.current === selectedId) return
    previousSelected.current = selectedId
    const element = scrollRef.current
    if (!element) return
    const rowIndex = flatRows.findIndex((row) => row.kind === "item" && row.item.id === selectedId)
    if (rowIndex < 0) return
    const height = element.clientHeight || DEFAULT_VIEWPORT_HEIGHT
    const currentScroll = element.scrollTop
    const rowTop = rowIndex * ROW_HEIGHT
    const rowBottom = rowTop + ROW_HEIGHT
    // Account for the sticky header height (ROW_HEIGHT) at the top of the viewport.
    if (rowTop < currentScroll + ROW_HEIGHT) {
      element.scrollTop = Math.max(0, rowTop - ROW_HEIGHT)
    } else if (rowBottom > currentScroll + height) {
      element.scrollTop = Math.max(0, rowBottom - height)
    }
  }, [selectedId, flatRows])

  const effectiveHeight = viewportHeight || DEFAULT_VIEWPORT_HEIGHT
  const totalHeight = flatRows.length * ROW_HEIGHT
  const startIndex = Math.max(0, Math.floor(scrollTop / ROW_HEIGHT) - OVERSCAN)
  const endIndex = Math.min(flatRows.length, Math.ceil((scrollTop + effectiveHeight) / ROW_HEIGHT) + OVERSCAN)
  const visibleRows = flatRows.slice(startIndex, endIndex)

  // Current sticky section head for the topmost scrolled row.
  const stickySection = useMemo(() => {
    if (flatRows.length === 0) return null
    const topIndex = Math.min(flatRows.length - 1, Math.max(0, Math.floor(scrollTop / ROW_HEIGHT)))
    for (let i = topIndex; i >= 0; i--) {
      const row = flatRows[i]
      if (row && row.kind === "section") return row
    }
    return null
  }, [flatRows, scrollTop])

  // Cross-filter chip counts against the search-matched scope and the other active facets.
  const serviceCounts = useMemo(() => {
    const counts: Record<string, number> = {}
    for (const item of scopedItems) {
      if (filters.surface !== undefined && item.surface !== filters.surface) continue
      if (filters.kind !== undefined && item.itemKind !== filters.kind) continue
      if (filters.status !== undefined && !matchesStatus(item.status, filters.status)) continue
      for (const name of item.services) {
        counts[name] = (counts[name] ?? 0) + 1
      }
    }
    return counts
  }, [scopedItems, filters.surface, filters.kind, filters.status])

  const surfaceCounts = useMemo(() => {
    const counts: Record<TextGroup, number> = { GAME: 0, DISCORD: 0, STEWARD: 0, VALUES: 0 }
    for (const item of scopedItems) {
      if (service !== undefined && !item.services.includes(service)) continue
      if (filters.kind !== undefined && item.itemKind !== filters.kind) continue
      if (filters.status !== undefined && !matchesStatus(item.status, filters.status)) continue
      counts[item.surface]++
    }
    return counts
  }, [scopedItems, service, filters.kind, filters.status])

  const kindCounts = useMemo(() => {
    const counts: Record<KindFilter, number> = { TEXT: 0, DOCUMENT: 0, BLOCK: 0 }
    for (const item of scopedItems) {
      if (service !== undefined && !item.services.includes(service)) continue
      if (filters.surface !== undefined && item.surface !== filters.surface) continue
      if (filters.status !== undefined && !matchesStatus(item.status, filters.status)) continue
      counts[item.itemKind]++
    }
    return counts
  }, [scopedItems, service, filters.surface, filters.status])

  const statusCounts = useMemo(() => {
    const counts: Record<StatusFilter, number> = {
      CHANGED: 0,
      MISSING: 0,
      IDENTICAL: 0,
      FALLEN_BACK: 0,
      DRAFT: 0,
    }
    for (const item of scopedItems) {
      if (service !== undefined && !item.services.includes(service)) continue
      if (filters.surface !== undefined && item.surface !== filters.surface) continue
      if (filters.kind !== undefined && item.itemKind !== filters.kind) continue
      if (item.status.changed) counts.CHANGED++
      if (item.status.missing) counts.MISSING++
      if (item.status.identical) counts.IDENTICAL++
      if (item.status.fallenBack) counts.FALLEN_BACK++
      if (item.status.draft) counts.DRAFT++
    }
    return counts
  }, [scopedItems, service, filters.surface, filters.kind])

  const hasActiveFilter =
    service !== undefined || filters.surface !== undefined || filters.kind !== undefined || filters.status !== undefined

  const surfaces: TextGroup[] = filters.includeSteward ? ["GAME", "DISCORD", "STEWARD"] : ["GAME", "DISCORD"]
  const kinds: KindFilter[] = ["TEXT", "DOCUMENT", "BLOCK"]
  const statuses: StatusFilter[] = ["DRAFT", "FALLEN_BACK", "MISSING", "IDENTICAL", "CHANGED"]
  const shownServices = availableServices.filter((name) => (serviceCounts[name] ?? 0) > 0 || service === name)
  const shownSurfaces = surfaces.filter((surface) => surfaceCounts[surface] > 0 || filters.surface === surface)
  const shownKinds = kinds.filter((kind) => kindCounts[kind] > 0 || filters.kind === kind)
  const showServiceGroup = shownServices.length > 0
  const showSurfaceGroup = shownSurfaces.length > 1 || filters.surface !== undefined
  const showKindGroup = shownKinds.length > 1 || filters.kind !== undefined
  const shownStatuses = statuses.filter((status) => statusCounts[status] > 0 || filters.status === status)
  const onlyStewardHidden =
    flatRows.length === 0 && !filters.includeSteward && stewardCount > 0 && query.trim() === "" && !hasActiveFilter

  return (
    <div ref={listContainerRef} className="flex h-full min-h-0 w-full flex-col bg-background">
      <div className="flex shrink-0 flex-col gap-1.5 border-b border-border p-2">
        <div className="flex">
          <SearchField
            inputRef={searchInputRef}
            value={query}
            onValueChange={onQuery}
            onKeyDown={onSearchKeyDown}
            label={t("steward.texts.search")}
            placeholder={t("steward.texts.search")}
            shortcut="/"
          />
        </div>

        {stewardCount > 0 ? (
          <div className="flex min-w-0 items-center justify-between gap-2">
            <label className="flex shrink-0 cursor-pointer items-center gap-1.5 text-caption text-muted-foreground select-none">
              <Switch
                size="sm"
                checked={filters.includeSteward}
                onCheckedChange={(checked) =>
                  onFilters({
                    ...filters,
                    includeSteward: checked,
                    surface: !checked && filters.surface === "STEWARD" ? undefined : filters.surface,
                  })
                }
                aria-label={t("steward.texts.steward-scope")}
              />
              <span>{t("steward.texts.steward-scope")}</span>
              <Badge variant="outline" className="h-4 px-1 text-badge tabular-nums text-muted-foreground">
                {stewardCount}
              </Badge>
            </label>
          </div>
        ) : null}

        {showServiceGroup ? (
          <div className="flex flex-wrap items-center gap-1" role="group" aria-label={t("steward.texts.service")}>
            {shownServices.map((name) => (
              <FilterChip
                key={name}
                active={service === name}
                label={<ServiceName service={name} />}
                count={serviceCounts[name] ?? 0}
                onClick={() => onService(service === name ? undefined : name)}
              />
            ))}
          </div>
        ) : null}

        {showSurfaceGroup || showKindGroup ? (
          <div className="flex flex-wrap items-center gap-1">
            {showSurfaceGroup ? (
              <div
                className="inline-flex flex-wrap items-center gap-1"
                role="group"
                aria-label={t("steward.texts.surface-label")}
              >
                {shownSurfaces.map((surface) => (
                  <FilterChip
                    key={surface}
                    active={filters.surface === surface}
                    label={t("steward.texts.group", { group: choice(surface) })}
                    count={surfaceCounts[surface]}
                    onClick={() =>
                      onFilters({ ...filters, surface: filters.surface === surface ? undefined : surface })
                    }
                  />
                ))}
              </div>
            ) : null}
            {showKindGroup ? (
              <div
                className="inline-flex flex-wrap items-center gap-1"
                role="group"
                aria-label={t("steward.texts.kind-label")}
              >
                {shownKinds.map((kind) => (
                  <FilterChip
                    key={kind}
                    active={filters.kind === kind}
                    label={t("steward.texts.kind", { kind: choice(kind) })}
                    count={kindCounts[kind]}
                    onClick={() => onFilters({ ...filters, kind: filters.kind === kind ? undefined : kind })}
                  />
                ))}
              </div>
            ) : null}
          </div>
        ) : null}

        {shownStatuses.length > 0 ? (
          <div className="flex flex-wrap items-center gap-1" role="group" aria-label={t("steward.texts.status-label")}>
            {shownStatuses.map((status) => (
              <FilterChip
                key={status}
                active={filters.status === status}
                label={t("steward.texts.status", { status: choice(status) })}
                count={statusCounts[status]}
                onClick={() => onFilters({ ...filters, status: filters.status === status ? undefined : status })}
              />
            ))}
          </div>
        ) : null}

        <div className="flex items-center justify-between gap-2 text-caption text-muted-foreground">
          <span className="tabular-nums">{t("steward.texts.count", { count: filteredItems.length })}</span>
          {hasActiveFilter ? (
            <Button
              type="button"
              variant="ghost"
              size="xs"
              onClick={() => {
                onService(undefined)
                onFilters({ ...filters, surface: undefined, kind: undefined, status: undefined })
              }}
            >
              {t("steward.texts.clear-filters")}
            </Button>
          ) : null}
        </div>
      </div>

      <div
        ref={scrollRef}
        data-slot="translations-virtual-list"
        onScroll={(event) => setScrollTop(event.currentTarget.scrollTop)}
        className="relative min-h-0 flex-1 overflow-y-auto"
      >
        {flatRows.length === 0 ? (
          <div className="p-4">
            <EmptyState
              title={query.trim() !== "" || hasActiveFilter ? t("steward.settings.no-match") : t("steward.texts.none")}
              action={
                onlyStewardHidden ? (
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    onClick={() => onFilters({ ...filters, includeSteward: true })}
                  >
                    {t("steward.texts.steward-scope")} ({stewardCount})
                  </Button>
                ) : undefined
              }
            />
          </div>
        ) : (
          <>
            {stickySection ? (
              <div
                aria-hidden
                className="sticky top-0 z-10 flex h-row items-center justify-between border-b border-border bg-card px-3 text-caption font-medium text-muted-foreground"
              >
                <span className="truncate">{stickySection.label}</span>
                <span className="shrink-0 tabular-nums">{stickySection.count}</span>
              </div>
            ) : null}
            <div
              role="list"
              aria-label={t("steward.shell.page", { page: "translations" })}
              className="relative w-full"
              style={{ height: Math.max(0, totalHeight - (stickySection ? ROW_HEIGHT : 0)) }}
            >
              {visibleRows.map((row, offsetIndex) => {
                const index = startIndex + offsetIndex
                const top = index * ROW_HEIGHT - (stickySection ? ROW_HEIGHT : 0)
                if (row.kind === "section") {
                  // Hide the very first section row at top=0 because the sticky header already shows it.
                  if (stickySection && index === 0 && scrollTop < ROW_HEIGHT) return null
                  return (
                    <div
                      key={row.id}
                      role="presentation"
                      className="absolute right-0 left-0 flex h-row items-center justify-between border-y border-border/60 bg-card/90 px-3 text-caption font-medium text-muted-foreground"
                      style={{ transform: `translateY(${top}px)` }}
                    >
                      <span className="truncate">{row.label}</span>
                      <span className="shrink-0 tabular-nums">{row.count}</span>
                    </div>
                  )
                }
                const { item } = row
                const selected = item.id === selectedId
                return (
                  <div
                    key={item.id}
                    role="listitem"
                    data-row-id={item.id}
                    className="absolute right-0 left-0 px-1.5"
                    style={{ transform: `translateY(${top}px)` }}
                  >
                    <ListRow
                      selected={selected}
                      aria-label={item.name}
                      onClick={() => onSelect(item)}
                      leading={<SurfaceIcon surface={item.surface} />}
                      trailing={<StatusDots flags={item.status} />}
                      className="h-row min-h-row py-0 text-label"
                    >
                      <Highlighted text={item.name} query={query} />
                    </ListRow>
                  </div>
                )
              })}
            </div>
          </>
        )}
      </div>
    </div>
  )
}

/** Compact breadcrumb trail for an open translation item. */
export function Trail({ labels }: { labels: string[] }) {
  if (labels.length === 0) return null
  return (
    <span className="flex min-w-0 flex-wrap items-center gap-1 text-caption text-muted-foreground">
      {labels.map((label, index) => (
        <span key={`${label}-${index}`} className="flex min-w-0 items-center gap-1">
          {index > 0 ? <CaretRightIcon aria-hidden className="size-3 shrink-0" /> : null}
          <span className="truncate">{label}</span>
        </span>
      ))}
    </span>
  )
}

/** Links to texts and documents that reference a building block or shared part. */
export function UsedInLinks({
  label,
  links,
  onOpen,
}: {
  label: string
  links: (WorkspaceItem | string)[]
  onOpen: (item: WorkspaceItem) => void
}) {
  if (links.length === 0) return null
  return (
    <div className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1">
      <span className="text-caption font-medium text-muted-foreground">{label}</span>
      <ul aria-label={label} className="flex min-w-0 flex-wrap gap-1">
        {links.map((link) => (
          <li key={typeof link === "string" ? link : link.id} className="min-w-0">
            {typeof link === "string" ? (
              <span className="text-caption text-muted-foreground">{link}</span>
            ) : (
              <Button type="button" variant="outline" size="xs" onClick={() => onOpen(link)} className="max-w-full">
                <span className="truncate">{link.name}</span>
              </Button>
            )}
          </li>
        ))}
      </ul>
    </div>
  )
}

/** Metadata badges for the open translation item's header. */
export function ItemMarks({
  model,
  item,
  language,
  uses,
}: {
  model: TextsModel
  item: WorkspaceItem
  language: Language
  uses: BlockUses | undefined
}) {
  const card = item.card
  const useTotal = uses ? uses.texts.length + uses.documents.length : undefined
  const docFor = (docCard: PageCard & { kind: "document" }): Document =>
    model.drafts[documentId(docCard.view.declaration)] ?? documentOf(docCard.view)
  const docLang: Language = card.kind === "document" && card.view.declaration.englishOnly ? ENGLISH : language
  return (
    <>
      {useTotal !== undefined ? (
        <Badge variant="outline" className="shrink-0 tabular-nums text-muted-foreground">
          {t("steward.texts.uses-count", { count: useTotal })}
        </Badge>
      ) : null}
      {card.kind === "shared" ? null : card.kind === "text" ? (
        isBuildingBlock(card.text.entry) ? null : (
          <Pills entry={card.text.entry} places={model.shared.places} />
        )
      ) : (
        <>
          <DocumentMarks view={card.view} />
          <ComponentCount view={card.view} draft={docFor(card)} language={docLang} />
        </>
      )}
      {card.kind === "text" && !card.text.entry.inBundle ? (
        <Badge variant="outline" className="shrink-0 text-muted-foreground">
          {t("steward.settings.not-in-bundle")}
        </Badge>
      ) : null}
      {item.status.fallenBack ? (
        <StatusBadge tone="down">{t("steward.texts.status", { status: choice("FALLEN_BACK") })}</StatusBadge>
      ) : null}
      {item.status.draft ? <DraftDot /> : null}
      {item.status.missing ? (
        <StatusBadge tone="warn">{t("steward.texts.status", { status: choice("MISSING") })}</StatusBadge>
      ) : null}
      {item.status.changed && card.kind === "text" && Object.keys(card.text.entry.overrides).length > 0 ? (
        <StatusBadge tone="idle">{t("steward.texts.status", { status: choice("CHANGED") })}</StatusBadge>
      ) : null}
    </>
  )
}

/** Builds the lowercase local search haystack for a translation item. */
export function haystackOf(item: Item, sectionLabel: string, areaLabel: string): string {
  const parts: string[] = [item.id, item.name, sectionLabel, areaLabel, ...item.trail]
  if (item.card.kind === "text") {
    const entry = item.card.text.entry
    parts.push(entry.bundle, entry.key)
    for (const variants of Object.values(entry.texts)) parts.push(...variants)
    for (const variants of Object.values(entry.overrides)) parts.push(...variants)
  } else if (item.card.kind === "document") {
    parts.push(item.card.view.declaration.name, item.card.view.declaration.area)
    const doc = documentOf(item.card.view)
    parts.push(documentWords(doc, ENGLISH), documentWords(doc, "de"))
  } else {
    parts.push(item.card.shared.name)
  }
  return parts.join("\n").toLowerCase()
}

/** Recomputes missing/identical status flags live from an unsaved short-text draft. */
export function liveDraftStatus(
  base: ItemStatusFlags,
  item: Item,
  entryDraft: MessageDraft | undefined,
  languagesOf: (bundle: string) => Language[],
): ItemStatusFlags {
  if (item.card.kind !== "text" || !entryDraft) return base
  const entry = item.card.text.entry
  const entryLanguages = languagesOf(entry.bundle)
  const primaryOf = (lang: Language) => {
    const typed = entryDraft[lang]
    const packaged = packagedOf(entry, lang)
    const override = overrideOf(entry, lang)
    const variants = typed === undefined ? (override ?? packaged) : (typed ?? packaged)
    return variants[0] ?? ""
  }
  const enPrimary = primaryOf(ENGLISH)
  const missing = entryLanguages.some((lang) => primaryOf(lang).trim() === "")
  const identical = entryLanguages.some(
    (lang) =>
      lang !== ENGLISH && primaryOf(lang).trim() !== "" && enPrimary.trim() !== "" && primaryOf(lang) === enPrimary,
  )
  return { ...base, missing, identical }
}

export function sharedPartFor(model: TextsModel, card: PageCard & { kind: "shared" }): DocumentPart {
  return model.drafts[sharedPartId(card.shared.name)]?.parts[0] ?? card.shared.part
}

export function documentFor(model: TextsModel, card: PageCard & { kind: "document" }): Document {
  return model.drafts[documentId(card.view.declaration)] ?? documentOf(card.view)
}

/** Tracks a media query. Using `max-width` keeps jsdom (where `matchMedia` always returns false) on desktop layout. */
export function useMaxWidth(maxPx: number): boolean {
  const query = `(max-width: ${maxPx}px)`
  const [matches, setMatches] = useState(() =>
    typeof window !== "undefined" && typeof window.matchMedia === "function" ? window.matchMedia(query).matches : false,
  )
  useEffect(() => {
    if (typeof window === "undefined" || typeof window.matchMedia !== "function") return undefined
    const media = window.matchMedia(query)
    const update = () => setMatches(media.matches)
    update()
    media.addEventListener("change", update)
    return () => media.removeEventListener("change", update)
  }, [query])
  return matches
}
