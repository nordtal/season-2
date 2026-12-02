import { Link, useNavigate } from "@tanstack/react-router"
import { DataTable, type Column } from "@/components/steward/data-table"
import { Actor } from "@/components/steward/entity"
import { Panel } from "@/components/steward/panel"
import { QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { RunStatus, runKind } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import type { Run } from "@/lib/api"
import { count, dateTime, NO_VALUE } from "@/lib/format"
import { usePagedRuns } from "@/lib/queries"
import { runPath } from "@/lib/run-path"
import { span, t } from "@/lib/texts"
import { CancelButton, ENDINGS, StageBadge, cancellable, runSeconds, savedCount, summaryOf } from "@/pages/operations"

const UPDATE_KINDS = ["UPDATE", "RESTART", "INSTALL"] as const
const BACKUP_KINDS = ["BACKUP", "RESTORE"] as const
const RUNS_PAGE_SIZE = 8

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

export function RunsTable({ section }: { section: "updates" | "backups" }) {
  const navigate = useNavigate()
  const backup = section === "backups"
  const runs = usePagedRuns(backup ? BACKUP_KINDS : UPDATE_KINDS, RUNS_PAGE_SIZE)
  const rows = runs.data?.pages.flatMap((page) => page.items) ?? []

  const table = (
    <QueryState
      query={runs}
      isEmpty={() => rows.length === 0}
      empty={{ title: t(backup ? "steward.backups.no-run" : "steward.updates.no-run") }}
    >
      {(answer) => (
        <>
          <DataTable
            rows={answer ? rows : undefined}
            waiting={4}
            rowKey={(run) => run.id}
            onRowClick={(run) => void navigate(runPath(run))}
            columns={[
              {
                head: t("steward.updates.run"),
                phone: { line: 1, side: "start" },
                className: "font-medium tnum",
                waiting: <SkeletonText width="short" />,
                render: (run) => (
                  <Link
                    {...runPath(run)}
                    className="underline-offset-4 tap-target hover:text-primary hover:underline"
                    onClick={(event) => event.stopPropagation()}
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
                    <RunStatus status={run.status} />
                    {run.stage && !ENDINGS.has(run.stage) ? <StageBadge stage={run.stage} /> : null}
                  </div>
                ),
              },
              ...(backup ? backupColumns : [resultColumn]),
              {
                head: t("steward.updates.initiated-by"),
                phone: { line: 3, side: "end" },
                className: "text-muted-foreground",
                render: (run) => <Actor kind={run.actorKind} id={run.actorId} />,
              },
              ...(!backup && rows.some((run) => cancellable(run)) ? [cancelColumn] : []),
            ]}
          />
          {runs.hasNextPage ? (
            <div className="flex justify-center pt-2">
              <Button
                type="button"
                variant="outline"
                size="sm"
                disabled={runs.isFetchingNextPage}
                onClick={() => void runs.fetchNextPage()}
              >
                {t("steward.updates.load-more")}
              </Button>
            </div>
          ) : null}
        </>
      )}
    </QueryState>
  )
  return backup ? table : <Panel title={t("steward.updates.runs")}>{table}</Panel>
}
