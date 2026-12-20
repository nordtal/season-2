import { useCallback, useEffect, useEffectEvent, useMemo, useRef, useState, type KeyboardEvent } from "react"

import type { TranslationHit } from "@/lib/api"
import { type Language } from "@/lib/message-text"
import { useTranslationSearch } from "@/lib/queries"
import { hitItemId } from "@/lib/translation-items"
import type { Highlight, Target } from "@/components/steward/settings-view"
import {
  COLLAPSED_GROUPS_KEY,
  matchesKind,
  matchesScope,
  matchesStatus,
  readCollapsedGroups,
  translationGroupId,
  type ListFilters,
  type WorkspaceItem,
} from "@/components/steward/translations-list"
import { openState } from "@/components/steward/translations-preview-pane"

/** Where the page stands: the area listed and the document or text open, each by its id. */
export type TranslationsState = { area?: string; document?: string; text?: string }
export type StateOptions = { replace?: boolean; clearService?: boolean }

export type FilteredPosition = { openId: string; index: number; nextId: string | undefined }

/** Adjusts `filters` so `item` is visible without dropping unrelated active filters. */
export function filtersForItem(filters: ListFilters, item: WorkspaceItem): ListFilters {
  const next = { ...filters }
  if (item.surface === "STEWARD") next.includeSteward = true
  if (next.surface !== undefined && next.surface !== item.surface) next.surface = undefined
  if (next.status !== undefined && !matchesStatus(item.status, next.status)) next.status = undefined
  if (!matchesScope(item.itemKind, next.scope)) next.scope = "ALL"
  if (next.textSubtype !== undefined && next.textSubtype !== item.itemKind) next.textSubtype = undefined
  return next
}

/** Returns a collapsed-group set with `item`'s group expanded. */
export function expandGroup(collapsed: ReadonlySet<string>, item: WorkspaceItem): ReadonlySet<string> {
  const group = translationGroupId(item)
  if (!collapsed.has(group)) return collapsed
  const expanded = new Set(collapsed)
  expanded.delete(group)
  return expanded
}

/** Filters workspace items by service, surface, kind and status. */
export function filterWorkspaceItems(
  items: WorkspaceItem[],
  filters: ListFilters,
  service: string | undefined,
): WorkspaceItem[] {
  return items.filter((item) => {
    if (service !== undefined && !item.services.includes(service)) return false
    if (filters.surface !== undefined && item.surface !== filters.surface) return false
    if (!matchesKind(item.itemKind, filters)) return false
    if (filters.status !== undefined && !matchesStatus(item.status, filters.status)) return false
    return true
  })
}

/** Filters `scopedItems` against the query text and optional server search hits. */
export function matchQueryItems(
  scopedItems: WorkspaceItem[],
  query: string,
  hits: readonly TranslationHit[] | undefined,
): WorkspaceItem[] {
  const trimmed = query.trim().toLowerCase()
  if (!trimmed) return scopedItems
  const serverIds = hits ? new Set(hits.map(hitItemId)) : null
  return scopedItems.filter((item) => item.haystack.includes(trimmed) || Boolean(serverIds?.has(item.id)))
}

/** Returns the next visible item when stepping by `delta` across expanded groups. */
export function nextVisibleSelection(
  filteredItems: WorkspaceItem[],
  collapsed: ReadonlySet<string>,
  openId: string | undefined,
  delta: -1 | 1,
): WorkspaceItem | undefined {
  const visible = filteredItems.filter((item) => !collapsed.has(translationGroupId(item)))
  const currentIndex = visible.findIndex((item) => item.id === openId)
  const nextIndex = currentIndex < 0 ? 0 : Math.min(visible.length - 1, Math.max(0, currentIndex + delta))
  const next = visible[nextIndex]
  return next && next.id !== openId ? next : undefined
}

/** Picks the successor item for Save and next, falling back to `lastPos` if the saved item left the filter. */
export function nextFilteredAfterSave(
  filteredItems: WorkspaceItem[],
  openId: string | undefined,
  lastPos: FilteredPosition | null,
): WorkspaceItem | undefined {
  if (filteredItems.length === 0) return undefined
  const currentIndex = openId ? filteredItems.findIndex((item) => item.id === openId) : -1
  if (currentIndex >= 0) return filteredItems[currentIndex + 1] ?? filteredItems[0]
  if (openId && lastPos?.openId === openId) {
    return (
      (lastPos.nextId ? filteredItems.find((item) => item.id === lastPos.nextId) : undefined) ??
      filteredItems[lastPos.index] ??
      filteredItems[0]
    )
  }
  return filteredItems[0]
}

