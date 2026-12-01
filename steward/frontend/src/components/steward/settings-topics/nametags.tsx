import { FormSection } from "@/components/steward/form-section"
import { NumberSetting, SelectSetting, SwitchSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** How player name tags display above heads on SMP. */
export function NametagsSettings({ title, focus }: TopicViewProps) {
  const group = useSettingGroup("smp/nametags")
  const blocks = t("steward.settings-kit.unit-blocks")
  return (
    <SettingsWorkspace title={title} groups={[group]} focus={focus}>
      <FormSection title={t("steward.settings-kit.nametags-visibility")} columns={3}>
        <SwitchSetting group={group} path="show-to-self" />
        <NumberSetting group={group} path="update-interval" unit={t("steward.settings-kit.unit-ticks")} />
        <NumberSetting group={group} path="visibility-distance" unit={blocks} />
        <SelectSetting group={group} path="see-through" width="full" />
        <NumberSetting group={group} path="sneak-text-opacity" />
        <SelectSetting group={group} path="billboard" width="full" />
      </FormSection>
      <FormSection title={t("steward.settings-kit.nametags-appearance")} columns={3}>
        <SwitchSetting group={group} path="text-shadow" />
        <SelectSetting group={group} path="text-alignment" width="full" />
        <TextSetting group={group} path="background" mono width="full" />
      </FormSection>
      <FormSection title={group.node("offset").label} columns={3}>
        <NumberSetting group={group} path="offset.x" width="full" />
        <NumberSetting group={group} path="offset.y" width="full" />
        <NumberSetting group={group} path="offset.z" width="full" />
      </FormSection>
      <FormSection title={group.node("scale").label} columns={3}>
        <NumberSetting group={group} path="scale.x" width="full" />
        <NumberSetting group={group} path="scale.y" width="full" />
        <NumberSetting group={group} path="scale.z" width="full" />
      </FormSection>
    </SettingsWorkspace>
  )
}
