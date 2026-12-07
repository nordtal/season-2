import { useMemo } from "react"
import { Link, useRouterState } from "@tanstack/react-router"

import { pathMatches, resolveHref, useNavigation } from "@/app/navigation"
import { DraftDot } from "@/components/steward/draft-dot"
import { draftPlaces } from "@/lib/draft-scope"
import { useAllDrafts } from "@/lib/drafts"
import { ShortcutKeys } from "@/components/steward/kbd"
import { alertAccessibleSummary, alertsForNavEntry, alertsUnavailableCause, currentAlerts } from "@/lib/alerts"
import { useAlerts, useServices } from "@/lib/queries"
import {
  AlertDot,
  AlertsUnavailableBadge,
  AlertTooltipContent,
  HealthDot,
  Hint,
  ServiceState,
} from "@/components/steward/status"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

export { resolveHref } from "@/app/navigation"

function rowClass(isActive: boolean, collapsed: boolean): string {
  return isActive
    ? cn(
        "bg-control text-foreground",
        !collapsed &&
          "before:absolute before:inset-y-1.5 before:left-0 before:w-0.5 before:rounded-full before:bg-primary",
      )
    : "text-muted-foreground hover:bg-control hover:text-foreground"
}

export function NavList({ onFollow, collapsed = false }: { onFollow?: () => void; collapsed?: boolean }) {
  const pathname = useRouterState({ select: (state) => state.location.pathname })
  const groups = useNavigation()
  const active = activeEntryId(pathname, groups)
  const services = useServices()
  const alerts = useAlerts()
  const openAlerts = currentAlerts(alerts)
  const alertsUnavailable = alertsUnavailableCause(alerts)
  const allDrafts = useAllDrafts()
  const places = useMemo(() => draftPlaces(allDrafts), [allDrafts])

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
              const entryAlerts = alertsForNavEntry(entry.id, openAlerts, groups, services.data?.services)
              const hasAlerts = entryAlerts.length > 0
              const alertSummary = hasAlerts ? alertAccessibleSummary(entryAlerts) : undefined
              const href = resolveHref(entry.to, entry.params)
              const unsaved = places
                .filter((place) => pathMatches(place.href, href))
                .reduce((sum, place) => sum + place.changes, 0)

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
                    rowClass(isActive, collapsed),
                  )}
                >
                  <entry.icon className="size-3 shrink-0" aria-hidden />
                  {collapsed ? null : <span className="min-w-0 flex-1 truncate">{entry.label}</span>}
                  {unsaved > 0 ? (
                    <DraftDot
                      label={t("steward.shell.unsaved", { count: unsaved })}
                      className={collapsed ? "absolute bottom-1 right-1" : undefined}
                    />
                  ) : null}
                  {hasAlerts ? (
                    <AlertDot alerts={entryAlerts} className={collapsed ? "absolute top-1 right-1" : undefined} />
                  ) : entry.service && (service !== undefined || services.isPending || services.isError) ? (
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
                  <Hint tip={tipContent} side="right">
                    {link}
                  </Hint>
                </li>
              )
            })}
          </ul>
        </div>
      ))}
      {alertsUnavailable ? (
        collapsed ? (
          <Hint tip={t("steward.overview.alerts-unavailable-cause", { cause: alertsUnavailable })} side="right">
            <span
              role="img"
              tabIndex={0}
              aria-label={`${t("steward.overview.alerts-unavailable")}. ${t("steward.overview.alerts-unavailable-cause", { cause: alertsUnavailable })}`}
              data-alerts-unavailable=""
              className="size-2 shrink-0 rounded-full bg-warning focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
            />
          </Hint>
        ) : (
          <div className="px-2.5">
            <AlertsUnavailableBadge cause={alertsUnavailable} />
          </div>
        )
      ) : null}
    </nav>
  )
}

/** A route matches by its fixed part, so Backups stays selected on a backup run's page. */
export function activeEntryId(
  pathname: string,
  groups: readonly { entries: readonly { id: string; to: string; params?: Record<string, string> }[] }[],
) {
  if (pathname.startsWith("/runs/")) return "operations"
  let best: string | null = null
  let longest = -1
  for (const group of groups) {
    for (const entry of group.entries) {
      const candidates = entry.params
        ? [resolveHref(entry.to, entry.params)]
        : [resolveHref(entry.to, entry.params), fixedPart(entry.to)]
      for (const candidate of candidates) {
        if (pathMatches(pathname, candidate) && candidate.length > longest) {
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
