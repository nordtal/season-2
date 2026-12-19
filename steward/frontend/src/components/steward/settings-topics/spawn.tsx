import { useCallback, useMemo, useRef, useState } from "react"

import { scrollBehavior } from "@/lib/motion"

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
  type PlanLayerOption,
} from "@/components/steward/settings-kit/area-plan-editor"
import { savedCornersAt } from "@/components/steward/settings-kit/corner-keys"
import { NumberSetting, ReferenceSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { LocationSummaryRow, SPOT_FACING, settingLocation } from "@/components/steward/settings-kit/location"
import {
  extentOf,
  type PlanExceptionMarker,
  type PlanMarker,
  type PlanPoint,
  type PlanPolygon,
  type PlanSelection,
  type PlanSquare,
} from "@/components/steward/settings-kit/plan-view"
import { useSelectedNestedRecordAtFocus } from "@/components/steward/settings-kit/record-focus"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import {
  exceptionPosKey,
  iconSideLabels,
  mergeCapturedExceptions,
  SpawnExceptions,
} from "@/components/steward/settings-topics/spawn-exceptions"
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
import type { SpawnExceptionBlock } from "@/lib/api"
import { useConfig } from "@/lib/queries-settings"
import { useWorldMap, worldTerrainOf } from "@/lib/queries-world-map"
import { fieldId, holdsGroup, sameJson, settingGroup, valuesOf } from "@/lib/setting-groups"
import { t } from "@/lib/texts"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"

export { iconSideLabels, mergeCapturedExceptions }

type SpawnLayerState = { spawnPoint: boolean; exceptions: boolean; startBorder: boolean }

const DIAMETERS = [
  ["world-nordtal", "start-border-diameter"],
  ["world-nether", "nether-border-diameter"],
  ["world-end", "end-border-diameter"],
] as const

function spawnLayerKey(world: string): string {
  return `steward.map-layers.v1:spawn:${world}`
}

function readSpawnLayers(world: string): SpawnLayerState {
  try {
    const raw = window.sessionStorage.getItem(spawnLayerKey(world))
    if (raw) {
      const parsed: unknown = JSON.parse(raw)
      if (typeof parsed === "object" && parsed !== null) {
        return {
          spawnPoint: "spawnPoint" in parsed && typeof parsed.spawnPoint === "boolean" ? parsed.spawnPoint : true,
          exceptions: "exceptions" in parsed && typeof parsed.exceptions === "boolean" ? parsed.exceptions : true,
          startBorder: "startBorder" in parsed && typeof parsed.startBorder === "boolean" ? parsed.startBorder : false,
        }
      }
    }
  } catch {
    // Ignore storage errors.
  }
  return { spawnPoint: true, exceptions: true, startBorder: false }
}

function writeSpawnLayers(world: string, next: SpawnLayerState): void {
  try {
    window.sessionStorage.setItem(spawnLayerKey(world), JSON.stringify(next))
  } catch {
    // Ignore storage errors.
  }
}

/** Protected spawn areas on a split terrain map, the first-join spawn point, and door/trapdoor exceptions. */
export function SpawnSettings({ title, focus }: TopicViewProps) {
  const spawn = useSettingGroup("smp/spawn")
  const exceptions = useSettingGroup("smp/spawn-exceptions")
  const worlds = useSettingGroup("smp/worlds")
  const [lockedWorld, setLockedWorld] = useState<string | null>(null)
  const [discardPrompt, setDiscardPrompt] = useState<(() => void) | null>(null)

  const beforeDiscard = useCallback(
    (proceed: () => void) => {
      if (lockedWorld === null) return true
      const currentForWorld = spawn.get("protected-areas").filter((entry) => entry.world === lockedWorld)
      const rawSaved = spawn.savedValue("protected-areas")
      const savedForWorld = Array.isArray(rawSaved)
        ? rawSaved.filter(
            (entry) => typeof entry === "object" && entry !== null && "world" in entry && entry.world === lockedWorld,
          )
        : []
      if (sameJson(currentForWorld, savedForWorld)) return true
      setDiscardPrompt(() => proceed)
      return false
    },
    [lockedWorld, spawn],
  )

  return (
    <SettingsWorkspace title={title} groups={[spawn, exceptions]} focus={focus} fill beforeDiscard={beforeDiscard}>
      <CaptureNoticeScope>
        <SpawnWorkspaceBody
          spawn={spawn}
          exceptions={exceptions}
          configuredWorlds={worlds.values}
          lockedWorld={lockedWorld}
          onLockChange={setLockedWorld}
        />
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

function SpawnWorkspaceBody({
  spawn,
  exceptions,
  configuredWorlds,
  lockedWorld,
  onLockChange,
}: {
  spawn: SettingGroupState<"smp/spawn">
  exceptions: SettingGroupState<"smp/spawn-exceptions">
  configuredWorlds: SettingGroupState<"smp/worlds">["values"]
  lockedWorld: string | null
  onLockChange: (world: string | null) => void
}) {
  const worldMap = useWorldMap()
  const borderConfig = useConfig("smp/border")

  const areas = spawn.get("protected-areas")
  const cornerValidationErrors = useMemo(() => {
    const errors: Record<string, string> = {}
    areas.forEach((area, idx) => {
      const path = `protected-areas.${idx}.corners`
      if (area.corners.length < 3) errors[path] = t("steward.settings-kit.corners-minimum")
      else if (polygonSelfIntersects(area.corners)) errors[path] = t("steward.game.area-self-intersects")
    })
    return errors
  }, [areas])
  useAreaCornerValidation(spawn, cornerValidationErrors)
  const rawSavedAreas = spawn.savedValue("protected-areas")
  const spot = spawn.values["nordtal-spawn"]
  const exceptionRows = exceptions.get("entries")
  const worlds = availableWorlds3d(areas, configuredWorlds, spot.world)
  const [chosenWorld, setChosenWorld] = useState<string | null>(null)
  const activeWorld = chosenWorld && worlds.includes(chosenWorld) ? chosenWorld : (worlds[0] ?? "nordtal")
  const worldAreas = areas.map((area, index) => ({ area, index })).filter(({ area }) => area.world === activeWorld)

  const [selectionsByWorld, setSelectionsByWorld] = useState<Record<string, PlanSelection>>(() =>
    worldAreas.length > 0 ? { [activeWorld]: { polygon: String(worldAreas[0].index) } } : {},
  )
  const [layersByWorld, setLayersByWorld] = useState<Record<string, SpawnLayerState>>({})
  const [liveDraft, setLiveDraft] = useState<LiveDraft | null>(null)
  const [exceptionCaptureActive, setExceptionCaptureActive] = useState(false)
  const [capturePreviewBlocks, setCapturePreviewBlocks] = useState<SpawnExceptionBlock[]>([])
  const [selectedException, setSelectedException] = useState<number | null>(null)
  const [importTokens, setImportTokens] = useState<Record<number, number>>({})
  const importSeq = useRef(0)
  const exceptionsSectionRef = useRef<HTMLDivElement>(null)

  const selection = selectionsByWorld[activeWorld] ?? null
  const select = (next: PlanSelection) => setSelectionsByWorld((prev) => ({ ...prev, [activeWorld]: next }))

  useSelectedNestedRecordAtFocus(spawn.id, ["protected-areas", "corners"], ([areaIdx, cornerIdx]) => {
    const target = areas[areaIdx]
    if (target === undefined) return
    setChosenWorld(target.world)
    setSelectionsByWorld((prev) => ({
      ...prev,
      [target.world]:
        cornerIdx !== undefined && cornerIdx < target.corners.length
          ? { polygon: String(areaIdx), corner: cornerIdx }
          : { polygon: String(areaIdx) },
    }))
  })

  const layerState = layersByWorld[activeWorld] ?? readSpawnLayers(activeWorld)
  const setLayer = (patch: Partial<SpawnLayerState>) => {
    const next = { ...layerState, ...patch }
    writeSpawnLayers(activeWorld, next)
    setLayersByWorld((prev) => ({ ...prev, [activeWorld]: next }))
    if (patch.exceptions === false) setSelectedException(null)
  }

  const savedBorderValues = useMemo(() => {
    if (!borderConfig.data) return null
    const parsed = valuesOf(settingGroup("smp/border"), borderConfig.data)
    return holdsGroup("smp/border", parsed) ? parsed : null
  }, [borderConfig.data])

  const locked = spawn.environmentOverridden("protected-areas")
  const baseDisabled = !spawn.writable || locked
  const areasLocked = baseDisabled || lockedWorld === activeWorld || exceptionCaptureActive
  const areaIndex = selection === null ? null : Number(selection.polygon)
  const current = areaIndex !== null && areas[areaIndex]?.world === activeWorld ? areas[areaIndex] : undefined

  const isOverworld = activeWorld === configuredWorlds["world-nordtal"]
  const isLiveForWorld =
    liveDraft !== null &&
    liveDraft.world === activeWorld &&
    (liveDraft.purpose === null || liveDraft.purpose === "smp/spawn/protected-areas")

  const savedPolygons: PlanPolygon[] = worldAreas.map(({ area, index }) => {
    const problems = validateAreaShape(
      { corners: area.corners, bottom: area["min-y"], top: area["max-y"] },
      { heights: true, overworld: isOverworld },
    )
    return {
      id: String(index),
      label: area.name || t("steward.game.area-numbered", { index: index + 1 }),
      corners: area.corners,
      invalid: problems.length > 0,
    }
  })

  const livePolygons: PlanPolygon[] = isLiveForWorld
    ? liveDraft.shapes.map((shape, index) => {
        const problems = validateAreaShape(shape, { heights: true, overworld: isOverworld })
        return {
          id: liveDraft.mode === "edit" ? String(worldAreas[index]?.index ?? `live-${index}`) : `live-${index}`,
          label: shape.name || t("steward.game.area-numbered", { index: index + 1 }),
          corners: shape.corners,
          heights: { bottom: shape.bottom, top: shape.top },
          disabled: true,
          live: true,
          invalid: problems.length > 0,
        }
      })
    : []

  const polygons: PlanPolygon[] = isLiveForWorld
    ? liveDraft.mode === "edit"
      ? livePolygons
      : [...savedPolygons.map((p) => ({ ...p, disabled: true })), ...livePolygons]
    : savedPolygons

  const playerMarker = isLiveForWorld ? livePlayerMarker(liveDraft, activeWorld) : null
  const liveErrors = isLiveForWorld
    ? liveDraft.shapes.flatMap((shape, index) => {
        const name = shape.name || t("steward.game.area-numbered", { index: index + 1 })
        return validateAreaShape(shape, { heights: true, overworld: isOverworld }).map(
          (problem) => `${name}: ${formatAreaProblem(problem)}`,
        )
      })
    : []

  const markers: PlanMarker[] =
    layerState.spawnPoint && spot.world === activeWorld
      ? [{ id: "spawn", label: t("steward.settings-kit.spawn-marker"), at: { x: spot.x, z: spot.z } }]
      : []

  const boundEntry = DIAMETERS.find(([key]) => configuredWorlds[key] === activeWorld)
  const bound = boundEntry?.[1]
  const borderCentre =
    boundEntry?.[0] === "world-nordtal" && savedBorderValues ? savedBorderValues["border-centre"] : { x: 0, z: 0 }
  const squares: PlanSquare[] =
    !borderConfig.isError && layerState.startBorder && savedBorderValues && bound !== undefined
      ? [
          {
            id: `context-${bound}`,
            label: t("steward.settings-kit.plan-layer-start-border"),
            centre: borderCentre,
            diameter: savedBorderValues[bound],
            hint: t("steward.settings-kit.plan-start-border-hint", {
              diameter: savedBorderValues[bound],
              x: borderCentre.x,
              z: borderCentre.z,
            }),
          },
        ]
      : []

  const exceptionMarkers: PlanExceptionMarker[] = (() => {
    if (!layerState.exceptions) return []
    const baseMarkers: PlanExceptionMarker[] = exceptionRows
      .map((entry, index) => ({ entry, index }))
      .filter(({ entry }) => entry.world === activeWorld)
      .map(({ entry, index }) => ({
        id: String(index),
        label: entry.label || `${entry.x}, ${entry.y}, ${entry.z}`,
        x: entry.x,
        y: entry.y,
        z: entry.z,
        kind: entry.kind === "TRAPDOOR" ? "TRAPDOOR" : "DOOR",
        selected: selectedException === index,
      }))
    if (!exceptionCaptureActive || capturePreviewBlocks.length === 0) return baseMarkers
    const existingKeys = new Set(exceptionRows.map((entry) => exceptionPosKey(entry.world, entry.x, entry.y, entry.z)))
    const extras: PlanExceptionMarker[] = capturePreviewBlocks
      .filter(
        (block) =>
          block.world === activeWorld && !existingKeys.has(exceptionPosKey(block.world, block.x, block.y, block.z)),
      )
      .map((block, i) => ({
        id: `preview-${i}`,
        label: `${block.x}, ${block.y}, ${block.z}`,
        x: block.x,
        y: block.y,
        z: block.z,
        kind: block.kind,
        selected: true,
      }))
    return [...baseMarkers, ...extras]
  })()

  const terrain = worldTerrainOf(worldMap.data, activeWorld)

  // Spawn Fit priority: protected areas -> spawn point & exceptions -> 64-block square around spawn -> world bounds.
  const fitPoints: PlanPoint[] = (() => {
    const areaPoints = polygons.flatMap((polygon) => polygon.corners)
    if (areaPoints.length > 0) return areaPoints
    const worldPoints: PlanPoint[] = []
    if (spot.world === activeWorld) worldPoints.push({ x: spot.x, z: spot.z })
    for (const entry of exceptionRows) {
      if (entry.world === activeWorld) worldPoints.push({ x: entry.x, z: entry.z })
    }
    if (worldPoints.length > 1) return worldPoints
    if (spot.world === activeWorld) {
      return [
        { x: spot.x - 32, z: spot.z - 32 },
        { x: spot.x + 32, z: spot.z + 32 },
      ]
    }
    if (terrain?.bounds) {
      return [
        { x: terrain.bounds.minX, z: terrain.bounds.minZ },
        { x: terrain.bounds.maxX, z: terrain.bounds.maxZ },
      ]
    }
    return []
  })()

  const layers: PlanLayerOption[] = [
    {
      id: "spawn-point",
      label: t("steward.settings-kit.plan-layer-spawn-point"),
      checked: layerState.spawnPoint,
      onChange: (checked) => setLayer({ spawnPoint: checked }),
    },
    {
      id: "spawn-exceptions",
      label: t("steward.settings-kit.plan-layer-spawn-exceptions"),
      checked: layerState.exceptions,
      onChange: (checked) => setLayer({ exceptions: checked }),
    },
    {
      id: "start-border",
      label: t("steward.settings-kit.plan-layer-start-border"),
      checked: layerState.startBorder,
      saved: true,
      error: borderConfig.isError,
      onRetry: () => void borderConfig.refetch(),
      onChange: (checked) => setLayer({ startBorder: checked }),
    },
  ]

  const writeCorners = (index: number, corners: PlanPoint[]) => spawn.write(`protected-areas.${index}.corners`, corners)
  const cornersPath = areaIndex !== null ? `protected-areas.${areaIndex}.corners` : ""

  const handleSelectExceptionFromMap = (id: string) => {
    const idx = Number(id)
    if (!Number.isInteger(idx) || idx < 0 || idx >= exceptionRows.length) return
    setSelectedException(idx)
    exceptionsSectionRef.current?.scrollIntoView({ behavior: scrollBehavior(), block: "nearest" })
  }

  return (
    <AreaPlanEditor
      layout="split"
      worlds={worlds}
      activeWorld={activeWorld}
      draftWorld={liveDraft?.world ?? null}
      hasUnsavedChanges={spawn.changes + exceptions.changes > 0}
      onWorldChange={(next) => {
        setChosenWorld(next)
        if (!(next in selectionsByWorld)) {
          const first = areas.findIndex((area) => area.world === next)
          setSelectionsByWorld((prev) => ({ ...prev, [next]: first >= 0 ? { polygon: String(first) } : null }))
        }
      }}
      planLabel={spawn.node("protected-areas").label}
      squares={squares}
      polygons={polygons}
      markers={markers}
      playerMarker={playerMarker}
      exceptionMarkers={exceptionMarkers}
      belowPlan={
        liveErrors.length > 0 ? (
          <ul className="flex shrink-0 flex-col gap-1 border-t border-border px-4 py-2 text-body text-destructive-text">
            {liveErrors.map((error) => (
              <li key={error} role="alert">
                {error}
              </li>
            ))}
          </ul>
        ) : null
      }
      onSelectException={handleSelectExceptionFromMap}
      fitPoints={fitPoints}
      terrain={terrain}
      terrainLoading={worldMap.isLoading}
      terrainError={worldMap.isError}
      onRetryTerrain={() => void worldMap.refetch()}
      layers={layers}
      selection={selection}
      planDisabled={areasLocked}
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
      listsSection={{ title: spawn.node("protected-areas").label }}
      areaGroups={[
        {
          id: "protected-areas",
          anchorId: fieldId(spawn.id, "protected-areas"),
          title: spawn.node("protected-areas").label,
          disabled: areasLocked,
          areas: worldAreas.map(({ area, index }) => ({
            id: String(index),
            label: area.name || t("steward.game.area-numbered", { index: index + 1 }),
            cornerCount: area.corners.length,
          })),
          onAdd: () => {
            spawn.write("protected-areas", [
              ...areas,
              {
                name: "",
                world: activeWorld,
                "min-y": -64,
                "max-y": 320,
                corners: starterCorners({ x: spot.x, z: spot.z }, extentOf([], polygons, markers)),
              },
            ])
            select({ polygon: String(areas.length) })
          },
        },
      ]}
      selectedArea={
        current !== undefined && areaIndex !== null
          ? {
              id: String(areaIndex),
              title: current.name || t("steward.game.area-numbered", { index: areaIndex + 1 }),
              disabled: areasLocked,
              removeLabel: t("steward.form.remove-named", { name: current.name || String(areaIndex + 1) }),
              onRemove: () => {
                spawn.write(
                  "protected-areas",
                  areas.filter((_, i) => i !== areaIndex),
                )
                select(null)
              },
              fields: (
                <>
                  <TextSetting
                    group={spawn}
                    path={`protected-areas.${areaIndex}.name`}
                    disabled={areasLocked}
                    width="full"
                  />
                  <ReferenceSetting
                    group={spawn}
                    path={`protected-areas.${areaIndex}.world`}
                    disabled={areasLocked}
                    width="full"
                  />
                  <div className="grid grid-cols-2 gap-2">
                    <NumberSetting
                      group={spawn}
                      path={`protected-areas.${areaIndex}.min-y`}
                      disabled={areasLocked}
                      width="xs"
                    />
                    <NumberSetting
                      group={spawn}
                      path={`protected-areas.${areaIndex}.max-y`}
                      disabled={areasLocked}
                      width="xs"
                    />
                  </div>
                </>
              ),
              corners: {
                id: fieldId(spawn.id, cornersPath),
                scopeKey: `spawn:${activeWorld}:${areaIndex}`,
                revision: spawn.document?.revision ?? null,
                savedRows: savedCornersAt(rawSavedAreas, areaIndex),
                importToken: importTokens[areaIndex] ?? 0,
                label: spawn.node("protected-areas.corners").label,
                error: spawn.errorAt(cornersPath),
                rows: current.corners,
                disabled: areasLocked,
                cornerId: (idx, axis) => fieldId(spawn.id, `${cornersPath}.${idx}.${axis}`),
                cornerError: (idx, axis) => spawn.errorAt(`${cornersPath}.${idx}.${axis}`),
                onCornerChange: (idx, axis, value) => spawn.write(`${cornersPath}.${idx}.${axis}`, value),
                onCornerProblem: (idx, axis, problem) => spawn.unread(`${cornersPath}.${idx}.${axis}`, problem),
                onChange: (corners) => writeCorners(areaIndex, corners),
                onStart: () =>
                  writeCorners(areaIndex, starterCorners({ x: spot.x, z: spot.z }, extentOf([], polygons, markers))),
              },
            }
          : null
      }
      inGameEditor={
        <AreaEditorPanel
          purpose="smp/spawn/protected-areas"
          world={activeWorld}
          shapesForWorld={(world) => shapesFrom3d(areas, world)}
          slotsForWorld={(world) => areas.flatMap((entry, idx) => (entry.world === world ? [idx] : []))}
          heights
          overworld={isOverworld}
          disabled={baseDisabled || exceptionCaptureActive}
          hasUnsavedChanges={spawn.changes + exceptions.changes > 0}
          liveDraft={liveDraft}
          onDraftChange={setLiveDraft}
          onLockChange={onLockChange}
          onApply={(world, shapes, mode, slots) => {
            const previous = structuredClone(areas)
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
            spawn.write("protected-areas", next)
            const token = ++importSeq.current
            setImportTokens((prev) => {
              const updated = { ...prev }
              for (let i = 0; i < next.length; i++) {
                if (next[i].world === world) updated[i] = token
              }
              return updated
            })
            if (next[firstAffectedIndex] !== undefined) {
              setSelectionsByWorld((prev) => ({
                ...prev,
                [world]: { polygon: String(firstAffectedIndex) },
              }))
            }
            return () => spawn.write("protected-areas", previous)
          }}
        />
      }
      inspectorAfter={
        <>
          <FormSection title={spawn.node("nordtal-spawn").label} columns={1}>
            <LocationSummaryRow
              name={spawn.node("nordtal-spawn").label}
              shape={SPOT_FACING}
              disabled={!spawn.writable}
              {...settingLocation(spawn, "nordtal-spawn", SPOT_FACING)}
            />
          </FormSection>
          <div ref={exceptionsSectionRef}>
            <FormSection title={exceptions.node("entries").label} columns={1}>
              <SpawnExceptions
                exceptions={exceptions}
                protectedAreasDirty={spawn.fieldState("protected-areas").changed}
                protectedAreasReloadFailed={Boolean(spawn.document?.problem)}
                areaDraftOpen={liveDraft !== null}
                selected={selectedException}
                onSelect={setSelectedException}
                onCaptureStateChange={(active, preview) => {
                  setExceptionCaptureActive(active)
                  setCapturePreviewBlocks(preview)
                }}
              />
            </FormSection>
          </div>
        </>
      }
    />
  )
}
