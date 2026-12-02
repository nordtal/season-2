import { FormSection } from "@/components/steward/form-section"
import { NumberSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** Shared dialogue pacing, camera zoom, and exit thresholds for every NPC. */
export function NpcDialogueSettings({ title, focus, embedded = false }: TopicViewProps & { embedded?: boolean }) {
  const dialogue = useSettingGroup("network/npc-dialogue")
  return (
    <SettingsWorkspace title={title} groups={[dialogue]} focus={focus} embedded={embedded} hideHeader={embedded}>
      <FormSection columns={2}>
        <NumberSetting group={dialogue} path="typing-speed" />
        <NumberSetting group={dialogue} path="zoom" />
        <NumberSetting group={dialogue} path="end-distance" unit={t("steward.settings-kit.unit-blocks")} />
        <NumberSetting group={dialogue} path="end-angle" unit={t("steward.settings-kit.unit-degrees")} />
        <NumberSetting group={dialogue} path="tick-pitch" />
      </FormSection>
    </SettingsWorkspace>
  )
}
