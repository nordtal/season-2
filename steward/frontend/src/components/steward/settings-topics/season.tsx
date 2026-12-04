import { FormSection } from "@/components/steward/form-section"
import { NumberSetting, StringListSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

function commandPath(text: string): string {
  const [head = "", ...rest] = text.trim().replace(/^\//, "").trim().toLowerCase().split(/\s+/)
  return [head.slice(head.indexOf(":") + 1), ...rest].filter(Boolean).join(" ")
}

/** Season identity, public addresses, player cap, and command allowlist. */
export function SeasonSettings({ title, focus }: TopicViewProps) {
  const season = useSettingGroup("network/season")
  const players = useSettingGroup("network/players")
  return (
    <SettingsWorkspace title={title} groups={[season, players]} focus={focus}>
      <FormSection title={t("steward.settings-kit.season-section")} columns={2}>
        <NumberSetting group={season} path="number" width="sm" />
        <TextSetting group={season} path="name" width="full" />
        <TextSetting group={season} path="server-address" width="full" />
        <TextSetting group={season} path="discord-invite" width="full" />
      </FormSection>
      <FormSection title={t("steward.settings-kit.season-players")} columns={2}>
        <NumberSetting group={players} path="max-players" width="sm" />
        <StringListSetting group={players} path="command-allowlist" className="sm:col-span-2" normalize={commandPath} />
      </FormSection>
    </SettingsWorkspace>
  )
}
