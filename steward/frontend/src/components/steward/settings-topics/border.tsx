import { TrashIcon } from "@/components/ui/icons"
import { useCallback, useMemo, useRef, useState } from "react"

import { EmptyState } from "@/components/steward/empty-state"
import { FormSection } from "@/components/steward/form-section"
import {
  AreaEditorPanel,
  EDGE_MARGIN,
  edgeDistance,
  formatAreaProblem,
  livePlayerMarker,
  mergeInGameShapes,
  polygonSelfIntersects,
  validateAreaShape,
  type LiveDraft,
} from "@/components/steward/game-groups/border-editor"
import { AddPicker } from "@/components/steward/game-groups/parts"
import {
  AreaPlanEditor,
  starterCorners,
  useAreaCornerValidation,
  type PlanLayerOption,
} from "@/components/steward/settings-kit/area-plan-editor"
import { savedBorderCornersAt } from "@/components/steward/settings-kit/corner-keys"
import { NumberSetting, SwitchSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import {
  extentOf,
  type PlanMarker,
  type PlanPoint,
  type PlanPolygon,
  type PlanSelection,
  type PlanSquare,
} from "@/components/steward/settings-kit/plan-view"
import { useSelectedNestedRecordAtFocus } from "@/components/steward/settings-kit/record-focus"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Hint } from "@/components/steward/status"
import { WorldIcon } from "@/components/steward/world-icon"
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
import type { ConfigReference } from "@/lib/api"
import { useConfig } from "@/lib/queries-settings"
import { useWorldMap, worldTerrainOf } from "@/lib/queries-world-map"
import { fieldId, holdsGroup, sameJson, settingGroup, valuesOf } from "@/lib/setting-groups"
import { t } from "@/lib/texts"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"

type Walls = SettingGroupState<"smp/custom-border">
type World = Walls["values"]["worlds"][number]
type Area = World["polygons"][number]

const NO_REFERENCE: ConfigReference = { to: "WORLD", optional: false }

/** Which diameter of the `border` group bounds each world, by the setting of `worlds` that names the world. */
const DIAMETERS = [
  ["world-nordtal", "start-border-diameter"],
  ["world-nether", "nether-border-diameter"],
  ["world-end", "end-border-diameter"],
] as const

type BorderLayerState = { spawnPoint: boolean; protectedAreas: boolean }

function layerStorageKey(world: string): string {
  return `steward.map-layers.v1:border:${world}`
}

function readBorderLayers(world: string): BorderLayerState {
  try {
    const raw = window.sessionStorage.getItem(layerStorageKey(world))
    if (raw) {
      const parsed: unknown = JSON.parse(raw)
      if (typeof parsed === "object" && parsed !== null) {
        return {
          spawnPoint: "spawnPoint" in parsed && typeof parsed.spawnPoint === "boolean" ? parsed.spawnPoint : true,
          protectedAreas:
            "protectedAreas" in parsed && typeof parsed.protectedAreas === "boolean" ? parsed.protectedAreas : true,
        }
      }
    }
  } catch {
    // Ignore storage read errors.
  }
  return { spawnPoint: true, protectedAreas: true }
}

function writeBorderLayers(world: string, next: BorderLayerState): void {
  try {
    window.sessionStorage.setItem(layerStorageKey(world), JSON.stringify(next))
  } catch {
    // Ignore storage write errors.
  }
}

/**
 * The vanilla border and the wall of the custom border in one drawing per world: the start border as a square around
 * its centre, each custom border area as an editable polygon over terrain, and saved Spawn context layers.
 */
