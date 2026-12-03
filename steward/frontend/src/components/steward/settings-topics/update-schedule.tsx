import { ScheduleFields } from "@/components/steward/settings-kit/schedule-fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

const UPDATE_SCHEDULE_PATHS = ["update.at", "update.days"] as const

/** When Steward updates the stack by itself, on the Updates page. */
export function UpdateScheduleSettings({ title, focus, embedded }: TopicViewProps) {
  const steward = useSettingGroup("steward/steward", { paths: UPDATE_SCHEDULE_PATHS })
  return (
    <SettingsWorkspace title={title} groups={[steward]} focus={focus} embedded={embedded}>
      <div className="grid grid-cols-1 items-start gap-x-6 gap-y-4 sm:grid-cols-2">
        <ScheduleFields
          group={steward}
          timePath="update.at"
          daysPath="update.days"
          placeholder={t("steward.settings-kit.steward-updates-at-placeholder")}
          disabledNote={t("steward.settings-kit.steward-updates-disabled")}
          missingDayNote={t("steward.settings-kit.steward-updates-no-day")}
        />
      </div>
    </SettingsWorkspace>
  )
}
