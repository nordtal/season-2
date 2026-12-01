import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useState } from "react"

import { Field } from "@/components/steward/field"
import { FormSection } from "@/components/steward/form-section"
import { TakePosition } from "@/components/steward/game-groups/take-position"
import { ListRow } from "@/components/steward/list-row"
import { NumberBox, NumberSetting, ReferenceSetting, TextSetting } from "@/components/steward/settings-kit/fields"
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

type AreaKey = "negotiation-area" | "arena"
type SpotKey = "fighter-start-first" | "fighter-start-second" | "exit"

/** Duels arenas on a 2D plan view, fighter start and exit spots, and duel kits. */
export function DuelsSettings({ title, focus }: TopicViewProps) {
  const duels = useSettingGroup("smp/duels")
  return (
    <SettingsWorkspace title={title} groups={[duels]} focus={focus}>
      <DuelsPlan duels={duels} />
      <FormSection title="Fighter starts and exit" columns={1}>
        <div className="flex flex-col gap-6">
          <SpotBlock duels={duels} path="fighter-start-first" />
          <SpotBlock duels={duels} path="fighter-start-second" />
          <SpotBlock duels={duels} path="exit" />
        </div>
      </FormSection>
      <FormSection title={duels.node("duel-kits").label} columns={1}>
        <DuelKits duels={duels} />
      </FormSection>
    </SettingsWorkspace>
  )
}

function parseAreaId(id: string): { kind: AreaKey; index: number } | null {
  const [kind, raw] = id.split(":")
  if (kind !== "negotiation-area" && kind !== "arena") return null
  const index = Number(raw)
  return Number.isNaN(index) ? null : { kind, index }
}