export function BorderSettings({ title, focus }: TopicViewProps) {
  const border = useSettingGroup("smp/border")
  const milestones = useSettingGroup("smp/milestones")
  const milestonesRevision = milestones.document?.revision
  const prepareWallsChanges = useCallback(
    (changes: Record<string, import("@/lib/setting-rules").Json>) => ({
      changes,
      counterpartRevision: milestonesRevision,
    }),
    [milestonesRevision],
  )
  const walls = useSettingGroup("smp/custom-border", { prepareChanges: prepareWallsChanges })
  const names = useSettingGroup("smp/worlds")
  const [lockedWorld, setLockedWorld] = useState<string | null>(null)
  const [discardPrompt, setDiscardPrompt] = useState<(() => void) | null>(null)

  const beforeDiscard = useCallback(
    (proceed: () => void) => {
      if (lockedWorld === null) return true
      const currentPolygons = walls.get("worlds").find((entry) => entry.world === lockedWorld)?.polygons ?? []
      const rawSaved = walls.savedValue("worlds")
      const savedWorlds = Array.isArray(rawSaved) ? rawSaved : []
      const savedEntry = savedWorlds.find(
        (entry) => typeof entry === "object" && entry !== null && "world" in entry && entry.world === lockedWorld,
      )
      const savedPolygons =
        typeof savedEntry === "object" &&
        savedEntry !== null &&
        "polygons" in savedEntry &&
        Array.isArray(savedEntry.polygons)
          ? savedEntry.polygons
          : []
      if (sameJson(currentPolygons, savedPolygons)) return true
      setDiscardPrompt(() => proceed)
      return false
    },
    [lockedWorld, walls],
  )

  return (
    <SettingsWorkspace title={title} groups={[border, walls]} focus={focus} fill beforeDiscard={beforeDiscard}>
      <Border
        border={border}
        walls={walls}
        names={names.values}
        lockedWorld={lockedWorld}
        onLockChange={setLockedWorld}
      />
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
                const run = discardPrompt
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

function Border({
  border,
  walls,
  names,
  lockedWorld,
  onLockChange,
}: {
  border: SettingGroupState<"smp/border">
  walls: Walls
  names: SettingGroupState<"smp/worlds">["values"]
  lockedWorld: string | null
  onLockChange: (world: string | null) => void
}) {
  const worlds = walls.get("worlds")
  const cornerValidationErrors = useMemo(() => {
    const errors: Record<string, string> = {}
    worlds.forEach((entry, worldIdx) => {
      entry.polygons.forEach((polygon, polyIdx) => {
        const path = `worlds.${worldIdx}.polygons.${polyIdx}.corners`
        if (polygon.corners.length < 3) errors[path] = t("steward.settings-kit.corners-minimum")
        else if (polygonSelfIntersects(polygon.corners)) errors[path] = t("steward.game.area-self-intersects")
      })
    })
    return errors
  }, [worlds])
  useAreaCornerValidation(walls, cornerValidationErrors)
  const worldMap = useWorldMap()
  const spawnConfig = useConfig("smp/spawn")

  const [chosen, choose] = useState<string | null>(null)
  const [selectionsByWorld, setSelectionsByWorld] = useState<Record<string, PlanSelection>>({})
  const [layersByWorld, setLayersByWorld] = useState<Record<string, BorderLayerState>>({})
  const [liveDraft, setLiveDraft] = useState<LiveDraft | null>(null)
  const [importTokens, setImportTokens] = useState<Record<string, number>>({})
  const importSeq = useRef(0)

  const at = Math.max(
    worlds.findIndex((entry) => entry.world === (chosen ?? worlds[0]?.world)),
    0,
  )
  const world = worlds[at]
  const activeWorldName = world?.world ?? ""
  const selection = selectionsByWorld[activeWorldName] ?? null
  const select = (next: PlanSelection) => setSelectionsByWorld((prev) => ({ ...prev, [activeWorldName]: next }))

  useSelectedNestedRecordAtFocus(walls.id, ["worlds", "polygons", "corners"], ([worldIdx, polygonIdx, cornerIdx]) => {
    const entry = worlds[worldIdx]
    if (entry === undefined) return
    choose(entry.world)
    const polygon = polygonIdx !== undefined ? entry.polygons[polygonIdx] : undefined
    if (polygon !== undefined) {
      setSelectionsByWorld((prev) => ({
        ...prev,
        [entry.world]:
          cornerIdx !== undefined && cornerIdx < polygon.corners.length
            ? { polygon: String(polygonIdx), corner: cornerIdx }
            : { polygon: String(polygonIdx) },
      }))
    }
  })

  const areas = world?.polygons ?? []
  const rawSavedWorlds = walls.savedValue("worlds")
  const area = selection === null ? null : Number(selection.polygon)
  const centre = border.values["border-centre"]

  const layerState = layersByWorld[activeWorldName] ?? readBorderLayers(activeWorldName)
  const setLayer = (patch: Partial<BorderLayerState>) => {
    const next = { ...layerState, ...patch }
    writeBorderLayers(activeWorldName, next)
    setLayersByWorld((prev) => ({ ...prev, [activeWorldName]: next }))
  }

  const savedSpawnValues = useMemo(() => {
    if (!spawnConfig.data) return null
    const parsed = valuesOf(settingGroup("smp/spawn"), spawnConfig.data)
    return holdsGroup("smp/spawn", parsed) ? parsed : null
  }, [spawnConfig.data])

  const boundEntry = DIAMETERS.find(([name]) => names[name] === world?.world)
  const bound = boundEntry?.[1]
  // SMP centres Nether and End vanilla borders at (0, 0); only Nordtal uses border-centre.
  const borderCentre = boundEntry?.[0] === "world-nordtal" ? centre : { x: 0, z: 0 }
  const squares: PlanSquare[] =
    bound === undefined
      ? []
      : [
          {
            id: bound,
            label: border.node(bound).label,
            centre: borderCentre,
            diameter: border.get(bound),
            hint: t("steward.settings-kit.plan-start-border-hint", {
              diameter: border.get(bound),
              x: borderCentre.x,
              z: borderCentre.z,
            }),
          },
        ]

  const isOverworld = world?.world === names["world-nordtal"]
  const isLiveForWorld =
    liveDraft !== null &&
    liveDraft.world === activeWorldName &&
    (liveDraft.purpose === null || liveDraft.purpose === "smp/custom-border/areas")

  const savedPolygons: PlanPolygon[] = areas.map((polygon, index) => {
    const problems = validateAreaShape(
      { corners: polygon.corners, bottom: 0, top: 0 },
      { heights: false, overworld: isOverworld },
    )
    const warn =
      isOverworld &&
      polygon.corners.length > 0 &&
      edgeDistance({ name: polygon.name, corners: polygon.corners, bottom: 0, top: 0 }) < EDGE_MARGIN
    return {
      id: String(index),
      label: polygon.name || t("steward.game.area-numbered", { index: index + 1 }),
      corners: polygon.corners,
      invalid: problems.length > 0,
      warning: warn,
    }
  })

  const livePolygons: PlanPolygon[] = isLiveForWorld
    ? liveDraft.shapes.map((shape, index) => {
        const problems = validateAreaShape(shape, { heights: false, overworld: isOverworld })
        const warn = isOverworld && shape.corners.length > 0 && edgeDistance(shape) < EDGE_MARGIN
        return {
          id: liveDraft.mode === "edit" ? String(index) : `live-${index}`,
          label: shape.name || t("steward.game.area-numbered", { index: index + 1 }),
          corners: shape.corners,
          disabled: true,
          live: true,
          invalid: problems.length > 0,
          warning: warn,
        }
      })
    : []

  const polygons: PlanPolygon[] = isLiveForWorld
    ? liveDraft.mode === "edit"
      ? livePolygons
      : [...savedPolygons.map((p) => ({ ...p, disabled: true })), ...livePolygons]
    : savedPolygons

  const playerMarker = isLiveForWorld ? livePlayerMarker(liveDraft, activeWorldName) : null

  const contextMarkers: PlanMarker[] =
    !spawnConfig.isError &&
    layerState.spawnPoint &&
    savedSpawnValues &&
    savedSpawnValues["nordtal-spawn"].world === activeWorldName
      ? [
          {
            id: "context-spawn",
            label: t("steward.settings-kit.spawn-marker"),
            at: { x: savedSpawnValues["nordtal-spawn"].x, z: savedSpawnValues["nordtal-spawn"].z },
          },
        ]
      : []

  const contextPolygons: PlanPolygon[] =
    !spawnConfig.isError && layerState.protectedAreas && savedSpawnValues
      ? savedSpawnValues["protected-areas"]
          .filter((entry) => entry.world === activeWorldName)
          .map((entry, index) => ({
            id: `context-spawn-area-${index}`,
            label: entry.name || t("steward.game.area-numbered", { index: index + 1 }),
            corners: entry.corners,
          }))
      : []

  const layers: PlanLayerOption[] = [
    {
      id: "spawn-point",
      label: t("steward.settings-kit.plan-layer-spawn-point"),
      checked: layerState.spawnPoint,
      saved: true,
      error: spawnConfig.isError,
      onRetry: () => void spawnConfig.refetch(),
      onChange: (checked) => setLayer({ spawnPoint: checked }),
    },
    {
      id: "protected-areas",
      label: t("steward.settings-kit.plan-layer-protected-areas"),
      checked: layerState.protectedAreas,
      saved: true,
      error: spawnConfig.isError,
      onRetry: () => void spawnConfig.refetch(),
      onChange: (checked) => setLayer({ protectedAreas: checked }),
    },
  ]

  const writeAreas = (next: Area[]) => walls.write(`worlds.${at}.polygons`, next)
  const writeCorners = (polygon: number, corners: PlanPoint[]) =>
    walls.write(`worlds.${at}.polygons.${polygon}.corners`, corners)
  const cornersOf = (polygon: string) => areas[Number(polygon)]?.corners ?? []
  const inGame = isLiveForWorld ? liveDraft.shapes : areas
  const liveErrors = isLiveForWorld
    ? liveDraft.shapes.flatMap((shape, index) => {
        const name = shape.name || t("steward.game.area-numbered", { index: index + 1 })
        return validateAreaShape(shape, { heights: false, overworld: isOverworld }).map(
          (problem) => `${name}: ${formatAreaProblem(problem)}`,
        )
      })
    : []
  const warnings = isOverworld
    ? inGame.flatMap((polygon, index) => {
        if (polygon.corners.length === 0) return []
        const distance = edgeDistance({ name: polygon.name, corners: polygon.corners, bottom: 0, top: 0 })
        return distance < EDGE_MARGIN
          ? [
              t("steward.game.area-near-edge", {
                name: polygon.name || String(index + 1),
                distance,
                margin: EDGE_MARGIN,
              }),
            ]
          : []
      })
    : []
  const reference = walls.node("worlds.world").refers ?? NO_REFERENCE
  const unlisted: ConfigReference = {
    ...reference,
    except: [...(reference.except ?? []), ...worlds.map((w) => w.world)],
  }
  const wallsDisabled = !walls.writable || walls.environmentOverridden("worlds")
  const areasLocked = wallsDisabled || lockedWorld === activeWorldName
  const selectedEntry = area !== null ? areas[area] : undefined
  const selectedTitle =
    selectedEntry && area !== null ? selectedEntry.name || t("steward.game.area-numbered", { index: area + 1 }) : ""
  const cornersPath = area !== null ? `worlds.${at}.polygons.${area}.corners` : ""
  const terrain = worldTerrainOf(worldMap.data, activeWorldName)

  return (
    <AreaPlanEditor
      layout="split"
      worlds={worlds.map((entry) => entry.world)}
      activeWorld={activeWorldName}
      draftWorld={liveDraft?.world ?? null}
      hasUnsavedChanges={border.changes + walls.changes > 0}
      onWorldChange={(next) => choose(next)}
      worldActions={
        <AddPicker
          id={`${fieldId(walls.id, "worlds")}-add`}
          label={t("steward.settings-kit.border-add-world")}
          reference={unlisted}
          disabled={wallsDisabled}
          inputClassName="w-24 @lg:w-40"
          onPick={(name) => {
            if (worlds.some((entry) => entry.world === name)) {
              choose(name)
              return
            }
            walls.write("worlds", [...worlds, { ...walls.node("worlds").defaults, world: name, polygons: [] }])
            choose(name)
          }}
        />
      }
      planLabel={t("steward.settings-kit.border-plan", { world: activeWorldName })}
      squares={squares}
      polygons={polygons}
      playerMarker={playerMarker}
      contextPolygons={contextPolygons}
      contextMarkers={contextMarkers}
      terrain={terrain}
      terrainLoading={worldMap.isLoading}
      terrainError={worldMap.isError}
      onRetryTerrain={() => void worldMap.refetch()}
      layers={layers}
      selection={selection}
      planDisabled={areasLocked}
      onSelect={select}
      onMoveCorner={(polygon, corner, to) =>
        writeCorners(
          Number(polygon),
          cornersOf(polygon).map((held, index) => (index === corner ? to : held)),
        )
      }
      onInsertCorner={(polygon, after, point) => {
        writeCorners(Number(polygon), cornersOf(polygon).toSpliced(after + 1, 0, point))
        select({ polygon, corner: after + 1 })
      }}
      onRemoveCorner={(polygon, corner) => {
        if (cornersOf(polygon).length <= 3) return
        writeCorners(Number(polygon), cornersOf(polygon).toSpliced(corner, 1))
        select({ polygon })
      }}
      belowPlan={
        liveErrors.length > 0 || warnings.length > 0 ? (
          <ul className="flex shrink-0 flex-col gap-1 border-t border-border px-4 py-2 text-body">
            {liveErrors.map((error) => (
              <li key={error} role="alert" className="text-destructive-text">
                {error}
              </li>
            ))}
            {warnings.map((warning) => (
              <li key={warning} className="text-warning">
                {warning}
              </li>
            ))}
          </ul>
        ) : null
      }
      selectedArea={
        selectedEntry !== undefined && area !== null
          ? {
              id: String(area),
              title: selectedTitle,
              disabled: areasLocked,
              focusId: fieldId(walls.id, `worlds.${at}.polygons.${area}.name`),
              removeLabel: t("steward.form.remove-named", { name: selectedTitle }),
              onRemove: () => {
                writeAreas(areas.filter((_, index) => index !== area))
                select(null)
              },
              fields: (
                <TextSetting
                  group={walls}
                  path={`worlds.${at}.polygons.${area}.name`}
                  disabled={areasLocked}
                  width="full"
                />
              ),
              corners: {
                id: fieldId(walls.id, cornersPath),
                scopeKey: `border:${activeWorldName}:${area}`,
                revision: walls.document?.revision ?? null,
                savedRows: savedBorderCornersAt(rawSavedWorlds, activeWorldName, area),
                importToken: importTokens[`${activeWorldName}:${area}`] ?? 0,
                label: walls.node("worlds.polygons.corners").label,
                explanation: walls.node("worlds.polygons.corners").explanation || undefined,
                changed: walls.differs(cornersPath),
                error: walls.errorAt(cornersPath),
                rows: selectedEntry.corners,
                disabled: areasLocked,
                xHeader: walls.node("worlds.polygons.corners.x").label,
                zHeader: walls.node("worlds.polygons.corners.z").label,
                cornerId: (index, axis) => fieldId(walls.id, `${cornersPath}.${index}.${axis}`),
                cornerError: (index, axis) => walls.errorAt(`${cornersPath}.${index}.${axis}`),
                onCornerChange: (index, axis, value) => walls.write(`${cornersPath}.${index}.${axis}`, value),
                onCornerProblem: (index, axis, problem) => walls.unread(`${cornersPath}.${index}.${axis}`, problem),
                onChange: (corners) => writeCorners(area, corners),
                onStart: () => writeCorners(area, starterCorners(borderCentre, extentOf([], polygons, [], squares))),
              },
            }
          : null
      }
      inspectorBetween={
        <FormSection title={t("steward.settings-kit.border-vanilla")} columns={2}>
          <NumberSetting group={border} path="border-centre.x" width="sm" />
          <NumberSetting group={border} path="border-centre.z" width="sm" />
          <NumberSetting
            group={border}
            path="start-border-diameter"
            labelIcon={<WorldIcon role="nordtal" />}
            width="sm"
            className="sm:col-span-2"
            unit={t("steward.settings-kit.unit-blocks")}
          />
          <NumberSetting
            group={border}
            path="nether-border-diameter"
            labelIcon={<WorldIcon role="nether" />}
            width="sm"
            className="sm:col-span-2"
            unit={t("steward.settings-kit.unit-blocks")}
          />
          <NumberSetting
            group={border}
            path="end-border-diameter"
            labelIcon={<WorldIcon role="end" />}
            width="sm"
            className="sm:col-span-2"
            unit={t("steward.settings-kit.unit-blocks")}
          />
          <NumberSetting
            group={border}
            path="border-expansion-blocks-per-second"
            width="sm"
            className="sm:col-span-2"
            unit={t("steward.settings-kit.unit-blocks-per-second")}
          />
        </FormSection>
      }
      listsSection={
        world === undefined
          ? { title: "", empty: <EmptyState title={t("steward.settings-kit.border-no-worlds")} /> }
          : {
              title: (
                <span className="inline-flex items-center gap-1.5">
                  <span>{t("steward.settings-kit.border-wall-prefix")}</span>
                  <WorldIcon world={world.world} />
                  <span className="font-mono">{world.world}</span>
                </span>
              ),
              actions: (
                <RemoveAction
                  label={t("steward.form.remove-named", { name: world.world })}
                  disabled={areasLocked}
                  onClick={() => {
                    walls.write(
                      "worlds",
                      worlds.filter((_, index) => index !== at),
                    )
                    choose(null)
                    select(null)
                  }}
                />
              ),
              before: <SwitchSetting group={walls} path={`worlds.${at}.enabled`} />,
            }
      }
      areaGroups={
        world === undefined
          ? []
          : [
              {
                id: "polygons",
                title: walls.node("worlds.polygons").label,
                disabled: areasLocked,
                areas: areas.map((polygon, index) => ({
                  id: String(index),
                  label: polygon.name || t("steward.game.area-numbered", { index: index + 1 }),
                  cornerCount: polygon.corners.length,
                })),
                addLabel: t("steward.settings-kit.border-add-area"),
                onAdd: () => {
                  writeAreas([
                    ...areas,
                    { name: "", corners: starterCorners(borderCentre, extentOf([], polygons, [], squares)) },
                  ])
                  select({ polygon: String(areas.length) })
                },
                field: {
                  id: fieldId(walls.id, "worlds"),
                  label: walls.node("worlds.polygons").label,
                  help: walls.node("worlds.polygons").help || undefined,
                  explanation: walls.node("worlds.polygons").explanation || undefined,
                  changed: walls.differs(`worlds.${at}.polygons`),
                  error: walls.errorAt(`worlds.${at}.polygons`) ?? walls.errorAt("worlds"),
                },
              },
            ]
      }
      inGameEditor={
        world === undefined ? null : (
          <AreaEditorPanel
            purpose="smp/custom-border/areas"
            world={world.world}
            shapesForWorld={(targetWorld) => {
              const target = worlds.find((entry) => entry.world === targetWorld)
              return (target?.polygons ?? []).map((polygon) => ({ ...polygon, bottom: 0, top: 0 }))
            }}
            slotsForWorld={(targetWorld) => {
              const target = worlds.find((entry) => entry.world === targetWorld)
              return (target?.polygons ?? []).map((_, idx) => idx)
            }}
            heights={false}
            overworld={isOverworld}
            disabled={wallsDisabled}
            hasUnsavedChanges={border.changes + walls.changes > 0}
            liveDraft={liveDraft}
            onDraftChange={setLiveDraft}
            onLockChange={onLockChange}
            onApply={(targetWorld, shapes, mode, slots) => {
              const targetIdx = worlds.findIndex((entry) => entry.world === targetWorld)
              if (targetIdx < 0) return () => {}
              const previous = structuredClone(worlds[targetIdx].polygons)
              const { next, firstAffectedIndex } = mergeInGameShapes(
                previous,
                slots,
                targetWorld,
                mode,
                shapes,
                () => targetWorld,
                (shape) => ({ name: shape.name, corners: shape.corners }),
              )
              walls.write(`worlds.${targetIdx}.polygons`, next)
              const token = ++importSeq.current
              setImportTokens((prev) => {
                const updated = { ...prev }
                for (let i = 0; i < next.length; i++) updated[`${targetWorld}:${i}`] = token
                return updated
              })
              if (next[firstAffectedIndex] !== undefined) {
                setSelectionsByWorld((prev) => ({
                  ...prev,
                  [targetWorld]: { polygon: String(firstAffectedIndex) },
                }))
              }
              return () => walls.write(`worlds.${targetIdx}.polygons`, previous)
            }}
          />
        )
      }
    />
  )
}

function RemoveAction({ label, disabled, onClick }: { label: string; disabled: boolean; onClick: () => void }) {
  return (
    <Hint tip={label}>
      <Button type="button" variant="ghost" size="icon" aria-label={label} disabled={disabled} onClick={onClick}>
        <TrashIcon aria-hidden />
      </Button>
    </Hint>
  )
}
