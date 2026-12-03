import { useEffect, useRef, useState } from "react"

import { alertAccessibleSummary, alertsUnavailableCause, currentAlerts, deduplicateAlerts } from "@/lib/alerts"
import { useAlerts } from "@/lib/queries"
import { t } from "@/lib/texts"

/**
 * Announces changes in open alerts or alert readability through one stable, polite live region.
 */
export function AlertAnnouncer() {
  const alerts = useAlerts()
  const [announcement, setAnnouncement] = useState("")
  const previousKeyRef = useRef<string | null>(null)
  const previousKindRef = useRef<"open" | "clear" | "unavailable" | null>(null)

  const unavailableCause = alertsUnavailableCause(alerts)
  const openAlerts = currentAlerts(alerts)
  const settled = unavailableCause !== undefined || alerts.data?.checkedAt !== undefined

  let stateKey: string | null = null
  let stateKind: "open" | "clear" | "unavailable" | null = null
  let nextText = ""
  if (unavailableCause !== undefined) {
    stateKind = "unavailable"
    stateKey = `unavailable:${unavailableCause}`
    nextText = t("steward.overview.alerts-unavailable-cause", { cause: unavailableCause })
  } else if (settled && openAlerts !== undefined) {
    const unique = deduplicateAlerts(openAlerts)
    stateKind = unique.length > 0 ? "open" : "clear"
    nextText = unique.length > 0 ? alertAccessibleSummary(unique) : ""
    stateKey = `open:${unique.map((item) => `${item.type}:${item.subject}:${item.title.key}:${item.level}`).join("|")}:${nextText}`
  }

  useEffect(() => {
    if (stateKey === null || stateKind === null) return
    if (previousKeyRef.current === null) {
      previousKeyRef.current = stateKey
      previousKindRef.current = stateKind
      return
    }
    if (previousKeyRef.current !== stateKey) {
      const recovered =
        (previousKindRef.current === "open" || previousKindRef.current === "unavailable") && stateKind === "clear"
      previousKeyRef.current = stateKey
      previousKindRef.current = stateKind
      setAnnouncement(recovered ? t("steward.journal.all-clear") : nextText)
    }
  }, [stateKey, stateKind, nextText])

  return (
    <div role="status" aria-live="polite" aria-atomic="true" className="sr-only" data-alert-announcer="">
      {announcement}
    </div>
  )
}
