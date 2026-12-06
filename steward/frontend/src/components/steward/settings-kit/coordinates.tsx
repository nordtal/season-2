import { NumberSetting, type RecordPath } from "@/components/steward/settings-kit/fields"
import type { GroupId, PathsOf } from "@/lib/setting-groups"
import type { SettingGroupState } from "@/lib/use-setting-group"
import { cn } from "@/lib/utils"

type NumberPath<G extends GroupId> = PathsOf<G, number> | RecordPath

/** Three-axis X/Y/Z coordinate inputs laid out on a shared 3-column grid. */
export function Vec3Field<G extends GroupId>({
  group,
  x,
  y,
  z,
  className,
}: {
  group: SettingGroupState<G>
  x: NumberPath<G>
  y: NumberPath<G>
  z: NumberPath<G>
  className?: string
}) {
  return (
    <div className={cn("grid grid-cols-1 gap-x-6 gap-y-4 sm:grid-cols-3", className)}>
      <NumberSetting group={group} path={x} width="full" />
      <NumberSetting group={group} path={y} width="full" />
      <NumberSetting group={group} path={z} width="full" />
    </div>
  )
}
