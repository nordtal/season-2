import { FormSection } from "@/components/steward/form-section"
import { DaysSetting, NumberSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { useSettingGroup } from "@/lib/use-setting-group"

/** Consolidated backup schedule, retention windows, disk budget, and database dump settings. */
export function BackupPolicySettings({ title, focus }: TopicViewProps) {
  const backup = useSettingGroup("network/backup")
  return (
    <SettingsWorkspace title={title} groups={[backup]} focus={focus}>
      <FormSection title="Nightly schedule" columns={2}>
        <TextSetting group={backup} path="at" mono width="sm" placeholder="04:45" />
        <DaysSetting group={backup} path="days" className="sm:col-span-2" />
      </FormSection>
      <FormSection title="Retention" columns={2}>
        <NumberSetting group={backup} path="retention.daily" unit="days" />
        <NumberSetting group={backup} path="retention.weekly" unit="weeks" />
        <NumberSetting group={backup} path="retention.monthly" unit="months" />
        <NumberSetting group={backup} path="retention.collapse-after-days" unit="days" />
      </FormSection>
      <FormSection title="Storage and database dump" columns={2}>
        <TextSetting group={backup} path="database-service" mono width="md" />
        <NumberSetting group={backup} path="patience-minutes" unit="min" />
        <NumberSetting group={backup} path="budget-percent" unit="%" />
        <NumberSetting group={backup} path="keep-free-percent" unit="%" />
      </FormSection>
    </SettingsWorkspace>
  )
}
