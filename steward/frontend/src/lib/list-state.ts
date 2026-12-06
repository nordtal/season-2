import { useEffect, useRef, useState } from "react"
import { useLocation, useRouter, useSearch } from "@tanstack/react-router"

import { ApiError } from "@/lib/api"
import type { Sort } from "@/components/steward/data-table"
import { SEARCH_DELAY_MS } from "@/components/steward/filter-bar"
import { useDebounced } from "@/lib/use-debounced"

/**
 * The search keys of a list: its query, its order, its page cursor with the page's number, and one key per filter.
 */
export type ListSearch<F extends string> = Partial<Record<F | "q" | "sort" | "after" | "page", string>>

function text(value: unknown): string | undefined {
  if (typeof value === "string") return value === "" ? undefined : value
  // The router reads `?q=12` as a number, so a typed number comes back as text.
  if (typeof value === "number" || typeof value === "boolean") return String(value)
  return undefined
}

/** Picks a list's keys out of a route's raw search, for its `validateSearch`. */
export function listSearch<F extends string>(raw: Record<string, unknown>, filters: readonly F[]): ListSearch<F> {
  const picked: ListSearch<F> = {}
  for (const key of ["q", "sort", "after", "page", ...filters] as const) {
    const value = text(raw[key])
    if (value !== undefined) picked[key] = value
  }
  return picked
}

function sortOf(raw: string | undefined, fallback: Sort): Sort {
  if (raw === undefined) return fallback
  return raw.startsWith("-") ? { key: raw.slice(1), descending: true } : { key: raw, descending: false }
}

function sortText(sort: Sort, fallback: Sort): string | undefined {
  if (sort.key === fallback.key && sort.descending === fallback.descending) return undefined
  return sort.descending ? `-${sort.key}` : sort.key
}

/** The key of the history entry's state that holds the cursors of the pages before the one shown. */
const TRAIL = "listTrail"

export type CursorRecoveryReason = "stale" | "invalid"

declare module "@tanstack/react-router" {
  interface HistoryState {
    listRecovered?: boolean | CursorRecoveryReason
  }
}

/** Each page's own search type differs, so this writes the URL through the router's own serializer. */
function writeSearch(
  { pathname, router }: { pathname: string; router: ReturnType<typeof useRouter> },
  changes: Record<string, string | number | undefined>,
  trail: readonly string[] = [],
  recovered?: boolean | CursorRecoveryReason,
) {
  const location = router.history.location
  if (location.pathname !== pathname) return
  const next: Record<string, unknown> = { ...router.options.parseSearch(location.search) }
  for (const [key, value] of Object.entries(changes)) {
    if (value === undefined || value === "") delete next[key]
    else next[key] = value
  }
  router.history.replace(pathname + router.options.stringifySearch(next) + location.hash, {
    ...location.state,
    [TRAIL]: [...trail],
    listRecovered: recovered,
  })
}

/** The cursors that the history entry's state holds for the pages before the one shown. */
function trailOf(state: unknown): string[] {
  if (typeof state !== "object" || state === null || !(TRAIL in state)) return []
  const trail: unknown = state[TRAIL]
  return Array.isArray(trail) ? trail.filter((cursor): cursor is string => typeof cursor === "string") : []
}

/** The search changes that go back to a list's first page. */
const FIRST_PAGE = { after: undefined, page: undefined }

/** The order of a list that has no sortable column. */
const UNSORTED: Sort = { key: "", descending: false }

export type ListState<F extends string> = {
  /** The search field's text as typed. */
  q: string
  /** `q` once typing rested, for the request. */
  settled: string
  setQ: (q: string) => void
  /** One filter's value, `""` while it is not set. */
  filter: (key: F) => string
  /** Sets one filter. `""` clears it. */
  setFilter: (key: F, value: string) => void
  clearFilters: (options?: { includeSearch?: boolean }) => void
  /** How many filters are set, for `FilterMenu`. */
  active: number
  /** Whether the search or a filter narrows the list. */
  narrowed: boolean
  sort: Sort
  setSort: (sort: Sort) => void
  /** The cursor of the page shown, undefined on the first. */
  after: string | undefined
  pageIndex: number
  /** Corrects the displayed URL page number when a shared cursor URL carries an out-of-date page number. */
  syncPage: (pageNumber: number) => void
  /** True when the parsed URL search still matches the query parameters (`q`, `sort`, `after`, filters) of this render. */
  matchesSearch: (raw: Record<string, unknown>, validated?: Record<string, unknown>) => boolean
  nextPage: (cursor: string) => void
  previousPage: () => void
}

/**
 * The search, filters, order and page of a list, kept in the URL so a reload or a shared link shows the same rows.
 * A change of the search, a filter or the order goes back to the first page. The route's `validateSearch` must keep
 * the keys through `listSearch`.
 */
