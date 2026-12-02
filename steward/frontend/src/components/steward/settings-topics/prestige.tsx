import { FormSection } from "@/components/steward/form-section"
import { ColourSetting, NumberSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

const TIERS = [
  ["hours.tier-01", "colours.tier-01"],
  ["hours.tier-02", "colours.tier-02"],
  ["hours.tier-03", "colours.tier-03"],
  ["hours.tier-04", "colours.tier-04"],
  ["hours.tier-05", "colours.tier-05"],
  ["hours.tier-06", "colours.tier-06"],
  ["hours.tier-07", "colours.tier-07"],
  ["hours.tier-08", "colours.tier-08"],
  ["hours.tier-09", "colours.tier-09"],
  ["hours.tier-10", "colours.tier-10"],
  ["hours.tier-11", "colours.tier-11"],
  ["hours.tier-12", "colours.tier-12"],
  ["hours.tier-13", "colours.tier-13"],
] as const

/** Playtime crest thresholds and name colours across all 13 prestige tiers plus admin. */
export function PrestigeSettings({ title, focus }: TopicViewProps) {
  const prestige = useSettingGroup("network/prestige")
  const hours = t("steward.settings-kit.unit-hours")
  return (
    <SettingsWorkspace title={title} groups={[prestige]} focus={focus}>
      <FormSection title={t("steward.settings-kit.prestige-admin-badge")} columns={2}>
        <ColourSetting group={prestige} path="admin" width="md" />
      </FormSection>
      <FormSection title={t("steward.settings-kit.prestige-tiers")} columns={1}>
        <div className="flex flex-col gap-3">
          {TIERS.map(([hoursPath, colourPath]) => (
            <div key={hoursPath} className="flex flex-col gap-2 rounded-md border border-border p-3">
              <span className="text-label font-medium text-foreground">{prestige.node(hoursPath).label}</span>
              <div className="grid grid-cols-1 items-start gap-4 sm:grid-cols-2">
                <NumberSetting
                  group={prestige}
                  path={hoursPath}
                  label={t("steward.settings-kit.prestige-hours")}
                  unit={hours}
                  width="full"
                />
                <ColourSetting
                  group={prestige}
                  path={colourPath}
                  label={t("steward.settings-kit.prestige-colour")}
                  width="full"
                />
              </div>
            </div>
          ))}
        </div>
      </FormSection>
    </SettingsWorkspace>
  )
}
