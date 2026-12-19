import { Fragment, type MouseEvent } from "react"
import { Link, useNavigate } from "@tanstack/react-router"
import { SortButton, type Sort } from "@/components/steward/data-table"
import { RestartPendingBadge } from "@/components/steward/recreate"
import { ServiceName } from "@/components/steward/service-name"
import { AlertCue, DriftMark, ServiceState } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table"
import { alertsForService, partitionServiceAlerts, worstAlertLevel } from "@/lib/alerts"
import type { Alert, Service } from "@/lib/api"
import { bytes, count, percent, NO_VALUE } from "@/lib/format"
import { since, t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"

function serviceHref(name: string): string {
  return name === "proxy" ? "/network" : `/services/${name}`
}

function isInteractiveTarget(target: EventTarget | null): boolean {
  return target instanceof Element && Boolean(target.closest("a, button, [role='button']"))
}

function handleRowAuxClick(event: MouseEvent<HTMLTableRowElement>, name: string) {
  if (event.button !== 1 || isInteractiveTarget(event.target)) return
  window.open(serviceHref(name), "_blank", "noopener")
}

export type ServiceGroup = { id: string; label?: string; rows: Service[] }

const SORT_VALUES = new Map<string, (row: Service) => string | number | undefined>([
  ["service", (row) => serviceTitle(row.service)],
  ["cpu", (row) => (row.state === "running" ? row.cpuPercent : undefined)],
  ["ram", (row) => (row.state === "running" ? row.memoryBytes : undefined)],
  ["uptime", (row) => (row.state === "running" && row.startedAt ? -Date.parse(row.startedAt) : undefined)],
])

function sortedServices(rows: Service[], sort?: Sort) {
  if (!sort) return rows
  const value = SORT_VALUES.get(sort.key)
  if (!value) return rows
  return rows.toSorted((one, other) => {
    const a = value(one)
    const b = value(other)
    if (a === undefined) return b === undefined ? 0 : 1
    if (b === undefined) return -1
    const order = typeof a === "string" && typeof b === "string" ? a.localeCompare(b) : Number(a) - Number(b)
    return sort.descending ? -order : order
  })
}

export function ServiceTable({
  groups,
  alerts,
  sort,
  onSortChange,
}: {
  groups: ServiceGroup[]
  alerts?: readonly Alert[]
  sort?: Sort
  onSortChange?: (sort: Sort) => void
}) {
  const navigate = useNavigate()
  const handleRowClick = (event: MouseEvent<HTMLTableRowElement>, name: string) => {
    if (event.defaultPrevented || event.button !== 0 || isInteractiveTarget(event.target)) return
    if (window.getSelection()?.toString()) return
    if (event.metaKey || event.ctrlKey || event.shiftKey) {
      window.open(serviceHref(name), "_blank", "noopener")
      return
    }
    if (event.altKey) return
    if (name === "proxy") void navigate({ to: "/network" })
    else void navigate({ to: "/services/$name", params: { name } })
  }

  const heading = (key: string, title: string, className = "", end = false) => {
    const ordered = sort?.key === key ? sort.descending : undefined
    return (
      <TableHead
        className={`max-sm:px-2 text-caption ${className}`}
        aria-sort={ordered === undefined ? undefined : ordered ? "descending" : "ascending"}
      >
        {onSortChange ? (
          <SortButton
            head={title}
            end={end}
            descending={ordered}
            onClick={() => onSortChange({ key, descending: ordered === undefined ? key !== "service" : !ordered })}
          />
        ) : (
          title
        )}
      </TableHead>
    )
  }

  return (
    <div className="overflow-x-auto">
      <Table>
        <TableHeader>
          <TableRow className="h-row">
            {heading("service", t("steward.system.service"))}
            <TableHead className="max-sm:px-2 text-caption">{t("steward.operations.state")}</TableHead>
            {heading("cpu", t("steward.service-page.cpu"), "hidden text-right md:table-cell", true)}
            {heading("ram", t("steward.service-page.ram"), "hidden text-right sm:table-cell", true)}
            {heading("uptime", t("steward.overview.uptime"), "hidden text-right md:table-cell", true)}
          </TableRow>
        </TableHeader>
        <TableBody>
          {groups.map((group) => (
            <Fragment key={group.id}>
              {group.label && groups.length > 1 ? (
                <TableRow data-service-group={group.id} className="h-8 hover:bg-transparent">
                  <TableCell colSpan={5} className="max-sm:px-2 py-0 text-caption font-medium text-muted-foreground">
                    {group.label}
                  </TableCell>
                </TableRow>
              ) : null}
              {sortedServices(group.rows, sort).map((row) => {
                const rowAlerts = alertsForService(row.service, alerts)
                const { stateAlerts, extraAlerts } = partitionServiceAlerts(row, rowAlerts)
                const problem = worstAlertLevel(rowAlerts)
                return (
                  <TableRow
                    key={row.service}
                    data-service-row={row.service}
                    data-service-problem={problem}
                    className="h-row cursor-pointer focus-within:bg-control/60"
                    onClick={(event) => handleRowClick(event, row.service)}
                    onAuxClick={(event) => handleRowAuxClick(event, row.service)}
                  >
                    <TableCell className="max-sm:px-2 py-0">
                      <div className="flex items-center gap-2">
                        {row.service === "proxy" ? (
                          <Link
                            to="/network"
                            onClick={(event) => event.stopPropagation()}
                            className="inline-flex min-w-0 items-center rounded-sm text-body font-medium text-foreground outline-none hover:text-primary-text focus-visible:ring-2 focus-visible:ring-ring"
                          >
                            <ServiceName service={row.service} />
                          </Link>
                        ) : (
                          <Link
                            to="/services/$name"
                            params={{ name: row.service }}
                            onClick={(event) => event.stopPropagation()}
                            className="inline-flex min-w-0 items-center rounded-sm text-body font-medium text-foreground outline-none hover:text-primary-text focus-visible:ring-2 focus-visible:ring-ring"
                          >
                            <ServiceName service={row.service} />
                          </Link>
                        )}
                        {row.players !== undefined ? (
                          <span className="inline-flex shrink-0 items-center gap-1 text-caption text-muted-foreground tnum">
                            <TERM_ICON.people className="size-3" aria-hidden />
                            <span className="sr-only">{t("steward.network.players")}</span>
                            <span>{count(row.players)}</span>
                          </span>
                        ) : null}
                      </div>
                    </TableCell>
                    <TableCell className="max-sm:px-2 py-1 whitespace-normal">
                      <span className="flex flex-wrap items-center gap-x-2 gap-y-0.5">
                        <ServiceState service={row} alerts={stateAlerts} />
                        {row.restartPending ? (
                          <RestartPendingBadge service={row.service} pending={row.restartPending} />
                        ) : null}
                        <DriftMark drift={row.drift} image={row.image} localBuild={row.localBuild} />
                        {extraAlerts.length > 0 ? <AlertCue alerts={extraAlerts} /> : null}
                      </span>
                    </TableCell>
                    <TableCell className="hidden py-0 text-right text-body text-muted-foreground tnum md:table-cell">
                      {row.state === "running" ? percent(row.cpuPercent) : NO_VALUE}
                    </TableCell>
                    <TableCell className="hidden py-0 text-right text-body text-muted-foreground tnum sm:table-cell">
                      {row.state === "running" ? bytes(row.memoryBytes) : NO_VALUE}
                    </TableCell>
                    <TableCell className="hidden py-0 text-right text-caption text-muted-foreground tnum md:table-cell">
                      {row.state === "running" && row.startedAt ? since(row.startedAt) : NO_VALUE}
                    </TableCell>
                  </TableRow>
                )
              })}
            </Fragment>
          ))}
        </TableBody>
      </Table>
    </div>
  )
}
