import { useEffect, useRef, useState } from "react"
import { useLocation, useRouter, useSearch } from "@tanstack/react-router"

import type { Sort } from "@/components/steward/data-table"
import { SEARCH_DELAY_MS } from "@/components/steward/filter-bar"
import { useDebounced } from "@/lib/use-debounced"

/** The search keys of a list: its query, its order, its page cursor and one key per filter. */
export type ListSearch<F extends string> = Partial<Record<F | "q" | "sort" | "after", string>>

function text(value: unknown): string | undefined {
  if (typeof value === "string") return value === "" ? undefined : value
  // The router reads `?q=12` as a number, so a typed number comes back as text.
  if (typeof value === "number" || typeof value === "boolean") return String(value)
  return undefined
}

/** Picks a list's keys out of a route's raw search, for its `validateSearch`. */
export function listSearch<F extends string>(raw: Record<string, unknown>, filters: readonly F[]): ListSearch<F> {
  const picked: ListSearch<F> = {}
  for (const key of ["q", "sort", "after", ...filters] as const) {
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

/** Each page's own search type differs, so this writes the URL through the router's own serializer. */
function writeSearch(
  {
    search,
    pathname,
    router,
  }: { search: Record<string, unknown>; pathname: string; router: ReturnType<typeof useRouter> },
  changes: Record<string, string | undefined>,
) {
  const next: Record<string, unknown> = { ...search }
  for (const [key, value] of Object.entries(changes)) {
    if (value === undefined || value === "") delete next[key]
    else next[key] = value
  }
  router.history.replace(pathname + router.options.stringifySearch(next))
}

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
  /** How many filters are set, for `FilterMenu`. */
  active: number
  /** Whether the search or a filter narrows the list. */
  narrowed: boolean
  sort: Sort
  setSort: (sort: Sort) => void
  /** The cursor of the page shown, undefined on the first. */
  after: string | undefined
  pageIndex: number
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
  const router = useRouter()
  const url = listSearch(search, keys)

  const [q, setTyped] = useState(url.q ?? "")
  const settled = useDebounced(q, SEARCH_DELAY_MS)
  const [cursors, setCursors] = useState<string[]>(() => (url.after ? ["", url.after] : [""]))

  const latest = useRef({ search, pathname, router })
  useEffect(() => {
    latest.current = { search, pathname, router }
  })
  const write = (changes: Record<string, string | undefined>) => writeSearch(latest.current, changes)
  const firstPage = () => setCursors([""])

  const settledInUrl = text(search.q) ?? ""
  useEffect(() => {
    if (settled.trim() === settledInUrl) return
    writeSearch(latest.current, { q: settled.trim(), after: undefined })
  }, [settled, settledInUrl])

  const filter = (key: F) => url[key] ?? ""
  const sort = sortOf(url.sort, fallback)
  const pageIndex = cursors.length - 1

  return {
    q,
    settled: settled.trim(),
    setQ: (next) => {
      setTyped(next)
      firstPage()
    },
    filter,
    setFilter: (key, value) => {
      firstPage()
      write({ [key]: value, after: undefined })
    },
    active: keys.filter((key) => filter(key) !== "").length,
    narrowed: q.trim() !== "" || keys.some((key) => filter(key) !== ""),
    sort,
    setSort: (next) => {
      firstPage()
      write({ sort: sortText(next, fallback), after: undefined })
    },
    after: cursors[pageIndex] || undefined,
    pageIndex,
    nextPage: (cursor) => {
      setCursors((stack) => [...stack, cursor])
      write({ after: cursor })
    },
    previousPage: () => {
      const stack = cursors.length > 1 ? cursors.slice(0, -1) : cursors
      setCursors(stack)
      write({ after: stack.at(-1) })
    },
  }
}
