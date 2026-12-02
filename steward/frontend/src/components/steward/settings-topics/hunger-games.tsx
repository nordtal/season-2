import { PlusIcon, TrashIcon } from "@/components/ui/icons"

import { FormSection } from "@/components/steward/form-section"
import { NumberBox, NumberSetting, StringListSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { ListEditor } from "@/components/steward/settings-kit/list-editor"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { fieldId } from "@/lib/setting-groups"
import { mostEntries } from "@/lib/setting-rules"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** Plain settings-kit controls for Hunger Games while it remains in season-2. */
export function HungerGamesSettings({ title, focus }: TopicViewProps) {
  const config = useSettingGroup("hunger-games/config")
  const distances = useSettingGroup("hunger-games/distances")
  const loot = config.get("loot-points")
  const refills = config.get("refill-tiers")
  const disabled = !config.writable || config.environmentOverridden("loot-points")
  const mostLoot = mostEntries(config.node("loot-points").rules)
  const lootFull = mostLoot !== undefined && loot.length >= mostLoot
  const refillsDisabled = !config.writable || config.environmentOverridden("refill-tiers")
  const blocks = t("steward.settings-kit.unit-blocks")
  const seconds = t("steward.settings-kit.unit-seconds")
  return (
    <SettingsWorkspace title={title} groups={[config, distances]} focus={focus}>
      <FormSection title={t("steward.settings-kit.hg-round")} columns={3}>
        <TextSetting group={config} path="world-name" mono width="full" />
        <NumberSetting group={config} path="countdown-seconds" unit={seconds} />
        <NumberSetting group={config} path="soft-minimum-participants" />
        <NumberSetting group={config} path="border-start-diameter" unit={blocks} />
        <NumberSetting group={config} path="border-end-diameter" unit={blocks} />
        <NumberSetting
          group={config}
          path="border-wall-speed-blocks-per-second"
          unit={t("steward.settings-kit.unit-blocks-per-second")}
        />
        <NumberSetting group={config} path="border-quiet-period-seconds" unit={seconds} />
        <NumberSetting
          group={config}
          path="border-passive-shrink-blocks-per-hour"
          unit={t("steward.settings-kit.unit-blocks-per-hour")}
        />
        <NumberSetting group={config} path="pvp-protection-seconds" unit={seconds} />
        <NumberSetting group={config} path="spawn-tower-radius" unit={blocks} />
        <NumberSetting group={config} path="spawn-tower-height" unit={blocks} />
      </FormSection>
      <FormSection title={config.node("lobby").label} columns={3}>
        <NumberSetting group={config} path="lobby.x" width="full" />
        <NumberSetting group={config} path="lobby.y" width="full" />
        <NumberSetting group={config} path="lobby.z" width="full" />
        <NumberSetting group={config} path="lobby.broadcast-interval-seconds" unit={seconds} />
        <NumberSetting group={config} path="lobby.map-grid-columns" />
        <NumberSetting group={config} path="lobby.map-grid-rows" />
        <NumberSetting group={config} path="lobby.map-frame-origin-x" width="full" />
        <NumberSetting group={config} path="lobby.map-frame-origin-y" width="full" />
        <NumberSetting group={config} path="lobby.map-frame-origin-z" width="full" />
      </FormSection>
      <FormSection title={config.node("loot-points").label} columns={1}>
        <div className="flex flex-col gap-2">
          <Button
            type="button"
            variant="outline"
            size="sm"
            className="self-start"
            disabled={disabled || lootFull}
            onClick={() => config.write("loot-points", [...loot, { label: "", x: 0, y: 64, z: 0 }])}
          >
            <PlusIcon aria-hidden />
            {t("steward.settings.add")}
          </Button>
          <ListEditor
            id={fieldId(config.id, "loot-points")}
            label={config.node("loot-points").label}
            rows={loot}
            rowKey={(_, idx) => String(idx)}
            rowName={(row) => row.label || t("steward.settings-kit.hg-loot-point")}
            disabled={disabled}
            empty={t("steward.settings-kit.hg-no-loot")}
            columns={[
              {
                key: "label",
                header: config.node("loot-points.label").label,
                track: "minmax(8rem,1fr)",
                mobileFull: true,
                render: (row, idx) => {
                  const path = `loot-points.${idx}.label`
                  return (
                    <Input
                      id={fieldId(config.id, path)}
                      value={row.label}
                      disabled={disabled}
                      aria-invalid={config.errorAt(path) !== undefined}
                      onChange={(event) => config.write(path, event.target.value)}
                    />
                  )
                },
              },
              ...(["x", "y", "z"] as const).map((axis) => ({
                key: axis,
                header: axis.toUpperCase(),
                track: "minmax(4rem,5.5rem)",
                render: (row: (typeof loot)[number], idx: number) => {
                  const path = `loot-points.${idx}.${axis}`
                  return (
                    <NumberBox
                      id={fieldId(config.id, path)}
                      value={row[axis]}
                      whole
                      disabled={disabled}
                      aria-invalid={config.errorAt(path) !== undefined}
                      onChange={(value) => config.write(path, value)}
                      onProblem={(problem) => config.unread(path, problem)}
                    />
                  )
                },
              })),
            ]}
            onRemove={(idx) =>
              config.write(
                "loot-points",
                loot.filter((_, i) => i !== idx),
              )
            }
          />
        </div>
      </FormSection>
      <FormSection title={config.node("refill-tiers").label} columns={1}>
        <div className="flex flex-col gap-3">
          <Button
            type="button"
            variant="outline"
            size="sm"
            className="self-start"
            disabled={refillsDisabled}
            onClick={() => config.write("refill-tiers", [...refills, { "delay-minutes": 5, items: [] }])}
          >
            <PlusIcon aria-hidden />
            {t("steward.settings.add")}
          </Button>
          {refills.map((_, idx) => {
            const tierName = t("steward.settings-kit.hg-tier-numbered", { index: idx + 1 })
            return (
              <div key={idx} className="flex flex-col gap-3 rounded-md border border-border p-3">
                <div className="flex items-center justify-between gap-2">
                  <span className="text-label font-medium">{tierName}</span>
                  <Hint tip={t("steward.form.remove-named", { name: tierName })}>
                    <Button
                      type="button"
                      variant="ghost"
                      size="icon-sm"
                      disabled={refillsDisabled}
                      aria-label={t("steward.form.remove-named", { name: tierName })}
                      onClick={() =>
                        config.write(
                          "refill-tiers",
                          refills.filter((__, i) => i !== idx),
                        )
                      }
                    >
                      <TrashIcon aria-hidden />
                    </Button>
                  </Hint>
                </div>
                <NumberSetting
                  group={config}
                  path={`refill-tiers.${idx}.delay-minutes`}
                  unit={t("steward.settings-kit.unit-minutes")}
                />
                <StringListSetting group={config} path={`refill-tiers.${idx}.items`} />
              </div>
            )
          })}
        </div>
      </FormSection>
      <FormSection title={distances.group.schema.label || t("steward.settings-kit.hg-distances")} columns={2}>
        <NumberSetting group={distances} path="view-distance" />
        <NumberSetting group={distances} path="simulation-distance" />
      </FormSection>
    </SettingsWorkspace>
  )
}
