import { useState } from "react"

import { TERM_ICON } from "@/components/steward/term-icons"
import { announceSave } from "@/lib/announce-save"
import { useConfig, useConfigs, useSaveConfig } from "@/lib/queries"
import { settingGroup, type GroupId } from "@/lib/setting-groups"
import type { Json } from "@/lib/setting-rules"
import { t } from "@/lib/texts"

function readPath(root: Record<string, unknown>, path: string): unknown {
  let current: unknown = root
  for (const part of path.split(".")) {
    if (current === null || current === undefined || typeof current !== "object" || Array.isArray(current))
      return undefined
    current = Reflect.get(current, part)
  }
  return current
}
import { Empty, Failure, Loading } from "@/components/steward/query-state"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import {
  ResponsiveDialog,
  ResponsiveDialogClose,
  ResponsiveDialogContent,
  ResponsiveDialogFooter,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
  ResponsiveDialogTrigger,
} from "@/components/ui/responsive-dialog"

/** A group that is not published yet gets no form. */
export function useStewardConfig() {
  return useGroupConfig("steward/steward")
}

/** Reads `network/backup`, returning undefined while unpublished. */
export function useBackupConfig() {
  return useGroupConfig("network/backup")
}

function useGroupConfig(path: GroupId) {
  const configs = useConfigs()
  const file = configs.data?.find((location) => location.path === path)
  const document = useConfig(file?.path ?? "", Boolean(file))
  return {
    file: file?.path,
    document: document.data,
    pending: configs.isPending || (Boolean(file) && document.isPending),
  }
}

const WEEKDAYS = [
  { label: () => t("steward.form.weekday", { day: "monday" }), value: "MONDAY" },
  { label: () => t("steward.form.weekday", { day: "tuesday" }), value: "TUESDAY" },
  { label: () => t("steward.form.weekday", { day: "wednesday" }), value: "WEDNESDAY" },
  { label: () => t("steward.form.weekday", { day: "thursday" }), value: "THURSDAY" },
  { label: () => t("steward.form.weekday", { day: "friday" }), value: "FRIDAY" },
  { label: () => t("steward.form.weekday", { day: "saturday" }), value: "SATURDAY" },
  { label: () => t("steward.form.weekday", { day: "sunday" }), value: "SUNDAY" },
] as const

function chosenDays(items: unknown): string[] {
  if (!Array.isArray(items)) return []
  const stems = new Set(
    items
      .filter((item): item is string => typeof item === "string")
      .map((item) => item.trim().slice(0, 3).toUpperCase()),
  )
  return WEEKDAYS.filter((day) => stems.has(day.value.slice(0, 3))).map((day) => day.value)
}

function DayPicker({
  days,
  disabled,
  labelledBy,
  onChange,
}: {
  days: string[]
  disabled: boolean
  labelledBy: string
  onChange: (days: string[]) => void
}) {
  return (
    <div role="group" aria-labelledby={labelledBy} className="grid grid-cols-7 gap-1.5">
      {WEEKDAYS.map((day) => {
        const on = days.includes(day.value)
        return (
          <Button
            key={day.value}
            type="button"
            size="sm"
            className="px-0"
            variant={on ? "default" : "outline"}
            aria-pressed={on}
            disabled={disabled}
            onClick={() =>
              onChange(
                on
                  ? days.filter((chosen) => chosen !== day.value)
                  : WEEKDAYS.filter((candidate) => candidate.value === day.value || days.includes(candidate.value)).map(
                      (candidate) => candidate.value,
                    ),
              )
            }
          >
            {day.label()}
          </Button>
        )
      })}
    </div>
  )
}

/** A form footer's count of changed fields, shown once one has changed. */
export function ChangedCount({ count }: { count: number }) {
  if (count === 0) return null
  return (
    <span className="self-center text-sm text-muted-foreground tnum max-sm:order-last sm:mr-auto">
      {t("steward.form.changed", { count })}
    </span>
  )
}

const BACKUP_EXTRA_KEYS = [
  "retention.daily",
  "retention.weekly",
  "retention.monthly",
  "retention.collapse-after-days",
] as const

/**
 * Edits either the backup schedule and retention (`network/backup`) or the update schedule (`steward/steward`).
 */
