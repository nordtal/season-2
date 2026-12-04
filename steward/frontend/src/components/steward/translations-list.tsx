import {
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent,
  type ReactNode,
  type RefObject,
} from "react"
import { CaretRightIcon, PlusIcon, XIcon } from "@/components/ui/icons"

import type { TranslationBlock } from "@/lib/api"
import type { PageCard } from "@/lib/documents"
import type { TextGroup } from "@/lib/text-places"
import type { Area, Section } from "@/lib/translation-items"
import { choice, t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { EmptyState } from "@/components/steward/empty-state"
import { SearchField } from "@/components/steward/filter-bar"
import { ListRow } from "@/components/steward/list-row"
import { Segmented } from "@/components/steward/segmented"
import { DraftDot } from "@/components/steward/draft-dot"
import { ServiceName } from "@/components/steward/service-name"
import { Hint } from "@/components/steward/status"
import { SERVICE_ICON, TERM_ICON } from "@/components/steward/term-icons"
import { TranslationsFilterPopover } from "@/components/steward/translations-filters"
import { Button } from "@/components/ui/button"

/** A translation item with its area, section, kind, and computed status flags. */
export type WorkspaceItem = {
  id: string
  name: string
  trail: string[]
  card?: PageCard
  customBlock?: TranslationBlock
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
export type ListFilters = {
  includeSteward: boolean
  surface: TextGroup | undefined
  scope: "ALL" | "TEXTS" | "BLOCK"
  textSubtype: "TEXT" | "DOCUMENT" | undefined
  status: StatusFilter | undefined
}

export function matchesScope(kind: WorkspaceItem["itemKind"], scope: ListFilters["scope"]): boolean {
  return scope === "ALL" || (scope === "BLOCK" ? kind === "BLOCK" : kind !== "BLOCK")
}

export function matchesKind(kind: WorkspaceItem["itemKind"], { scope, textSubtype }: ListFilters): boolean {
  return matchesScope(kind, scope) && (textSubtype === undefined || kind === textSubtype)
}

/** Fixed 32 px row height for virtualised list items and section heads. */
const OVERSCAN = 6
const DEFAULT_VIEWPORT_HEIGHT = 640

type TranslationGroup = { id: string; label: string; items: WorkspaceItem[]; surface?: TextGroup }
type FlatRow = { kind: "section"; group: TranslationGroup } | { kind: "item"; item: WorkspaceItem; mixed: boolean }

export const COLLAPSED_GROUPS_KEY = "steward.translations.collapsed-groups.v1"

export function translationGroupId(item: WorkspaceItem): string {
  return `${item.area.id}:${item.section.label || item.section.id}`
}

export function readCollapsedGroups(): ReadonlySet<string> {
  try {
    const stored: unknown = JSON.parse(sessionStorage.getItem(COLLAPSED_GROUPS_KEY) ?? "[]")
    return new Set(Array.isArray(stored) ? stored.filter((key): key is string => typeof key === "string") : [])
  } catch {
    return new Set()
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

/**
 * Virtualised 32 px translations list with instant `/` search, scope switch, Filters popover,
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
  jumpSeq,
  collapsed,
  onToggleGroup,
  query,
  onQuery,
  filters,
  onFilters,
  onSelect,
  onMove,
  onNewBlock,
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
  jumpSeq?: number
  collapsed: ReadonlySet<string>
  onToggleGroup: (id: string) => void
  query: string
  onQuery: (next: string) => void
  filters: ListFilters
  onFilters: (next: ListFilters) => void
  onSelect: (item: WorkspaceItem) => void
  /** Selects `item` from the keyboard without leaving the list. */
  onMove: (item: WorkspaceItem) => void
  onNewBlock?: () => void
  onSearchKeyDown?: (event: KeyboardEvent<HTMLInputElement>) => void
  searchInputRef: RefObject<HTMLInputElement | null>
  listContainerRef: RefObject<HTMLDivElement | null>
}) {
  const scrollRef = useRef<HTMLDivElement>(null)
  const [scrollTop, setScrollTop] = useState(0)
  const [viewportHeight, setViewportHeight] = useState(0)
  const [rowHeight, setRowHeight] = useState(32)
  const [focusedRow, setFocusedRow] = useState<{ element: HTMLElement; group: string; id?: string; index: number }>()

  useEffect(() => {
    const element = scrollRef.current
    if (!element) return undefined
    const pointer = window.matchMedia("(pointer: coarse)")
    const update = () => {
      setViewportHeight(element.clientHeight)
      setRowHeight(pointer.matches ? 40 : 32)
    }
    update()
    pointer.addEventListener?.("change", update)
    const observer = typeof ResizeObserver === "undefined" ? undefined : new ResizeObserver(update)
    observer?.observe(element)
    return () => {
      pointer.removeEventListener?.("change", update)
      observer?.disconnect()
    }
  }, [])

  const flatRows = useMemo<FlatRow[]>(() => {
    const groups = new Map<string, TranslationGroup>()
    for (const item of filteredItems) {
      const id = translationGroupId(item)
      const group = groups.get(id)
      if (group) {
        group.items.push(item)
        if (group.surface !== item.surface) group.surface = undefined
      } else {
        groups.set(id, { id, label: item.section.label || item.area.label, items: [item], surface: item.surface })
      }
    }
    return [...groups.values()].flatMap((group): FlatRow[] => [
      { kind: "section", group },
      ...(!collapsed.has(group.id)
        ? group.items.map((item): FlatRow => ({ kind: "item", item, mixed: group.surface === undefined }))
        : []),
    ])
  }, [filteredItems, collapsed])

  // A row to focus once it is scrolled into the rendered window.
  const pendingFocus = useRef<{ index: number } | { id: string } | null>(null)
  const previousSelected = useRef<{ id: string; jumpSeq?: number } | undefined>(undefined)
  useEffect(() => {
    const previous = previousSelected.current
    const active = document.activeElement
    if (
      selectedId &&
      previous &&
      previous.id !== selectedId &&
      active instanceof HTMLElement &&
      active.closest<HTMLElement>("[data-row-id]")?.dataset.rowId === previous.id
    ) {
      pendingFocus.current = { id: selectedId }
    }
    if (!selectedId || (previous?.id === selectedId && previous.jumpSeq === jumpSeq)) return
    const element = scrollRef.current
    if (!element) return
    const rowIndex = flatRows.findIndex((row) => row.kind === "item" && row.item.id === selectedId)
    if (rowIndex < 0) return
    previousSelected.current = { id: selectedId, jumpSeq }
    const height = element.clientHeight || DEFAULT_VIEWPORT_HEIGHT
    const top = rowIndex * rowHeight
    if (jumpSeq !== undefined && previous?.jumpSeq !== jumpSeq) {
      element.scrollTop = Math.max(0, top - Math.floor(height / 2))
    } else if (top < element.scrollTop + rowHeight) {
      element.scrollTop = Math.max(0, top - rowHeight)
    } else if (top + rowHeight > element.scrollTop + height) {
      element.scrollTop = Math.max(0, top + rowHeight - height)
    }
    setScrollTop(element.scrollTop)
  }, [selectedId, jumpSeq, flatRows, rowHeight])

  const effectiveHeight = viewportHeight || DEFAULT_VIEWPORT_HEIGHT
  const totalHeight = flatRows.length * rowHeight
  const topIndex = Math.min(flatRows.length - 1, Math.floor(scrollTop / rowHeight))
  const startIndex = Math.max(0, topIndex - OVERSCAN)
  const endIndex = Math.min(flatRows.length, Math.ceil((scrollTop + effectiveHeight) / rowHeight) + OVERSCAN)
  const stickyIndex = flatRows.findLastIndex((row, index) => index <= topIndex && row.kind === "section")
  const nextHeader = flatRows.findIndex((row, index) => index > topIndex && row.kind === "section")
  const pinnedTop = nextHeader === -1 ? scrollTop : Math.min(scrollTop, (nextHeader - 1) * rowHeight)
  const focusedGroupIndex = focusedRow
    ? flatRows.findIndex((row) => row.kind === "section" && row.group.id === focusedRow.group)
    : -1
  const focusedItemIndex = focusedRow?.id
    ? flatRows.findIndex((row) => row.kind === "item" && row.item.id === focusedRow.id)
    : focusedGroupIndex
  const focusIndex =
    focusedItemIndex >= 0
      ? focusedItemIndex
      : focusedRow && collapsed.has(focusedRow.group) && focusedGroupIndex >= 0
        ? focusedGroupIndex
        : Math.min(focusedRow?.index ?? -1, flatRows.length - 1)
  const visibleRows = flatRows.flatMap((row, index) =>
    (index >= startIndex && index < endIndex) ||
    index === stickyIndex ||
    index === focusedGroupIndex ||
    index === focusIndex
      ? [{ row, index }]
      : [],
  )
  useLayoutEffect(() => {
    const pending = pendingFocus.current
    if (!pending) return
    const selector = "index" in pending ? `[data-row-index="${pending.index}"]` : `[data-row-id="${pending.id}"]`
    const button = scrollRef.current?.querySelector<HTMLElement>(`${selector} button`)
    if (!button) return
    pendingFocus.current = null
    button.focus({ preventScroll: true })
  })
  useLayoutEffect(() => {
    if (!focusedRow || focusedRow.element.isConnected) return
    const next = scrollRef.current?.querySelector<HTMLElement>(`[data-row-index="${focusIndex}"] button`)
    const target = next ?? searchInputRef.current
    target?.focus()
  }, [focusIndex, focusedRow, searchInputRef])

  function focusRow(index: number) {
    const element = scrollRef.current
    if (!element || index < 0 || index >= flatRows.length) return
    const top = index * rowHeight
    const height = element.clientHeight || DEFAULT_VIEWPORT_HEIGHT
    // The pinned group header covers the first row of the viewport.
    if (top < element.scrollTop + rowHeight) element.scrollTop = Math.max(0, top - rowHeight)
    else if (top + rowHeight > element.scrollTop + height) element.scrollTop = top + rowHeight - height
    setScrollTop(element.scrollTop)
    const rendered = element.querySelector<HTMLElement>(`[data-row-index="${index}"] button`)
    if (rendered) rendered.focus({ preventScroll: true })
    else pendingFocus.current = { index }
  }

  /** Arrow keys walk rows and group headers, Alt+arrows jump between groups, Home and End reach the ends. */
  function onRowKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (event.ctrlKey || event.metaKey || !(event.target instanceof HTMLElement)) return
    const element = event.target.closest<HTMLElement>("[data-row-index]")
    if (!element) return
    const index = Number(element.dataset.rowIndex)
    const row = flatRows[index]
    if (!row) return
    const groupStart = (from: number) => flatRows.findLastIndex((each, at) => at <= from && each.kind === "section")
    let target: number | undefined
    if (event.altKey) {
      if (event.key === "ArrowDown") target = flatRows.findIndex((each, at) => at > index && each.kind === "section")
      else if (event.key === "ArrowUp") target = groupStart(index - 1)
    } else if (event.key === "Home") target = 0
    else if (event.key === "End") target = flatRows.length - 1
    else if (row.kind === "section") {
      const closed = collapsed.has(row.group.id)
      if ((event.key === "ArrowLeft" && !closed) || (event.key === "ArrowRight" && closed)) {
        event.preventDefault()
        event.stopPropagation()
        toggleGroup(row.group.id, index * rowHeight, closed)
        return
      }
      if (event.key === "ArrowDown" || (event.key === "ArrowRight" && !closed)) target = index + 1
      else if (event.key === "ArrowUp") target = index - 1
    } else if (event.key === "ArrowLeft") target = groupStart(index)
    else if (event.key === "ArrowDown") target = index + 1
    else if (event.key === "ArrowUp") target = index - 1
    if (target === undefined || event.shiftKey) return
    event.preventDefault()
    event.stopPropagation()
    const next = flatRows[target]
    if (!next) return
    // A move onto an item row selects it as the list's own arrow keys do.
    if (next.kind === "item" && next.item.id !== selectedId) onMove(next.item)
    focusRow(target)
  }

  function toggleGroup(id: string, top: number, closed: boolean) {
    const element = scrollRef.current
    if (!closed && element && element.scrollTop > top) {
      element.scrollTop = top
      setScrollTop(top)
    }
    onToggleGroup(id)
  }

  // Cross-filter chip counts against the search-matched scope and the other active facets.
  const serviceCounts = useMemo(() => {
    const counts: Record<string, number> = {}
    for (const item of scopedItems) {
      if (filters.surface !== undefined && item.surface !== filters.surface) continue
      if (!matchesKind(item.itemKind, filters)) continue
      if (filters.status !== undefined && !matchesStatus(item.status, filters.status)) continue
      for (const name of item.services) {
        counts[name] = (counts[name] ?? 0) + 1
      }
    }
    return counts
  }, [scopedItems, filters])

  const surfaceCounts = useMemo(() => {
    const counts: Record<TextGroup, number> = { GAME: 0, DISCORD: 0, STEWARD: 0, VALUES: 0 }
    for (const item of scopedItems) {
      if (service !== undefined && !item.services.includes(service)) continue
      if (!matchesKind(item.itemKind, filters)) continue
      if (filters.status !== undefined && !matchesStatus(item.status, filters.status)) continue
      counts[item.surface]++
    }
    return counts
  }, [scopedItems, service, filters])

  const kindCounts = useMemo(() => {
    const counts: Record<"TEXT" | "DOCUMENT" | "BLOCK", number> = { TEXT: 0, DOCUMENT: 0, BLOCK: 0 }
    for (const item of scopedItems) {
      if (!matchesScope(item.itemKind, filters.scope)) continue
      if (service !== undefined && !item.services.includes(service)) continue
      if (filters.surface !== undefined && item.surface !== filters.surface) continue
      if (filters.status !== undefined && !matchesStatus(item.status, filters.status)) continue
      counts[item.itemKind]++
    }
    return counts
  }, [scopedItems, service, filters.surface, filters.scope, filters.status])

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
      if (!matchesKind(item.itemKind, filters)) continue
      if (item.status.changed) counts.CHANGED++
      if (item.status.missing) counts.MISSING++
      if (item.status.identical) counts.IDENTICAL++
      if (item.status.fallenBack) counts.FALLEN_BACK++
      if (item.status.draft) counts.DRAFT++
    }
    return counts
  }, [scopedItems, service, filters])

  const hasActiveFilter =
    service !== undefined ||
    filters.surface !== undefined ||
    filters.includeSteward ||
    filters.textSubtype !== undefined ||
    filters.status !== undefined

  const surfaces: TextGroup[] = filters.includeSteward
    ? ["GAME", "DISCORD", "STEWARD", "VALUES"]
    : ["GAME", "DISCORD", "VALUES"]
  const kinds: ("TEXT" | "DOCUMENT")[] = filters.scope === "BLOCK" ? [] : ["TEXT", "DOCUMENT"]
  const statuses: StatusFilter[] = ["DRAFT", "FALLEN_BACK", "MISSING", "IDENTICAL", "CHANGED"]
  const shownServices = availableServices.filter((name) => (serviceCounts[name] ?? 0) > 0 || service === name)
  const shownSurfaces = surfaces.filter((surface) => surfaceCounts[surface] > 0 || filters.surface === surface)
  const shownKinds = kinds.filter((kind) => kindCounts[kind] > 0 || filters.textSubtype === kind)
  const shownStatuses = statuses.filter((status) => statusCounts[status] > 0 || filters.status === status)
  const onlyStewardHidden =
    filters.scope === "ALL" &&
    flatRows.length === 0 &&
    !filters.includeSteward &&
    stewardCount > 0 &&
    query.trim() === "" &&
    !hasActiveFilter
  const clearAllFilters = () => {
    onService(undefined)
    onFilters({
      includeSteward: false,
      surface: undefined,
      scope: filters.scope,
      textSubtype: undefined,
      status: undefined,
    })
    searchInputRef.current?.focus()
  }

  const clearScope = () => {
    onFilters({ ...filters, scope: "ALL" })
    searchInputRef.current?.focus()
  }

  const activePills: { key: string; label: ReactNode; onRemove: () => void }[] = []
  if (filters.includeSteward) {
    activePills.push({
      key: "steward",
      label: t("steward.texts.steward-scope"),
      onRemove: () =>
        onFilters({
          ...filters,
          includeSteward: false,
          surface: filters.surface === "STEWARD" ? undefined : filters.surface,
        }),
    })
  }
  if (service !== undefined) {
    activePills.push({
      key: `service:${service}`,
      label: <ServiceName service={service} />,
      onRemove: () => onService(undefined),
    })
  }
  if (filters.surface !== undefined) {
    activePills.push({
      key: `surface:${filters.surface}`,
      label: t("steward.texts.group", { group: choice(filters.surface) }),
      onRemove: () => onFilters({ ...filters, surface: undefined }),
    })
  }
  if (filters.textSubtype !== undefined) {
    activePills.push({
      key: `kind:${filters.textSubtype}`,
      label: t("steward.texts.kind", { kind: choice(filters.textSubtype) }),
      onRemove: () => onFilters({ ...filters, textSubtype: undefined }),
    })
  }
  if (filters.status !== undefined) {
    activePills.push({
      key: `status:${filters.status}`,
      label: t("steward.texts.status", { status: choice(filters.status) }),
      onRemove: () => onFilters({ ...filters, status: undefined }),
    })
  }
  const facetCount = activePills.length

  return (
    <div ref={listContainerRef} className="flex h-full min-h-0 w-full flex-col bg-background">
      <div className="@container flex shrink-0 flex-col gap-1.5 border-b border-border p-2">
        <div className="flex items-center gap-1.5">
          <SearchField
            compact
            inputRef={searchInputRef}
            value={query}
            onValueChange={onQuery}
            onKeyDown={onSearchKeyDown}
            label={t("steward.texts.search")}
            placeholder={t("steward.texts.search")}
            shortcut="/"
          />
          <TranslationsFilterPopover
            facetCount={facetCount}
            stewardCount={stewardCount}
            filters={filters}
            onFilters={onFilters}
            service={service}
            onService={onService}
            shownServices={shownServices}
            serviceCounts={serviceCounts}
            shownSurfaces={shownSurfaces}
            surfaceCounts={surfaceCounts}
            shownKinds={shownKinds}
            kindCounts={kindCounts}
            shownStatuses={shownStatuses}
            statusCounts={statusCounts}
            filteredCount={filteredItems.length}
            hasActiveFilter={hasActiveFilter}
            onClearAll={clearAllFilters}
          />
        </div>
        <div className="flex min-w-0 flex-wrap items-center gap-1.5">
          <Segmented
            value={filters.scope}
            onChange={(next) =>
              onFilters({
                ...filters,
                scope: next,
                textSubtype: next === "TEXTS" ? filters.textSubtype : undefined,
              })
            }
            ariaLabel={t("steward.texts.kind-label")}
            className="min-w-0 flex-nowrap [&_button]:px-1.5"
            options={[
              { value: "ALL", label: t("steward.texts.scope-all") },
              { value: "TEXTS", label: t("steward.texts.scope-texts") },
              { value: "BLOCK", label: t("steward.texts.scope-blocks") },
            ]}
          />
          <span
            aria-label={t("steward.texts.count", { count: filteredItems.length })}
            className="text-caption tabular-nums text-muted-foreground"
          >
            {filteredItems.length}
          </span>
          {onNewBlock ? (
            <Button type="button" variant="outline" size="xs" className="ms-auto shrink-0 px-1.5" onClick={onNewBlock}>
              <PlusIcon aria-hidden />
              {t("steward.texts.new-block")}
            </Button>
          ) : null}
        </div>

        {activePills.length > 0 ? (
          <div className="flex flex-wrap items-center gap-1">
            {activePills.map((pill) => (
              <button
                key={pill.key}
                type="button"
                onClick={() => {
                  pill.onRemove()
                  searchInputRef.current?.focus()
                }}
                className="inline-flex h-6 items-center gap-1 rounded-md pointer-coarse:h-10 border border-border bg-control px-1.5 text-badge text-foreground transition-colors hover:bg-control-hover focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
              >
                <span className="truncate">{pill.label}</span>
                <XIcon aria-hidden className="size-3 shrink-0 text-muted-foreground" />
              </button>
            ))}
            <Button type="button" variant="ghost" size="xs" onClick={clearAllFilters}>
              {t("steward.texts.clear-filters")}
            </Button>
          </div>
        ) : null}
      </div>

      <div
        ref={scrollRef}
        data-slot="translations-virtual-list"
        onScroll={(event) => setScrollTop(event.currentTarget.scrollTop)}
        onKeyDown={onRowKeyDown}
        onFocusCapture={(event) => {
          const row = event.target.closest<HTMLElement>("[data-row-index]")
          const group = row?.dataset.groupId
          if (row && group !== undefined) {
            setFocusedRow({ element: event.target, group, id: row.dataset.rowId, index: Number(row.dataset.rowIndex) })
          }
        }}
        onBlurCapture={(event) => {
          if (event.relatedTarget) setFocusedRow(undefined)
        }}
        className="relative min-h-0 flex-1 overflow-y-auto"
      >
        {flatRows.length === 0 ? (
          <div className="p-4">
            <EmptyState
              title={
                query.trim() !== "" || hasActiveFilter || filters.scope !== "ALL"
                  ? t("steward.settings.no-match")
                  : t("steward.texts.none")
              }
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
                ) : (
                  <div className="flex flex-wrap justify-center gap-2">
                    {query.trim() ? (
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        onClick={() => {
                          onQuery("")
                          searchInputRef.current?.focus()
                        }}
                      >
                        {t("steward.settings.clear-search")}
                      </Button>
                    ) : null}
                    {hasActiveFilter ? (
                      <Button type="button" variant="outline" size="sm" onClick={clearAllFilters}>
                        {t("steward.texts.clear-filters")}
                      </Button>
                    ) : null}
                    {filters.scope !== "ALL" ? (
                      <Button type="button" variant="outline" size="sm" onClick={clearScope}>
                        {t("steward.texts.show-all")}
                      </Button>
                    ) : null}
                  </div>
                )
              }
            />
          </div>
        ) : (
          <div
            role="list"
            aria-label={t("steward.shell.page", { page: "translations" })}
            className="relative w-full"
            style={{ height: totalHeight }}
          >
            {visibleRows.map(({ row, index }) => {
              const top = index * rowHeight
              if (row.kind === "section") {
                const { group } = row
                const pinned = index === stickyIndex
                const closed = collapsed.has(group.id)
                const drafts = closed ? group.items.filter((item) => item.status.draft).length : 0
                const missing = closed && group.items.some((item) => item.status.missing)
                const problems = missing || (closed && group.items.some((item) => item.status.fallenBack))
                return (
                  <div
                    key={group.id}
                    data-group-id={group.id}
                    data-row-index={index}
                    role="listitem"
                    className={cn("absolute inset-x-0 bg-card", pinned && "z-10")}
                    style={{ transform: `translateY(${pinned ? pinnedTop : top}px)`, height: rowHeight }}
                  >
                    <button
                      type="button"
                      aria-expanded={!closed}
                      onClick={() => toggleGroup(group.id, top, closed)}
                      className="flex h-full w-full items-center gap-1.5 border-y border-border px-2 text-start text-caption font-medium text-muted-foreground outline-none hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset"
                    >
                      <CaretRightIcon aria-hidden className={cn("size-3.5 shrink-0", !closed && "rotate-90")} />
                      {group.surface ? (
                        <>
                          <SurfaceIcon surface={group.surface} />
                          <span className="sr-only">{t("steward.texts.group", { group: choice(group.surface) })}</span>
                        </>
                      ) : null}
                      <span className="min-w-0 flex-1 truncate">{group.label}</span>
                      {drafts ? <DraftDot label={t("steward.texts.status", { status: choice("DRAFT") })} /> : null}
                      {problems ? (
                        <span
                          role="img"
                          aria-label={t("steward.texts.status", {
                            status: choice(missing ? "MISSING" : "FALLEN_BACK"),
                          })}
                          className="size-2 rounded-full bg-warning"
                        />
                      ) : null}
                      <span className="tabular-nums">{group.items.length}</span>
                    </button>
                  </div>
                )
              }
              const { item } = row
              const selected = item.id === selectedId
              return (
                <div
                  key={item.id}
                  data-group-id={translationGroupId(item)}
                  data-row-index={index}
                  role="listitem"
                  data-row-id={item.id}
                  className="absolute right-0 left-0 px-1.5"
                  style={{ transform: `translateY(${top}px)` }}
                >
                  <ListRow
                    selected={selected}
                    aria-label={
                      row.mixed
                        ? `${item.name} (${t("steward.texts.group", { group: choice(item.surface) })})`
                        : item.name
                    }
                    onClick={() => onSelect(item)}
                    leading={row.mixed ? <SurfaceIcon surface={item.surface} /> : undefined}
                    trailing={<StatusDots flags={item.status} />}
                    className="h-row min-h-row py-0 text-label pointer-coarse:h-10"
                  >
                    <Highlighted text={item.name} query={query} />
                  </ListRow>
                </div>
              )
            })}
          </div>
        )}
      </div>
    </div>
  )
}
