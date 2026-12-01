import { FormSection } from "@/components/steward/form-section"
import { NumberSetting, ReferenceSetting, StringListSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { useSettingGroup } from "@/lib/use-setting-group"

/** Which worlds SMP loads and how far around each player chunks tick and render. */
export function WorldsSettings({ title, focus }: TopicViewProps) {
  const worlds = useSettingGroup("smp/worlds")
  const distances = useSettingGroup("smp/distances")
  return (
    <SettingsWorkspace title={title} groups={[worlds, distances]} focus={focus}>
      <FormSection title={worlds.group.schema.label || "Worlds"} columns={3}>
        <ReferenceSetting group={worlds} path="world-nordtal" width="full" />
        <ReferenceSetting group={worlds} path="world-nether" width="full" />
        <ReferenceSetting group={worlds} path="world-end" width="full" />
        <StringListSetting group={worlds} path="extra-worlds" className="sm:col-span-2 lg:col-span-3" />
        <ReferenceSetting group={worlds} path="required-datapacks" className="sm:col-span-2 lg:col-span-3" />
      </FormSection>
      <FormSection title={distances.group.schema.label || "Distances"} columns={2}>
        <NumberSetting group={distances} path="view-distance" />
        <NumberSetting group={distances} path="simulation-distance" />
      </FormSection>
    </SettingsWorkspace>
  )
}
