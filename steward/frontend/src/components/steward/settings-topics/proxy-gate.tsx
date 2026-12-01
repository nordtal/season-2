import { FormSection } from "@/components/steward/form-section"
import { NumberSetting, SwitchSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** Proxy gate timings, SMP queue interval, and resource pack enforcement. */
export function ProxyGateSettings({ title, focus }: TopicViewProps) {
  const gate = useSettingGroup("proxy/gate")
  const queue = useSettingGroup("proxy/queue")
  const pack = useSettingGroup("proxy/pack")
  const minutes = t("steward.settings-kit.unit-minutes")
  const seconds = t("steward.settings-kit.unit-seconds")
  return (
    <SettingsWorkspace title={title} groups={[gate, queue, pack]} focus={focus}>
      <FormSection title={t("steward.settings-kit.proxy-gate")} columns={3}>
        <NumberSetting group={gate} path="link-code-ttl-minutes" unit={minutes} />
        <NumberSetting group={gate} path="fallback-cache-window-minutes" unit={minutes} />
        <NumberSetting group={gate} path="expiry-warning-lead-minutes" unit={minutes} />
        <NumberSetting group={gate} path="playtime-flush-interval-seconds" unit={seconds} />
        <NumberSetting group={gate} path="limbo-sweep-interval-seconds" unit={seconds} />
        <NumberSetting group={gate} path="limbo-ready-grace-seconds" unit={seconds} />
      </FormSection>
      <FormSection title={t("steward.settings-kit.proxy-queue")} columns={2}>
        <NumberSetting group={queue} path="smp-interval-seconds" unit={seconds} />
      </FormSection>
      <FormSection title={t("steward.settings-kit.proxy-pack")} columns={3}>
        <SwitchSetting group={pack} path="enabled" />
        <SwitchSetting group={pack} path="force" />
        <NumberSetting group={pack} path="apply-timeout-seconds" unit={seconds} />
      </FormSection>
    </SettingsWorkspace>
  )
}
