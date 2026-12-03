import { TakePosition } from "@/components/steward/game-groups/take-position"
import { NumberSetting, ReferenceSetting, type RecordPath } from "@/components/steward/settings-kit/fields"
import type { GroupId, PathsOf } from "@/lib/setting-groups"
import type { SettingGroupState } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

type NumberPath<G extends GroupId> = PathsOf<G, number> | RecordPath
type ReferencePath<G extends GroupId> = PathsOf<G, string | string[]> | RecordPath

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

/** World, X/Y/Z, yaw and pitch coordinate block with optional in-game position capture. */
export function PositionField<G extends GroupId>({
  group,
  heading,
  world,
  x,
  y,
  z,
  yaw,
  pitch,
  capture = true,
  locked = false,
  bordered = true,
  className,
}: {
  group: SettingGroupState<G>
  heading?: string
  world: ReferencePath<G>
  x: NumberPath<G>
  y: NumberPath<G>
  z: NumberPath<G>
  yaw: NumberPath<G>
  pitch: NumberPath<G>
  capture?: boolean
  locked?: boolean
  bordered?: boolean
  className?: string
}) {
  const degrees = t("steward.settings-kit.unit-degrees")
  return (
    <div className={cn("flex flex-col gap-3", bordered && "rounded-md border border-border p-3", className)}>
      {heading || capture ? (
        <div className="flex flex-wrap items-center justify-between gap-2">
          {heading ? <h3 className="text-label font-medium text-foreground">{heading}</h3> : <span />}
          {capture ? (
            <TakePosition
              shape="spot"
              disabled={!group.writable || locked}
              onTaken={(taken) => {
                group.write(world, taken.world)
                group.write(x, taken.x)
                group.write(y, taken.y)
                group.write(z, taken.z)
                group.write(yaw, taken.yaw)
                group.write(pitch, taken.pitch)
              }}
            />
          ) : null}
        </div>
      ) : null}
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-3 lg:grid-cols-6">
        <ReferenceSetting group={group} path={world} width="full" className="sm:col-span-3 lg:col-span-2" />
        <NumberSetting group={group} path={x} width="full" />
        <NumberSetting group={group} path={y} width="full" />
        <NumberSetting group={group} path={z} width="full" />
        <NumberSetting group={group} path={yaw} width="full" unit={degrees} />
        <NumberSetting group={group} path={pitch} width="full" unit={degrees} />
      </div>
    </div>
  )
}
