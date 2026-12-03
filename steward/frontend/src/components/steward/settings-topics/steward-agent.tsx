import { FormSection } from "@/components/steward/form-section"
import { NumberSetting, SwitchSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

const RUNTIME_PATHS = ["http-timeout-seconds"] as const

/** How long Steward and steward-agent wait on other hosts, and what the agent sets up. */
export function StewardAgentSettings({ title, focus }: TopicViewProps) {
  const steward = useSettingGroup("steward/steward", { paths: RUNTIME_PATHS })
  const runs = useSettingGroup("steward-agent/runs")
  const seconds = t("steward.settings-kit.unit-seconds")
  return (
    <SettingsWorkspace title={title} groups={[steward, runs]} focus={focus}>
      <FormSection title={t("steward.settings-kit.steward-runtime")} columns={2}>
        <NumberSetting group={steward} path="http-timeout-seconds" unit={seconds} />
      </FormSection>
      <FormSection title={t("steward.settings-kit.steward-agent")} columns={2}>
        <NumberSetting group={runs} path="http-timeout-seconds" unit={seconds} />
        <NumberSetting group={runs} path="download-timeout-seconds" unit={seconds} />
        <SwitchSetting group={runs} path="bootstrap" />
        <SwitchSetting group={runs} path="mojang-assets" />
      </FormSection>
    </SettingsWorkspace>
  )
}
