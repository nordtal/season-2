import { useSyncExternalStore } from "react"

/** The width band a view lays itself out for, narrowest first. */
export type Tier = "phone" | "tablet" | "laptop" | "desktop" | "wide"

const ORDER: readonly Tier[] = ["phone", "tablet", "laptop", "desktop", "wide"]

/**
 * The widest pixel width of each tier but `wide`. The bands match Tailwind's `md`, `lg` and `xl` steps plus 1600 px,
 * from which Translations keeps the full sidebar beside its three panes.
 */
const LAST_PIXEL: Readonly<Record<Exclude<Tier, "wide">, number>> = {
  phone: 767,
  tablet: 1023,
  laptop: 1279,
  desktop: 1599,
}

/** Only `max-width` queries, so a test environment whose `matchMedia` answers no is a wide desktop. */
function queries(): MediaQueryList[] | undefined {
  if (typeof window === "undefined" || typeof window.matchMedia !== "function") return undefined
  return Object.values(LAST_PIXEL).map((pixel) => window.matchMedia(`(max-width: ${pixel}px)`))
}

function currentTier(): Tier {
  const lists = queries()
  if (!lists) return "wide"
  const narrowest = lists.findIndex((list) => list.matches)
  return narrowest === -1 ? "wide" : (ORDER[narrowest] ?? "wide")
}

function subscribe(listener: () => void): () => void {
  const lists = queries() ?? []
  for (const list of lists) list.addEventListener?.("change", listener)
  return () => {
    for (const list of lists) list.removeEventListener?.("change", listener)
  }
}

/** The viewport's tier, answered on the first render and updated as the window crosses a band. */
export function useTier(): Tier {
  return useSyncExternalStore(subscribe, currentTier, () => "wide")
}

/** Whether `tier` is `limit` or narrower. */
export function atMost(tier: Tier, limit: Tier): boolean {
  return ORDER.indexOf(tier) <= ORDER.indexOf(limit)
}
