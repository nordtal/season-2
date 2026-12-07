import { DaysSetting, TextSetting, timeOfDayProblem } from "@/components/steward/settings-kit/fields"
import { LOCALE } from "@/lib/format"
import { useSchedule } from "@/lib/queries"
import { nextScheduledRun } from "@/lib/schedule-preview"
import type { GroupId, PathsOf } from "@/lib/setting-groups"
import { t } from "@/lib/texts"
import { useNow } from "@/lib/use-now"
import type { SettingGroupState } from "@/lib/use-setting-group"
import { hasRecognizedWeekday } from "@/lib/weekdays"

export function ScheduleFields<G extends GroupId>({
  group,
  timePath,
  daysPath,
  placeholder,
  disabledNote,
  missingDayNote,
}: {
  group: SettingGroupState<G>
  timePath: PathsOf<G, string>
  daysPath: PathsOf<G, string[]>
  placeholder: string
  disabledNote?: string
  missingDayNote: string
}) {
  const schedule = useSchedule()
  const now = useNow()
  const at = group.read(timePath)
  const rawDays = group.read(daysPath)
  const days = Array.isArray(rawDays) ? rawDays.filter((day): day is string => typeof day === "string") : []
  const scheduled = typeof at === "string" && at.trim() !== ""
  const missingDay = scheduled && !hasRecognizedWeekday(days)
  const zone = schedule.data?.zone
  const next = zone && typeof at === "string" ? nextScheduledRun(at, days, zone, now) : null

  return (
    <>
      <TextSetting
        group={group}
        path={timePath}
        tabular
        width="sm"
        status={zone}
        placeholder={placeholder}
        validate={timeOfDayProblem}
      />
      <DaysSetting group={group} path={daysPath} inactive={!scheduled} className="sm:col-span-2" />
      {missingDay ? (
        <p role="status" className="text-caption text-warning sm:col-span-2">
          {missingDayNote}
        </p>
      ) : !scheduled && disabledNote ? (
        <p className="text-caption text-muted-foreground sm:col-span-2">{disabledNote}</p>
      ) : null}
      {next && zone ? (
        <p className="text-caption text-muted-foreground sm:col-span-2">
          {t("steward.settings-kit.next-run-preview", {
            at: `${new Intl.DateTimeFormat(LOCALE, { dateStyle: "medium", timeStyle: "short", timeZone: zone }).format(next)} (${zone})`,
          })}
        </p>
      ) : null}
    </>
  )
}
