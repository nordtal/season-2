import { Fragment, type MouseEvent } from "react"
import { Link, useNavigate } from "@tanstack/react-router"
import { ServiceName } from "@/components/steward/service-name"
import { AlertCue, DriftMark, ServiceState } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table"
import { alertsForService, partitionServiceAlerts, worstAlertLevel } from "@/lib/alerts"
import type { Alert, Service } from "@/lib/api"
import { bytes, count, percent, NO_VALUE } from "@/lib/format"
import { since, t } from "@/lib/texts"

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

export function ServiceTable({ groups, alerts }: { groups: ServiceGroup[]; alerts?: readonly Alert[] }) {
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

  return (
    <div className="overflow-x-auto">
      <Table>
        <TableHeader>
          <TableRow className="h-row">
            <TableHead className="px-2.5 text-caption">{t("steward.system.service")}</TableHead>
            <TableHead className="px-2.5 text-caption">{t("steward.operations.state")}</TableHead>
            <TableHead className="hidden px-2.5 text-right text-caption md:table-cell">
              {t("steward.service-page.cpu")}
            </TableHead>
            <TableHead className="hidden px-2.5 text-right text-caption sm:table-cell">
              {t("steward.service-page.ram")}
            </TableHead>
            <TableHead className="hidden px-2.5 text-right text-caption md:table-cell">
              {t("steward.overview.uptime")}
            </TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {groups.map((group) => (
            <Fragment key={group.id}>
              {group.label && groups.length > 1 ? (
                <TableRow data-service-group={group.id} className="h-8 hover:bg-transparent">
                  <TableCell
                    colSpan={5}
                    className="px-2.5 py-0 font-heading text-caption font-medium text-muted-foreground"
                  >
                    {group.label}
                  </TableCell>
                </TableRow>
              ) : null}
              {group.rows.map((row) => {
                const rowAlerts = alertsForService(row.service, alerts)
                const { stateAlerts, extraAlerts } = partitionServiceAlerts(row, rowAlerts)
                const problem = worstAlertLevel(rowAlerts)
                return (
                  <TableRow
                    key={row.service}
                    data-service-row={row.service}
                    data-service-problem={problem}
                    className="h-row cursor-pointer"
                    onClick={(event) => handleRowClick(event, row.service)}
                    onAuxClick={(event) => handleRowAuxClick(event, row.service)}
                  >
                    <TableCell className="px-2.5 py-0">
                      <div className="flex items-center gap-2">
                        {row.service === "proxy" ? (
                          <Link
                            to="/network"
                            onClick={(event) => event.stopPropagation()}
                            className="inline-flex min-w-0 items-center rounded-sm text-label font-medium text-foreground outline-none hover:text-primary-text focus-visible:ring-2 focus-visible:ring-ring"
                          >
                            <ServiceName service={row.service} />
                          </Link>
                        ) : (
                          <Link
                            to="/services/$name"
                            params={{ name: row.service }}
                            onClick={(event) => event.stopPropagation()}
                            className="inline-flex min-w-0 items-center rounded-sm text-label font-medium text-foreground outline-none hover:text-primary-text focus-visible:ring-2 focus-visible:ring-ring"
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
                    <TableCell className="px-2.5 py-1">
                      <span className="flex flex-wrap items-center gap-x-2 gap-y-0.5">
                        <ServiceState service={row} alerts={stateAlerts} />
                        <DriftMark drift={row.drift} image={row.image} localBuild={row.localBuild} />
                        {extraAlerts.length > 0 ? <AlertCue alerts={extraAlerts} /> : null}
                      </span>
                    </TableCell>
                    <TableCell className="hidden px-2.5 py-0 text-right text-label text-muted-foreground tnum md:table-cell">
                      {row.state === "running" ? percent(row.cpuPercent) : NO_VALUE}
                    </TableCell>
                    <TableCell className="hidden px-2.5 py-0 text-right text-label text-muted-foreground tnum sm:table-cell">
                      {row.state === "running" ? bytes(row.memoryBytes) : NO_VALUE}
                    </TableCell>
                    <TableCell className="hidden px-2.5 py-0 text-right text-caption text-muted-foreground tnum md:table-cell">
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
