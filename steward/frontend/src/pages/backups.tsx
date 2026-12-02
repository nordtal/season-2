import { useMemo, useState } from "react"
import { Link, useLocation, useNavigate, useParams, useSearch } from "@tanstack/react-router"
import { DownloadIcon } from "@/components/ui/icons"
import { TERM_ICON } from "@/components/steward/term-icons"
import { toast } from "sonner"

import { api, errorMessage, type Backup, type Run, type RunArchive } from "@/lib/api"
import {
  archived,
  archiveMatches,
  diskArchiveSubject,
  groupBackupsByRun,
  latestBackup,
  volumeLabel,
  type BackupGroup,
} from "@/lib/backup-name"
import { bytes, dateTime, relative, NO_VALUE } from "@/lib/format"
import { useAlerts, useBackups, useBackupSummary, useConfig, useSchedule } from "@/lib/queries"
import { serviceTitle } from "@/lib/words"
import { useRunLock } from "@/lib/run-lock"
import { alertsForBackups, alertsUnavailableCause, currentAlerts } from "@/lib/alerts"
import { choice, span, t } from "@/lib/texts"
import { RestoreDialog } from "@/components/steward/restore-dialog"
import { PageHead } from "@/components/steward/page-head"
import { Panel } from "@/components/steward/panel"
import { RowActions } from "@/components/steward/row-actions"
import { Stat } from "@/components/steward/stat"
import { When } from "@/components/steward/when"
import { AlertCue, AlertsUnavailableBadge, StatusBadge } from "@/components/steward/status"
import { Empty, QueryState, SkeletonText } from "@/components/steward/query-state"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { AskButton, RunPage, savedCount } from "@/pages/operations"
import { DataTable } from "@/components/steward/data-table"
import { BackupDestinationsPanel } from "@/pages/backup-destinations"
import { BackupPolicyPanel } from "@/components/steward/settings-topics/backup-policy"

import { RunsTable } from "@/components/steward/runs-table"
import { FilterBar } from "@/components/steward/filter-bar"
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs"
const INITIAL_ARCHIVE_GROUPS = 3

type BackupsSearch = { tab?: "runs" | "storage"; google?: string }

export function backupsSearch(search: Record<string, unknown>): BackupsSearch {
  const tab = search.tab === "runs" || search.tab === "storage" ? search.tab : undefined
  return { tab, google: typeof search.google === "string" ? search.google : undefined }
}

/**
 * Everything about the backups. A secret is never drawn. A backup and a restore are runs like every other.
 */
export function BackupsPage() {
  const search = useSearch({ from: "/backups" })
  const hash = useLocation({ select: (location) => location.hash })
  const navigate = useNavigate({ from: "/backups" })
  const alerts = useAlerts()
  const alertsUnavailable = alertsUnavailableCause(alerts)
  const [restoreOpen, setRestoreOpen] = useState(false)
  const [restoreTarget, setRestoreTarget] = useState("")

  function openRestore(archiveName = "") {
    setRestoreTarget(archiveName)
    setRestoreOpen(true)
  }

  return (
    <Tabs
      value={search.tab ?? (search.google || hash === "backup-settings" ? "storage" : "archives")}
      onValueChange={(tab) =>
        void navigate({
          search: { tab: tab === "runs" || tab === "storage" ? tab : undefined },
          hash: "",
          replace: true,
        })
      }
      className="flex flex-col gap-2"
    >
      <PageHead
        title={t("steward.backups.title")}
        state={alertsUnavailable ? <AlertsUnavailableBadge cause={alertsUnavailable} /> : undefined}
        tabs={
          <TabsList variant="line" className="max-sm:flex-wrap max-sm:justify-start max-sm:data-[variant=line]:h-auto">
            <TabsTrigger value="archives" className="px-2 max-sm:h-8 max-sm:flex-none sm:px-3">
              {t("steward.backups.archives")}
            </TabsTrigger>
            <TabsTrigger value="runs" className="px-2 max-sm:h-8 max-sm:flex-none sm:px-3">
              {t("steward.backups.runs")}
            </TabsTrigger>
            <TabsTrigger value="storage" className="px-2 max-sm:h-8 max-sm:flex-none sm:px-3">
              {t("steward.backups.schedule-storage")}
            </TabsTrigger>
          </TabsList>
        }
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <RestoreDialog
              open={restoreOpen}
              chosen={restoreTarget}
              onChosenChange={setRestoreTarget}
              onOpenChange={(next) => {
                setRestoreOpen(next)
                if (!next) setRestoreTarget("")
              }}
            />
            <AskButton kind="BACKUP" variant="default" label={t("steward.backups.back-up-now")} size="sm" />
          </div>
        }
      />

      <TabsContent value="archives" className="flex flex-col gap-6">
        <Summary />
        <DiskArchives onRestore={openRestore} />
      </TabsContent>
      <TabsContent value="runs">
        <RunsTable section="backups" />
      </TabsContent>
      <TabsContent id="backup-settings" value="storage" className="flex scroll-mt-4 flex-col gap-6">
        <BackupPolicyPanel title={t("steward.settings-kit.backup-settings")} />
        <BackupDestinationsPanel />
      </TabsContent>
    </Tabs>
  )
}

