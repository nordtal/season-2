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

  const unavailableCause = alertsUnavailableCause(alerts)
  const openAlerts = currentAlerts(alerts)
  const settled = unavailableCause !== undefined || alerts.data?.checkedAt !== undefined

  let stateKey: string | null = null
  let nextText = ""
  if (unavailableCause !== undefined) {
    stateKey = `unavailable:${unavailableCause}`
    nextText = t("steward.overview.alerts-unavailable-cause", { cause: unavailableCause })
  } else if (settled && openAlerts !== undefined) {
    const unique = deduplicateAlerts(openAlerts)
    nextText = unique.length > 0 ? alertAccessibleSummary(unique) : t("steward.journal.all-clear")
    stateKey = `open:${unique.map((item) => `${item.type}:${item.subject}:${item.title.key}:${item.level}`).join("|")}:${nextText}`
  }

  useEffect(() => {
    if (stateKey === null) return
    if (previousKeyRef.current === null) {
      previousKeyRef.current = stateKey
      return
    }
    if (previousKeyRef.current !== stateKey) {
      previousKeyRef.current = stateKey
      setAnnouncement(nextText)
    }
  }, [stateKey, nextText])

  return (
    <div role="status" aria-live="polite" aria-atomic="true" className="sr-only" data-alert-announcer="">
      {announcement}
    </div>
  )
}
