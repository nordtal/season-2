import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useCallback, useRef, useState } from "react"

import { FormSection } from "@/components/steward/form-section"
import { EnchantmentBadges, ItemIcon, itemTip, useItemDetails } from "@/components/steward/game-item"
import { AreaEditorPanel, mergeInGameShapes, type LiveDraft } from "@/components/steward/game-groups/border-editor"
import { CaptureNoticeScope } from "@/components/steward/game-groups/in-game-capture"
import { availableWorlds3d, shapesFrom3d } from "@/components/steward/game-groups/model"
import { AddPicker } from "@/components/steward/game-groups/parts"
import { TakeInButton } from "@/components/steward/game-groups/take-in"
import { AreaPlanEditor, starterCorners } from "@/components/steward/settings-kit/area-plan-editor"
import { savedCornersAt } from "@/components/steward/settings-kit/corner-keys"
import { NumberSetting, ReferenceSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { ListInspector } from "@/components/steward/settings-kit/list-inspector"
import { LocationSummaryRow, SPOT_FACING, settingLocation } from "@/components/steward/settings-kit/location"
import {
  extentOf,
  type PlanMarker,
  type PlanPolygon,
  type PlanSelection,
} from "@/components/steward/settings-kit/plan-view"
import { useSelectedRecordAtFocus } from "@/components/steward/settings-kit/record-focus"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Hint, Tip } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import {
  ResponsiveAlertDialog,
  ResponsiveAlertDialogCancel,
  ResponsiveAlertDialogContent,
  ResponsiveAlertDialogDescription,
  ResponsiveAlertDialogFooter,
  ResponsiveAlertDialogHeader,
  ResponsiveAlertDialogTitle,
} from "@/components/ui/responsive-dialog"
import { useWorldMap, worldTerrainOf } from "@/lib/queries-world-map"
import { nameOfId } from "@/lib/references"
import { fieldId, sameJson } from "@/lib/setting-groups"
import { mostEntries } from "@/lib/setting-rules"
import { t } from "@/lib/texts"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"

type AreaKey = "negotiation-area" | "arena"
type SpotKey = "fighter-start-first" | "fighter-start-second" | "exit"
type KitRow = SettingGroupState<"smp/duels">["values"]["duel-kits"][number]
type LoadoutRow = KitRow["loadout"][number]

