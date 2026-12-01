import { FormSection } from "@/components/steward/form-section"
import { NumberSetting, SwitchSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { useSettingGroup } from "@/lib/use-setting-group"

/** Waiting world and chunk distances for Limbo. */
export function LimboSettings({ title, focus }: TopicViewProps) {
  const config = useSettingGroup("limbo/config")
  const distances = useSettingGroup("limbo/distances")
  return (
    <SettingsWorkspace title={title} groups={[config, distances]} focus={focus}>
      <FormSection title="Limbo world" columns={2}>
        <TextSetting group={config} path="world-name" mono width="full" />
        <NumberSetting group={config} path="spawn-y" width="full" />
        <NumberSetting group={config} path="title-refresh-seconds" unit="s" />
        <SwitchSetting group={config} path="blindness" />
      </FormSection>
      <FormSection title={distances.group.schema.label || "Distances"} columns={2}>
        <NumberSetting group={distances} path="view-distance" />
        <NumberSetting group={distances} path="simulation-distance" />
      </FormSection>
    </SettingsWorkspace>
  )
}
