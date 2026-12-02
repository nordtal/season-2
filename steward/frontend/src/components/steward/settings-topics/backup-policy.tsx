import { Link } from "@tanstack/react-router"

import { FormSection } from "@/components/steward/form-section"
import { NumberSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { topicFile } from "@/lib/settings-registry"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"
import { ScheduleFields } from "@/components/steward/settings-kit/schedule-fields"

/** Consolidated backup schedule, retention windows, disk budget, and database dump settings. */
export function BackupPolicySettings({ title, focus }: TopicViewProps) {
  const backup = useSettingGroup("network/backup")
  return (
    <SettingsWorkspace title={title} groups={[backup]} focus={focus}>
      <BackupPolicyFields backup={backup} />
    </SettingsWorkspace>
  )
}

/** Embedded backup settings panel for the scrolling Backups page, without fixed-height nested scrolling. */
export function BackupPolicyPanel({ title }: { title: string }) {
  const backup = useSettingGroup("network/backup")
  return (
    <SettingsWorkspace
      title={title}
      groups={[backup]}
      embedded
      headerActions={
        <Link
          to="/system"
          search={{ tab: "settings", file: topicFile("backup-policy") }}
          className="text-caption font-medium text-primary-text hover:underline"
        >
          {t("steward.settings-kit.edit-all", { topic: t("steward.settings-kit.topic-backup-policy") })}
        </Link>
      }
    >
      <BackupPolicyFields backup={backup} />
    </SettingsWorkspace>
  )
}

/** Reusable backup policy fields shared between Network settings and the inline Backups panel. */
export function BackupPolicyFields({ backup }: { backup: SettingGroupState<"network/backup"> }) {
  return (
    <>
      <FormSection title={t("steward.settings-kit.backup-schedule")} columns={2}>
        <ScheduleFields
          group={backup}
          timePath="at"
          daysPath="days"
          placeholder="04:45"
          missingDayNote={t("steward.settings-kit.backup-schedule-no-day")}
        />
      </FormSection>
      <FormSection title={t("steward.settings-kit.backup-retention")} columns={2}>
        <NumberSetting group={backup} path="retention.daily" unit={t("steward.settings-kit.unit-days")} />
        <NumberSetting group={backup} path="retention.weekly" unit={t("steward.settings-kit.unit-weeks")} />
        <NumberSetting group={backup} path="retention.monthly" unit={t("steward.settings-kit.unit-months")} />
        <NumberSetting group={backup} path="retention.collapse-after-days" unit={t("steward.settings-kit.unit-days")} />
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
