import { FormSection } from "@/components/steward/form-section"
import { NumberSetting } from "@/components/steward/settings-kit/fields"
import type { SettingGroupState } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

type DistancesGroup =
  | SettingGroupState<"smp/distances">
  | SettingGroupState<"limbo/distances">
  | SettingGroupState<"hunger-games/distances">

/** Shared chunk view and simulation distance section across Worlds, Limbo and Hunger Games. */
export function DistancesSection({ group, title }: { group: DistancesGroup; title?: string }) {
  const chunks = t("steward.settings-kit.unit-chunks")
  return (
    <FormSection
      title={title ?? (group.group.schema.label || t("steward.settings-kit.hg-distances"))}
      restartRequired={!group.group.live}
      columns={2}
    >
      {group.id === "smp/distances" ? (
        <>
          <NumberSetting group={group} path="view-distance" unit={chunks} />
          <NumberSetting group={group} path="simulation-distance" unit={chunks} />
        </>
      ) : group.id === "limbo/distances" ? (
        <>
          <NumberSetting group={group} path="view-distance" unit={chunks} />
          <NumberSetting group={group} path="simulation-distance" unit={chunks} />
        </>
      ) : (
        <>
          <NumberSetting group={group} path="view-distance" unit={chunks} />
          <NumberSetting group={group} path="simulation-distance" unit={chunks} />
        </>
      )}
    </FormSection>
  )
}
