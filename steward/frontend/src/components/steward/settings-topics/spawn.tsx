import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useState } from "react"

import { Field } from "@/components/steward/field"
import { FormSection } from "@/components/steward/form-section"
import { TakePosition } from "@/components/steward/game-groups/take-position"
import { ListRow } from "@/components/steward/list-row"
import {
  NumberBox,
  NumberSetting,
  ReferenceSetting,
  SelectSetting,
  TextSetting,
} from "@/components/steward/settings-kit/fields"
import { ListEditor } from "@/components/steward/settings-kit/list-editor"
import { ListInspector } from "@/components/steward/settings-kit/list-inspector"
import {
  PlanView,
  type PlanMarker,
  type PlanPoint,
  type PlanPolygon,
  type PlanSelection,
} from "@/components/steward/settings-kit/plan-view"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { fieldId } from "@/lib/setting-groups"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** Protected spawn areas on a 2D coordinate plan, the first-join spawn point, and door/trapdoor exceptions. */
export function SpawnSettings({ title, focus }: TopicViewProps) {
  const spawn = useSettingGroup("smp/spawn")
  const exceptions = useSettingGroup("smp/spawn-exceptions")
  return (
    <SettingsWorkspace title={title} groups={[spawn, exceptions]} focus={focus}>
      <SpawnPlan spawn={spawn} />
      <FormSection title={spawn.node("nordtal-spawn").label} columns={3}>
        <ReferenceSetting group={spawn} path="nordtal-spawn.world" width="full" />
        <NumberSetting group={spawn} path="nordtal-spawn.x" width="full" />
        <NumberSetting group={spawn} path="nordtal-spawn.y" width="full" />
        <NumberSetting group={spawn} path="nordtal-spawn.z" width="full" />
        <NumberSetting
          group={spawn}
          path="nordtal-spawn.yaw"
          width="full"
          unit={t("steward.settings-kit.unit-degrees")}
        />
        <NumberSetting
          group={spawn}
          path="nordtal-spawn.pitch"
          width="full"
          unit={t("steward.settings-kit.unit-degrees")}
        />
        <div className="sm:col-span-2 lg:col-span-3">
          <TakePosition
            shape="spot"
            disabled={!spawn.writable || spawn.environmentOverridden("nordtal-spawn")}
            onTaken={(taken) => {
              spawn.write("nordtal-spawn.world", taken.world)
              spawn.write("nordtal-spawn.x", taken.x)
              spawn.write("nordtal-spawn.y", taken.y)
              spawn.write("nordtal-spawn.z", taken.z)
              spawn.write("nordtal-spawn.yaw", taken.yaw)
              spawn.write("nordtal-spawn.pitch", taken.pitch)
            }}
          />
        </div>
      </FormSection>
      <FormSection title={exceptions.node("entries").label} columns={1}>
        <SpawnExceptions exceptions={exceptions} />
      </FormSection>
    </SettingsWorkspace>
  )
}