/**
 * Three numbers, about two to a row on a phone: latest backup run, real local storage capacity, and next scheduled run.
 */
function Summary() {
  const backups = useBackups()
  const summary = useBackupSummary()
  const alerts = useAlerts()
  const schedule = useSchedule()
  const backupConfig = useConfig("network/backup")
  const at = typeof backupConfig.data?.values?.at === "string" ? backupConfig.data.values.at : undefined

  const newest = latestBackup(backups.data)
  const localAlerts = alertsForBackups(currentAlerts(alerts), "local")
  const latestAt = summary.data?.latestAt ?? newest?.modified
  const latestReady = summary.data !== undefined || backups.data !== undefined
  const latestDetail = summary.data?.latestAt
    ? t("steward.backups.archives-summary", {
        count: summary.data.archiveCount,
        size: bytes(summary.data.totalBytes),
      })
    : newest
      ? newest.human
      : latestReady
        ? t("steward.backups.none-finished")
        : NO_VALUE
  const latestOffsite = summary.data?.latestAt
    ? t("steward.backups.offsite-state", { offsite: summary.data.offsite })
    : undefined

  const diskUsable = summary.data?.diskUsableBytes
  const diskTotal = summary.data?.diskTotalBytes
  const allArchives = backups.data ?? []
  const allArchivesBytes = allArchives.reduce((total, item) => total + item.bytes, 0)
  const storageValue =
    diskUsable !== undefined && diskTotal !== undefined
      ? t("steward.backups.storage-free", { free: bytes(diskUsable) })
      : summary.data !== undefined
        ? t("steward.backups.storage-unavailable")
        : NO_VALUE
  const storageHint =
    diskUsable !== undefined && diskTotal !== undefined
      ? t("steward.backups.storage-of", {
          used: bytes(Math.max(0, diskTotal - diskUsable)),
          total: bytes(diskTotal),
        })
      : backups.data !== undefined
        ? t("steward.backups.archives-summary", { count: allArchives.length, size: bytes(allArchivesBytes) })
        : undefined

  return (
    <div className="grid grid-cols-2 gap-x-4 gap-y-5 lg:grid-cols-3">
      <Stat
        label={t("steward.backups.latest")}
        value={latestAt ? <When at={latestAt} /> : latestReady ? t("steward.backups.none") : NO_VALUE}
        tone={latestReady && !latestAt ? "down" : undefined}
        hint={
          <span className="flex flex-col gap-1">
            <span>{latestDetail}</span>
            {latestOffsite ? <span>{latestOffsite}</span> : null}
            {localAlerts.length > 0 ? <AlertCue alerts={localAlerts} /> : null}
          </span>
        }
      />
      <Stat label={t("steward.backups.storage")} value={storageValue} hint={storageHint} />
      <Stat
        label={t("steward.backups.next")}
        value={schedule.data?.nextBackupAt ? relative(schedule.data.nextBackupAt) : NO_VALUE}
        hint={
          schedule.data?.nextBackupAt
            ? `${at ?? schedule.data.backupAt} ${schedule.data.zone}`
            : schedule.isPending
              ? NO_VALUE
              : t("steward.backups.no-clock")
        }
      />
    </div>
  )
}

