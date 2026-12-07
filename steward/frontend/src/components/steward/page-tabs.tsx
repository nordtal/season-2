import { useCallback, useEffect, useRef, type ComponentType, type ReactNode, type SVGProps } from "react"
import { useLocation, useRouter, useSearch } from "@tanstack/react-router"

import { PAGE_GAP } from "@/app/frames"
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs"
import { cn } from "@/lib/utils"

/** One tab of a page: its `?tab=` value, its label and the icon of its term. */
export type PageTab<T extends string> = {
  value: T
  label: ReactNode
  icon?: ComponentType<SVGProps<SVGSVGElement>>
}

type RouteTabOptions<T extends string> = {
  /** The tab a page opens on, which the URL never names. */
  fallback: T
  /** The tabs this page has now, once known. A link to another tab falls back and replaces the entry. */
  available?: readonly T[]
  /** The search keys that survive a switch to a tab, such as the open settings `file`. */
  keep?: Partial<Record<T, readonly string[]>>
  /**
   * Old `#hash` anchors that still open a tab, rewritten to `?tab=` on arrival. An anchor that led to one setting is
   * rewritten to `?field=` as well, so the page still scrolls to that control. Set `keepHash` to preserve the section
   * `#hash` for in-page scrolling.
   */
  legacyHashes?: Readonly<Record<string, T | { tab: T; field?: string; keepHash?: boolean }>>
  /** Other `?tab=` names that open a tab, rewritten to its own name on arrival with the other search keys kept. */
  aliases?: Readonly<Record<string, T>>
}

/**
 * The open tab of a page as its `?tab=` search value, one of `tabs`. Switching replaces the history entry and drops
 * every other search key but the ones `keep` names for the next tab.
 */
export function useRouteTab<T extends string>(
  tabs: readonly T[],
  { fallback, available, keep, legacyHashes, aliases }: RouteTabOptions<T>,
): [T, (next: string) => void] {
  const search: Record<string, unknown> = useSearch({ strict: false })
  const hash = useLocation({ select: (location) => location.hash })
  const pathname = useLocation({ select: (location) => location.pathname })
  const router = useRouter()
  /** Every page's own search type differs, so this writes the URL through the router's own serializer. */
  const replace = useCallback(
    (next: Record<string, unknown>, preserveHash?: string) => {
      const { listOrigin } = router.history.location.state
      router.history.replace(
        pathname + router.options.stringifySearch(next) + (preserveHash ? `#${preserveHash}` : ""),
        { listOrigin },
      )
    },
    [router, pathname],
  )
  const raw = typeof search.tab === "string" ? search.tab : undefined
  const named = tabs.find((each) => each === raw)
  const anchor = legacyHashes?.[hash]
  const legacy = typeof anchor === "object" ? anchor.tab : anchor
  const legacyField = typeof anchor === "object" ? anchor.field : undefined
  const keepLegacyHash = typeof anchor === "object" && anchor.keepHash === true
  const aliased = named === undefined && raw !== undefined ? aliases?.[raw] : undefined
  const tab = named ?? aliased ?? legacy ?? fallback

  const latest = useRef({ tabs, search, keep, fallback, replace })
  useEffect(() => {
    latest.current = { tabs, search, keep, fallback, replace }
  })
  /** Stable, so an editor may name it in its own callbacks' dependencies. */
  const select = useCallback((value: string) => {
    const { tabs: all, search: now, keep: kept, fallback: home, replace: write } = latest.current
    const next = all.find((each) => each === value)
    if (next === undefined) return
    const carried: Record<string, unknown> = {}
    for (const key of kept?.[next] ?? []) if (now[key] !== undefined) carried[key] = now[key]
    write(next === home ? carried : { ...carried, tab: next })
  }, [])

  useEffect(() => {
    if (legacy === undefined) return
    if (keepLegacyHash && named === legacy) return
    const opened = legacy === fallback ? {} : { tab: legacy }
    replace(legacyField === undefined ? opened : { ...opened, field: legacyField }, keepLegacyHash ? hash : undefined)
  }, [legacy, legacyField, keepLegacyHash, named, hash, fallback, replace])

  useEffect(() => {
    if (aliased === undefined) return
    const { tab: _alias, ...rest } = latest.current.search
    replace(aliased === fallback ? rest : { ...rest, tab: aliased })
  }, [aliased, fallback, replace])

  /** A tab this page lacks, such as a service without plugins, falls back and replaces the entry. */
  const missing = available !== undefined && !available.includes(tab)
  useEffect(() => {
    if (missing) replace({})
  }, [missing, replace])

  return [tab, select]
}

/** The `?field=` of the page: the id of the settings control a link leads to. */
export function useRouteField(): string | undefined {
  const search: Record<string, unknown> = useSearch({ strict: false })
  return typeof search.field === "string" && search.field !== "" ? search.field : undefined
}

/** The page's tab root: wraps the head and every `TabsContent` so the strip and the panels share one state. */
export function PageTabs({
  value,
  onValueChange,
  viewportFrame,
  className,
  children,
}: {
  value: string
  onValueChange: (next: string) => void
  /** Locks the shell scroll viewport so flex-1 tab panels scroll internally (`""` at all widths, `"xl"` from 1280 px). */
  viewportFrame?: "" | "xl"
  className?: string
  children: ReactNode
}) {
  return (
    <Tabs
      value={value}
      onValueChange={onValueChange}
      data-viewport-frame={viewportFrame}
      className={cn(PAGE_GAP.standard, className)}
    >
      {children}
    </Tabs>
  )
}

/** The underlined tab strip that `PageHead` draws below its title. */
export function PageTabList<T extends string>({ tabs }: { tabs: readonly PageTab<T>[] }) {
  return (
    <TabsList variant="line" className="flex-nowrap justify-start whitespace-nowrap pr-4">
      {tabs.map(({ value, label, icon: Icon }) => (
        <TabsTrigger
          key={value}
          value={value}
          className="shrink-0 whitespace-nowrap px-2 max-sm:h-8 max-sm:flex-none sm:px-3 [&_svg]:max-sm:hidden"
        >
          {Icon ? <Icon aria-hidden /> : null}
          {label}
        </TabsTrigger>
      ))}
    </TabsList>
  )
}
