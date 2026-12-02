import { useEffect } from "react"

import { ColourControl } from "@/components/steward/colour-control"
import { FormSection } from "@/components/steward/form-section"
import { ColourSetting, hexColourProblem, NumberBox } from "@/components/steward/settings-kit/fields"
import { ListEditor } from "@/components/steward/settings-kit/list-editor"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { fieldId } from "@/lib/setting-groups"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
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

type TierPair = (typeof TIERS)[number]
type PrestigeState = SettingGroupState<"network/prestige">

function PrestigeHoursCell({ id, prestige, path }: { id: string; prestige: PrestigeState; path: TierPair[0] }) {
  const locked = prestige.environmentOverridden(path)
  const disabled = !prestige.writable || locked
  const error = prestige.errorAt(path)
  return (
    <div className="flex flex-col gap-1">
      <div className="relative">
        <NumberBox
          id={id}
          value={prestige.get(path)}
          whole
          disabled={disabled}
          aria-invalid={error !== undefined}
          className="pr-16"
          onChange={(value) => prestige.write(path, value)}
          onProblem={(problem) => prestige.unread(path, problem)}
        />
        <span
          aria-hidden
          className="pointer-events-none absolute inset-y-0 right-2.5 flex items-center text-caption text-muted-foreground"
        >
          {t("steward.settings-kit.unit-hours")}
        </span>
      </div>
      {error ? (
        <p role="alert" className="text-caption text-destructive">
          {error}
        </p>
      ) : null}
    </div>
  )
}

function PrestigeColourCell({ id, prestige, path }: { id: string; prestige: PrestigeState; path: TierPair[1] }) {
  const locked = prestige.environmentOverridden(path)
  const disabled = !prestige.writable || locked
  const value = prestige.get(path)
  const error = prestige.errorAt(path)
  const { unread } = prestige
  useEffect(() => {
    unread(path, hexColourProblem(value))
    return () => unread(path, null)
  }, [unread, path, value])
  return (
    <div className="flex flex-col gap-1">
      <ColourControl
        id={id}
        value={value}
        disabled={disabled}
        aria-invalid={error !== undefined}
        onChange={(next) => prestige.write(path, next)}
      />
      {error ? (
        <p role="alert" className="text-caption text-destructive">
          {error}
        </p>
      ) : null}
    </div>
  )
}

/** Playtime crest thresholds and name colours across all 13 prestige tiers plus admin. */
export function PrestigeSettings({ title, focus }: TopicViewProps) {
  const prestige = useSettingGroup("network/prestige")
  return (
    <SettingsWorkspace title={title} groups={[prestige]} focus={focus}>
      <FormSection title={t("steward.settings-kit.prestige-admin-badge")} columns={2}>
        <ColourSetting group={prestige} path="admin" width="md" />
      </FormSection>
      <FormSection title={t("steward.settings-kit.prestige-tiers")} columns={1}>
        <ListEditor
          id={fieldId(prestige.id, "hours")}
          label={t("steward.settings-kit.prestige-tiers")}
          rows={[...TIERS]}
          rowKey={([hoursPath]) => hoursPath}
          rowName={([hoursPath]) => prestige.node(hoursPath).label}
          disabled={!prestige.writable}
          empty=""
          columns={[
            {
              key: "tier",
              header: t("steward.settings-kit.prestige-tiers"),
              track: "minmax(6rem,9rem)",
              mobileFull: true,
              render: ([hoursPath, colourPath]) => {
                const changed =
                  (prestige.differs(hoursPath) && !prestige.environmentOverridden(hoursPath)) ||
                  (prestige.differs(colourPath) && !prestige.environmentOverridden(colourPath))
                return (
                  <span className="flex items-center gap-1.5 text-label font-medium text-foreground">
                    <span>{prestige.node(hoursPath).label}</span>
                    {changed ? (
                      <span
                        aria-label={t("steward.settings.changed")}
                        className="size-1.5 shrink-0 rounded-full bg-primary"
                      />
                    ) : null}
                  </span>
                )
              },
            },
            {
              key: "hours",
              header: t("steward.settings-kit.prestige-hours"),
              track: "minmax(6.5rem,9rem)",
              render: ([hoursPath]) => (
                <PrestigeHoursCell id={fieldId(prestige.id, hoursPath)} prestige={prestige} path={hoursPath} />
              ),
            },
            {
              key: "colour",
              header: t("steward.settings-kit.prestige-colour"),
              track: "minmax(11rem,1fr)",
              render: ([, colourPath]) => (
                <PrestigeColourCell id={fieldId(prestige.id, colourPath)} prestige={prestige} path={colourPath} />
              ),
            },
          ]}
        />
      </FormSection>
    </SettingsWorkspace>
  )
}