async function triggerArchiveDownload(file: string): Promise<void> {
  await api<void>("/api/step-up")
  const link = document.createElement("a")
  link.href = `/api/backups/${encodeURIComponent(file)}/download`
  link.download = file
  link.click()
}

function groupOffsiteState(group: BackupGroup): "all" | "partial" | "none" {
  const copied = group.archives.filter((item) => item.offsite).length
  if (copied === 0) return "none"
  return copied === group.archives.length ? "all" : "partial"
}

function DiskArchives({ onRestore }: { onRestore: (archive: string) => void }) {
  const backups = useBackups()
  const lock = useRunLock()
  const [downloading, setDownloading] = useState<string | null>(null)
  const [showAll, setShowAll] = useState(false)
  const [subject, setSubject] = useState("")
  const [storage, setStorage] = useState("")
  const filters = [
    { value: "database", label: t("steward.backups.database-filter"), chosen: subject, choose: setSubject },
    { value: "smp", label: serviceTitle("smp"), chosen: subject, choose: setSubject },
    { value: "hunger-games", label: serviceTitle("hunger-games"), chosen: subject, choose: setSubject },
    { value: "offsite", label: t("steward.backups.offsite"), chosen: storage, choose: setStorage },
    { value: "local", label: t("steward.backups.local-only"), chosen: storage, choose: setStorage },
  ]
  const groups = useMemo(
    () => groupBackupsByRun((backups.data ?? []).filter((archive) => archiveMatches(archive, subject, storage))),
    [backups.data, subject, storage],
  )
  const visibleGroups = showAll ? groups : groups.slice(0, INITIAL_ARCHIVE_GROUPS)

  async function download(file: string): Promise<void> {
    setDownloading(file)
    try {
      await triggerArchiveDownload(file)
    } catch (failure) {
      toast.error(errorMessage(failure))
    } finally {
      setDownloading(null)
    }
  }

  return (
    <div className="flex flex-col gap-3">
      <FilterBar>
        {filters.map(({ value, label, chosen, choose }) => (
          <Button
            key={value}
            type="button"
            size="sm"
            variant={chosen === value ? "default" : "outline"}
            aria-pressed={chosen === value}
            onClick={() => {
              choose(chosen === value ? "" : value)
              setShowAll(false)
            }}
          >
            {label}
          </Button>
        ))}
      </FilterBar>
      <QueryState
        query={backups}
        isEmpty={() => groups.length === 0}
        empty={{
          title: t(subject || storage ? "steward.backups.no-matching-archives" : "steward.backups.no-archives-on-disk"),
        }}
      >
        {(answer) =>
          !answer ? (
            <SkeletonText width="long" />
          ) : (
            <div className="flex flex-col gap-5">
              {visibleGroups.map((group) => (
                <section key={group.key} className="flex flex-col gap-2">
                  <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-1 border-b border-border pb-2">
                    <div className="flex flex-wrap items-center gap-2 text-sm">
                      {group.runId !== undefined ? (
                        <Link
                          to="/backups/$id"
                          params={{ id: String(group.runId) }}
                          className="font-medium underline-offset-4 tap-target hover:text-primary hover:underline"
                        >
                          {t("steward.backups.archive-group-run", { id: group.runId })}
                        </Link>
                      ) : (
                        <span className="font-medium">
                          {group.archives.every((archive) => archive.partial)
                            ? t("steward.backups.archive-group-partial")
                            : t("steward.backups.archive-group-uncatalogued")}
                        </span>
                      )}
                      <span className="text-xs text-muted-foreground">{dateTime(group.modified)}</span>
                    </div>
                    <div className="flex flex-wrap items-center gap-3 text-xs text-muted-foreground tnum">
                      <span>
                        {t("steward.backups.archives-summary", {
                          count: group.archives.length,
                          size: bytes(group.totalBytes),
                        })}
                      </span>
                      <StatusBadge tone={groupOffsiteState(group) === "all" ? "ok" : "idle"}>
                        {t("steward.backups.offsite-state", { offsite: groupOffsiteState(group) })}
                      </StatusBadge>
                    </div>
                  </div>
                  <DataTable
                    rows={group.archives}
                    waiting={2}
                    rowKey={(item) => item.name}
                    columns={[
                      {
                        head: t("steward.backups.holds-column"),
                        grow: true,
                        phone: { line: 1, side: "start" },
                        render: (item) => (
                          <div className="flex min-w-0 flex-wrap items-center gap-1.5">
                            <span className="font-medium">
                              {t("steward.backups.holds", { subject: diskArchiveSubject(item), partial: item.partial })}
                            </span>
                            {!item.inBackup ? (
                              <Badge variant="outline" className="font-normal text-muted-foreground">
                                {t("steward.backups.left")}
                              </Badge>
                            ) : null}
                          </div>
                        ),
                      },
                      {
                        head: t("steward.backups.took"),
                        end: true,
                        phone: { line: 2, side: "start", labelled: true },
                        className: "text-muted-foreground tnum",
                        render: (item) => (item.tookMillis !== undefined ? span(item.tookMillis / 1000) : NO_VALUE),
                      },
                      {
                        head: t("steward.backups.size"),
                        end: true,
                        phone: { line: 1, side: "end" },
                        className: "tnum",
                        render: (item) => bytes(item.bytes),
                      },
                      {
                        head: t("steward.backups.status"),
                        phone: { line: 2, side: "end" },
                        render: (item) => (
                          <div className="flex flex-wrap items-center gap-1.5">
                            {item.stopVerified === false ? (
                              <StatusBadge tone="warn">{t("steward.backups.stop-unverified")}</StatusBadge>
                            ) : null}
                            <StatusBadge tone={item.offsite ? "ok" : "idle"}>
                              {item.offsite ? t("steward.backups.offsite") : t("steward.backups.local-only")}
                            </StatusBadge>
                          </div>
                        ),
                      },
                      {
                        head: "",
                        phone: "action",
                        render: (item) =>
                          item.partial ? null : (
                            <RowActions
                              label={t("steward.backups.archive-actions", { file: item.name })}
                              actions={[
                                {
                                  key: "download",
                                  label: t("steward.service-page.download"),
                                  icon: <DownloadIcon aria-hidden />,
                                  disabled: downloading === item.name,
                                  onSelect: () => void download(item.name),
                                },
                                ...(item.restoresInto
                                  ? [
                                      {
                                        key: "restore",
                                        label: t("steward.backups.restore"),
                                        icon: <TERM_ICON.restore aria-hidden />,
                                        destructive: true,
                                        disabled: lock.locked,
                                        onSelect: () => onRestore(item.name),
                                      },
                                    ]
                                  : []),
                              ]}
                            />
                          ),
                      },
                    ]}
                  />
                </section>
              ))}
              {groups.length > INITIAL_ARCHIVE_GROUPS ? (
                <div className="flex justify-center">
                  <Button type="button" variant="outline" size="sm" onClick={() => setShowAll((open) => !open)}>
                    {showAll
                      ? t("steward.backups.show-fewer-runs")
                      : t("steward.backups.show-all-runs", { count: groups.length })}
                  </Button>
                </div>
              ) : null}
            </div>
          )
        }
      </QueryState>
    </div>
  )
}

