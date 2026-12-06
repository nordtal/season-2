import { useEffect, useState } from "react"

/** Maximum delay passed to setTimeout so long-horizon timestamps never overflow 32-bit timers. */
const MAX_TIMEOUT_MS = 2_147_483_647

/** Parses an ISO timestamp to epoch milliseconds, returning null when absent or invalid. */
export function parseDeadline(value: string | null | undefined): number | null {
  if (!value) return null
  const parsed = Date.parse(value)
  return Number.isFinite(parsed) ? parsed : null
}

/**
 * Returns the current wall clock in milliseconds and re-renders at the earliest future deadline in `deadlines` and
 * whenever the document becomes visible again.
 */
export function useDeadlineClock(deadlines: readonly (string | null | undefined)[]): number {
  const [now, setNow] = useState(() => Date.now())
  const nextDeadline = deadlines.reduce<number | null>((min, raw) => {
    const parsed = parseDeadline(raw)
    if (parsed === null || parsed <= now) return min
    return min === null || parsed < min ? parsed : min
  }, null)

  useEffect(() => {
    const refresh = () => setNow(Date.now())
    const onVisibility = () => {
      if (document.visibilityState === "visible") refresh()
    }
    document.addEventListener("visibilitychange", onVisibility)

    let timer: ReturnType<typeof setTimeout> | undefined
    if (nextDeadline !== null) {
      const remaining = nextDeadline - Date.now()
      if (remaining <= 0) {
        refresh()
      } else {
        timer = setTimeout(refresh, Math.min(remaining + 5, MAX_TIMEOUT_MS))
      }
    }

    return () => {
      document.removeEventListener("visibilitychange", onVisibility)
      if (timer !== undefined) clearTimeout(timer)
    }
  }, [nextDeadline])

  return now
}
