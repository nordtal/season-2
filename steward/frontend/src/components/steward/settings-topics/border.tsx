import { TrashIcon } from "@/components/ui/icons"
import { useState } from "react"

import { EmptyState } from "@/components/steward/empty-state"
import { FormSection } from "@/components/steward/form-section"
import {
  AreaEditorPanel,
  EDGE_MARGIN,
  edgeDistance,
  type LiveDraft,
} from "@/components/steward/game-groups/border-editor"
import { AddPicker } from "@/components/steward/game-groups/parts"
import { useSelectedRecordAtFocus } from "@/components/steward/settings-kit/record-focus"
import { AreaPlanEditor, starterCorners } from "@/components/steward/settings-kit/area-plan-editor"
import { NumberSetting, SwitchSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import {
  extentOf,
  type PlanCircle,
  type PlanPoint,
  type PlanPolygon,
  type PlanSelection,
} from "@/components/steward/settings-kit/plan-view"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import type { ConfigReference } from "@/lib/api"
import { fieldId } from "@/lib/setting-groups"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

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

/**
 * The vanilla border and the wall of the custom border in one drawing per world: the border as a circle around its
 * centre, each area as a polygon whose corners move on the plan, and the numbers of the selection beside it.
 */
export function BorderSettings({ title, focus }: TopicViewProps) {
  const border = useSettingGroup("smp/border")
  const walls = useSettingGroup("smp/custom-border")
  const names = useSettingGroup("smp/worlds")
  return (
    <SettingsWorkspace title={title} groups={[border, walls]} focus={focus} fill>
      <Border border={border} walls={walls} names={names.values} />
    </SettingsWorkspace>
  )
}

function Border({
  border,
  walls,
  names,
}: {
  border: SettingGroupState<"smp/border">
  walls: Walls
  names: SettingGroupState<"smp/worlds">["values"]
}) {
  const worlds = walls.get("worlds")
  const [chosen, choose] = useState<string | null>(null)
  const [selection, select] = useState<PlanSelection>(null)
  const [liveDraft, setLiveDraft] = useState<LiveDraft | null>(null)
  const at = Math.max(
    worlds.findIndex((world) => world.world === (chosen ?? worlds[0]?.world)),
    0,
  )
  const world = worlds[at]
  useSelectedRecordAtFocus(walls.id, "worlds", (index) => {
    const named = worlds[index]?.world
    if (named === undefined) return
    if (named !== world?.world) select(null)
    choose(named)
  })
  const areas = world?.polygons ?? []
  const area = selection === null ? null : Number(selection.polygon)
  const centre = border.values["border-centre"]

  const bound = DIAMETERS.find(([name]) => names[name] === world?.world)?.[1]
  const circles: PlanCircle[] =
    bound === undefined ? [] : [{ id: bound, label: border.node(bound).label, centre, diameter: border.get(bound) }]
  const polygons: PlanPolygon[] = areas.map((polygon, index) => ({
    id: String(index),
    label: polygon.name || t("steward.game.area-numbered", { index: index + 1 }),
    corners: polygon.corners,
  }))

  const writeAreas = (next: Area[]) => walls.write(`worlds.${at}.polygons`, next)
  const writeCorners = (polygon: number, corners: PlanPoint[]) =>
    walls.write(`worlds.${at}.polygons.${polygon}.corners`, corners)
  const cornersOf = (polygon: string) => areas[Number(polygon)]?.corners ?? []
  const inGame = liveDraft !== null && liveDraft.world === world?.world ? liveDraft.shapes : areas
  const warnings =
    world?.world === names["world-nordtal"]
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
  const selectedEntry = area !== null ? areas[area] : undefined
  const selectedTitle =
    selectedEntry && area !== null ? selectedEntry.name || t("steward.game.area-numbered", { index: area + 1 }) : ""
  const cornersPath = area !== null ? `worlds.${at}.polygons.${area}.corners` : ""

  return (
    <AreaPlanEditor
      layout="fill"
      worlds={worlds.map((entry) => entry.world)}
      activeWorld={world?.world ?? ""}
      onWorldChange={(next) => {
        choose(next)
        select(null)
      }}
      worldActions={
        <AddPicker
          id={`${fieldId(walls.id, "worlds")}-add`}
          label={t("steward.settings-kit.border-add-world")}
          reference={unlisted}
          disabled={wallsDisabled}
          onPick={(name) => {
            if (worlds.some((entry) => entry.world === name)) {
              choose(name)
              select(null)
              return
            }
            walls.write("worlds", [...worlds, { ...walls.node("worlds").defaults, world: name, polygons: [] }])
            choose(name)
            select(null)
          }}
        />
      }
      planLabel={t("steward.settings-kit.border-plan", { world: world?.world ?? "" })}
      circles={circles}
      polygons={polygons}
      selection={selection}
      planDisabled={wallsDisabled}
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
        warnings.length > 0 ? (
          <ul className="flex shrink-0 flex-col gap-1 border-t border-border px-4 py-2 text-label text-warning">
            {warnings.map((warning) => (
              <li key={warning}>{warning}</li>
            ))}
          </ul>
        ) : null
      }
      selectedArea={
        selectedEntry !== undefined && area !== null
          ? {
              id: String(area),
              title: selectedTitle,
              disabled: wallsDisabled,
              focusId: fieldId(walls.id, `worlds.${at}.polygons.${area}.name`),
              removeLabel: t("steward.form.remove-named", { name: selectedTitle }),
              onRemove: () => {
                writeAreas(areas.filter((_, index) => index !== area))
                select(null)
              },
              fields: <TextSetting group={walls} path={`worlds.${at}.polygons.${area}.name`} width="full" />,
              corners: {
                id: fieldId(walls.id, cornersPath),
                label: walls.node("worlds.polygons.corners").label,
                explanation: walls.node("worlds.polygons.corners").explanation || undefined,
                changed: walls.differs(cornersPath),
                error: walls.errorAt(cornersPath),
                rows: selectedEntry.corners,
                disabled: wallsDisabled,
                xHeader: walls.node("worlds.polygons.corners.x").label,
                zHeader: walls.node("worlds.polygons.corners.z").label,
                cornerId: (index, axis) => fieldId(walls.id, `${cornersPath}.${index}.${axis}`),
                cornerError: (index, axis) => walls.errorAt(`${cornersPath}.${index}.${axis}`),
                onCornerChange: (index, axis, value) => walls.write(`${cornersPath}.${index}.${axis}`, value),
                onCornerProblem: (index, axis, problem) => walls.unread(`${cornersPath}.${index}.${axis}`, problem),
                onChange: (corners) => writeCorners(area, corners),
                onStart: () => writeCorners(area, starterCorners(centre, extentOf(circles, polygons, []))),
              },
            }
          : null
      }
      inspectorBetween={
        <FormSection title={t("steward.settings-kit.border-vanilla")} columns={2}>
          <NumberSetting group={border} path="border-centre.x" width="full" />
          <NumberSetting group={border} path="border-centre.z" width="full" />
          <NumberSetting
            group={border}
            path="start-border-diameter"
            width="full"
            className="sm:col-span-2"
            unit={t("steward.settings-kit.unit-blocks")}
          />
          <NumberSetting
            group={border}
            path="nether-border-diameter"
            width="full"
            className="sm:col-span-2"
            unit={t("steward.settings-kit.unit-blocks")}
          />
          <NumberSetting
            group={border}
            path="end-border-diameter"
            width="full"
            className="sm:col-span-2"
            unit={t("steward.settings-kit.unit-blocks")}
          />
          <NumberSetting
            group={border}
            path="border-expansion-blocks-per-second"
            width="full"
            className="sm:col-span-2"
            unit={t("steward.settings-kit.unit-blocks-per-second")}
          />
        </FormSection>
      }
      listsSection={
        world === undefined
          ? { title: "", empty: <EmptyState title={t("steward.settings-kit.border-no-worlds")} /> }
          : {
              title: t("steward.settings-kit.border-wall", { world: world.world }),
              actions: (
                <RemoveAction
                  label={t("steward.form.remove-named", { name: world.world })}
                  disabled={wallsDisabled}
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
                disabled: wallsDisabled,
                areas: areas.map((polygon, index) => ({
                  id: String(index),
                  label: polygon.name || t("steward.game.area-numbered", { index: index + 1 }),
                  cornerCount: polygon.corners.length,
                })),
                addLabel: t("steward.settings-kit.border-add-area"),
                onAdd: () => {
                  writeAreas([...areas, { name: "", corners: starterCorners(centre, extentOf(circles, polygons, [])) }])
                  select({ polygon: String(areas.length) })
                },
                field: {
                  id: fieldId(walls.id, "worlds"),
                  label: walls.node("worlds.polygons").label,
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
            worlds={[world.world]}
            shapesForWorld={() => areas.map((polygon) => ({ ...polygon, bottom: 0, top: 0 }))}
            heights={false}
            disabled={wallsDisabled}
            liveDraft={liveDraft}
            onDraftChange={setLiveDraft}
            onSave={(_, shapes, done) => {
              writeAreas(shapes.map((shape) => ({ name: shape.name, corners: shape.corners })))
              done()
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
      <Button type="button" variant="ghost" size="icon-sm" aria-label={label} disabled={disabled} onClick={onClick}>
        <TrashIcon aria-hidden />
      </Button>
    </Hint>
  )
}
