import { FormSection } from "@/components/steward/form-section"
import { NumberSetting, SwitchSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { useSettingGroup } from "@/lib/use-setting-group"

/** Proxy gate timings, SMP queue interval, and resource pack enforcement. */
export function ProxyGateSettings({ title, focus }: TopicViewProps) {
  const gate = useSettingGroup("proxy/gate")
  const queue = useSettingGroup("proxy/queue")
  const pack = useSettingGroup("proxy/pack")
  return (
    <SettingsWorkspace title={title} groups={[gate, queue, pack]} focus={focus}>
      <FormSection title="Gate" columns={3}>
        <NumberSetting group={gate} path="link-code-ttl-minutes" unit="min" />
        <NumberSetting group={gate} path="fallback-cache-window-minutes" unit="min" />
        <NumberSetting group={gate} path="expiry-warning-lead-minutes" unit="min" />
        <NumberSetting group={gate} path="playtime-flush-interval-seconds" unit="s" />
        <NumberSetting group={gate} path="limbo-sweep-interval-seconds" unit="s" />
        <NumberSetting group={gate} path="limbo-ready-grace-seconds" unit="s" />
      </FormSection>
      <FormSection title="Queue" columns={2}>
        <NumberSetting group={queue} path="smp-interval-seconds" unit="s" />
      </FormSection>
      <FormSection title="Resource pack" columns={3}>
        <SwitchSetting group={pack} path="enabled" />
        <SwitchSetting group={pack} path="force" />
        <NumberSetting group={pack} path="apply-timeout-seconds" unit="s" />
      </FormSection>
    </SettingsWorkspace>
  )
}
