import { useCallback, useMemo, useRef, useState } from "react"

import { FormSection } from "@/components/steward/form-section"
import {
  AreaEditorPanel,
  formatAreaProblem,
  livePlayerMarker,
  mergeInGameShapes,
  polygonSelfIntersects,
  validateAreaShape,
  type LiveDraft,
} from "@/components/steward/game-groups/border-editor"
import { CaptureNoticeScope } from "@/components/steward/game-groups/in-game-capture"
import { availableWorlds3d, shapesFrom3d } from "@/components/steward/game-groups/model"
import {
  AreaPlanEditor,
  starterCorners,
  useAreaCornerValidation,
} from "@/components/steward/settings-kit/area-plan-editor"
import { savedCornersAt } from "@/components/steward/settings-kit/corner-keys"
import { NumberSetting, ReferenceSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { LocationSummaryRow, SPOT_FACING, settingLocation } from "@/components/steward/settings-kit/location"
import {
  extentOf,
  type PlanMarker,
  type PlanPoint,
  type PlanPolygon,
  type PlanSelection,
} from "@/components/steward/settings-kit/plan-view"
import { useSelectedNestedRecordAtFocus } from "@/components/steward/settings-kit/record-focus"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import { DuelKits } from "@/components/steward/settings-topics/duel-kits"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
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
import { fieldId, sameJson } from "@/lib/setting-groups"
import { t } from "@/lib/texts"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"

type AreaKey = "negotiation-area" | "arena"
type SpotKey = "fighter-start-first" | "fighter-start-second" | "exit"

function pointInPolygon(point: PlanPoint, corners: readonly PlanPoint[]): boolean {
  if (corners.length < 3) return false
  let inside = false
  for (let i = 0, j = corners.length - 1; i < corners.length; j = i++) {
    const xi = corners[i].x
    const zi = corners[i].z
    const xj = corners[j].x
    const zj = corners[j].z
    const onSegment =
      Math.abs((xj - xi) * (point.z - zi) - (zj - zi) * (point.x - xi)) < 1e-6 &&
      point.x >= Math.min(xi, xj) &&
      point.x <= Math.max(xi, xj) &&
      point.z >= Math.min(zi, zj) &&
      point.z <= Math.max(zi, zj)
    if (onSegment) return true
    const crosses = zi > point.z !== zj > point.z && point.x < ((xj - xi) * (point.z - zi)) / (zj - zi) + xi
    if (crosses) inside = !inside
  }
  return inside
}

function overlappingNegotiationArea(
  exit: SettingGroupState<"smp/duels">["values"]["exit"],
  negotiation: SettingGroupState<"smp/duels">["values"]["negotiation-area"],
): string | null {
  const blockX = Math.floor(exit.x)
  const blockY = Math.floor(exit.y)
  const blockZ = Math.floor(exit.z)
  for (let i = 0; i < negotiation.length; i++) {
    const area = negotiation[i]
    if (area.world !== exit.world) continue
    if (blockY < area["min-y"] || blockY > area["max-y"]) continue
    if (pointInPolygon({ x: blockX, z: blockZ }, area.corners)) {
      return area.name || t("steward.settings-kit.duels-negotiation-numbered", { index: i + 1 })
    }
  }
  return null
}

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
            {(() => {
              const overlap = overlappingNegotiationArea(duels.values.exit, duels.get("negotiation-area"))
              return overlap ? (
                <p role="status" className="text-caption text-warning">
                  {t("steward.settings-kit.duels-exit-overlap", { area: overlap })}
                </p>
              ) : null
            })()}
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
  const cornerValidationErrors = useMemo(() => {
    const errors: Record<string, string> = {}
    negotiation.forEach((area, idx) => {
      const path = `negotiation-area.${idx}.corners`
      if (area.corners.length < 3) errors[path] = t("steward.settings-kit.corners-minimum")
      else if (polygonSelfIntersects(area.corners)) errors[path] = t("steward.game.area-self-intersects")
    })
    arenas.forEach((area, idx) => {
      const path = `arena.${idx}.corners`
      if (area.corners.length < 3) errors[path] = t("steward.settings-kit.corners-minimum")
      else if (polygonSelfIntersects(area.corners)) errors[path] = t("steward.game.area-self-intersects")
    })
    return errors
  }, [negotiation, arenas])
  useAreaCornerValidation(duels, cornerValidationErrors)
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

  useSelectedNestedRecordAtFocus(duels.id, ["negotiation-area", "corners"], ([areaIdx, cornerIdx]) => {
    const target = negotiation[areaIdx]
    if (target === undefined) return
    setChosenWorld(target.world)
    select(
      cornerIdx !== undefined && cornerIdx < target.corners.length
        ? { polygon: `negotiation-area:${areaIdx}`, corner: cornerIdx }
        : { polygon: `negotiation-area:${areaIdx}` },
    )
  })
  useSelectedNestedRecordAtFocus(duels.id, ["arena", "corners"], ([areaIdx, cornerIdx]) => {
    const target = arenas[areaIdx]
    if (target === undefined) return
    setChosenWorld(target.world)
    select(
      cornerIdx !== undefined && cornerIdx < target.corners.length
        ? { polygon: `arena:${areaIdx}`, corner: cornerIdx }
        : { polygon: `arena:${areaIdx}` },
    )
  })
  const negotiationBaseDisabled = !duels.writable || duels.environmentOverridden("negotiation-area")
  const arenaBaseDisabled = !duels.writable || duels.environmentOverridden("arena")
  const negotiationDisabled = negotiationBaseDisabled || lockedNegWorld === activeWorld
  const arenaDisabled = arenaBaseDisabled || lockedArenaWorld === activeWorld
  const disabledFor = (kind: AreaKey) => (kind === "negotiation-area" ? negotiationDisabled : arenaDisabled)

  const isOverworld = activeWorld === configuredWorlds["world-nordtal"]
  const isLiveNeg =
    liveDraft !== null && liveDraft.world === activeWorld && liveDraft.purpose === "smp/duels/negotiation-areas"
  const isLiveArena = liveDraft !== null && liveDraft.world === activeWorld && liveDraft.purpose === "smp/duels/arenas"

  const mapLiveShapes = (kind: AreaKey, baseList: typeof worldNegotiation): PlanPolygon[] =>
    (liveDraft?.shapes ?? []).map((shape, index) => {
      const problems = validateAreaShape(shape, { heights: true, overworld: isOverworld })
      return {
        id:
          liveDraft?.mode === "edit" ? `${kind}:${baseList[index]?.index ?? `live-${index}`}` : `${kind}:live-${index}`,
        label:
          shape.name ||
          t(
            kind === "negotiation-area"
              ? "steward.settings-kit.duels-negotiation-numbered"
              : "steward.settings-kit.duels-arena-numbered",
            { index: index + 1 },
          ),
        corners: shape.corners,
        heights: { bottom: shape.bottom, top: shape.top },
        disabled: true,
        live: true,
        invalid: problems.length > 0,
      }
    })

  const savedNegPolygons: PlanPolygon[] = worldNegotiation.map(({ area, index }) => {
    const problems = validateAreaShape(
      { corners: area.corners, bottom: area["min-y"], top: area["max-y"] },
      { heights: true, overworld: isOverworld },
    )
    return {
      id: `negotiation-area:${index}`,
      label: area.name || t("steward.settings-kit.duels-negotiation-numbered", { index: index + 1 }),
      corners: area.corners,
      disabled: negotiationDisabled,
      invalid: problems.length > 0,
    }
  })

  const savedArenaPolygons: PlanPolygon[] = worldArenas.map(({ area, index }) => {
    const problems = validateAreaShape(
      { corners: area.corners, bottom: area["min-y"], top: area["max-y"] },
      { heights: true, overworld: isOverworld },
    )
    return {
      id: `arena:${index}`,
      label: area.name || t("steward.settings-kit.duels-arena-numbered", { index: index + 1 }),
      corners: area.corners,
      disabled: arenaDisabled,
      invalid: problems.length > 0,
    }
  })

  const negPolygons: PlanPolygon[] = isLiveNeg
    ? liveDraft.mode === "edit"
      ? mapLiveShapes("negotiation-area", worldNegotiation)
      : [
          ...savedNegPolygons.map((p) => ({ ...p, disabled: true })),
          ...mapLiveShapes("negotiation-area", worldNegotiation),
        ]
    : savedNegPolygons

  const arenaPolygons: PlanPolygon[] = isLiveArena
    ? liveDraft.mode === "edit"
      ? mapLiveShapes("arena", worldArenas)
      : [...savedArenaPolygons.map((p) => ({ ...p, disabled: true })), ...mapLiveShapes("arena", worldArenas)]
    : savedArenaPolygons

  const polygons: PlanPolygon[] = [...negPolygons, ...arenaPolygons]
  const playerMarker = isLiveNeg || isLiveArena ? livePlayerMarker(liveDraft, activeWorld) : null
  const liveErrors =
    isLiveNeg || isLiveArena
      ? liveDraft.shapes.flatMap((shape, index) => {
          const name = shape.name || t("steward.game.area-numbered", { index: index + 1 })
          return validateAreaShape(shape, { heights: true, overworld: isOverworld }).map(
            (problem) => `${name}: ${formatAreaProblem(problem)}`,
          )
        })
      : []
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
  const exitOverlap =
    duels.values.exit.world === activeWorld ? overlappingNegotiationArea(duels.values.exit, negotiation) : null

  return (
    <FormSection title={t("steward.settings-kit.duels-areas")} columns={1}>
      <AreaPlanEditor
        layout="section"
        worlds={worlds}
        activeWorld={activeWorld}
        draftWorld={liveDraft?.world ?? null}
        hasUnsavedChanges={duels.changes > 0}
        belowPlan={
          liveErrors.length > 0 || exitOverlap ? (
            <div className="flex flex-col gap-1 border-t border-border px-3 py-2 text-caption">
              {liveErrors.map((error) => (
                <p key={error} role="alert" className="text-destructive-text">
                  {error}
                </p>
              ))}
              {exitOverlap ? (
                <p role="status" className="text-warning">
                  {t("steward.settings-kit.duels-exit-overlap", { area: exitOverlap })}
                </p>
              ) : null}
            </div>
          ) : null
        }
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
        playerMarker={playerMarker}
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
            anchorId: fieldId(duels.id, kind),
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
                overworld={isOverworld}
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
                  error: duels.errorAt(cornersPath),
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