export function ScheduleDialog({ job, empty, noDay }: { job: "backup" | "update"; empty: string; noDay: string }) {
  const groupId: GroupId = job === "backup" ? "network/backup" : "steward/steward"
  const atKey = job === "backup" ? "at" : "update.at"
  const daysKey = job === "backup" ? "days" : "update.days"
  const extraKeys = job === "backup" ? BACKUP_EXTRA_KEYS : ([] as const)
  const [open, setOpen] = useState(false)

  const { file, document, pending } = useGroupConfig(groupId)
  const save = useSaveConfig(file ?? "")
  const schema = settingGroup(groupId).schema
  const [draft, setDraft] = useState<Record<string, string>>({})
  const [pickedDays, setPickedDays] = useState<string[] | undefined>(undefined)
  const [lastDocument, setLastDocument] = useState(document)
  if (lastDocument !== document) {
    setLastDocument(document)
    setDraft({})
    setPickedDays(undefined)
  }

  const values = document?.values ?? {}
  const rawAt = readPath(values, atKey)
  const storedAt = typeof rawAt === "string" ? rawAt : ""
  const fileDays = chosenDays(readPath(values, daysKey))
  const days = pickedDays ?? fileDays
  const daysChanged = pickedDays !== undefined && pickedDays.join() !== fileDays.join()
  const at = draft[atKey] ?? storedAt

  const changes: Record<string, Json> = {}
  if (draft[atKey] !== undefined && draft[atKey] !== storedAt) changes[atKey] = draft[atKey]
  if (daysChanged) changes[daysKey] = days
  for (const key of extraKeys) {
    const raw = readPath(values, key)
    const stored = typeof raw === "number" ? String(raw) : ""
    const typed = draft[key]
    if (typed !== undefined && typed.trim() !== "" && typed !== stored) {
      const parsed = Number(typed.trim())
      if (!Number.isNaN(parsed)) changes[key] = parsed
    }
  }
  const count = Object.keys(changes).length
  const saving = save.isPending
  const writable = Boolean(document?.writable)

  function toggle(next: boolean) {
    if (saving) return
    if (next) save.reset()
    setOpen(next)
  }

  async function submit() {
    if (!document || count === 0) return
    try {
      const saved = await save.mutateAsync({ revision: document.revision, changes })
      announceSave(t("steward.form.schedule-saved"), saved.reload)
      setOpen(false)
    } catch {
      /** The failed mutation's error is drawn in the dialog. */
    }
  }

  return (
    <ResponsiveDialog open={open} onOpenChange={toggle}>
      <ResponsiveDialogTrigger asChild>
        <Button variant="outline" size="sm">
          <TERM_ICON.schedule />
          {t("steward.form.schedule")}
        </Button>
      </ResponsiveDialogTrigger>
      <ResponsiveDialogContent aria-describedby={undefined}>
        <ResponsiveDialogHeader>
          <ResponsiveDialogTitle>{t("steward.form.schedule")}</ResponsiveDialogTitle>
        </ResponsiveDialogHeader>

        {pending ? (
          <Loading rows={job === "backup" ? 5 : 3} />
        ) : !document ? (
          <Empty title={empty} />
        ) : (
          <div className="flex flex-col gap-4">
            <div className="flex flex-col gap-1.5">
              <Label id={`${daysKey}-label`}>{t("steward.form.days")}</Label>
              <DayPicker
                days={days}
                labelledBy={`${daysKey}-label`}
                disabled={!writable || saving}
                onChange={setPickedDays}
              />
              {at.trim() !== "" && days.length === 0 ? <p className="text-xs text-destructive">{noDay}</p> : null}
            </div>
            <div className="flex flex-col gap-1.5">
              <Label htmlFor={atKey}>{schema.children?.[atKey]?.label ?? t("steward.form.schedule")}</Label>
              <Input
                id={atKey}
                value={at}
                disabled={!writable || saving}
                autoComplete="off"
                onChange={(event) => setDraft((was) => ({ ...was, [atKey]: event.target.value }))}
              />
            </div>
            {extraKeys.map((key) => {
              const raw = readPath(values, key)
              const stored = typeof raw === "number" ? String(raw) : ""
              const leaf = key.split(".").at(-1) ?? key
              const label = schema.children?.retention?.children?.[leaf]?.label ?? leaf
              return (
                <div key={key} className="flex flex-col gap-1.5">
                  <Label htmlFor={key}>{label}</Label>
                  <Input
                    id={key}
                    type="number"
                    inputMode="numeric"
                    className="tnum"
                    value={draft[key] ?? stored}
                    disabled={!writable || saving}
                    onChange={(event) => setDraft((was) => ({ ...was, [key]: event.target.value }))}
                  />
                </div>
              )
            })}
            {save.error ? <Failure error={save.error} write /> : null}
          </div>
        )}

        <ResponsiveDialogFooter>
          <ChangedCount count={count} />
          <ResponsiveDialogClose asChild>
            <Button type="button" variant="outline" disabled={saving}>
              {t("steward.form.cancel")}
            </Button>
          </ResponsiveDialogClose>
          <Button type="button" disabled={count === 0 || !writable || saving} onClick={() => void submit()}>
            {saving ? t("steward.form.saving") : t("steward.form.save")}
          </Button>
        </ResponsiveDialogFooter>
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )
}
