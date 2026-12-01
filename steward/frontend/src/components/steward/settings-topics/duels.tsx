import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useState } from "react"

import { Field } from "@/components/steward/field"
import { FormSection } from "@/components/steward/form-section"
import { EnchantmentBadges, ItemIcon, itemTip, useItemDetails } from "@/components/steward/game-item"
import { AreaEditorPanel, type LiveDraft } from "@/components/steward/game-groups/border-editor"
import { availableWorlds3d, shapesFrom3d, withShapes3d } from "@/components/steward/game-groups/model"
import { AddPicker } from "@/components/steward/game-groups/parts"
import { TakeInButton } from "@/components/steward/game-groups/take-in"
import { TakePosition } from "@/components/steward/game-groups/take-position"
import { ListRow } from "@/components/steward/list-row"
import { Segmented } from "@/components/steward/segmented"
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
import { Hint, Tip } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { nameOfId } from "@/lib/references"
import { fieldId } from "@/lib/setting-groups"
import { mostEntries } from "@/lib/setting-rules"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

type AreaKey = "negotiation-area" | "arena"
type SpotKey = "fighter-start-first" | "fighter-start-second" | "exit"
type KitRow = SettingGroupState<"smp/duels">["values"]["duel-kits"][number]
type LoadoutRow = KitRow["loadout"][number]

