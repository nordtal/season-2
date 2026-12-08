import { FormSection } from "@/components/steward/form-section"
import { NumberSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** Host resource and backup age thresholds that raise Steward alerts, on the Journal page. */
export function AlertsSettings({ title, focus, embedded = false, hideHeader = false }: TopicViewProps) {
  const alerts = useSettingGroup("steward/alerts")
  return (
    <SettingsWorkspace title={title} groups={[alerts]} focus={focus} embedded={embedded} hideHeader={hideHeader}>
      <FormSection columns={3}>
        <NumberSetting group={alerts} path="disk-percent" unit={t("steward.settings-kit.unit-percent")} />
        <NumberSetting group={alerts} path="memory-percent" unit={t("steward.settings-kit.unit-percent")} />
        <NumberSetting
          group={alerts}
          path="backup-age-hours"
          unit={t("steward.settings-kit.unit-hours", { count: alerts.get("backup-age-hours") })}
        />
      </FormSection>
    </SettingsWorkspace>
  )
}
