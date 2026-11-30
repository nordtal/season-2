import { Link, useRouterState } from "@tanstack/react-router"

import { useNavigation } from "@/app/navigation"
import { ShortcutKeys } from "@/components/steward/kbd"
import { alertAccessibleSummary, alertsForNavEntry } from "@/lib/alerts"
import { useAlerts, useServices } from "@/lib/queries"
import { AlertDot, AlertTooltipContent, HealthDot, Hint, ServiceState } from "@/components/steward/status"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

function rowClass(isActive: boolean): string {
  return isActive
    ? "bg-control text-foreground ring-1 ring-border"
    : "text-muted-foreground hover:bg-control hover:text-foreground"
}

export function NavList({ onFollow, collapsed = false }: { onFollow?: () => void; collapsed?: boolean }) {
  const pathname = useRouterState({ select: (state) => state.location.pathname })
  const groups = useNavigation()
  const active = activeEntryId(pathname, groups)
  const services = useServices()
  const alerts = useAlerts()

  return (
    <nav
      aria-label={t("steward.shell.pages")}
      className={cn("flex flex-col", collapsed ? "items-center gap-2" : "gap-3")}
    >
      {groups.map((group, groupIndex) => (
        <div
          key={group.id}
          className={cn(
            "flex flex-col",
            collapsed ? "items-center gap-0.5" : "gap-0.5",
            collapsed && groupIndex > 0 && "border-t border-sidebar-border pt-2",
          )}
        >
          {group.label && !collapsed ? (
            <div className="flex h-6 items-center px-2.5 text-caption text-muted-foreground">{group.label}</div>
          ) : null}
          <ul className={cn("flex flex-col gap-0.5", collapsed && "items-center")}>
            {group.entries.map((entry) => {
              const isActive = entry.id === active
              const service = entry.service
                ? services.data?.services.find((row) => row.service === entry.service)
                : undefined
              const entryAlerts = alertsForNavEntry(entry.id, alerts.data?.alerts, groups)
              const hasAlerts = entryAlerts.length > 0
              const alertSummary = hasAlerts ? alertAccessibleSummary(entryAlerts) : undefined

              const collapsedTip =
                hasAlerts || (entry.service && service) || entry.shortcut ? (
                  <div className="flex flex-col gap-1.5">
                    <span className="flex items-center gap-2">
                      <span>{entry.label}</span>
                      {entry.service && service && !hasAlerts ? <ServiceState service={service} /> : null}
                      {entry.shortcut ? <ShortcutKeys keys={entry.shortcut} /> : null}
                    </span>
                    {hasAlerts ? <AlertTooltipContent alerts={entryAlerts} /> : null}
                  </div>
                ) : (
                  entry.label
                )

              const tipContent = collapsed ? (
                collapsedTip
              ) : hasAlerts ? (
                <AlertTooltipContent alerts={entryAlerts} />
              ) : undefined

              const link = (
                <Link
                  to={entry.to}
                  params={entry.params}
                  onClick={onFollow}
                  aria-current={isActive ? "page" : undefined}
                  aria-label={collapsed ? (alertSummary ? `${entry.label}: ${alertSummary}` : entry.label) : undefined}
                  data-nav-entry={entry.id}
                  className={cn(
                    "relative flex min-h-row pointer-coarse:min-h-control items-center rounded-md text-body transition-colors duration-150 ease-out focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none",
                    collapsed ? "size-control justify-center" : "gap-2.5 px-2.5",
                    rowClass(isActive),
                  )}
                >
                  <entry.icon className="size-4 shrink-0" aria-hidden />
                  {collapsed ? null : <span className="min-w-0 flex-1 truncate">{entry.label}</span>}
                  {hasAlerts ? (
                    <AlertDot alerts={entryAlerts} className={collapsed ? "absolute top-1 right-1" : undefined} />
                  ) : entry.service ? (
                    collapsed ? (
                      <HealthDot service={service} className="absolute top-1 right-1" />
                    ) : (
                      <HealthDot service={service} tip />
                    )
                  ) : null}
                </Link>
              )
              return (
                <li key={entry.id}>
                  {tipContent ? (
                    <Hint tip={tipContent} side="right">
                      {link}
                    </Hint>
                  ) : (
                    link
                  )}
                </li>
              )
            })}
          </ul>
        </div>
      ))}
    </nav>
  )
}

export function resolveHref(to: string, params?: Record<string, string>) {
  if (!params) return to
  return Object.entries(params).reduce((path, [key, value]) => path.replace(`$${key}`, encodeURIComponent(value)), to)
}

/** A route matches by its fixed part, so Backups stays selected on a backup run's page. */
export function activeEntryId(
  pathname: string,
  groups: readonly { entries: readonly { id: string; to: string; params?: Record<string, string> }[] }[],
) {
  let best: string | null = null
  let longest = -1
  for (const group of groups) {
    for (const entry of group.entries) {
      const candidates = entry.params
        ? [resolveHref(entry.to, entry.params)]
        : [resolveHref(entry.to, entry.params), fixedPart(entry.to)]
      for (const candidate of candidates) {
        if (matches(pathname, candidate) && candidate.length > longest) {
          best = entry.id
          longest = candidate.length
        }
      }
    }
  }
  return best
}

function fixedPart(to: string) {
  const parameter = to.indexOf("/$")
  return parameter === -1 ? to : to.slice(0, parameter)
}

function matches(pathname: string, href: string) {
  if (href === "/") return pathname === "/"
  return pathname === href || pathname.startsWith(`${href}/`)
}
