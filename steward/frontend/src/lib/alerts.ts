import { pathMatches, resolveHref, type NavGroup } from "@/app/navigation"
import { errorMessage, type Alert, type AlertLevel, type Alerts, type Gauge, type Service } from "@/lib/api"
import { message, type MessageRef, type Typed } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"

export type OpenAlertLevel = Exclude<AlertLevel, "ok">

/** Returns the current open alerts, or undefined when the latest reading failed or is unreadable. */
export function currentAlerts(alerts: { data?: Alerts; error?: unknown }): readonly Alert[] | undefined {
  if (alerts.error || alerts.data?.unreadable) return undefined
  return alerts.data?.alerts
}

/** Returns the failure cause when the latest alerts reading failed or is unreadable, or undefined otherwise. */
export function alertsUnavailableCause(alerts: { data?: Alerts; error?: unknown }): string | undefined {
  if (alerts.data?.unreadable) return alerts.data.unreadable
  if (alerts.error) return errorMessage(alerts.error)
  return undefined
}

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

/** Returns `args` with its `service` and `services` values, a single key, a comma list or a list, named by display title. */
export function withServiceTitles(args: Record<string, Typed>): Record<string, Typed> {
  const next = { ...args }
  for (const name of ["service", "services"]) {
    const arg = args[name]
    if (arg?.kind === "text") {
      next[name] = {
        kind: "text",
        value: arg.value
          .split(",")
          .map((part) => serviceTitle(part.trim()))
          .join(", "),
      }
    } else if (arg?.kind === "list") {
      next[name] = {
        kind: "list",
        value: arg.value.map((item) =>
          item.kind === "text" ? { kind: "text", value: serviceTitle(item.value) } : item,
        ),
      }
    }
  }
  return next
}

/** Renders an alert message ref with display titles instead of raw container IDs. */
export function formatAlertMessage(ref: MessageRef): string {
  return ref.args ? message({ ...ref, args: withServiceTitles(ref.args) }) : message(ref)
}

/** The gauges an alert measures on one service, whose subject is that service's key. */
const SERVICE_GAUGES = new Set<Gauge>(["OLDER_IMAGE", "CONTAINER_STATE", "HEALTH", "EXIT_CODE", "RESTARTS"])