function SpawnPlan({ spawn }: { spawn: SettingGroupState<"smp/spawn"> }) {
  const areas = spawn.get("protected-areas")
  const [selection, select] = useState<PlanSelection>(areas.length > 0 ? { polygon: "0" } : null)
  const locked = spawn.environmentOverridden("protected-areas")
  const disabled = !spawn.writable || locked
  const areaIndex = selection === null ? null : Number(selection.polygon)
  const current = areaIndex !== null ? areas[areaIndex] : undefined
  const spot = spawn.values["nordtal-spawn"]

  const polygons: PlanPolygon[] = areas.map((area, index) => ({
    id: String(index),
    label: area.name || t("steward.game.area-numbered", { index: index + 1 }),
    corners: area.corners,
  }))
  const markers: PlanMarker[] = [{ id: "spawn", label: "Spawn", at: { x: spot.x, z: spot.z } }]
  const writeCorners = (index: number, corners: PlanPoint[]) => spawn.write(`protected-areas.${index}.corners`, corners)

  return (
    <FormSection title={spawn.node("protected-areas").label} columns={1}>
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-[minmax(0,1fr)_20rem]">
        <div className="flex min-h-80 flex-col overflow-clip rounded-md border border-border">
          <PlanView
            label={spawn.node("protected-areas").label}
            polygons={polygons}
            markers={markers}
            selection={selection}
            disabled={disabled}
            onSelect={select}
            onMoveCorner={(polygon, corner, to) => {
              const idx = Number(polygon)
              const existing = areas[idx]?.corners ?? []
              writeCorners(
                idx,
                existing.map((held, i) => (i === corner ? to : held)),
              )
            }}
            onInsertCorner={(polygon, after, point) => {
              const idx = Number(polygon)
              const existing = areas[idx]?.corners ?? []
              writeCorners(idx, existing.toSpliced(after + 1, 0, point))
              select({ polygon, corner: after + 1 })
            }}
            onRemoveCorner={(polygon, corner) => {
              const idx = Number(polygon)
              const existing = areas[idx]?.corners ?? []
              if (existing.length <= 3) return
              writeCorners(idx, existing.toSpliced(corner, 1))
              select({ polygon })
            }}
          />
        </div>
        <div className="flex flex-col gap-4 rounded-md border border-border p-3">
          <div className="flex items-center justify-between gap-2">
            <span className="text-label font-medium">{spawn.node("protected-areas").label}</span>
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={disabled}
              onClick={() => {
                spawn.write("protected-areas", [
                  ...areas,
                  {
                    name: "",
                    world: spot.world || "world",
                    "min-y": -64,
                    "max-y": 320,
                    corners: [
                      { x: Math.floor(spot.x) - 32, z: Math.floor(spot.z) - 32 },
                      { x: Math.floor(spot.x) + 32, z: Math.floor(spot.z) - 32 },
                      { x: Math.floor(spot.x) + 32, z: Math.floor(spot.z) + 32 },
                      { x: Math.floor(spot.x) - 32, z: Math.floor(spot.z) + 32 },
                    ],
                  },
                ])
                select({ polygon: String(areas.length) })
              }}
            >
              <PlusIcon aria-hidden />
              {t("steward.settings.add")}
            </Button>
          </div>
          <div className="flex flex-col">
            {areas.map((area, index) => (
              <ListRow
                key={index}
                selected={areaIndex === index}
                trailing={t("steward.settings-kit.border-corners", { count: area.corners.length })}
                onClick={() => select({ polygon: String(index) })}
              >
                {area.name || t("steward.game.area-numbered", { index: index + 1 })}
              </ListRow>
            ))}
          </div>
          {current !== undefined && areaIndex !== null ? (
            <div className="flex flex-col gap-3 border-t border-border pt-3">
              <div className="flex items-center justify-between gap-2">
                <span className="truncate text-label font-medium">
                  {current.name || t("steward.game.area-numbered", { index: areaIndex + 1 })}
                </span>
                <Hint tip={t("steward.form.remove-named", { name: current.name || String(areaIndex + 1) })}>
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon-sm"
                    disabled={disabled}
                    aria-label={t("steward.form.remove-named", { name: current.name || String(areaIndex + 1) })}
                    onClick={() => {
                      spawn.write(
                        "protected-areas",
                        areas.filter((_, i) => i !== areaIndex),
                      )
                      select(null)
                    }}
                  >
                    <TrashIcon aria-hidden />
                  </Button>
                </Hint>
              </div>
              <TextSetting group={spawn} path={`protected-areas.${areaIndex}.name`} width="full" />
              <ReferenceSetting group={spawn} path={`protected-areas.${areaIndex}.world`} width="full" />
              <div className="grid grid-cols-2 gap-2">
                <NumberSetting group={spawn} path={`protected-areas.${areaIndex}.min-y`} width="full" />
                <NumberSetting group={spawn} path={`protected-areas.${areaIndex}.max-y`} width="full" />
              </div>
              <Field label={spawn.node("protected-areas.corners").label}>
                <ListEditor
                  id={fieldId(spawn.id, `protected-areas.${areaIndex}.corners`)}
                  label={spawn.node("protected-areas.corners").label}
                  rows={current.corners}
                  rowKey={(_, idx) => String(idx)}
                  rowName={(_, idx) => t("steward.game.corner", { index: idx + 1 })}
                  disabled={disabled}
                  empty={t("steward.settings-kit.border-no-corners")}
                  compactActions
                  columns={(["x", "z"] as const).map((axis) => ({
                    key: axis,
                    header: axis.toUpperCase(),
                    track: "minmax(0,1fr)",
                    render: (corner: PlanPoint, idx: number) => (
                      <NumberBox
                        id={fieldId(spawn.id, `protected-areas.${areaIndex}.corners.${idx}.${axis}`)}
                        value={corner[axis]}
                        whole
                        disabled={disabled}
                        onChange={(value) => spawn.write(`protected-areas.${areaIndex}.corners.${idx}.${axis}`, value)}
                        onProblem={(problem) =>
                          spawn.unread(`protected-areas.${areaIndex}.corners.${idx}.${axis}`, problem)
                        }
                      />
                    ),
                  }))}
                  onRemove={
                    current.corners.length > 3
                      ? (idx) => writeCorners(areaIndex, current.corners.toSpliced(idx, 1))
                      : undefined
                  }
                />
              </Field>
            </div>
          ) : null}
        </div>
      </div>
    </FormSection>
  )
}