function DuelsPlan({ duels }: { duels: SettingGroupState<"smp/duels"> }) {
  const negotiation = duels.get("negotiation-area")
  const arenas = duels.get("arena")
  const [selection, select] = useState<PlanSelection>(
    negotiation.length > 0 ? { polygon: "negotiation-area:0" } : arenas.length > 0 ? { polygon: "arena:0" } : null,
  )
  const disabled =
    !duels.writable || duels.environmentOverridden("negotiation-area") || duels.environmentOverridden("arena")

  const polygons: PlanPolygon[] = [
    ...negotiation.map((area, index) => ({
      id: `negotiation-area:${index}`,
      label: area.name || `Negotiation ${index + 1}`,
      corners: area.corners,
    })),
    ...arenas.map((area, index) => ({
      id: `arena:${index}`,
      label: area.name || `Arena ${index + 1}`,
      corners: area.corners,
    })),
  ]
  const markers: PlanMarker[] = (["fighter-start-first", "fighter-start-second", "exit"] as const).map((key) => ({
    id: key,
    label: duels.node(key).label,
    at: { x: duels.values[key].x, z: duels.values[key].z },
  }))

  const picked = selection ? parseAreaId(selection.polygon) : null
  const listFor = (kind: AreaKey) => (kind === "negotiation-area" ? negotiation : arenas)
  const current = picked ? listFor(picked.kind)[picked.index] : undefined

  const addArea = (kind: AreaKey) => {
    const existing = listFor(kind)
    const ref = duels.values["fighter-start-first"]
    duels.write(kind, [
      ...existing,
      {
        name: "",
        world: ref.world || "world",
        "min-y": -64,
        "max-y": 320,
        corners: [
          { x: Math.floor(ref.x) - 16, z: Math.floor(ref.z) - 16 },
          { x: Math.floor(ref.x) + 16, z: Math.floor(ref.z) - 16 },
          { x: Math.floor(ref.x) + 16, z: Math.floor(ref.z) + 16 },
          { x: Math.floor(ref.x) - 16, z: Math.floor(ref.z) + 16 },
        ],
      },
    ])
    select({ polygon: `${kind}:${existing.length}` })
  }

  return (
    <FormSection title="Arena and negotiation areas" columns={1}>
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-[minmax(0,1fr)_20rem]">
        <div className="flex min-h-80 flex-col overflow-clip rounded-md border border-border">
          <PlanView
            label="Duels plan"
            polygons={polygons}
            markers={markers}
            selection={selection}
            disabled={disabled}
            onSelect={select}
            onMoveCorner={(polygon, corner, to) => {
              const target = parseAreaId(polygon)
              if (!target) return
              const corners = listFor(target.kind)[target.index]?.corners ?? []
              duels.write(
                `${target.kind}.${target.index}.corners`,
                corners.map((held, i) => (i === corner ? to : held)),
              )
            }}
            onInsertCorner={(polygon, after, point) => {
              const target = parseAreaId(polygon)
              if (!target) return
              const corners = listFor(target.kind)[target.index]?.corners ?? []
              duels.write(`${target.kind}.${target.index}.corners`, corners.toSpliced(after + 1, 0, point))
              select({ polygon, corner: after + 1 })
            }}
            onRemoveCorner={(polygon, corner) => {
              const target = parseAreaId(polygon)
              if (!target) return
              const corners = listFor(target.kind)[target.index]?.corners ?? []
              if (corners.length <= 3) return
              duels.write(`${target.kind}.${target.index}.corners`, corners.toSpliced(corner, 1))
              select({ polygon })
            }}
          />
        </div>
        <div className="flex flex-col gap-4 rounded-md border border-border p-3">
          {(["negotiation-area", "arena"] as const).map((kind) => {
            const items = listFor(kind)
            return (
              <div key={kind} className="flex flex-col gap-1.5">
                <div className="flex items-center justify-between gap-2">
                  <span className="text-label font-medium">{duels.node(kind).label}</span>
                  <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={() => addArea(kind)}>
                    <PlusIcon aria-hidden />
                    {t("steward.settings.add")}
                  </Button>
                </div>
                {items.map((item, index) => (
                  <ListRow
                    key={index}
                    selected={picked?.kind === kind && picked.index === index}
                    trailing={t("steward.settings-kit.border-corners", { count: item.corners.length })}
                    onClick={() => select({ polygon: `${kind}:${index}` })}
                  >
                    {item.name || t("steward.game.area-numbered", { index: index + 1 })}
                  </ListRow>
                ))}
              </div>
            )
          })}
          {picked && current ? (
            <div className="flex flex-col gap-3 border-t border-border pt-3">
              <div className="flex items-center justify-between gap-2">
                <span className="truncate text-label font-medium">
                  {current.name || t("steward.game.area-numbered", { index: picked.index + 1 })}
                </span>
                <Hint tip={t("steward.form.remove-named", { name: current.name || String(picked.index + 1) })}>
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon-sm"
                    disabled={disabled}
                    aria-label={t("steward.form.remove-named", { name: current.name || String(picked.index + 1) })}
                    onClick={() => {
                      duels.write(
                        picked.kind,
                        listFor(picked.kind).filter((_, i) => i !== picked.index),
                      )
                      select(null)
                    }}
                  >
                    <TrashIcon aria-hidden />
                  </Button>
                </Hint>
              </div>
              <TextSetting group={duels} path={`${picked.kind}.${picked.index}.name`} width="full" />
              <ReferenceSetting group={duels} path={`${picked.kind}.${picked.index}.world`} width="full" />
              <div className="grid grid-cols-2 gap-2">
                <NumberSetting group={duels} path={`${picked.kind}.${picked.index}.min-y`} width="full" />
                <NumberSetting group={duels} path={`${picked.kind}.${picked.index}.max-y`} width="full" />
              </div>
              <Field label={duels.node(`${picked.kind}.corners`).label}>
                <ListEditor
                  id={fieldId(duels.id, `${picked.kind}.${picked.index}.corners`)}
                  label={duels.node(`${picked.kind}.corners`).label}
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
                        id={fieldId(duels.id, `${picked.kind}.${picked.index}.corners.${idx}.${axis}`)}
                        value={corner[axis]}
                        whole
                        disabled={disabled}
                        onChange={(value) =>
                          duels.write(`${picked.kind}.${picked.index}.corners.${idx}.${axis}`, value)
                        }
                        onProblem={(problem) =>
                          duels.unread(`${picked.kind}.${picked.index}.corners.${idx}.${axis}`, problem)
                        }
                      />
                    ),
                  }))}
                  onRemove={
                    current.corners.length > 3
                      ? (idx) =>
                          duels.write(`${picked.kind}.${picked.index}.corners`, current.corners.toSpliced(idx, 1))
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

const SPOT_PATHS = {
  "fighter-start-first": {
    world: "fighter-start-first.world",
    x: "fighter-start-first.x",
    y: "fighter-start-first.y",
    z: "fighter-start-first.z",
    yaw: "fighter-start-first.yaw",
    pitch: "fighter-start-first.pitch",
  },
  "fighter-start-second": {
    world: "fighter-start-second.world",
    x: "fighter-start-second.x",
    y: "fighter-start-second.y",
    z: "fighter-start-second.z",
    yaw: "fighter-start-second.yaw",
    pitch: "fighter-start-second.pitch",
  },
  exit: {
    world: "exit.world",
    x: "exit.x",
    y: "exit.y",
    z: "exit.z",
    yaw: "exit.yaw",
    pitch: "exit.pitch",
  },
} as const

function SpotBlock({ duels, path }: { duels: SettingGroupState<"smp/duels">; path: SpotKey }) {
  const locked = duels.environmentOverridden(path)
  const fields = SPOT_PATHS[path]
  return (
    <div className="flex flex-col gap-3 rounded-md border border-border p-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-label font-medium text-foreground">{duels.node(path).label}</h3>
        <TakePosition
          shape="spot"
          disabled={!duels.writable || locked}
          onTaken={(taken) => {
            duels.write(fields.world, taken.world)
            duels.write(fields.x, taken.x)
            duels.write(fields.y, taken.y)
            duels.write(fields.z, taken.z)
            duels.write(fields.yaw, taken.yaw)
            duels.write(fields.pitch, taken.pitch)
          }}
        />
      </div>
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-3 lg:grid-cols-6">
        <ReferenceSetting group={duels} path={fields.world} width="full" className="sm:col-span-3 lg:col-span-2" />
        <NumberSetting group={duels} path={fields.x} width="full" />
        <NumberSetting group={duels} path={fields.y} width="full" />
        <NumberSetting group={duels} path={fields.z} width="full" />
        <NumberSetting group={duels} path={fields.yaw} width="full" unit={t("steward.settings-kit.unit-degrees")} />
        <NumberSetting group={duels} path={fields.pitch} width="full" unit={t("steward.settings-kit.unit-degrees")} />
      </div>
    </div>
  )
}

function DuelKits({ duels }: { duels: SettingGroupState<"smp/duels"> }) {
  const rows = duels.get("duel-kits")
  const [chosen, choose] = useState<number | null>(null)
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const disabled = !duels.writable || duels.environmentOverridden("duel-kits")
  const at = (key: string): `${string}.${number}.${string}` => `duel-kits.${selected ?? 0}.${key}`
  const kit = selected === null ? undefined : rows[selected]
  const addKit = () => {
    duels.write("duel-kits", [...rows, { name: "", "name-de": "", icon: "", loadout: [] }])
    choose(rows.length)
  }
  return (
    <ListInspector
      id={fieldId(duels.id, "duel-kits")}
      label={duels.node("duel-kits").label}
      rows={rows}
      rowKey={(_, index) => String(index)}
      rowLabel={(item) => item.name || `Kit ${indexLabel(rows.indexOf(item))}`}
      renderDetail={(item) => <span className="tnum">{item.loadout.length} items</span>}
      selected={selected}
      onSelect={choose}
      empty="No duel kits configured."
      actions={
        <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={addKit}>
          <PlusIcon aria-hidden />
          {t("steward.settings.add")}
        </Button>
      }
      inspectorTitle={kit?.name || "Duel kit"}
      inspectorActions={
        selected === null ? null : (
          <Hint tip={t("steward.form.remove-named", { name: kit?.name || String(selected + 1) })}>
            <Button
              type="button"
              variant="ghost"
              size="icon-sm"
              disabled={disabled}
              aria-label={t("steward.form.remove-named", { name: kit?.name || String(selected + 1) })}
              onClick={() =>
                duels.write(
                  "duel-kits",
                  rows.filter((_, idx) => idx !== selected),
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
        <TextSetting group={duels} path={at("name")} width="full" />
        <TextSetting group={duels} path={at("name-de")} width="full" />
        <ReferenceSetting group={duels} path={at("icon")} width="full" className="col-span-2" />
      </div>
      {kit && selected !== null ? (
        <div className="flex flex-col gap-2 border-t border-border pt-3">
          <div className="flex items-center justify-between gap-2">
            <span className="text-label font-medium">{duels.node("duel-kits.loadout").label}</span>
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={disabled}
              onClick={() =>
                duels.write(`duel-kits.${selected}.loadout`, [...kit.loadout, { item: "", amount: 1, data: "" }])
              }
            >
              <PlusIcon aria-hidden />
              {t("steward.settings.add")}
            </Button>
          </div>
          {kit.loadout.map((entry, idx) => (
            <div
              key={idx}
              className="grid grid-cols-[minmax(0,1fr)_5rem_auto] items-end gap-2 rounded-md border border-border p-2"
            >
              <ReferenceSetting group={duels} path={`duel-kits.${selected}.loadout.${idx}.item`} width="full" />
              <NumberSetting group={duels} path={`duel-kits.${selected}.loadout.${idx}.amount`} width="full" />
              <Hint tip={t("steward.form.remove-named", { name: entry.item || String(idx + 1) })}>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  disabled={disabled}
                  aria-label={t("steward.form.remove-named", { name: entry.item || String(idx + 1) })}
                  onClick={() =>
                    duels.write(
                      `duel-kits.${selected}.loadout`,
                      kit.loadout.filter((_, atIdx) => atIdx !== idx),
                    )
                  }
                >
                  <TrashIcon aria-hidden />
                </Button>
              </Hint>
              <TextSetting
                group={duels}
                path={`duel-kits.${selected}.loadout.${idx}.data`}
                mono
                width="full"
                className="col-span-3"
              />
            </div>
          ))}
        </div>
      ) : null}
    </ListInspector>
  )
}

function indexLabel(index: number): number {
  return index >= 0 ? index + 1 : 1
}