/** Returns the archives the run saved, from the catalogue and not from the disk. */
function savedBy(run: Run): RunArchive[] {
  return run.steps.flatMap((step) => step.saved)
}

/** An archive the run saved or pruned, with the file on the disk if it is still there. */
type RunFile = RunArchive & { onDisk?: Backup }

/** Returns the archives the run saved, then those it pruned, each found on the disk by its name. */
function filesOf(run: Run, backups: Backup[]): RunFile[] {
  const disk = new Map(backups.map((backup) => [backup.name, backup]))
  return [...savedBy(run), ...run.steps.flatMap((step) => step.pruned)].map((archive) => ({
    ...archive,
    onDisk: disk.get(archive.file),
  }))
}

/** Returns where the file is: when it was written, pruned with its rule, or missing from the disk. */
function whereabouts(file: RunFile): string {
  if (file.onDisk) return dateTime(file.onDisk.modified)
  if (file.rule) return t("steward.backups.pruned", { rule: choice(file.rule) })
  return t("steward.backups.missing")
}

function holds(file: RunFile): string {
  const what = archived(file.file)
  const subject =
    what.kind === "database"
      ? t("steward.backups.database")
      : what.subject
        ? volumeLabel(what.subject)
        : t("steward.backups.unknown")
  return t("steward.backups.holds", { subject, partial: file.onDisk?.partial ?? false })
}