function SpawnExceptions({ exceptions }: { exceptions: SettingGroupState<"smp/spawn-exceptions"> }) {
  const rows = exceptions.get("entries")
  const [chosen, choose] = useState<number | null>(null)
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const locked = exceptions.environmentOverridden("entries")
  const disabled = !exceptions.writable || locked
  const at = (key: string): `${string}.${number}.${string}` => `entries.${selected ?? 0}.${key}`
  const add = () => {
    exceptions.write("entries", [...rows, exceptions.node("entries").defaults ?? {}])
    choose(rows.length)
  }
  return (
    <ListInspector
      id={fieldId(exceptions.id, "entries")}
      label={exceptions.node("entries").label}
      rows={rows}
      rowKey={(_, index) => String(index)}
      rowLabel={(entry) => entry.label || `${entry.kind} (${entry.x}, ${entry.y}, ${entry.z})`}
      renderDetail={(entry) => (
        <span className="tnum">
          {entry.world} {entry.x} {entry.y} {entry.z}
        </span>
      )}
      selected={selected}
      onSelect={choose}
      empty="No spawn exceptions configured."
      actions={
        <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={add}>
          <PlusIcon aria-hidden />
          {t("steward.settings.add")}
        </Button>
      }
      inspectorTitle={selected === null ? "" : rows[selected]?.label || "Exception"}
      inspectorActions={
        selected === null ? null : (
          <Hint tip={t("steward.form.remove-named", { name: rows[selected]?.label || String(selected + 1) })}>
            <Button
              type="button"
              variant="ghost"
              size="icon-sm"
              disabled={disabled}
              aria-label={t("steward.form.remove-named", { name: rows[selected]?.label || String(selected + 1) })}
              onClick={() =>
                exceptions.write(
                  "entries",
                  rows.filter((_, index) => index !== selected),
                )
              }
            >
              <TrashIcon aria-hidden />
            </Button>
          </Hint>
        )
      }
    >
      <div className="grid grid-cols-2 gap-x-4 gap-y-3">
        <TextSetting group={exceptions} path={at("label")} width="full" className="col-span-2" />
        <ReferenceSetting group={exceptions} path={at("world")} width="full" className="col-span-2" />
        <NumberSetting group={exceptions} path={at("x")} width="full" />
        <NumberSetting group={exceptions} path={at("y")} width="full" />
        <NumberSetting group={exceptions} path={at("z")} width="full" />
        <SelectSetting group={exceptions} path={at("kind")} width="full" />
        <SelectSetting group={exceptions} path={at("facing")} width="full" />
        <SelectSetting group={exceptions} path={at("default-state")} width="full" />
        <SelectSetting group={exceptions} path={at("reset-mode")} width="full" />
        <NumberSetting group={exceptions} path={at("reset-minutes")} width="full" />
        <NumberSetting group={exceptions} path={at("reset-seconds")} width="full" />
        <SelectSetting group={exceptions} path={at("icon-side")} width="full" />
      </div>
      <TakePosition
        shape="block"
        disabled={disabled || selected === null}
        onTaken={(taken) => {
          if (selected === null) return
          exceptions.write(
            "entries",
            rows.map((entry, index) =>
              index === selected
                ? {
                    ...entry,
                    world: taken.world,
                    x: Math.floor(taken.x),
                    y: Math.floor(taken.y),
                    z: Math.floor(taken.z),
                  }
                : entry,
            ),
          )
        }}
      />
    </ListInspector>
  )
}