/** Duels arenas on a 2D plan view, fighter start and exit spots, and duel kits. */
export function DuelsSettings({ title, focus }: TopicViewProps) {
  const duels = useSettingGroup("smp/duels")
  const worlds = useSettingGroup("smp/worlds")
  return (
    <SettingsWorkspace title={title} groups={[duels]} focus={focus}>
      <DuelsPlan duels={duels} configuredWorlds={worlds.values} />
      <FormSection title={t("steward.settings-kit.duels-spots")} columns={1}>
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

function DuelsPlan({
  duels,
  configuredWorlds,
}: {
  duels: SettingGroupState<"smp/duels">
  configuredWorlds: SettingGroupState<"smp/worlds">["values"]
}) {
  const negotiation = duels.get("negotiation-area")
  const arenas = duels.get("arena")
  const refSpot = duels.values["fighter-start-first"]
  const worlds = availableWorlds3d([...negotiation, ...arenas], configuredWorlds, refSpot.world)
  const [chosenWorld, setChosenWorld] = useState<string | null>(null)
  const activeWorld = chosenWorld && worlds.includes(chosenWorld) ? chosenWorld : (worlds[0] ?? "nordtal")
  const [liveDraft, setLiveDraft] = useState<LiveDraft | null>(null)
  const [activeKind, setActiveKind] = useState<AreaKey>("negotiation-area")

  const worldNegotiation = negotiation
    .map((area, index) => ({ area, index }))
    .filter(({ area }) => area.world === activeWorld)
  const worldArenas = arenas.map((area, index) => ({ area, index })).filter(({ area }) => area.world === activeWorld)

  const [selection, select] = useState<PlanSelection>(
    worldNegotiation.length > 0
      ? { polygon: `negotiation-area:${worldNegotiation[0].index}` }
      : worldArenas.length > 0
        ? { polygon: `arena:${worldArenas[0].index}` }
        : null,
  )
  const disabled =
    !duels.writable || duels.environmentOverridden("negotiation-area") || duels.environmentOverridden("arena")

  const polygons: PlanPolygon[] = [
    ...worldNegotiation.map(({ area, index }) => ({
      id: `negotiation-area:${index}`,
      label: area.name || t("steward.settings-kit.duels-negotiation-numbered", { index: index + 1 }),
      corners: area.corners,
    })),
    ...worldArenas.map(({ area, index }) => ({
      id: `arena:${index}`,
      label: area.name || t("steward.settings-kit.duels-arena-numbered", { index: index + 1 }),
      corners: area.corners,
    })),
  ]
  const markers: PlanMarker[] = (["fighter-start-first", "fighter-start-second", "exit"] as const)
    .filter((key) => duels.values[key].world === activeWorld)
    .map((key) => ({
      id: key,
      label: duels.node(key).label,
      at: { x: duels.values[key].x, z: duels.values[key].z },
    }))

  const picked = selection ? parseAreaId(selection.polygon) : null
  const listFor = (kind: AreaKey) => (kind === "negotiation-area" ? negotiation : arenas)
  const worldListFor = (kind: AreaKey) => (kind === "negotiation-area" ? worldNegotiation : worldArenas)
  const current =
    picked && listFor(picked.kind)[picked.index]?.world === activeWorld ? listFor(picked.kind)[picked.index] : undefined

  const addArea = (kind: AreaKey) => {
    const existing = listFor(kind)
    duels.write(kind, [
      ...existing,
      {
        name: "",
        world: activeWorld,
        "min-y": -64,
        "max-y": 320,
        corners: [
          { x: Math.floor(refSpot.x) - 16, z: Math.floor(refSpot.z) - 16 },
          { x: Math.floor(refSpot.x) + 16, z: Math.floor(refSpot.z) - 16 },
          { x: Math.floor(refSpot.x) + 16, z: Math.floor(refSpot.z) + 16 },
          { x: Math.floor(refSpot.x) - 16, z: Math.floor(refSpot.z) + 16 },
        ],
      },
    ])
    select({ polygon: `${kind}:${existing.length}` })
  }

  return (
    <FormSection title={t("steward.settings-kit.duels-areas")} columns={1}>
      <div className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <Segmented
            ariaLabel={t("steward.game.area-world")}
            value={activeWorld}
            options={worlds.map((world) => ({ value: world, label: world }))}
            onChange={(next) => {
              setChosenWorld(next)
              const firstNeg = negotiation.findIndex((area) => area.world === next)
              const firstArena = arenas.findIndex((area) => area.world === next)
              select(
                firstNeg >= 0
                  ? { polygon: `negotiation-area:${firstNeg}` }
                  : firstArena >= 0
                    ? { polygon: `arena:${firstArena}` }
                    : null,
              )
            }}
          />
        </div>
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-[minmax(0,1fr)_20rem]">
          <div className="flex min-h-80 flex-col overflow-clip rounded-md border border-border">
            <PlanView
              key={activeWorld}
              label={t("steward.settings-kit.duels-plan")}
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
              const items = worldListFor(kind)
              return (
                <div key={kind} className="flex flex-col gap-1.5">
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-label font-medium">{duels.node(kind).label}</span>
                    <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={() => addArea(kind)}>
                      <PlusIcon aria-hidden />
                      {t("steward.settings.add")}
                    </Button>
                  </div>
                  {items.map(({ area, index }) => (
                    <ListRow
                      key={index}
                      selected={picked?.kind === kind && picked.index === index}
                      trailing={t("steward.settings-kit.border-corners", { count: area.corners.length })}
                      onClick={() => select({ polygon: `${kind}:${index}` })}
                    >
                      {area.name || t("steward.game.area-numbered", { index: index + 1 })}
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
            <div className="border-t border-border pt-3">
              <AreaEditorPanel
                worlds={[activeWorld]}
                shapesForWorld={(world) => shapesFrom3d(listFor(activeKind), world)}
                heights
                beforeWorld={
                  <Select
                    value={activeKind}
                    onValueChange={(value) => {
                      if (value === "negotiation-area" || value === "arena") setActiveKind(value)
                    }}
                    disabled={disabled || liveDraft !== null}
                  >
                    <SelectTrigger aria-label={t("steward.game.area")} className="max-sm:w-full">
                      <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                      <SelectItem value="negotiation-area">{duels.node("negotiation-area").label}</SelectItem>
                      <SelectItem value="arena">{duels.node("arena").label}</SelectItem>
                    </SelectContent>
                  </Select>
                }
                disabled={disabled}
                liveDraft={liveDraft}
                onDraftChange={setLiveDraft}
                onSave={(world, shapes, done) => {
                  duels.write(activeKind, withShapes3d(listFor(activeKind), world, shapes))
                  done()
                }}
              />
            </div>
          </div>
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

function LoadoutLine({ piece }: { piece: LoadoutRow }) {
  const details = useItemDetails(piece.data)
  const name = details.name || (piece.item ? nameOfId(piece.item) : t("steward.game.item"))
  return <li>{t("steward.game.loadout-line", { amount: piece.amount, name })}</li>
}

function KitRowLabel({ kit, index }: { kit: KitRow; index: number }) {
  const label = kit.name || t("steward.game.kit-numbered", { index: index + 1 })
  const content = (
    <span className="flex min-w-0 items-center gap-2">
      {kit.icon ? <ItemIcon item={kit.icon} size={20} className="shrink-0" /> : null}
      <span className="truncate">{label}</span>
    </span>
  )
  if (kit.loadout.length === 0) return content
  return (
    <Tip
      content={
        <ul className="flex flex-col gap-0.5 text-left text-xs">
          {kit.loadout.map((piece, idx) => (
            <LoadoutLine key={idx} piece={piece} />
          ))}
        </ul>
      }
    >
      {content}
    </Tip>
  )
}

function LoadoutPieceTile({
  duels,
  kitIndex,
  pieceIndex,
  piece,
  disabled,
  onReplace,
  onRemove,
}: {
  duels: SettingGroupState<"smp/duels">
  kitIndex: number
  pieceIndex: number
  piece: LoadoutRow
  disabled: boolean
  onReplace: (next: LoadoutRow) => void
  onRemove: () => void
}) {
  const details = useItemDetails(piece.data)
  const name = details.name || (piece.item ? nameOfId(piece.item) : t("steward.game.item"))
  const tip = itemTip(details, piece.amount)
  const badge = (
    <span className="flex min-w-0 flex-1 items-center gap-2.5">
      {piece.item ? <ItemIcon item={piece.item} size={28} className="shrink-0" /> : null}
      <span className="flex min-w-0 flex-col items-start gap-0.5">
        <span className="truncate text-label font-medium">{name}</span>
        <EnchantmentBadges enchantments={details.enchantments} most={2} className="justify-start" />
      </span>
    </span>
  )
  return (
    <div
      id={fieldId(duels.id, `duel-kits.${kitIndex}.loadout.${pieceIndex}.data`)}
      tabIndex={-1}
      className="flex flex-wrap items-center gap-2 rounded-md border border-border p-2"
    >
      {tip ? <Tip content={tip}>{badge}</Tip> : badge}
      <div className="flex items-center gap-1.5">
        <TakeInButton
          purpose="DUEL_KIT"
          disabled={disabled}
          onTaken={({ item, data }) => onReplace({ ...piece, item, data })}
        />
        <div className="w-24">
          <NumberSetting group={duels} path={`duel-kits.${kitIndex}.loadout.${pieceIndex}.amount`} width="full" />
        </div>
        <Hint tip={t("steward.form.remove-named", { name })}>
          <Button
            type="button"
            variant="ghost"
            size="icon-sm"
            disabled={disabled}
            aria-label={t("steward.form.remove-named", { name })}
            onClick={onRemove}
          >
            <TrashIcon aria-hidden />
          </Button>
        </Hint>
      </div>
    </div>
  )
}

const BLANK_KIT: KitRow = { name: "", "name-de": "", icon: "", loadout: [] }

function isUntouchedKit(kit: KitRow | undefined, made: KitRow): boolean {
  return kit !== undefined && JSON.stringify(kit) === JSON.stringify(made)
}

function DuelKits({ duels }: { duels: SettingGroupState<"smp/duels"> }) {
  const rows = duels.get("duel-kits")
  const [chosen, choose] = useState<number | null>(null)
  const [added, setAdded] = useState<{ index: number; values: KitRow } | null>(null)
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const disabled = !duels.writable || duels.environmentOverridden("duel-kits")
  const at = (key: string): `${string}.${number}.${string}` => `duel-kits.${selected ?? 0}.${key}`
  const kit = selected === null ? undefined : rows[selected]
  const most = mostEntries(duels.node("duel-kits").rules) ?? 4
  const full = rows.length >= most
  const canRemove = rows.length > 1
  const loadoutItemRef = duels.node("duel-kits.loadout.item").refers ?? { to: "ITEM", optional: false }

  const selectKit = (next: number) => {
    if (added !== null && added.index !== next && isUntouchedKit(rows[added.index], added.values)) {
      duels.write(
        "duel-kits",
        rows.filter((_, idx) => idx !== added.index),
      )
      setAdded(null)
      choose(next > added.index ? next - 1 : next)
      return
    }
    if (added !== null && added.index !== next) setAdded(null)
    choose(next)
  }

  const addKit = () => {
    if (full) return
    if (added !== null && isUntouchedKit(rows[added.index], added.values)) {
      choose(added.index)
      return
    }
    const made: KitRow = { ...BLANK_KIT, loadout: [] }
    duels.write("duel-kits", [...rows, made])
    setAdded({ index: rows.length, values: made })
    choose(rows.length)
  }

  return (
    <ListInspector
      id={fieldId(duels.id, "duel-kits")}
      label={duels.node("duel-kits").label}
      rows={rows}
      rowKey={(_, index) => String(index)}
      renderLabel={(item, index) => <KitRowLabel kit={item} index={index} />}
      renderDetail={(item) => (
        <span className="tnum">{t("steward.settings-kit.duels-items-count", { count: item.loadout.length })}</span>
      )}
      selected={selected}
      onSelect={selectKit}
      empty={t("steward.game.no-kits")}
      actions={
        <Hint tip={full ? t("steward.game.kits-full", { most }) : undefined}>
          <Button type="button" variant="outline" size="sm" disabled={disabled || full} onClick={addKit}>
            <PlusIcon aria-hidden />
            {t("steward.game.kit")}
          </Button>
        </Hint>
      }
      inspectorTitle={kit?.name || t("steward.game.kit")}
      inspectorActions={
        selected === null || !canRemove ? null : (
          <Hint tip={t("steward.form.remove-named", { name: kit?.name || String(selected + 1) })}>
            <Button
              type="button"
              variant="ghost"
              size="icon-sm"
              disabled={disabled}
              aria-label={t("steward.form.remove-named", { name: kit?.name || String(selected + 1) })}
              onClick={() => {
                setAdded(null)
                duels.write(
                  "duel-kits",
                  rows.filter((_, idx) => idx !== selected),
                )
              }}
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
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="text-label font-medium">{duels.node("duel-kits.loadout").label}</span>
            <AddPicker
              id={fieldId(duels.id, `duel-kits.${selected}.loadout`)}
              label={t("steward.game.item")}
              reference={loadoutItemRef}
              disabled={disabled}
              action={
                <TakeInButton
                  purpose="DUEL_KIT"
                  disabled={disabled}
                  onTaken={({ item, data }) =>
                    duels.write(`duel-kits.${selected}.loadout`, [...kit.loadout, { item, amount: 1, data }])
                  }
                />
              }
              onPick={(item) =>
                duels.write(`duel-kits.${selected}.loadout`, [...kit.loadout, { item, amount: 1, data: "" }])
              }
            />
          </div>
          {kit.loadout.length === 0 ? (
            <p className="text-caption text-muted-foreground">{t("steward.game.no-loadout")}</p>
          ) : (
            <div className="flex flex-col gap-2">
              {kit.loadout.map((entry, idx) => (
                <LoadoutPieceTile
                  key={idx}
                  duels={duels}
                  kitIndex={selected}
                  pieceIndex={idx}
                  piece={entry}
                  disabled={disabled}
                  onReplace={(next) =>
                    duels.write(
                      `duel-kits.${selected}.loadout`,
                      kit.loadout.map((held, atIdx) => (atIdx === idx ? next : held)),
                    )
                  }
                  onRemove={() =>
                    duels.write(
                      `duel-kits.${selected}.loadout`,
                      kit.loadout.filter((_, atIdx) => atIdx !== idx),
                    )
                  }
                />
              ))}
            </div>
          )}
        </div>
      ) : null}
    </ListInspector>
  )
}
