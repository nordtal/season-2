import { useMemo, useState } from "react"
import { useNavigate } from "@tanstack/react-router"
import { toast } from "sonner"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { Empty, QueryState } from "@/components/steward/query-state"
import { Hint, StatusBadge, runKind } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Alert, AlertTitle } from "@/components/ui/alert"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { diskArchiveSubject } from "@/lib/backup-name"
import { bytes, dateTime } from "@/lib/format"
import { useBackups, useRestore } from "@/lib/queries"
import { useRunLock } from "@/lib/run-lock"
import { t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"
import { runPath } from "@/lib/run-path"

export function RestoreDialog({
  open,
  chosen,
  onChosenChange,
  onOpenChange,
  triggerLabel = t("steward.backups.restore"),
}: {
  open: boolean
  chosen: string
  onChosenChange?: (archive: string) => void
  onOpenChange: (open: boolean) => void
  triggerLabel?: string
}) {
  const backups = useBackups()
  const navigate = useNavigate()
  const restore = useRestore()
  const lock = useRunLock()
  const [typed, setTyped] = useState("")
  const [backupFirst, setBackupFirst] = useState(true)
  const [target, setTarget] = useState("")
  const restorable = useMemo(
    () =>
      (backups.data ?? [])
        .filter((backup) => !backup.partial && backup.restoresInto)
        .toSorted((a, b) => Date.parse(b.modified) - Date.parse(a.modified)),
    [backups.data],
  )
  const selected = restorable.find((backup) => backup.name === chosen && backup.inBackup)
  const replaces = selected?.restoresInto ?? ""
  const displayName = selected ? (selected.restoreName ?? diskArchiveSubject(selected)) : ""
  const database = replaces === "nordtal"
  const stops = selected?.restoreStops
  const selectedTarget = replaces || target
  const targets = new Map<string, string>()
  for (const backup of restorable) {
    if (backup.restoresInto) targets.set(backup.restoresInto, diskArchiveSubject(backup))
  }
  const snapshots = restorable.filter((backup) => backup.restoresInto === selectedTarget)

  return (
    <AskThenAct
      open={open}
      onOpenChange={(next) => {
        onOpenChange(next)
        setTyped("")
        setBackupFirst(true)
        if (!next) setTarget("")
      }}
      trigger={
        <Hint tip={lock.title}>
          <Button
            type="button"
            variant="outline"
            size="sm"
            aria-disabled={lock.locked || undefined}
            className={lock.locked ? "cursor-not-allowed opacity-50" : undefined}
            onClick={(event) => {
              if (lock.locked) event.preventDefault()
            }}
            onKeyDown={(event) => {
              if (lock.locked && (event.key === "Enter" || event.key === " ")) event.preventDefault()
            }}
          >
            <TERM_ICON.restore aria-hidden />
            {triggerLabel}
          </Button>
        </Hint>
      }
      title={t("steward.backups.restore")}
      action={t("steward.backups.restore")}
      destructive
      disabled={!replaces || typed !== displayName}
      ariaDisabled={lock.locked}
      act={() =>
        restore.mutateAsync({ archive: chosen, confirm: typed, backupFirst: database || backupFirst }).then((run) => {
          toast.success(t("steward.operations.entered", { kind: runKind("RESTORE"), run: run.id }))
          void navigate(runPath(run))
        })
      }
    >
      {lock.locked && lock.title ? (
        <Alert>
          <TERM_ICON.warning aria-hidden />
          <AlertTitle>{lock.title}</AlertTitle>
        </Alert>
      ) : null}
      {backups.isPending || backups.error ? (
        <QueryState query={backups} rows={2}>
          {() => null}
        </QueryState>
      ) : !onChosenChange && !selected ? (
        <Empty title={t("steward.backups.missing")} />
      ) : restorable.length === 0 ? (
        <Empty
          title={t("steward.backups.nothing-to-restore")}
          note={
            !backups.data?.length
              ? t("steward.backups.empty-directory")
              : backups.data.every((backup) => backup.partial)
                ? t("steward.backups.all-partial")
                : undefined
          }
        />
      ) : (
        <div className="flex flex-col gap-4">
          <div className="flex flex-col gap-1.5">
            <Label htmlFor="restore-target">{t("steward.backups.restore-target")}</Label>
            <Select
              disabled={!onChosenChange}
              value={selectedTarget}
              onValueChange={(value) => {
                setTarget(value)
                onChosenChange?.("")
                setTyped("")
              }}
            >
              <SelectTrigger id="restore-target" className="w-full">
                <SelectValue placeholder={t("steward.backups.choose-target")} />
              </SelectTrigger>
              <SelectContent>
                {[...targets]
                  .toSorted(([, a], [, b]) => a.localeCompare(b))
                  .map(([value, name]) => (
                    <SelectItem key={value} value={value}>
                      {name}
                    </SelectItem>
                  ))}
              </SelectContent>
            </Select>
          </div>
          <div className="flex flex-col gap-1.5">
            <Label htmlFor="restore-archive">{t("steward.backups.snapshot")}</Label>
            <Select
              disabled={!selectedTarget || !onChosenChange}
              value={selected?.name ?? ""}
              onValueChange={(value) => {
                setTarget(selectedTarget)
                onChosenChange?.(value)
                setTyped("")
              }}
            >
              <SelectTrigger
                id="restore-archive"
                className="w-full data-[size=default]:h-auto data-[size=default]:min-h-8"
              >
                <SelectValue placeholder={t("steward.backups.choose-archive")} />
              </SelectTrigger>
              <SelectContent>
                {snapshots.map((backup) => (
                  <SelectItem key={backup.name} value={backup.name} disabled={!backup.inBackup}>
                    <span className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-0.5">
                      <span>{dateTime(backup.modified)}</span>
                      <span className="text-caption text-muted-foreground">{bytes(backup.bytes)}</span>
                      {backup.stopVerified !== undefined ? (
                        <StatusBadge tone={backup.stopVerified ? "ok" : "warn"}>
                          {t(backup.stopVerified ? "steward.backups.stop-verified" : "steward.backups.stop-unverified")}
                        </StatusBadge>
                      ) : null}
                      {!backup.inBackup ? <span className="text-caption">{t("steward.backups.left")}</span> : null}
                    </span>
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </div>
          {replaces ? (
            <>
              <div className="flex flex-col gap-2 text-sm text-muted-foreground">
                <p>{t(database ? "steward.backups.database-outage" : "steward.backups.volume-outage")}</p>
                {stops?.length ? <p>{stops.map(serviceTitle).join(", ")}</p> : null}
              </div>
              {database ? null : (
                <Label className="flex items-center gap-2">
                  <input
                    type="checkbox"
                    className="size-4 accent-primary"
                    checked={backupFirst}
                    onChange={(event) => setBackupFirst(event.target.checked)}
                  />
                  {t("steward.backups.save-first")}
                </Label>
              )}
              <div className="flex flex-col gap-1.5">
                <Label htmlFor="restore-confirm">
                  {t("steward.backups.type")} <span className="font-mono">{displayName}</span>
                </Label>
                <Input
                  id="restore-confirm"
                  value={typed}
                  autoComplete="off"
                  spellCheck={false}
                  onChange={(event) => setTyped(event.target.value)}
                />
              </div>
              <p className="text-xs text-warning">
                {database ? t("steward.backups.database-replaced") : t("steward.backups.volume-replaced")}
              </p>
            </>
          ) : null}
        </div>
      )}
    </AskThenAct>
  )
}