/** Duels arenas on a stacked terrain map, fighter start and exit spots, and duel kits. */
export function DuelsSettings({ title, focus }: TopicViewProps) {
  const duels = useSettingGroup("smp/duels")
  const worlds = useSettingGroup("smp/worlds")
  const [lockedNegWorld, setLockedNegWorld] = useState<string | null>(null)
  const [lockedArenaWorld, setLockedArenaWorld] = useState<string | null>(null)
  const [discardPrompt, setDiscardPrompt] = useState<{ world: string; proceed: () => void } | null>(null)

  const beforeDiscard = useCallback(
    (proceed: () => void) => {
      const hasWorldEdits = (key: AreaKey, world: string) => {
        const current = duels.get(key).filter((entry) => entry.world === world)
        const rawSaved = duels.savedValue(key)
        const saved = Array.isArray(rawSaved)
          ? rawSaved.filter(
              (entry) => typeof entry === "object" && entry !== null && "world" in entry && entry.world === world,
            )
          : []
        return !sameJson(current, saved)
      }
      if (lockedNegWorld !== null && hasWorldEdits("negotiation-area", lockedNegWorld)) {
        setDiscardPrompt({ world: lockedNegWorld, proceed })
        return false
      }
      if (lockedArenaWorld !== null && hasWorldEdits("arena", lockedArenaWorld)) {
        setDiscardPrompt({ world: lockedArenaWorld, proceed })
        return false
      }
      return true
    },
    [lockedNegWorld, lockedArenaWorld, duels],
  )

  return (
    <SettingsWorkspace title={title} groups={[duels]} focus={focus} beforeDiscard={beforeDiscard}>
      <CaptureNoticeScope>
        <DuelsPlan
          duels={duels}
          configuredWorlds={worlds.values}
          lockedNegWorld={lockedNegWorld}
          lockedArenaWorld={lockedArenaWorld}
          onLockedNegWorld={setLockedNegWorld}
          onLockedArenaWorld={setLockedArenaWorld}
        />
        <FormSection title={t("steward.settings-kit.duels-spots")} columns={1}>
          <div className="flex flex-col gap-2">
            <SpotBlock
              duels={duels}
              path="fighter-start-first"
              bound={settingLocation(duels, "fighter-start-first", SPOT_FACING)}
            />
            <SpotBlock
              duels={duels}
              path="fighter-start-second"
              bound={settingLocation(duels, "fighter-start-second", SPOT_FACING)}
            />
            <SpotBlock duels={duels} path="exit" bound={settingLocation(duels, "exit", SPOT_FACING)} />
          </div>
        </FormSection>
        <FormSection title={duels.node("duel-kits").label} columns={1}>
          <DuelKits duels={duels} />
        </FormSection>
      </CaptureNoticeScope>
      <ResponsiveAlertDialog open={discardPrompt !== null} onOpenChange={(open) => !open && setDiscardPrompt(null)}>
        <ResponsiveAlertDialogContent>
          <ResponsiveAlertDialogHeader>
            <ResponsiveAlertDialogTitle>{t("steward.game.game-draft-discard-page-title")}</ResponsiveAlertDialogTitle>
            <ResponsiveAlertDialogDescription>
              {t("steward.game.game-draft-discard-page-body")}
            </ResponsiveAlertDialogDescription>
          </ResponsiveAlertDialogHeader>
          <ResponsiveAlertDialogFooter>
            <ResponsiveAlertDialogCancel>{t("steward.form.cancel")}</ResponsiveAlertDialogCancel>
            <Button
              type="button"
              variant="destructive"
              onClick={() => {
                const run = discardPrompt?.proceed
                setDiscardPrompt(null)
                run?.()
              }}
            >
              {t("steward.game.game-draft-discard-page-confirm")}
            </Button>
          </ResponsiveAlertDialogFooter>
        </ResponsiveAlertDialogContent>
      </ResponsiveAlertDialog>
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
  lockedNegWorld,
  lockedArenaWorld,
  onLockedNegWorld,
  onLockedArenaWorld,
}: {
  duels: SettingGroupState<"smp/duels">
  configuredWorlds: SettingGroupState<"smp/worlds">["values"]
  lockedNegWorld: string | null
  lockedArenaWorld: string | null
  onLockedNegWorld: (world: string | null) => void
  onLockedArenaWorld: (world: string | null) => void
}) {
  const worldMap = useWorldMap()
  const negotiation = duels.get("negotiation-area")
  const arenas = duels.get("arena")
  const rawSavedNeg = duels.savedValue("negotiation-area")
  const rawSavedArena = duels.savedValue("arena")

  const refSpot = duels.values["fighter-start-first"]
  const worlds = availableWorlds3d([...negotiation, ...arenas], configuredWorlds, refSpot.world)
  const [chosenWorld, setChosenWorld] = useState<string | null>(null)
  const activeWorld = chosenWorld && worlds.includes(chosenWorld) ? chosenWorld : (worlds[0] ?? "nordtal")
  const [liveDraft, setLiveDraft] = useState<LiveDraft | null>(null)
  const [importTokens, setImportTokens] = useState<Record<string, number>>({})
  const importSeq = useRef(0)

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
  const negotiationBaseDisabled = !duels.writable || duels.environmentOverridden("negotiation-area")
  const arenaBaseDisabled = !duels.writable || duels.environmentOverridden("arena")
  const negotiationDisabled = negotiationBaseDisabled || lockedNegWorld === activeWorld
  const arenaDisabled = arenaBaseDisabled || lockedArenaWorld === activeWorld
  const disabledFor = (kind: AreaKey) => (kind === "negotiation-area" ? negotiationDisabled : arenaDisabled)

  const polygons: PlanPolygon[] = [
    ...worldNegotiation.map(({ area, index }) => ({
      id: `negotiation-area:${index}`,
      label: area.name || t("steward.settings-kit.duels-negotiation-numbered", { index: index + 1 }),
      corners: area.corners,
      disabled: negotiationDisabled,
    })),
    ...worldArenas.map(({ area, index }) => ({
      id: `arena:${index}`,
      label: area.name || t("steward.settings-kit.duels-arena-numbered", { index: index + 1 }),
      corners: area.corners,
      disabled: arenaDisabled,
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
  const savedListFor = (kind: AreaKey) => (kind === "negotiation-area" ? rawSavedNeg : rawSavedArena)
  const worldListFor = (kind: AreaKey) => (kind === "negotiation-area" ? worldNegotiation : worldArenas)
  const current =
    picked && listFor(picked.kind)[picked.index]?.world === activeWorld ? listFor(picked.kind)[picked.index] : undefined

  const addArea = (kind: AreaKey) => {
    if (disabledFor(kind)) return
    const existing = listFor(kind)
    duels.write(kind, [
      ...existing,
      {
        name: "",
        world: activeWorld,
        "min-y": -64,
        "max-y": 320,
        corners: starterCorners({ x: refSpot.x, z: refSpot.z }, extentOf([], polygons, markers), 16),
      },
    ])
    select({ polygon: `${kind}:${existing.length}` })
  }

  const applyKindShapes = (
    kind: AreaKey,
    world: string,
    shapes: Parameters<typeof mergeInGameShapes>[4],
    mode: "edit" | "create",
    slots: number[] | undefined,
  ) => {
    const previous = structuredClone(listFor(kind))
    const { next, firstAffectedIndex } = mergeInGameShapes(
      previous,
      slots,
      world,
      mode,
      shapes,
      (item) => item.world,
      (shape) => ({
        name: shape.name,
        world,
        "min-y": shape.bottom,
        "max-y": shape.top,
        corners: shape.corners,
      }),
    )
    duels.write(kind, next)
    const token = ++importSeq.current
    setImportTokens((prev) => {
      const updated = { ...prev }
      for (let i = 0; i < next.length; i++) {
        if (next[i].world === world) updated[`${kind}:${i}`] = token
      }
      return updated
    })
    if (next[firstAffectedIndex] !== undefined) {
      select({ polygon: `${kind}:${firstAffectedIndex}` })
    }
    return () => duels.write(kind, previous)
  }

  const pickedDisabled = picked ? disabledFor(picked.kind) : true
  const cornersPath = picked ? `${picked.kind}.${picked.index}.corners` : ""
  const terrain = worldTerrainOf(worldMap.data, activeWorld)

  return (
    <FormSection title={t("steward.settings-kit.duels-areas")} columns={1}>
      <AreaPlanEditor
        layout="section"
        worlds={worlds}
        activeWorld={activeWorld}
        draftWorld={liveDraft?.world ?? null}
        hasUnsavedChanges={duels.changes > 0}
        onWorldChange={(next) => {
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
        planLabel={t("steward.settings-kit.duels-plan")}
        polygons={polygons}
        markers={markers}
        terrain={terrain}
        terrainLoading={worldMap.isLoading}
        terrainError={worldMap.isError}
        onRetryTerrain={() => void worldMap.refetch()}
        selection={selection}
        planDisabled={negotiationDisabled && arenaDisabled}
        onSelect={select}
        onMoveCorner={(polygon, corner, to) => {
          const target = parseAreaId(polygon)
          if (!target || disabledFor(target.kind)) return
          const corners = listFor(target.kind)[target.index]?.corners ?? []
          duels.write(
            `${target.kind}.${target.index}.corners`,
            corners.map((held, i) => (i === corner ? to : held)),
          )
        }}
        onInsertCorner={(polygon, after, point) => {
          const target = parseAreaId(polygon)
          if (!target || disabledFor(target.kind)) return
          const corners = listFor(target.kind)[target.index]?.corners ?? []
          duels.write(`${target.kind}.${target.index}.corners`, corners.toSpliced(after + 1, 0, point))
          select({ polygon, corner: after + 1 })
        }}
        onRemoveCorner={(polygon, corner) => {
          const target = parseAreaId(polygon)
          if (!target || disabledFor(target.kind)) return
          const corners = listFor(target.kind)[target.index]?.corners ?? []
          if (corners.length <= 3) return
          duels.write(`${target.kind}.${target.index}.corners`, corners.toSpliced(corner, 1))
          select({ polygon })
        }}
        areaGroups={(["negotiation-area", "arena"] as const).map((kind) => {
          const isNeg = kind === "negotiation-area"
          const label = duels.node(kind).label
          return {
            id: kind,
            title: label,
            disabled: disabledFor(kind),
            areas: worldListFor(kind).map(({ area, index }) => ({
              id: `${kind}:${index}`,
              label: area.name || t("steward.game.area-numbered", { index: index + 1 }),
              cornerCount: area.corners.length,
            })),
            onAdd: () => addArea(kind),
            footer: (
              <AreaEditorPanel
                purpose={isNeg ? "smp/duels/negotiation-areas" : "smp/duels/arenas"}
                world={activeWorld}
                collectionLabel={label}
                shapesForWorld={(world) => shapesFrom3d(listFor(kind), world)}
                slotsForWorld={(world) => listFor(kind).flatMap((entry, idx) => (entry.world === world ? [idx] : []))}
                heights
                disabled={isNeg ? negotiationBaseDisabled : arenaBaseDisabled}
                hasUnsavedChanges={duels.changes > 0}
                liveDraft={liveDraft}
                onDraftChange={setLiveDraft}
                onLockChange={isNeg ? onLockedNegWorld : onLockedArenaWorld}
                onApply={(world, shapes, mode, slots) => applyKindShapes(kind, world, shapes, mode, slots)}
              />
            ),
          }
        })}
        selectedArea={
          picked && current
            ? {
                id: `${picked.kind}:${picked.index}`,
                title: current.name || t("steward.game.area-numbered", { index: picked.index + 1 }),
                disabled: pickedDisabled,
                removeLabel: t("steward.form.remove-named", { name: current.name || String(picked.index + 1) }),
                onRemove: () => {
                  duels.write(
                    picked.kind,
                    listFor(picked.kind).filter((_, i) => i !== picked.index),
                  )
                  select(null)
                },
                fields: (
                  <>
                    <TextSetting
                      group={duels}
                      path={`${picked.kind}.${picked.index}.name`}
                      disabled={pickedDisabled}
                      width="full"
                    />
                    <ReferenceSetting
                      group={duels}
                      path={`${picked.kind}.${picked.index}.world`}
                      disabled={pickedDisabled}
                      width="full"
                    />
                    <div className="grid grid-cols-2 gap-2">
                      <NumberSetting
                        group={duels}
                        path={`${picked.kind}.${picked.index}.min-y`}
                        disabled={pickedDisabled}
                        width="full"
                      />
                      <NumberSetting
                        group={duels}
                        path={`${picked.kind}.${picked.index}.max-y`}
                        disabled={pickedDisabled}
                        width="full"
                      />
                    </div>
                  </>
                ),
                corners: {
                  id: fieldId(duels.id, cornersPath),
                  scopeKey: `duels:${picked.kind}:${picked.index}`,
                  revision: duels.document?.revision ?? null,
                  savedRows: savedCornersAt(savedListFor(picked.kind), picked.index),
                  importToken: importTokens[`${picked.kind}:${picked.index}`] ?? 0,
                  label: duels.node(`${picked.kind}.corners`).label,
                  rows: current.corners,
                  disabled: pickedDisabled,
                  cornerId: (idx, axis) => fieldId(duels.id, `${cornersPath}.${idx}.${axis}`),
                  cornerError: (idx, axis) => duels.errorAt(`${cornersPath}.${idx}.${axis}`),
                  onCornerChange: (idx, axis, value) => duels.write(`${cornersPath}.${idx}.${axis}`, value),
                  onCornerProblem: (idx, axis, problem) => duels.unread(`${cornersPath}.${idx}.${axis}`, problem),
                  onChange: (corners) => duels.write(cornersPath, corners),
                  onStart: () =>
                    duels.write(
                      cornersPath,
                      starterCorners({ x: refSpot.x, z: refSpot.z }, extentOf([], polygons, markers), 16),
                    ),
                },
              }
            : null
        }
      />
    </FormSection>
  )
}

function SpotBlock({
  duels,
  path,
  bound,
}: {
  duels: SettingGroupState<"smp/duels">
  path: SpotKey
  bound: ReturnType<typeof settingLocation>
}) {
  const label = duels.node(path).label
  return <LocationSummaryRow name={label} labelled shape={SPOT_FACING} disabled={!duels.writable} {...bound} />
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
    <span
      id={fieldId(duels.id, `duel-kits.${kitIndex}.loadout.${pieceIndex}.item`)}
      tabIndex={-1}
      className="flex min-w-0 flex-1 items-center gap-2.5 outline-none"
    >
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
      data-slot="field"
      className="flex flex-wrap items-center gap-2 rounded-md border border-border p-2 outline-none transition-shadow data-[field-highlight=true]:ring-2 data-[field-highlight=true]:ring-primary data-[field-highlight=true]:ring-offset-2 data-[field-highlight=true]:ring-offset-background"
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

  useSelectedRecordAtFocus(duels.id, "duel-kits", selectKit)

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
      sticky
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
