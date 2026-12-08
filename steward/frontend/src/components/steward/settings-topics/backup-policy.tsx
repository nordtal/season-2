import { FormSection } from "@/components/steward/form-section"
import { NumberSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"
import { ScheduleFields } from "@/components/steward/settings-kit/schedule-fields"

/** The backup schedule, retention windows, disk budget and database dump, on the Backups page. */
export function BackupPolicySettings({ title, focus, embedded }: TopicViewProps) {
  const backup = useSettingGroup("network/backup")
  return (
    // `network/backup` lives in the shared network namespace, while Steward runs backup jobs.
    <SettingsWorkspace
      title={title}
      groups={[backup]}
      scope={serviceTitle("steward")}
      focus={focus}
      embedded={embedded}
    >
      <BackupPolicyFields backup={backup} />
    </SettingsWorkspace>
  )
}

function BackupPolicyFields({ backup }: { backup: SettingGroupState<"network/backup"> }) {
  const daily = backup.get("retention.daily")
  const weekly = backup.get("retention.weekly")
  const monthly = backup.get("retention.monthly")
  const collapseAfter = backup.get("retention.collapse-after-days")
  return (
    <>
      <FormSection title={t("steward.settings-kit.backup-schedule")} columns={2}>
        <ScheduleFields
          group={backup}
          timePath="at"
          daysPath="days"
          placeholder="04:45"
          disabledNote={t("steward.settings-kit.backup-schedule-disabled")}
          missingDayNote={t("steward.settings-kit.backup-schedule-no-day")}
        />
      </FormSection>
      <FormSection title={t("steward.settings-kit.backup-retention")} columns={2}>
        <NumberSetting
          group={backup}
          path="retention.daily"
          unit={t("steward.settings-kit.unit-days", { count: daily })}
        />
        <NumberSetting
          group={backup}
          path="retention.weekly"
          unit={t("steward.settings-kit.unit-weeks", { count: weekly })}
          status={weekly === 0 ? t("steward.settings-kit.backup-retention-weekly-off") : undefined}
        />
        <NumberSetting
          group={backup}
          path="retention.monthly"
          unit={t("steward.settings-kit.unit-months", { count: monthly })}
          status={monthly === 0 ? t("steward.settings-kit.backup-retention-monthly-off") : undefined}
        />
        <NumberSetting
          group={backup}
          path="retention.collapse-after-days"
          unit={t("steward.settings-kit.unit-days", { count: collapseAfter })}
        />
      </FormSection>
      <FormSection title={t("steward.settings-kit.backup-storage")} columns={2}>
        <TextSetting group={backup} path="database-service" mono width="md" />
        <NumberSetting group={backup} path="patience-minutes" unit={t("steward.settings-kit.unit-minutes")} />
        <NumberSetting group={backup} path="budget-percent" unit={t("steward.settings-kit.unit-percent")} />
        <NumberSetting group={backup} path="keep-free-percent" unit={t("steward.settings-kit.unit-percent")} />
      </FormSection>
    </>
  )
}
