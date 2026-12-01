import { FormSection } from "@/components/steward/form-section"
import { ColourSetting, NumberSetting, ReferenceSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

const COLOURS = ["good", "bad", "warn", "neutral", "muted", "accent", "brand", "emphasis", "faint"] as const

const SOUNDS = [
  ["small-success", "small-success.key", "small-success.volume", "small-success.pitch"],
  ["big-success", "big-success.key", "big-success.volume", "big-success.pitch"],
  ["refused", "refused.key", "refused.volume", "refused.pitch"],
  ["loss", "loss.key", "loss.volume", "loss.pitch"],
  ["surface-open", "surface-open.key", "surface-open.volume", "surface-open.pitch"],
  ["surface-close", "surface-close.key", "surface-close.volume", "surface-close.pitch"],
  ["select", "select.key", "select.volume", "select.pitch"],
  ["travel", "travel.key", "travel.volume", "travel.pitch"],
  ["countdown-tick", "countdown-tick.key", "countdown-tick.volume", "countdown-tick.pitch"],
  ["network-event", "network-event.key", "network-event.volume", "network-event.pitch"],
  ["staging", "staging.key", "staging.volume", "staging.pitch"],
  ["reclaimed", "reclaimed.key", "reclaimed.volume", "reclaimed.pitch"],
  ["switch", "switch.key", "switch.volume", "switch.pitch"],
  ["pop", "pop.key", "pop.volume", "pop.pitch"],
  ["departure", "departure.key", "departure.volume", "departure.pitch"],
] as const

/** Unified network colour palette and sound board shared across every server. */
export function AppearanceSettings({ title, focus }: TopicViewProps) {
  const colours = useSettingGroup("network/colours")
  const sounds = useSettingGroup("network/sounds")
  return (
    <SettingsWorkspace title={title} groups={[colours, sounds]} focus={focus}>
      <FormSection title={t("steward.settings-kit.appearance-colours")} columns={3}>
        {COLOURS.map((key) => (
          <ColourSetting key={key} group={colours} path={key} width="full" />
        ))}
      </FormSection>
      <FormSection title={t("steward.settings-kit.appearance-sounds")} columns={1}>
        <div className="flex flex-col gap-3">
          {SOUNDS.map(([sound, keyPath, volumePath, pitchPath]) => (
            <div key={sound} className="flex flex-col gap-2 rounded-md border border-border p-3">
              <span className="text-label font-medium text-foreground">{sounds.node(sound).label}</span>
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-[minmax(0,1fr)_8rem_8rem]">
                <ReferenceSetting group={sounds} path={keyPath} width="full" />
                <NumberSetting group={sounds} path={volumePath} width="full" />
                <NumberSetting group={sounds} path={pitchPath} width="full" />
              </div>
            </div>
          ))}
        </div>
      </FormSection>
    </SettingsWorkspace>
  )
}
