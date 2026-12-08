import { SECTION_GAP } from "@/app/frames"
import { useMemo, useRef, useState } from "react"
import { Link, useLocation, useRouter } from "@tanstack/react-router"
import { DownloadIcon } from "@/components/ui/icons"
import { TERM_ICON } from "@/components/steward/term-icons"

import { api, type Backup, type Run, type RunArchive } from "@/lib/api"
import { notify } from "@/lib/notify"
import {
  archived,
  archiveMatches,
  archiveSubjectKey,
  diskArchiveSubject,
  groupBackupsByRun,
  latestBackup,
  volumeLabel,
  type BackupGroup,
} from "@/lib/backup-name"
import { LOCALE, NO_VALUE, bytes, dateTime, relative } from "@/lib/format"
import { useAlerts, useBackups, useBackupSummary, useConfig, useSchedule, useServices } from "@/lib/queries"
import { serviceTitle } from "@/lib/words"
import { useRunLock } from "@/lib/run-lock"
import { alertsForBackups, alertsUnavailableCause, currentAlerts } from "@/lib/alerts"
import { choice, span, t } from "@/lib/texts"
import { RestoreDialog } from "@/components/steward/restore-dialog"
import { Panel } from "@/components/steward/panel"
import { RowActions } from "@/components/steward/row-actions"
import { SummaryCard, UsageBar } from "@/components/steward/stat"
import { When } from "@/components/steward/when"
import { AlertCue, AlertsUnavailableBadge, StatusBadge } from "@/components/steward/status"
import { Empty, QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { AskButton } from "@/pages/operations"
import { DataTable, type Column } from "@/components/steward/data-table"
import { BackupDestinationsPanel } from "@/pages/backup-destinations"
import { BackupPolicySettings } from "@/components/steward/settings-topics/backup-policy"

import { FilterBar, FilterChip, FilterChoice, FilterMenu } from "@/components/steward/filter-bar"
import { useListReturn } from "@/lib/list-return"
import { listSearch, useListState, type ListSearch } from "@/lib/list-state"
const INITIAL_ARCHIVE_GROUPS = 3

declare module "@tanstack/react-router" {
  interface HistoryState {
    archiveExpansion?: string
  }
}

/** The archive list's filters in the URL: what an archive holds and where its copy is. */
export const ARCHIVE_FILTERS = ["subject", "copy"] as const

type BackupsSearch = { tab?: "runs" | "storage"; google?: string; field?: string } & ListSearch<"subject" | "copy">

export function backupsSearch(search: Record<string, unknown>): BackupsSearch {
  const tab = search.tab === "runs" || search.tab === "storage" ? search.tab : undefined
  return {
    ...listSearch(search, ARCHIVE_FILTERS),
    tab,
    google: typeof search.google === "string" ? search.google : undefined,
    field: typeof search.field === "string" && search.field !== "" ? search.field : undefined,
  }
}

/** Alerts unavailable badge for non-Available tabs of OperationsHub, hoisted into PageHead. */
export function OperationsAlertsState() {
  const alerts = useAlerts()
  const alertsUnavailable = alertsUnavailableCause(alerts)
  return alertsUnavailable ? <AlertsUnavailableBadge cause={alertsUnavailable} /> : null
}

/** Tab-level actions for the Backups tab, hoisted into OperationsHub's PageHead. */
export function BackupArchivesActions({
  restoreOpen,
  restoreTarget,
  onRestoreTargetChange,
  onRestoreOpenChange,
}: {
  restoreOpen: boolean
  restoreTarget: string
  onRestoreTargetChange: (next: string) => void
  onRestoreOpenChange: (next: boolean) => void
}) {
  return (
    <div className="flex flex-wrap items-center gap-2">
      <RestoreDialog
        open={restoreOpen}
        chosen={restoreTarget}
        onChosenChange={onRestoreTargetChange}
        onOpenChange={onRestoreOpenChange}
      />
      <AskButton kind="BACKUP" variant="default" label={t("steward.backups.back-up-now")} />
    </div>
  )
}

/** Lists the archives and their summary. */
export function BackupArchives({ onRestore }: { onRestore: (archive: string) => void }) {
  return (
    <div className={`flex flex-col ${SECTION_GAP}`}>
      <Summary />
      <DiskArchives onRestore={onRestore} />
    </div>
  )
}

export function BackupStorage({ focus }: { focus?: string }) {
  return (
    <div id="backup-settings" className={`flex scroll-mt-4 flex-col ${SECTION_GAP}`}>
      <BackupPolicySettings title={t("steward.settings-kit.topic-backup-policy")} focus={focus} embedded />
      <BackupDestinationsPanel />
    </div>
  )
}

/**
 * Three framed figures: the latest backup, the free space where archives are kept, and the next scheduled backup. A
 * figure that could not be read says so, apart from one that has nothing to show.
 */
function Summary() {
  const backups = useBackups()
  const summary = useBackupSummary()
  const alerts = useAlerts()
  const schedule = useSchedule()
  const backupConfig = useConfig("network/backup")
  const at = typeof backupConfig.data?.values?.at === "string" ? backupConfig.data.values.at : undefined

  const newest = latestBackup(backups.data)
  const localAlerts = alertsForBackups(currentAlerts(alerts), "all")
  const latestAt = summary.data?.latestAt ?? newest?.modified
  const anyFailed = summary.isError || backups.isError
  const anyPending = summary.isPending || backups.isPending
  const none = !latestAt && !anyFailed && !anyPending
  const latestValue = latestAt ? (
    <When at={latestAt} />
  ) : anyFailed ? (
    t("steward.operations.unavailable")
  ) : none ? (
    t("steward.backups.none")
  ) : undefined
  const latestDetail = summary.data?.latestAt ? (
    <span className="flex flex-col">
      <span>
        {t("steward.backups.archives-summary", {
          count: summary.data.archiveCount,
          size: bytes(summary.data.totalBytes),
        })}
      </span>
      <span>{t("steward.backups.offsite-state", { offsite: summary.data.offsite })}</span>
      {summary.isError ? <span>{t("steward.backups.last-known-unavailable")}</span> : null}
    </span>
  ) : newest ? (
    <span className="flex flex-col">
      <span>{t("steward.backups.latest-saved-archive")}</span>
      <span>{newest.human}</span>
      {anyFailed ? <span>{t("steward.backups.last-known-unavailable")}</span> : null}
    </span>
  ) : anyFailed ? (
    t("steward.backups.status-unreadable")
  ) : undefined

  const diskUsable = summary.data?.diskUsableBytes
  const diskTotal = summary.data?.diskTotalBytes
  const capacity = diskUsable !== undefined && diskTotal !== undefined && diskTotal > 0
  const archives = backups.data ?? []
  const storageValue = capacity
    ? t("steward.backups.storage-free", { free: bytes(diskUsable) })
    : summary.isPending
      ? undefined
      : t("steward.operations.unavailable")
  const storageDetail = capacity
    ? t("steward.backups.storage-of", { used: bytes(Math.max(0, diskTotal - diskUsable)), total: bytes(diskTotal) })
    : !summary.isPending
      ? t("steward.backups.storage-unreadable")
      : backups.data !== undefined
        ? t("steward.backups.archives-summary", {
            count: archives.length,
            size: bytes(archives.reduce((total, item) => total + item.bytes, 0)),
          })
        : backups.isError
          ? t("steward.backups.storage-unreadable")
          : undefined

  const next = schedule.data?.nextBackupAt
  const nextValue = schedule.isError
    ? t("steward.operations.unavailable")
    : schedule.data === undefined
      ? undefined
      : next
        ? relative(next)
        : t("steward.updates.not-scheduled")
  const nextDetail = schedule.isError
    ? t("steward.operations.schedule-unreadable")
    : schedule.data === undefined
      ? undefined
      : next
        ? `${at ?? schedule.data.backupAt} ${schedule.data.zone}`
        : t("steward.backups.no-clock")

  return (
    <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 sm:gap-4 lg:grid-cols-3">
      <SummaryCard
        label={t("steward.backups.latest")}
        value={latestValue}
        tone={none ? "down" : undefined}
        detail={latestDetail}
        curve={
          localAlerts.length > 0 ? (
            <AlertCue alerts={localAlerts} />
          ) : none ? (
            <StatusBadge tone="down">{t("steward.backups.none-finished")}</StatusBadge>
          ) : null
        }
      />
      <SummaryCard
        label={t("steward.backups.storage")}
        value={storageValue}
        detail={storageDetail}
        curve={
          capacity ? (
            <div className="flex w-full items-center">
              <UsageBar used={Math.max(0, diskTotal - diskUsable)} total={diskTotal} />
            </div>
          ) : null
        }
      />
      <SummaryCard label={t("steward.backups.next")} value={nextValue} detail={nextDetail} curve={null} />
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
  const services = useServices()
  const lock = useRunLock()
  const [downloading, setDownloading] = useState<string | null>(null)
  const list = useListState({ filters: ARCHIVE_FILTERS })
  const subject = list.filter("subject")
  const storage = list.filter("copy")
  const scope = JSON.stringify([subject, storage])
  const showAll = useLocation({ select: (location) => location.state.archiveExpansion === scope })
  const router = useRouter()
  const returning = useListReturn(!backups.isFetching)
  const filterButtonRef = useRef<HTMLButtonElement>(null)
  const chipRefs = useRef(new Map<string, HTMLButtonElement | null>())

  const subjectOptions = useMemo(() => {
    const keys = new Set<string>()
    for (const row of services.data?.services ?? []) keys.add(row.service)
    for (const archive of backups.data ?? []) {
      const key = archiveSubjectKey(archive)
      if (key && key !== "database") keys.add(key)
    }
    if (subject && subject !== "database") keys.add(subject)
    return [
      { value: "database", label: t("steward.backups.database-filter") },
      ...[...keys]
        .map((value) => ({ value, label: serviceTitle(value) }))
        .toSorted((left, right) => left.label.localeCompare(right.label, LOCALE)),
    ]
  }, [backups.data, services.data, subject])

  const allGroups = useMemo(() => groupBackupsByRun(backups.data ?? []), [backups.data])
  const groups = useMemo(() => {
    if (!subject && !storage) return allGroups.map((group) => ({ group, visible: group.archives }))
    return allGroups
      .map((group) => ({
        group,
        visible: group.archives.filter((archive) => archiveMatches(archive, subject, storage)),
      }))
      .filter(({ visible }) => visible.length > 0)
  }, [allGroups, storage, subject])

  const activeChips: { key: (typeof ARCHIVE_FILTERS)[number]; label: string; value: string }[] = []
  if (subject) {
    activeChips.push({
      key: "subject",
      label: t("steward.backups.contents-filter"),
      value: subject === "database" ? t("steward.backups.database-filter") : serviceTitle(subject),
    })
  }
  if (storage) {
    activeChips.push({
      key: "copy",
      label: t("steward.backups.copy-filter"),
      value: storage === "offsite" ? t("steward.backups.offsite") : t("steward.backups.local-only"),
    })
  }

  function removeChip(index: number, key: (typeof ARCHIVE_FILTERS)[number]) {
    const remaining = activeChips.filter((_, chipIndex) => chipIndex !== index)
    const nextFocusKey = remaining[index]?.key ?? remaining[index - 1]?.key
    list.setFilter(key, "")
    window.requestAnimationFrame(() => {
      if (nextFocusKey) chipRefs.current.get(nextFocusKey)?.focus()
      else filterButtonRef.current?.focus()
    })
  }

  function toggleGroups() {
    const location = router.history.location
    router.history.replace(location.href, { ...location.state, archiveExpansion: showAll ? undefined : scope })
  }

  const visibleGroups = showAll ? groups : groups.slice(0, INITIAL_ARCHIVE_GROUPS)
  const uncataloguedCount = visibleGroups.filter(
    (entry) => entry.group.runId === undefined && !entry.group.archives.every((archive) => archive.partial),
  ).length

  async function download(file: string): Promise<void> {
    setDownloading(file)
    try {
      await triggerArchiveDownload(file)
    } catch (failure) {
      notify.failed(failure)
    } finally {
      setDownloading(null)
    }
  }

  const archiveColumns: Column<Backup>[] = [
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
                      disabled: lock.locked || !item.inBackup,
                      disabledReason: lock.locked
                        ? lock.title
                        : !item.inBackup
                          ? t("steward.backups.volume-not-backed-up")
                          : undefined,
                      onSelect: () => onRestore(item.name),
                    },
                  ]
                : []),
            ]}
          />
        ),
    },
  ]

  return (
    <div ref={returning.root} tabIndex={-1} className="flex flex-col gap-3">
      <FilterBar>
        <FilterMenu active={list.active} onClear={() => list.clearFilters()} triggerRef={filterButtonRef}>
          <FilterChoice
            label={t("steward.backups.contents-filter")}
            value={subject}
            onValueChange={(next) => list.setFilter("subject", next)}
            options={subjectOptions}
          />
          <FilterChoice
            label={t("steward.backups.copy-filter")}
            value={storage}
            onValueChange={(next) => list.setFilter("copy", next)}
            options={[
              { value: "offsite", label: t("steward.backups.offsite") },
              { value: "local", label: t("steward.backups.local-only") },
            ]}
          />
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
      <QueryState
        query={backups}
        isEmpty={() => groups.length === 0}
        empty={
          list.active > 0
            ? {
                title: t("steward.backups.no-matching-archives"),
                action: (
                  <Button
                    type="button"
                    variant="outline"
                    onClick={() => {
                      list.clearFilters()
                      filterButtonRef.current?.focus()
                    }}
                  >
                    {t("steward.texts.clear-filters")}
                  </Button>
                ),
              }
            : { title: t("steward.backups.no-archives-on-disk") }
        }
      >
        {(answer) =>
          !answer ? (
            <div className="flex flex-col gap-5">
              {[0, 1].map((placeholder) => (
                <section key={placeholder} className="flex flex-col gap-2">
                  <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-1 border-b border-border pb-2">
                    <Skeleton className="h-5 w-44" />
                    <Skeleton className="h-5 w-36" />
                  </div>
                  <DataTable rows={undefined} waiting={3} rowKey={(item) => item.name} columns={archiveColumns} />
                </section>
              ))}
            </div>
          ) : (
            <div className="flex flex-col gap-5">
              {visibleGroups.map(({ group, visible }) => {
                const isPartial = group.archives.every((archive) => archive.partial)
                const datedUncatalogued = group.runId === undefined && !isPartial && uncataloguedCount > 1
                return (
                  <section key={group.key} className="flex flex-col gap-2">
                    <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-1 border-b border-border pb-2">
                      <div className="flex flex-wrap items-center gap-2 text-body">
                        {group.runId !== undefined ? (
                          <Link
                            to="/runs/$id"
                            params={{ id: String(group.runId) }}
                            data-list-row={String(group.runId)}
                            state={returning.state}
                            onClick={(event) => returning.onLink(String(group.runId), event)}
                            className="font-medium underline-offset-4 tap-target hover:text-primary hover:underline"
                          >
                            {t("steward.backups.archive-group-run", { id: group.runId })}
                          </Link>
                        ) : (
                          <span className="font-medium">
                            {isPartial
                              ? t("steward.backups.archive-group-partial")
                              : datedUncatalogued
                                ? t("steward.backups.archive-group-uncatalogued-dated", {
                                    date: dateTime(group.modified),
                                  })
                                : t("steward.backups.archive-group-uncatalogued")}
                          </span>
                        )}
                        {datedUncatalogued ? null : (
                          <span className="text-caption text-muted-foreground">{dateTime(group.modified)}</span>
                        )}
                      </div>
                      <div className="flex flex-wrap items-center gap-3 text-caption text-muted-foreground tnum">
                        {visible.length !== group.archives.length ? (
                          <span>
                            {t("steward.backups.showing-of-archives", {
                              shown: visible.length,
                              total: group.archives.length,
                            })}
                          </span>
                        ) : null}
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
                    <DataTable rows={visible} waiting={2} rowKey={(item) => item.name} columns={archiveColumns} />
                  </section>
                )
              })}
              {groups.length > INITIAL_ARCHIVE_GROUPS ? (
                <div className="flex justify-center">
                  <Button type="button" variant="outline" onClick={toggleGroups}>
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

export function RunArchives({ run }: { run?: Run }) {
  const backups = useBackups()
  const files = run ? filesOf(run, backups.data ?? []) : []

  return (
    <Panel title={t("steward.backups.archives")}>
      {backups.error ? (
        <QueryState query={backups}>{() => null}</QueryState>
      ) : run && backups.data && files.length === 0 ? (
        <Empty
          title={t(
            run.summary.saved > 0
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
              waiting: <SkeletonText className="text-caption" width="long" />,
              render: (file) => <code className="text-caption break-all">{file.file}</code>,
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
      notify.failed(failure)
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
      <DownloadIcon className="size-3" aria-hidden />
    </button>
  )
}
