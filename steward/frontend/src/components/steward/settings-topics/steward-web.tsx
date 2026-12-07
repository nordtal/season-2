import { FormSection } from "@/components/steward/form-section"
import { NumberSetting, ReferenceSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** Steward's web address, sign-in and the services it reaches for Discord, web push, Google Drive and avatars. */
export function StewardWebSettings({ title, focus }: TopicViewProps) {
  const web = useSettingGroup("steward/web")
  return (
    <SettingsWorkspace title={title} groups={[web]} focus={focus}>
      <FormSection title={t("steward.settings-kit.steward-web-keys")} columns={2}>
        <TextSetting group={web} path="public-url" width="full" className="sm:col-span-2" />
        <TextSetting group={web} path="webauthn.relying-party-id" width="full" />
        <NumberSetting
          group={web}
          path="session-days"
          unit={t("steward.settings-kit.unit-days", { count: web.get("session-days") })}
        />
      </FormSection>
      <FormSection title={t("steward.settings-kit.steward-discord")} columns={2}>
        <TextSetting group={web} path="discord.client-id" mono width="full" />
        <TextSetting group={web} path="discord.guild-id" mono width="full" />
        <ReferenceSetting group={web} path="discord.root-id" width="full" className="sm:col-span-2" />
      </FormSection>
      <FormSection title={t("steward.settings-kit.steward-web-push")} columns={2}>
        <TextSetting group={web} path="web-push.public-key" mono width="full" />
        <TextSetting group={web} path="web-push.subject" width="full" />
      </FormSection>
      <FormSection title={t("steward.settings-kit.steward-google-drive")} columns={2}>
        <TextSetting group={web} path="google-drive.client-id" mono width="full" className="sm:col-span-2" />
      </FormSection>
      <FormSection title={t("steward.settings-kit.steward-avatars")} columns={2}>
        <TextSetting group={web} path="avatars.minecraft-head-base-url" width="full" className="sm:col-span-2" />
      </FormSection>
    </SettingsWorkspace>
  )
}
