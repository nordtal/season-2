import type { NavGroup } from "@/app/navigation"
import type { Alert, AlertLevel } from "@/lib/api"
import { message, type MessageRef } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"

export type OpenAlertLevel = Exclude<AlertLevel, "ok">

/** Deduplicates open alerts by type, subject and title key so each open alert appears once. */
export function deduplicateAlerts(items: readonly Alert[]): Alert[] {
  const seen = new Set<string>()
  const unique: Alert[] = []
  for (const item of items) {
    if (item.level === "ok") continue
    const key = `${item.type}:${item.subject}:${item.title.key}`
    if (seen.has(key)) continue
    seen.add(key)
    unique.push(item)
  }
  return unique
}

/** Renders an alert message ref with display titles instead of raw container IDs. */
export function formatAlertMessage(ref: MessageRef): string {
  const serviceArg = ref.args?.service
  if (serviceArg?.kind === "text") {
    return message({
      ...ref,
      args: { ...ref.args, service: { kind: "text", value: serviceTitle(serviceArg.value) } },
    })
  }
  return message(ref)
}

/** Returns the worst open level across a list of alerts, or undefined when none are open. */
export function worstAlertLevel(alerts: readonly Alert[]): OpenAlertLevel | undefined {
  let worst: OpenAlertLevel | undefined
  for (const alert of alerts) {
    if (alert.level === "down") return "down"
    if (alert.level === "warn") worst = "warn"
  }
  return worst
}

/** Returns the headline and detail lines of one alert in plain readable text. */
export function alertParts(alert: Alert): { title: string; detail?: string } {
  const title = formatAlertMessage(alert.title)
  const detail = alert.detail[0] ? formatAlertMessage(alert.detail[0]) : undefined
  return { title, detail: detail && detail !== title ? detail : undefined }
}

/** Returns a single accessible cause string for one or more open alerts. */
export function alertAccessibleSummary(alerts: readonly Alert[]): string {
  return alerts
    .map((alert) => {
      const { title, detail } = alertParts(alert)
      if (!detail) return title
      return title.endsWith(".") ? `${title} ${detail}` : `${title}. ${detail}`
    })
    .join(" ")
}

function resolveNavHref(to: string, params?: Record<string, string>): string {
  if (!params) return to
  return Object.entries(params).reduce((path, [key, value]) => path.replace(`$${key}`, encodeURIComponent(value)), to)
}

function pathMatches(pathname: string, href: string): boolean {
  if (href === "/") return pathname === "/"
  return pathname === href || pathname.startsWith(`${href}/`)
}

/**
 * Maps an open alert to the sidebar navigation entry ID that leads to its target page.
 * Non-primary services without their own sidebar link route to `system`.
 */
export function navEntryIdForAlert(alert: Alert, groups: readonly NavGroup[]): string | null {
  const path = alert.path || "/"
  let best: string | null = null
  let longest = -1
  for (const group of groups) {
    for (const entry of group.entries) {
      const href = resolveNavHref(entry.to, entry.params)
      if (href !== "/" && pathMatches(path, href) && href.length > longest) {
        best = entry.id
        longest = href.length
      }
    }
  }
  if (best) return best
  if (path === "/") return "overview"
  if (path.startsWith("/services/")) return "system"
  return "journal"
}

/** Returns all deduplicated open alerts targeting the given sidebar navigation entry. */
export function alertsForNavEntry(
  entryId: string,
  alerts: readonly Alert[] | undefined,
  groups: readonly NavGroup[],
): Alert[] {
  if (!alerts || alerts.length === 0) return []
  return deduplicateAlerts(alerts).filter((alert) => navEntryIdForAlert(alert, groups) === entryId)
}

/** Returns all deduplicated open alerts for a specific service row or service page. */
export function alertsForService(serviceName: string, alerts: readonly Alert[] | undefined): Alert[] {
  if (!alerts || alerts.length === 0) return []
  return deduplicateAlerts(alerts).filter((alert) => {
    if (alert.type === "service") {
      return alert.subject === serviceName || alert.measured.some((item) => item.subject === serviceName)
    }
    if (alert.type === "bot") return serviceName === "discord-bot"
    if (alert.type === "pack") return serviceName === "proxy"
    return false
  })
}

/** Returns all deduplicated open alerts whose target path matches the given route prefix. */
export function alertsForPath(pathPrefix: string, alerts: readonly Alert[] | undefined): Alert[] {
  if (!alerts || alerts.length === 0) return []
  return deduplicateAlerts(alerts).filter((alert) => pathMatches(alert.path || "/", pathPrefix))
}

function isOffsiteBackupAlert(alert: Alert): boolean {
  return alert.subject === "offsite copy" || alert.measured.some((item) => item.subject === "offsite copy")
}

/** Returns open backup alerts for either the offsite copies panel or the latest backup card. */
export function alertsForBackups(alerts: readonly Alert[] | undefined, scope: "all" | "offsite" | "local"): Alert[] {
  if (!alerts || alerts.length === 0) return []
  const backupAlerts = deduplicateAlerts(alerts).filter((alert) => alert.type === "backup")
  if (scope === "all") return backupAlerts
  return scope === "offsite"
    ? backupAlerts.filter(isOffsiteBackupAlert)
    : backupAlerts.filter((alert) => !isOffsiteBackupAlert(alert))
}

/** Returns open host metric alerts for the Disk or Memory stat card. */
export function alertsForHostMetric(alerts: readonly Alert[] | undefined, metric: "disk" | "memory"): Alert[] {
  if (!alerts || alerts.length === 0) return []
  return deduplicateAlerts(alerts).filter((alert) => alert.type === metric)
}