/** Returns the services an alert measured, once each in the order it measured them. */
export function alertServices(alert: Alert): string[] {
  return [
    ...new Set(alert.measured.filter((measure) => SERVICE_GAUGES.has(measure.gauge)).map((measure) => measure.subject)),
  ]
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

const REDUNDANT_MISSING_TITLES = new Set(["alert.no-offsite", "alert.no-backup", "alert.no-dump"])

/** Returns the non-redundant formatted detail lines of an alert, sentence-cased when a line starts lowercase. */
export function alertDetailLines(alert: Alert): string[] {
  const title = formatAlertMessage(alert.title)
  const lines: string[] = []
  for (const line of alert.detail) {
    if (line.key === "alert.missing" && REDUNDANT_MISSING_TITLES.has(alert.title.key)) continue
    const formatted = formatAlertMessage(line)
    if (!formatted || formatted === title) continue
    lines.push(line.key === "alert.missing" ? formatted[0].toUpperCase() + formatted.slice(1) : formatted)
  }
  return lines
}

/** Returns the headline and detail lines of one alert in plain readable text. */
export function alertParts(alert: Alert): { title: string; detail?: string } {
  const title = formatAlertMessage(alert.title)
  const [detail] = alertDetailLines(alert)
  return { title, detail }
}

function ensurePeriod(text: string): string {
  return /[.!?]$/.test(text) ? text : `${text}.`
}

/** Returns a single accessible cause string for one or more open alerts. */
export function alertAccessibleSummary(alerts: readonly Alert[]): string {
  const parts = alerts.map((alert) => {
    const { title, detail } = alertParts(alert)
    if (!detail) return title
    return `${ensurePeriod(title)} ${detail}`
  })
  if (parts.length <= 1) return parts[0] ?? ""
  return parts.map((part, index) => (index < parts.length - 1 ? ensurePeriod(part) : part)).join(" ")
}

/**
 * Maps an open alert to the sidebar navigation entry ID that leads to its target page.
 * Uses the structured `alert.target` so sidebar dots attribute to the exact service or `/system` without flagging Network.
 */
export function navEntryIdForAlert(
  alert: Alert,
  groups: readonly NavGroup[],
  services?: readonly Pick<Service, "service" | "group">[],
): string | null {
  if (alert.target) {
    switch (alert.target.kind) {
      case "service": {
        const id = alert.target.id
        if (id) {
          for (const group of groups) {
            for (const entry of group.entries) {
              if (entry.service === id) return entry.id
            }
          }
          const matched = services?.find((row) => row.service === id)
          if (matched?.group === "infrastructure") return "system"
        }
        return "overview"
      }
      case "system":
        return "system"
      case "backups":
      case "updates":
        return "operations"
      case "network":
        return "network"
      case "payments":
        return "payments"
      case "users":
        return "users"
      case "overview":
        return "overview"
    }
  }
  const path = (alert.path || "/").split("?", 2)[0]
  let best: string | null = null
  let longest = -1
  for (const group of groups) {
    for (const entry of group.entries) {
      const href = resolveHref(entry.to, entry.params)
      if (href !== "/" && pathMatches(path, href) && href.length > longest) {
        best = entry.id
        longest = href.length
      }
    }
  }
  if (best) return best
  if (path === "/" || path === "/overview") return "overview"
  if (path.startsWith("/services/")) {
    const service = decodeURIComponent(path.slice("/services/".length).split("/")[0] ?? "")
    const matched = services?.find((row) => row.service === service)
    return matched?.group === "infrastructure" ? "system" : "overview"
  }
  return "journal"
}

/** Returns all deduplicated open alerts targeting the given sidebar navigation entry. */
export function alertsForNavEntry(
  entryId: string,
  alerts: readonly Alert[] | undefined,
  groups: readonly NavGroup[],
  services?: readonly Pick<Service, "service" | "group">[],
): Alert[] {
  if (!alerts || alerts.length === 0) return []
  return deduplicateAlerts(alerts).filter(
    (alert) => navEntryIdForAlert(alert, groups, services) === entryId || (entryId === "smp" && alert.type === "pack"),
  )
}

/** Returns all deduplicated open alerts for a specific service row or service page. */
export function alertsForService(serviceName: string, alerts: readonly Alert[] | undefined): Alert[] {
  if (!alerts || alerts.length === 0) return []
  return deduplicateAlerts(alerts).filter((alert) => {
    if (alert.type === "service") {
      return alert.subject === serviceName || alert.measured.some((item) => item.subject === serviceName)
    }
    if (alert.type === "pack") return serviceName === "proxy" || serviceName === "smp"
    if (alert.target?.kind === "service" && alert.target.id === serviceName) return true
    return false
  })
}

/** Returns all deduplicated open alerts targeting the Updates tab of Operations. */
export function alertsForUpdates(alerts: readonly Alert[] | undefined): Alert[] {
  if (!alerts || alerts.length === 0) return []
  return deduplicateAlerts(alerts).filter((alert) => {
    if (alert.target) return alert.target.kind === "updates" && !alert.path.startsWith("/runs/")
    return alert.path === "/operations"
  })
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

/**
 * Splits a service's open alerts into those already represented by its down state badge
 * (whose cause moves into that badge's tooltip) and separate alerts that still need an AlertCue.
 */
export function partitionServiceAlerts(
  service: { alert?: AlertLevel } | undefined,
  alerts: readonly Alert[],
): { stateAlerts: Alert[]; extraAlerts: Alert[] } {
  if (service?.alert !== "down") return { stateAlerts: [], extraAlerts: [...alerts] }
  const stateAlerts: Alert[] = []
  const extraAlerts: Alert[] = []
  for (const alert of alerts) {
    if (alert.type === "service") stateAlerts.push(alert)
    else extraAlerts.push(alert)
  }
  return { stateAlerts, extraAlerts }
}