export function useListState<F extends string>({
  filters: keys,
  sort: fallback = UNSORTED,
}: {
  filters: readonly F[]
  /** The order the list opens in, which the URL never names. */
  sort?: Sort
}): ListState<F> {
  const search: Record<string, unknown> = useSearch({ strict: false })
  const pathname = useLocation({ select: (location) => location.pathname })
  const state = useLocation({ select: (location) => location.state })
  const router = useRouter()
  const url = listSearch(search, keys)
  const urlQ = url.q ?? ""

  // The typed text follows a query that a navigation brings, and the URL follows the typed text once it rests.
  const [q, setTyped] = useState(urlQ)
  const [adopted, setAdopted] = useState(urlQ)
  if (urlQ !== adopted) {
    setAdopted(urlQ)
    if (urlQ !== q.trim()) setTyped(urlQ)
  }
  const resting = useDebounced(q, SEARCH_DELAY_MS)

  const latest = useRef({ pathname, router })
  useEffect(() => {
    latest.current = { pathname, router }
  })
  const write = (changes: Record<string, string | number | undefined>, trail?: readonly string[]) =>
    writeSearch(latest.current, changes, trail)
  useEffect(() => {
    // A debounce that still holds the text from before a navigation is no edit.
    if (resting !== q) return
    const next = resting.trim()
    if (next === urlQ) return
    writeSearch(latest.current, { q: next, ...FIRST_PAGE })
  }, [resting, q, urlQ])

  const filter = (key: F) => url[key] ?? ""
  const sort = sortOf(url.sort, fallback)
  const after = url.after
  const number = Number(url.page)
  const pageIndex = after === undefined ? 0 : Number.isInteger(number) && number > 1 ? number - 1 : 1
  // The cursors of the pages before this one, when this history entry walked here.
  const stored = trailOf(state)
  const trail = stored.length === pageIndex - 1 ? stored : undefined
  const clearSearch = () => {
    setTyped("")
    setAdopted("")
    write({ q: undefined, ...FIRST_PAGE })
  }

  return {
    q,
    settled: urlQ,
    setQ: (next) => (next === "" ? clearSearch() : setTyped(next)),
    filter,
    setFilter: (key, value) => write({ [key]: value, ...FIRST_PAGE }),
    clearFilters: (options) => {
      const cleared = Object.fromEntries(keys.map((key) => [key, undefined]))
      if (options?.includeSearch) {
        setTyped("")
        setAdopted("")
        write({ ...cleared, q: undefined, ...FIRST_PAGE })
        return
      }
      write({ ...cleared, ...FIRST_PAGE })
    },
    active: keys.filter((key) => filter(key) !== "").length,
    narrowed: q.trim() !== "" || keys.some((key) => filter(key) !== ""),
    sort,
    setSort: (next) => write({ sort: sortText(next, fallback), ...FIRST_PAGE }),
    after,
    pageIndex,
    syncPage: (pageNumber) => {
      if (after === undefined || !Number.isInteger(pageNumber) || pageNumber < 2) return
      if (pageNumber === pageIndex + 1) return
      write({ page: pageNumber }, stored)
    },
    matchesSearch: (raw, validated) => {
      if (text(raw.q) !== url.q || text(raw.after) !== url.after) return false
      const checked = validated ?? raw
      for (const key of ["sort", ...keys] as const) {
        if (text(checked[key]) !== url[key]) return false
      }
      return true
    },
    nextPage: (cursor) => {
      write({ after: cursor, page: pageIndex + 2 }, after === undefined ? [] : [...(trail ?? []), after])
    },
    previousPage: () => {
      // A shared link names no earlier cursors, so its Previous starts over at the first page.
      if (pageIndex <= 1 || trail === undefined) {
        write(FIRST_PAGE)
        return
      }
      write({ after: trail.at(-1), page: pageIndex }, trail.slice(0, -1))
    },
  }
}

type CursorQuery = {
  data?: { items: readonly unknown[] }
  error: unknown
  isFetching: boolean
  isPlaceholderData: boolean
}

/** Recovers a stale or rejected cursor or an exhausted later page after its own query settles. */
export function useCursorRecovery(
  { after, matchesSearch }: Pick<ListState<string>, "after" | "matchesSearch">,
  query: CursorQuery,
) {
  const href = useLocation({ select: (location) => location.href })
  const router = useRouter()
  const recoveredState = useLocation({ select: (location) => location.state.listRecovered })
  const stale =
    query.error instanceof ApiError && query.error.status === 409 && query.error.code === "STALE_RUNS_CURSOR"
  const invalid = query.error instanceof ApiError && query.error.status === 400
  const emptyLater = !query.error && query.data?.items.length === 0
  const nextReason: CursorRecoveryReason | undefined = stale || emptyLater ? "stale" : invalid ? "invalid" : undefined
  const recovering = after !== undefined && !query.isFetching && !query.isPlaceholderData && nextReason !== undefined

  useEffect(() => {
    const location = router.history.location
    const validatedSearch = router.state.location.search as Record<string, unknown>
    // The router can publish the new location before updating the active route's search.
    if (
      !recovering ||
      !nextReason ||
      location.href !== href ||
      !matchesSearch(router.options.parseSearch(location.search), validatedSearch)
    ) {
      return
    }
    writeSearch({ pathname: location.pathname, router }, FIRST_PAGE, [], nextReason)
  }, [href, matchesSearch, nextReason, recovering, router])

  const recovered =
    (recoveredState === true || recoveredState === "stale" || recoveredState === "invalid") &&
    !query.isFetching &&
    !query.isPlaceholderData &&
    !query.error

  return {
    recovering,
    recovered,
    reason: recovered && (recoveredState === "stale" || recoveredState === "invalid") ? recoveredState : undefined,
  }
}