/** Holds translations search, filter, collapsed-group, and keyboard selection state. */
export function useTranslationsViewState({
  allItems,
  blocksPending,
  service,
  onService,
  state,
  onState,
  target,
  setLanguage,
  onRevealTarget,
  focusEditor,
}: {
  allItems: WorkspaceItem[]
  blocksPending: boolean
  service: string | undefined
  onService: (service: string | undefined) => void
  state: TranslationsState
  onState: (next: TranslationsState, options?: StateOptions) => void
  target: Target | null
  setLanguage: (language: Language) => void
  onRevealTarget: () => void
  focusEditor: () => void
}) {
  const [query, setQuery] = useState("")
  const [highlight, setHighlight] = useState<Highlight | null>(null)
  const [filters, setFilters] = useState<ListFilters>({
    includeSteward: state.area === "STEWARD" || (state.text?.startsWith("steward/") ?? false),
    surface: undefined,
    scope: "ALL",
    textSubtype: undefined,
    status: undefined,
  })
  const [persistedCollapsed, setPersistedCollapsed] = useState(readCollapsedGroups)
  const [overrideCollapsed, setOverrideCollapsed] = useState<ReadonlySet<string>>(() => new Set())
  const autoExpand = query.trim() !== "" || filters.status !== undefined
  const [wasAutoExpanded, setWasAutoExpanded] = useState(autoExpand)
  if (wasAutoExpanded !== autoExpand) {
    setWasAutoExpanded(autoExpand)
    setOverrideCollapsed(new Set())
  }
  const collapsed = autoExpand ? overrideCollapsed : persistedCollapsed
  const setCollapsed = autoExpand ? setOverrideCollapsed : setPersistedCollapsed
  useEffect(() => {
    try {
      sessionStorage.setItem(COLLAPSED_GROUPS_KEY, JSON.stringify([...persistedCollapsed]))
    } catch {
      // The current workspace still keeps the groups when storage is disabled.
    }
  }, [persistedCollapsed])

  const stewardCount = useMemo(() => allItems.filter((item) => item.surface === "STEWARD").length, [allItems])
  const scopedItems = useMemo(
    () => (filters.includeSteward ? allItems : allItems.filter((item) => item.surface !== "STEWARD")),
    [allItems, filters.includeSteward],
  )
  const searched = useTranslationSearch(query)
  const openId = state.document ?? state.text
  const [initialLink, setInitialLink] = useState(openId)
  const [seenTarget, setSeenTarget] = useState<number>()
  const [jumpSeq, setJumpSeq] = useState(0)
  const [routeJump, setRouteJump] = useState<{ state: TranslationsState; options: StateOptions }>()

  const revealItem = useCallback(
    (item: WorkspaceItem) => {
      const next = filtersForItem(filters, item)
      const needle = query.trim().toLowerCase()
      const clearQuery =
        needle !== "" && !item.haystack.includes(needle) && !searched.data?.some((hit) => hitItemId(hit) === item.id)
      if (clearQuery) setQuery("")
      setFilters(next)
      const nextAutoExpand = (needle !== "" && !clearQuery) || next.status !== undefined
      const update = nextAutoExpand ? setOverrideCollapsed : setPersistedCollapsed
      update((previous) => expandGroup(previous, item))
      setJumpSeq((seq) => seq + 1)
      return service !== undefined && !item.services.includes(service)
    },
    [filters, query, searched.data, service],
  )

  const hit = target && seenTarget !== target.seq ? allItems.find((item) => item.id === target.id) : undefined
  const linked = initialLink === openId ? allItems.find((item) => item.id === initialLink) : undefined
  if (target && hit) {
    setSeenTarget(target.seq)
    setInitialLink(undefined)
    if (target.language) setLanguage(target.language)
    onRevealTarget()
    setHighlight({ id: target.id, seq: target.seq, language: target.language })
    setRouteJump({ state: openState(hit), options: { clearService: revealItem(hit) } })
  } else if (linked) {
    setInitialLink(undefined)
    if (revealItem(linked)) setRouteJump({ state: {}, options: { clearService: true, replace: true } })
  }
  const commitRouteJump = useEffectEvent((jump: NonNullable<typeof routeJump>) => onState(jump.state, jump.options))
  useEffect(() => {
    if (routeJump) commitRouteJump(routeJump)
  }, [routeJump])

  const queryMatchedItems = useMemo(
    () => matchQueryItems(scopedItems, query, searched.data),
    [scopedItems, query, searched.data],
  )
  const filteredItems = useMemo(
    () => filterWorkspaceItems(queryMatchedItems, filters, service),
    [queryMatchedItems, filters, service],
  )

  const waitingForBlocks = openId !== undefined && blocksPending
  const open = useMemo(
    () =>
      openId !== undefined
        ? (allItems.find((item) => item.id === openId) ?? (waitingForBlocks ? undefined : filteredItems[0]))
        : filteredItems[0],
    [allItems, filteredItems, openId, waitingForBlocks],
  )

  // Write the shown fallback item to the URL so edits never swap the open item out from under the admin.
  useEffect(() => {
    if (waitingForBlocks) return
    if (filteredItems.length > 0 && !(openId !== undefined && allItems.some((item) => item.id === openId))) {
      onState(openState(filteredItems[0]), { replace: true })
    }
  }, [openId, allItems, filteredItems, onState, waitingForBlocks])

  const handleFilters = useCallback(
    (nextFilters: ListFilters) => {
      setFilters(nextFilters)
      const nextScoped = nextFilters.includeSteward ? allItems : allItems.filter((item) => item.surface !== "STEWARD")
      const nextQueryMatched = matchQueryItems(nextScoped, query, searched.data)
      const nextFiltered = filterWorkspaceItems(nextQueryMatched, nextFilters, service)
      if (nextFiltered.length > 0 && open && !open.status.draft && !nextFiltered.some((item) => item.id === open.id)) {
        onState(openState(nextFiltered[0]), { replace: true })
      }
    },
    [allItems, onState, open, query, searched.data, service],
  )

  const handleService = useCallback(
    (nextService: string | undefined) => {
      onService(nextService)
      const nextFiltered = filterWorkspaceItems(queryMatchedItems, filters, nextService)
      if (nextFiltered.length > 0 && open && !open.status.draft && !nextFiltered.some((item) => item.id === open.id)) {
        onState(openState(nextFiltered[0]), { replace: true })
      }
    },
    [filters, onService, onState, open, queryMatchedItems],
  )

  useEffect(() => {
    if (!highlight) return undefined
    const timeout = window.setTimeout(() => setHighlight(null), 2400)
    return () => window.clearTimeout(timeout)
  }, [highlight])

  // Instant search opens the first hit once matching items arrive (including async server search hits).
  const autoOpenedQuery = useRef("")
  useEffect(() => {
    const trimmed = query.trim()
    if (trimmed === "") {
      autoOpenedQuery.current = ""
      return
    }
    if (trimmed === autoOpenedQuery.current) return
    if (filteredItems.length > 0) {
      autoOpenedQuery.current = trimmed
      if (filteredItems[0].id !== openId) {
        onState(openState(filteredItems[0]), { replace: true })
      }
    }
  }, [query, filteredItems, openId, onState])

  const moveSelection = useCallback(
    (delta: -1 | 1) => {
      const next = nextVisibleSelection(filteredItems, collapsed, open?.id, delta)
      if (next) onState(openState(next), { replace: true })
    },
    [collapsed, filteredItems, open, onState],
  )

  // Remember the open item's filtered position so Save and next still advances to the successor if typing removes it from the active filter.
  const lastFilteredPosRef = useRef<FilteredPosition | null>(null)
  useEffect(() => {
    if (!open) return
    const index = filteredItems.findIndex((item) => item.id === open.id)
    if (index >= 0) {
      lastFilteredPosRef.current = { openId: open.id, index, nextId: filteredItems[index + 1]?.id }
    }
  }, [filteredItems, open])

  const pendingFocusId = useRef<string | null>(null)
  const openNextFiltered = useCallback(() => {
    const next = nextFilteredAfterSave(filteredItems, open?.id, lastFilteredPosRef.current)
    if (!next) return
    if (next.id === open?.id) {
      focusEditor()
      return
    }
    pendingFocusId.current = next.id
    onState(openState(next), { replace: true, clearService: revealItem(next) })
  }, [filteredItems, open, onState, focusEditor, revealItem])

  useEffect(() => {
    if (!open || pendingFocusId.current !== open.id) return
    pendingFocusId.current = null
    focusEditor()
  }, [open, focusEditor])

  const toggleGroup = useCallback(
    (group: string) => {
      setCollapsed((previous) => {
        const next = new Set(previous)
        if (next.has(group)) next.delete(group)
        else next.add(group)
        return next
      })
    },
    [setCollapsed],
  )

  const handleSearchKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key === "Enter" && open) {
      event.preventDefault()
      focusEditor()
    } else if (event.key === "ArrowDown") {
      event.preventDefault()
      moveSelection(1)
    } else if (event.key === "ArrowUp") {
      event.preventDefault()
      moveSelection(-1)
    }
  }

  return {
    query,
    setQuery,
    highlight,
    filters,
    handleFilters,
    handleService,
    collapsed,
    toggleGroup,
    stewardCount,
    queryMatchedItems,
    filteredItems,
    open,
    jumpSeq,
    revealItem,
    moveSelection,
    openNextFiltered,
    handleSearchKeyDown,
  }
}
