import { FormSection } from "@/components/steward/form-section"
import { DaysSetting, NumberSetting, SwitchSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"

/** Steward web interface, bank polling, update schedule, and steward-agent run settings. */
export function StewardServiceSettings({ title, focus }: TopicViewProps) {
  const steward = useSettingGroup("steward/steward")
  const web = useSettingGroup("steward/web")
  const runs = useSettingGroup("steward-agent/runs")
  return (
    <SettingsWorkspace title={title} groups={[steward, web, runs]} focus={focus}>
      <FormSection title="Steward and bunq" columns={3}>
        <NumberSetting group={steward} path="http-timeout-seconds" unit="s" />
        <BunqFields steward={steward} />
      </FormSection>
      <FormSection title="Update schedule" columns={2}>
        <TextSetting group={steward} path="update.at" mono width="sm" placeholder="03:30" />
        <DaysSetting group={steward} path="update.days" className="sm:col-span-2" />
      </FormSection>
      <FormSection title="Web and sign-in" columns={2}>
        <TextSetting group={web} path="public-url" mono width="full" className="sm:col-span-2" />
        <TextSetting group={web} path="webauthn.relying-party-id" mono width="full" />
        <NumberSetting group={web} path="session-days" unit="days" />
        <TextSetting group={web} path="discord.client-id" mono width="full" />
        <TextSetting group={web} path="discord.guild-id" mono width="full" />
        <TextSetting group={web} path="discord.root-id" mono width="full" />
        <TextSetting group={web} path="avatars.minecraft-head-base-url" mono width="full" />
        <TextSetting group={web} path="web-push.public-key" mono width="full" />
        <TextSetting group={web} path="web-push.subject" mono width="full" />
        <TextSetting group={web} path="google-drive.client-id" mono width="full" className="sm:col-span-2" />
      </FormSection>
      <FormSection title="Steward agent" columns={2}>
        <NumberSetting group={runs} path="http-timeout-seconds" unit="s" />
        <NumberSetting group={runs} path="download-timeout-seconds" unit="s" />
        <SwitchSetting group={runs} path="bootstrap" />
        <SwitchSetting group={runs} path="mojang-assets" />
      </FormSection>
    </SettingsWorkspace>
  )
}

/** Reusable bunq polling fields shared between System settings and the inline Payments panel. */
export function BunqFields({ steward }: { steward: SettingGroupState<"steward/steward"> }) {
  return (
    <>
      <NumberSetting group={steward} path="bunq.poll-interval-seconds" unit="s" />
      <NumberSetting group={steward} path="bunq.recent-payment-count" />
    </>
  )
}
