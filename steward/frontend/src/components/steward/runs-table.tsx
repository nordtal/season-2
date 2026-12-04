import { Link, useNavigate } from "@tanstack/react-router"
import { DataTable, type Column } from "@/components/steward/data-table"
import { Actor } from "@/components/steward/entity"
import { FilterBar, FilterChoice, FilterMenu, SearchField } from "@/components/steward/filter-bar"
import { ListPagination, ListPosition } from "@/components/steward/list-pagination"
import { Panel } from "@/components/steward/panel"
import { QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { Status, runKind } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import type { Run } from "@/lib/api"
import { count, dateTime, NO_VALUE } from "@/lib/format"
import { useRunsPage } from "@/lib/queries"
import { useListReturn } from "@/lib/list-return"
import { useCursorRecovery, useListState } from "@/lib/list-state"
import { runPath } from "@/lib/run-path"
import { span, t } from "@/lib/texts"
import { CancelButton, ENDINGS, cancellable, runSeconds, savedCount, summaryOf } from "@/pages/operations"

const RUNS_PAGE_SIZE = 8
const RUN_FILTERS = ["kind"] as const
const NEWEST_FIRST = { key: "id", descending: true }

const backupColumns: Column<Run>[] = [
  {
    head: t("steward.backups.archives"),
    end: true,
    phone: { line: 3, side: "start", labelled: true },
    render: (run) => (run.kind === "RESTORE" || run.steps.length === 0 ? NO_VALUE : count(savedCount(run))),
  },
]

const cancelColumn: Column<Run> = {
  head: "",
  phone: { line: 4, side: "wide" },
  render: (run) => (cancellable(run) ? <CancelButton run={run} /> : null),
}

const resultColumn: Column<Run> = {
  head: t("steward.updates.result"),
  grow: true,
  phone: { line: 3, side: "start" },
  render: (run) =>
    run.stage === "NOTHING_TO_DO" ? (
      <span className="flex items-center gap-1.5 text-muted-foreground">
        <TERM_ICON.nothingToDo className="size-3.5 shrink-0" aria-hidden />
        {t("steward.operations.nothing-to-do")}
      </span>
    ) : (
      <div className="flex flex-col gap-0.5">
        {summaryOf(run).map((part, partIndex) => (
          <span key={partIndex}>{part}</span>
        ))}
      </div>
    ),
}

export function RunsTable({ kinds }: { kinds: readonly string[] }) {
  const navigate = useNavigate()
  const list = useListState({ filters: RUN_FILTERS, sort: NEWEST_FIRST })
  const kind = list.filter("kind")
  const backup = kind === "BACKUP"
  const sort = list.sort.key === "id" ? list.sort : NEWEST_FIRST
  const runs = useRunsPage({
    kind,
    q: list.settled,
    ascending: !sort.descending,
    after: list.after,
    limit: RUNS_PAGE_SIZE,
  })
  const { recovering, recovered } = useCursorRecovery(list, runs)
  const returning = useListReturn(!recovering && !runs.isFetching && !runs.isPlaceholderData)

  return (
    <Panel title={t("steward.updates.runs")}>
      <div ref={returning.root} tabIndex={-1} className="flex flex-col gap-3">
        <FilterBar>
          <SearchField value={list.q} onValueChange={list.setQ} label={t("steward.shell.list-search")} />
          <FilterMenu active={list.active} onClear={list.clearFilters}>
            <FilterChoice
              label={t("steward.updates.kind")}
              value={kind}
              onValueChange={(next) => list.setFilter("kind", next)}
              options={kinds.map((value) => ({ value, label: runKind(value) }))}
            />
          </FilterMenu>
        </FilterBar>
        <ListPosition recovered={recovered} />
        {recovering ? null : (
          <QueryState
            query={runs}
            isEmpty={({ items }) => items.length === 0}
            empty={{ title: t(backup ? "steward.backups.no-run" : "steward.updates.no-run") }}
          >
            {(answer) => (
              <>
                <DataTable
                  rows={answer?.items}
                  waiting={4}
                  rowKey={(run) => run.id}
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
                      head: t("steward.updates.when"),
                      phone: { line: 2, side: "start" },
                      render: (run) => (
                        <div className="flex flex-col gap-0.5">
                          {dateTime(run.started || run.requested)}
                          {backup && run.finished && run.started ? (
                            <span className="text-caption text-muted-foreground">{span(runSeconds(run))}</span>
                          ) : null}
                        </div>
                      ),
                    },
                    {
                      head: t("steward.updates.kind"),
                      phone: { line: 2, side: "end" },
                      render: (run) => runKind(run.kind),
                    },
                    {
                      head: t("steward.updates.status"),
                      phone: { line: 1, side: "end" },
                      waiting: <Skeleton className="h-5 w-20 rounded-full" />,
                      render: (run) => (
                        <div className="flex flex-wrap items-center gap-1.5">
                          <Status domain="run" value={run.status} />
                          {run.stage && !ENDINGS.has(run.stage) ? <Status domain="stage" value={run.stage} /> : null}
                        </div>
                      ),
                    },
                    ...(backup ? backupColumns : [resultColumn]),
                    {
                      head: t("steward.updates.initiated-by"),
                      phone: { line: 3, side: "end" },
                      className: "text-muted-foreground",
                      render: (run) => <Actor kind={run.actorKind} id={run.actorId} name={run.actor?.name} />,
                    },
                    ...(answer?.items.some((run) => cancellable(run)) ? [cancelColumn] : []),
                  ]}
                />
                <ListPagination list={list} next={answer?.next} waiting={runs.isPlaceholderData} />
              </>
            )}
          </QueryState>
        )}
      </div>
    </Panel>
  )
}
