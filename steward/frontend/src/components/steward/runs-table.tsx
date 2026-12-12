import { useEffect, useRef } from "react"
import { Link, useNavigate } from "@tanstack/react-router"

import { DataTable, type Column } from "@/components/steward/data-table"
import { Actor } from "@/components/steward/entity"
import { FilterBar, FilterChip, FilterChoice, FilterMenu, SearchField } from "@/components/steward/filter-bar"
import { ListPagination, ListPosition } from "@/components/steward/list-pagination"
import { QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { RunResult } from "@/components/steward/run-result"
import { ServiceName } from "@/components/steward/service-name"
import { Status, Tip, runKind, runStatus } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import type { Run } from "@/lib/api"
import { LOCALE, dateTime } from "@/lib/format"
import { useListReturn } from "@/lib/list-return"
import { useCursorRecovery, useListState } from "@/lib/list-state"
import { useRunsPage, useServices } from "@/lib/queries"
import { runPath } from "@/lib/run-path"
import { servicePlace } from "@/lib/services"
import { span, t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"
import { CancelButton, ENDINGS, cancellable, runSeconds, useDeadlineTick, useLiveSeconds } from "@/pages/operations"

const RUNS_PAGE_SIZE = 20

export const RUN_FILTERS = ["kind", "status", "service"] as const
export const RUN_STATUSES = ["PENDING", "RUNNING", "DONE", "FAILED", "CANCELLED"] as const

const DEFAULT_SORT = { key: "when", descending: true }
const SORT_KEYS = new Set(["when", "id", "kind", "status", "duration"])

type ActiveChip = {
  key: (typeof RUN_FILTERS)[number]
  label: string
  value: string
}

/** Places the actively filtered service first so the matching target is visible without expanding overflow badges. */
function prioritizeService(services: readonly string[], activeService: string): string[] {
  if (!activeService || !services.includes(activeService)) return [...services]
  return [activeService, ...services.filter((service) => service !== activeService)]
}

function RunScope({ run, activeService }: { run: Run; activeService: string }) {
  const scope = prioritizeService(run.scope ?? [], activeService)
  const recorded = run.recordedServices ?? []
  const extra = prioritizeService(
    recorded.filter((service) => !scope.includes(service)),
    activeService,
  )
  const primaryVisible = scope.slice(0, 2)
  const primaryOverflow = scope.slice(2)
  const extraVisible = extra.slice(0, 2).map(serviceTitle).join(", ")
  const extraOverflow = extra.slice(2)

  return (
    <div className="flex min-w-0 flex-col gap-0.5 @rows:flex-row @rows:items-center @rows:gap-1.5">
      {scope.length === 0 ? (
        <span className="whitespace-nowrap text-muted-foreground">{t("steward.operations.network")}</span>
      ) : (
        <div className="flex flex-wrap items-center gap-x-2 gap-y-0.5 @rows:flex-nowrap">
          {primaryVisible.map((service) => (
            <ServiceName key={service} service={service} />
          ))}
          {primaryOverflow.length > 0 ? (
            <Tip content={primaryOverflow.map(serviceTitle).join(", ")}>
              <Badge variant="outline" className="h-5 px-1.5 text-badge tnum">
                +{primaryOverflow.length}
              </Badge>
            </Tip>
          ) : null}
        </div>
      )}
      {extra.length > 0 ? (
        <div className="flex min-w-0 flex-wrap items-center gap-x-1.5 gap-y-0.5 text-caption text-muted-foreground @rows:flex-nowrap">
          <span className="truncate @rows:max-w-36 xl:max-w-52 2xl:max-w-64">
            {t("steward.operations.includes-services", { services: extraVisible })}
          </span>
          {extraOverflow.length > 0 ? (
            <Tip content={extraOverflow.map(serviceTitle).join(", ")}>
              <Badge variant="outline" className="h-5 px-1.5 text-badge tnum">
                +{extraOverflow.length}
              </Badge>
            </Tip>
          ) : null}
        </div>
      ) : null}
    </div>
  )
}

export function RunsTable({ kinds }: { kinds: readonly string[] }) {
  const navigate = useNavigate()
  const services = useServices()
  const list = useListState({ filters: RUN_FILTERS, sort: DEFAULT_SORT })
  const kind = list.filter("kind")
  const status = list.filter("status")
  const service = list.filter("service")
  const sort = SORT_KEYS.has(list.sort.key) ? list.sort : DEFAULT_SORT
  const runs = useRunsPage({
    kind,
    status,
    service,
    q: list.settled,
    sort: sort.key,
    dir: sort.descending ? "desc" : "asc",
    after: list.after,
    limit: RUNS_PAGE_SIZE,
  })
  const { recovering, recovered, reason } = useCursorRecovery(list, runs)
  const returning = useListReturn(!recovering && !runs.isFetching && !runs.isPlaceholderData)
  const searchRef = useRef<HTMLInputElement>(null)
  const filterButtonRef = useRef<HTMLButtonElement>(null)
  const chipRefs = useRef(new Map<string, HTMLButtonElement | null>())

  const visibleItems = runs.data?.items
  const hasRunning = Boolean(visibleItems?.some((run) => run.status === "RUNNING" && run.started && !run.finished))
  const liveNow = useLiveSeconds(hasRunning)
  const deadlineNow = useDeadlineTick(visibleItems)
  const effectiveNow = Math.max(liveNow, deadlineNow)

  useEffect(() => {
    if (!recovering && list.after !== undefined && runs.data && !runs.isPlaceholderData) {
      const expectedPage = Math.floor(runs.data.offset / RUNS_PAGE_SIZE) + 1
      if (expectedPage >= 2) list.syncPage(expectedPage)
    }
  }, [list, recovering, runs.data, runs.isPlaceholderData])

  const serviceKeys = new Set((services.data?.services ?? []).map((row) => row.service))
  if (service) serviceKeys.add(service)
  const serviceOptions = [...serviceKeys]
    .map((value) => ({ value, label: serviceTitle(value) }))
    .toSorted(
      (left, right) =>
        servicePlace(left.value) - servicePlace(right.value) || left.label.localeCompare(right.label, LOCALE),
    )

  const activeChips: ActiveChip[] = []
  if (kind) activeChips.push({ key: "kind", label: t("steward.updates.kind"), value: runKind(kind) })
  if (status) activeChips.push({ key: "status", label: t("steward.updates.status"), value: runStatus(status) })
  if (service) activeChips.push({ key: "service", label: t("steward.updates.service"), value: serviceTitle(service) })

  function removeChip(index: number, key: (typeof RUN_FILTERS)[number]) {
    const remaining = activeChips.filter((_, chipIndex) => chipIndex !== index)
    const nextFocusKey = remaining[index]?.key ?? remaining[index - 1]?.key
    list.setFilter(key, "")
    window.requestAnimationFrame(() => {
      if (nextFocusKey) chipRefs.current.get(nextFocusKey)?.focus()
      else filterButtonRef.current?.focus()
    })
  }

  const cancelColumn: Column<Run> = {
    head: "",
    phone: (run) => (cancellable(run, new Date(effectiveNow)) ? { line: 6, side: "wide" } : null),
    render: (run) => (cancellable(run, new Date(effectiveNow)) ? <CancelButton run={run} size="xs" /> : null),
  }

  return (
    <div ref={returning.root} tabIndex={-1} className="flex flex-col gap-3">
      <FilterBar>
        <SearchField
          inputRef={searchRef}
          shortcut="/"
          value={list.q}
          onValueChange={list.setQ}
          label={t("steward.operations.search-runs")}
          placeholder={t("steward.operations.search-runs-hint")}
        />
        <FilterMenu active={list.active} onClear={() => list.clearFilters()} triggerRef={filterButtonRef}>
          <FilterChoice
            label={t("steward.updates.kind")}
            value={kind}
            onValueChange={(next) => list.setFilter("kind", next)}
            options={kinds.map((value) => ({ value, label: runKind(value) }))}
          />
          <FilterChoice
            label={t("steward.updates.status")}
            value={status}
            onValueChange={(next) => list.setFilter("status", next)}
            options={RUN_STATUSES.map((value) => ({ value, label: runStatus(value) }))}
          />
          {serviceOptions.length > 0 ? (
            <FilterChoice
              label={t("steward.updates.service")}
              value={service}
              onValueChange={(next) => list.setFilter("service", next)}
              options={serviceOptions}
            />
          ) : null}
        </FilterMenu>
      </FilterBar>
      {activeChips.length > 0 ? (
        <div className="flex flex-wrap items-center gap-2">
          {activeChips.map((chip, index) => (
            <FilterChip
              key={chip.key}
              label={chip.label}
              value={chip.value}
              buttonRef={(node) => {
                chipRefs.current.set(chip.key, node)
              }}
              onRemove={() => removeChip(index, chip.key)}
            />
          ))}
          {activeChips.length >= 2 ? (
            <Button
              type="button"
              variant="ghost"
              onClick={() => {
                list.clearFilters()
                filterButtonRef.current?.focus()
              }}
            >
              {t("steward.texts.clear-filters")}
            </Button>
          ) : null}
        </div>
      ) : null}
      <ListPosition
        recovered={recovered}
        reason={reason}
        staleText={t("steward.operations.returned-to-page-1")}
        invalidText={t("steward.operations.invalid-runs-page")}
      />
      {recovering ? null : (
        <QueryState
          query={runs}
          isEmpty={({ items }) => items.length === 0}
          empty={
            list.narrowed
              ? {
                  title: t("steward.operations.no-matching-runs"),
                  action: (
                    <Button
                      type="button"
                      variant="outline"
                      onClick={() => {
                        const searchOnly = list.active === 0
                        list.clearFilters({ includeSearch: true })
                        ;(searchOnly ? searchRef.current : filterButtonRef.current)?.focus()
                      }}
                    >
                      {t("steward.texts.clear-filters")}
                    </Button>
                  ),
                }
              : { title: t("steward.updates.no-run") }
          }
        >
          {(answer) => {
            const summary =
              answer && answer.items.length > 0
                ? list.pageIndex === 0 && answer.next === undefined
                  ? t("steward.operations.run-count", { count: answer.items.length })
                  : t("steward.operations.showing-range", {
                      from: answer.offset + 1,
                      to: answer.offset + answer.items.length,
                    })
                : undefined
            return (
              <>
                <DataTable
                  rows={answer?.items}
                  waiting={6}
                  rowKey={(run) => run.id}
                  keyboard={{ searchRef }}
                  onRowClick={(run) => {
                    if (runs.isPlaceholderData) return
                    returning.mark(String(run.id))
                    void navigate({ ...runPath(run), state: returning.state })
                  }}
                  sort={sort}
                  onSortChange={list.setSort}
                  columns={[
                    {
                      head: t("steward.updates.run"),
                      sortKey: "id",
                      initialDirection: "desc",
                      phone: { line: 1, side: "start" },
                      className: "font-medium tnum",
                      waiting: <SkeletonText width="short" />,
                      render: (run) => (
                        <Link
                          {...runPath(run)}
                          className="underline-offset-4 tap-target hover:text-primary hover:underline"
                          data-list-row={String(run.id)}
                          state={returning.state}
                          onClick={(event) => {
                            if (runs.isPlaceholderData) event.preventDefault()
                            else returning.onLink(String(run.id), event)
                            event.stopPropagation()
                          }}
                        >
                          #{run.id}
                        </Link>
                      ),
                    },
                    {
                      head: t("steward.updates.status"),
                      sortKey: "status",
                      initialDirection: "asc",
                      phone: { line: 1, side: "end" },
                      waiting: <Skeleton className="h-5 w-20 rounded-full" />,
                      render: (run) => (
                        <div className="flex flex-wrap items-center gap-1.5 @rows:flex-nowrap">
                          <Status domain="run" value={run.status} />
                          {run.stage && !ENDINGS.has(run.stage) ? <Status domain="stage" value={run.stage} /> : null}
                        </div>
                      ),
                    },
                    {
                      head: t("steward.updates.kind"),
                      sortKey: "kind",
                      initialDirection: "asc",
                      phone: { line: 2, side: "start" },
                      headClassName: "max-2xl:px-2",
                      className: "@rows:max-2xl:px-2",
                      render: (run) => runKind(run.kind),
                    },
                    {
                      head: t("steward.updates.when"),
                      sortKey: "when",
                      initialDirection: "desc",
                      phone: { line: 2, side: "end" },
                      headClassName: "max-2xl:px-2",
                      className: "text-caption whitespace-nowrap tnum @rows:max-2xl:px-2",
                      render: (run) => dateTime(run.started || run.requested),
                    },
                    {
                      head: t("steward.operations.scope"),
                      phone: { line: 3, side: "start" },
                      className: "@rows:max-w-44 xl:max-w-72 2xl:max-w-96",
                      render: (run) => <RunScope run={run} activeService={service} />,
                    },
                    {
                      head: t("steward.operations.duration"),
                      sortKey: "duration",
                      initialDirection: "desc",
                      end: true,
                      phone: { line: 3, side: "end" },
                      headClassName: "max-2xl:px-2",
                      className: "whitespace-nowrap tnum @rows:max-2xl:px-2",
                      render: (run) =>
                        run.started ? (
                          span(runSeconds(run, run.status === "RUNNING" && !run.finished ? effectiveNow : undefined))
                        ) : (
                          <span className="text-muted-foreground">{t("steward.operations.not-started")}</span>
                        ),
                    },
                    {
                      head: t("steward.updates.result"),
                      grow: true,
                      phone: { line: 4, side: "wide" },
                      render: (run) => <RunResult run={run} compact />,
                    },
                    {
                      head: t("steward.updates.initiated-by"),
                      headClassName: "max-xl:hidden",
                      phone: { line: 5, side: "start" },
                      className: "@rows:max-xl:hidden @rows:max-w-36 text-muted-foreground",
                      render: (run) => <Actor kind={run.actorKind} id={run.actorId} name={run.actor?.name} />,
                    },
                    ...(answer?.items.some((run) => cancellable(run, new Date(effectiveNow))) ? [cancelColumn] : []),
                  ]}
                />
                <ListPagination list={list} next={answer?.next} waiting={runs.isPlaceholderData} summary={summary} />
              </>
            )
          }}
        </QueryState>
      )}
    </div>
  )
}
