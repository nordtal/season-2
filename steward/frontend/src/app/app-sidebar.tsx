import { useMemo } from "react"
import { Link, useRouterState } from "@tanstack/react-router"

import { pathMatches, resolveHref, useNavigation } from "@/app/navigation"
import { DraftDot } from "@/components/steward/draft-dot"
import { selectableRowClass } from "@/components/steward/list-row"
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
    <nav aria-label={t("steward.shell.pages")} className="flex flex-col gap-3">
      {groups.map((group) => (
        <div key={group.id} className="flex flex-col gap-0.5">
          {group.label ? (
            <div className="relative flex h-6 items-center overflow-hidden">
              <span
                aria-hidden={collapsed || undefined}
                className={cn(
                  "truncate pl-2.5 text-caption whitespace-nowrap text-muted-foreground transition-opacity duration-(--duration-fast) ease-out",
                  collapsed ? "opacity-0" : "opacity-100 delay-75",
                )}
              >
                {group.label}
              </span>
              <span
                aria-hidden
                className={cn(
                  "pointer-events-none absolute inset-x-1 top-1/2 border-t border-sidebar-border transition-opacity duration-(--duration-fast) ease-out",
                  collapsed ? "opacity-100" : "opacity-0",
                )}
              />
            </div>
          ) : null}
          <ul className="flex flex-col gap-0.5">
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
                    "flex min-h-row w-full items-center overflow-hidden rounded-md text-body transition-colors duration-(--duration-base) ease-out pointer-coarse:min-h-control",
                    selectableRowClass(isActive),
                    !isActive && "text-muted-foreground",
                  )}
                >
                  <span className="relative flex size-control shrink-0 items-center justify-center">
                    <span className="relative inline-flex items-center justify-center">
                      <entry.icon className="size-3 shrink-0" aria-hidden />
                      {unsaved > 0 ? (
                        <DraftDot
                          label={t("steward.shell.unsaved", { count: unsaved })}
                          className="absolute -right-1.5 -bottom-1.5"
                        />
                      ) : null}
                      {hasAlerts ? (
                        <AlertDot alerts={entryAlerts} className="absolute -top-1.5 -right-1.5" />
                      ) : entry.service && (service !== undefined || services.isPending || services.isError) ? (
                        collapsed ? (
                          <HealthDot service={service} className="absolute -top-1.5 -right-1.5" />
                        ) : (
                          <HealthDot service={service} tip className="absolute -top-1.5 -right-1.5" />
                        )
                      ) : null}
                    </span>
                  </span>
                  <span
                    aria-hidden={collapsed || undefined}
                    className={cn(
                      "min-w-0 flex-1 truncate pr-2.5 whitespace-nowrap transition-opacity duration-(--duration-fast) ease-out",
                      collapsed ? "opacity-0" : "opacity-100 delay-75",
                    )}
                  >
                    {entry.label}
                  </span>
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
          <div className="flex size-control items-center justify-center">
            <Hint tip={t("steward.overview.alerts-unavailable-cause", { cause: alertsUnavailable })} side="right">
              <span
                role="img"
                tabIndex={0}
                aria-label={`${t("steward.overview.alerts-unavailable")}. ${t("steward.overview.alerts-unavailable-cause", { cause: alertsUnavailable })}`}
                data-alerts-unavailable=""
                className="size-2 shrink-0 rounded-full bg-warning focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
              />
            </Hint>
          </div>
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