/** The page of one backup run: the update run's page with the archives the run saved and pruned. */
export function BackupRunDetailPage() {
  const { id } = useParams({ from: "/backups/$id" })
  return (
    <RunPage
      id={id}
      title={t("steward.backups.backup", { id })}
      list={{ to: "/backups", label: t("steward.backups.all-backups") }}
    >
      {(run) => (run?.kind === "RESTORE" ? null : <Archives run={run} />)}
    </RunPage>
  )
}

function Archives({ run }: { run?: Run }) {
  const backups = useBackups()
  const files = run ? filesOf(run, backups.data ?? []) : []

  return (
    <Panel title={t("steward.backups.archives")}>
      {backups.error ? (
        <QueryState query={backups}>{() => null}</QueryState>
      ) : run && backups.data && files.length === 0 ? (
        <Empty
          title={t(
            savedCount(run) > 0
              ? "steward.backups.not-catalogued"
              : run.status === "PENDING" || run.status === "RUNNING"
                ? "steward.backups.no-archive-yet"
                : "steward.backups.no-archive",
          )}
        />
      ) : (
        <DataTable
          rows={run && backups.data ? files : undefined}
          waiting={3}
          rowKey={(file) => `${file.file}-${file.rule ?? ""}`}
          columns={[
            {
              head: t("steward.backups.archive"),
              grow: true,
              phone: { line: 1, side: "wide" },
              waiting: <SkeletonText className="text-xs" width="long" />,
              render: (file) => <code className="text-xs break-all">{file.file}</code>,
            },
            {
              head: t("steward.backups.holds-column"),
              phone: { line: 2, side: "start" },
              render: holds,
            },
            {
              head: t("steward.backups.written"),
              phone: { line: 3, side: "start" },
              className: "text-muted-foreground",
              render: (file) =>
                file.onDisk ? whereabouts(file) : <span className="text-warning">{whereabouts(file)}</span>,
            },
            {
              head: t("steward.backups.size"),
              end: true,
              phone: { line: 2, side: "end" },
              className: "tnum",
              render: (file) => bytes(file.bytes),
            },
            {
              head: "",
              phone: "action",
              render: (file) => (!file.onDisk || file.onDisk.partial ? null : <BackupDownload file={file.file} />),
            },
          ]}
        />
      )}
    </Panel>
  )
}

/** Checks the key before starting a browser download so archives can stream to disk. */
function BackupDownload({ file }: { file: string }) {
  const [checking, setChecking] = useState(false)

  async function download(): Promise<void> {
    setChecking(true)
    try {
      await triggerArchiveDownload(file)
    } catch (failure) {
      toast.error(errorMessage(failure))
    } finally {
      setChecking(false)
    }
  }

  return (
    <button
      type="button"
      disabled={checking}
      aria-label={t("steward.backups.download-file", { file })}
      className="inline-flex min-h-0 text-muted-foreground tap-target hover:text-foreground disabled:opacity-50"
      onClick={() => void download()}
    >
      <DownloadIcon className="size-4" aria-hidden />
    </button>
  )
}
