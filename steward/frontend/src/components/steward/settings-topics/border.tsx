import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useEffect, useRef, useState } from "react"

import { EmptyState } from "@/components/steward/empty-state"
import { Field } from "@/components/steward/field"
import { FormSection } from "@/components/steward/form-section"
import {
  AreaEditorPanel,
  EDGE_MARGIN,
  edgeDistance,
  type LiveDraft,
} from "@/components/steward/game-groups/border-editor"
import { AddPicker } from "@/components/steward/game-groups/parts"
import { ListRow } from "@/components/steward/list-row"
import { Segmented } from "@/components/steward/segmented"
import { NumberBox, NumberSetting, SwitchSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { ListEditor } from "@/components/steward/settings-kit/list-editor"
import {
  extentOf,
  PlanView,
  type PlanCircle,
  type PlanPoint,
  type PlanPolygon,
  type PlanSelection,
} from "@/components/steward/settings-kit/plan-view"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { ScrollArea } from "@/components/ui/scroll-area"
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
  const inspector = useRef<HTMLDivElement>(null)
  const focusAreaName = useRef(false)
  const at = Math.max(
    worlds.findIndex((world) => world.world === (chosen ?? worlds[0]?.world)),
    0,
  )
  const world = worlds[at]
  const areas = world?.polygons ?? []
  const area = selection === null ? null : Number(selection.polygon)
  const selectedPolygon = selection?.polygon ?? null
  useEffect(() => {
    if (selectedPolygon === null) return
    const viewport = inspector.current?.querySelector<HTMLElement>('[data-slot="scroll-area-viewport"]')
    if (viewport) viewport.scrollTop = 0
    if (focusAreaName.current) {
      focusAreaName.current = false
      document.getElementById(fieldId(walls.id, `worlds.${at}.polygons.${selectedPolygon}.name`))?.focus()
    }
  }, [selectedPolygon, walls.id, at])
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

  return (
    <div className="flex min-h-0 flex-1 flex-col lg:flex-row">
      <div className="flex min-h-96 min-w-0 flex-1 flex-col">
        <div className="flex shrink-0 flex-wrap items-center gap-2 border-b border-border px-4 py-2">
          {worlds.length > 0 ? (
            <Segmented
              ariaLabel={t("steward.game.area-world")}
              value={world?.world ?? ""}
              options={worlds.map((entry) => ({ value: entry.world, label: entry.world }))}
              onChange={(next) => {
                choose(next)
                select(null)
              }}
            />
          ) : null}
          <AddPicker
            id={`${fieldId(walls.id, "worlds")}-add`}
            label={t("steward.settings-kit.border-add-world")}
            reference={unlisted}
            disabled={!walls.writable}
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
        </div>
        <PlanView
          key={world?.world ?? ""}
          label={t("steward.settings-kit.border-plan", { world: world?.world ?? "" })}
          circles={circles}
          polygons={polygons}
          selection={selection}
          disabled={!walls.writable}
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
        />
        {warnings.length > 0 ? (
          <ul className="flex shrink-0 flex-col gap-1 border-t border-border px-4 py-2 text-label text-warning">
            {warnings.map((warning) => (
              <li key={warning}>{warning}</li>
            ))}
          </ul>
        ) : null}
      </div>
      <div
        ref={inspector}
        className="flex min-h-0 shrink-0 border-t border-border bg-card lg:w-80 lg:border-t-0 lg:border-l 2xl:w-inspector"
      >
        <ScrollArea className="min-h-0 flex-1">
          <div className="flex flex-col gap-6 p-4">
            {area !== null && areas[area] !== undefined ? (
              <FormSection
                title={areas[area].name || t("steward.game.area-numbered", { index: area + 1 })}
                columns={1}
                actions={
                  <RemoveAction
                    label={t("steward.form.remove-named", {
                      name: areas[area].name || t("steward.game.area-numbered", { index: area + 1 }),
                    })}
                    disabled={!walls.writable}
                    onClick={() => {
                      writeAreas(areas.filter((_, index) => index !== area))
                      select(null)
                    }}
                  />
                }
              >
                <TextSetting group={walls} path={`worlds.${at}.polygons.${area}.name`} width="full" />
                <Corners
                  walls={walls}
                  path={`worlds.${at}.polygons.${area}.corners`}
                  corners={areas[area].corners}
                  selected={selection?.corner}
                  onSelect={(corner) => select({ polygon: String(area), corner })}
                  onChange={(corners) => writeCorners(area, corners)}
                  onStart={() => writeCorners(area, starterCorners(centre, extentOf(circles, polygons, [])))}
                />
              </FormSection>
            ) : null}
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
            {world === undefined ? (
              <EmptyState title={t("steward.settings-kit.border-no-worlds")} />
            ) : (
              <FormSection
                title={t("steward.settings-kit.border-wall", { world: world.world })}
                columns={1}
                actions={
                  <RemoveAction
                    label={t("steward.form.remove-named", { name: world.world })}
                    disabled={!walls.writable}
                    onClick={() => {
                      walls.write(
                        "worlds",
                        worlds.filter((_, index) => index !== at),
                      )
                      choose(null)
                      select(null)
                    }}
                  />
                }
              >
                <SwitchSetting group={walls} path={`worlds.${at}.enabled`} />
                <Field
                  id={fieldId(walls.id, "worlds")}
                  label={walls.node("worlds.polygons").label}
                  explanation={walls.node("worlds.polygons").explanation}
                  changed={walls.differs(`worlds.${at}.polygons`)}
                  error={walls.errorAt(`worlds.${at}.polygons`) ?? walls.errorAt("worlds")}
                >
                  <div id={fieldId(walls.id, "worlds")} tabIndex={-1} className="flex flex-col outline-none">
                    {areas.map((polygon, index) => (
                      <ListRow
                        key={index}
                        selected={area === index}
                        trailing={t("steward.settings-kit.border-corners", { count: polygon.corners.length })}
                        onClick={() => {
                          const next = String(index)
                          if (selectedPolygon === next) {
                            const viewport = inspector.current?.querySelector<HTMLElement>(
                              '[data-slot="scroll-area-viewport"]',
                            )
                            if (viewport) viewport.scrollTop = 0
                            document.getElementById(fieldId(walls.id, `worlds.${at}.polygons.${next}.name`))?.focus()
                            return
                          }
                          focusAreaName.current = true
                          select({ polygon: next })
                        }}
                      >
                        {polygon.name || t("steward.game.area-numbered", { index: index + 1 })}
                      </ListRow>
                    ))}
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      className="mt-2 self-start"
                      disabled={!walls.writable}
                      onClick={() => {
                        writeAreas([
                          ...areas,
                          { name: "", corners: starterCorners(centre, extentOf(circles, polygons, [])) },
                        ])
                        select({ polygon: String(areas.length) })
                      }}
                    >
                      <PlusIcon aria-hidden />
                      {t("steward.settings-kit.border-add-area")}
                    </Button>
                  </div>
                </Field>
                <AreaEditorPanel
                  worlds={[world.world]}
                  shapesForWorld={() => areas.map((polygon) => ({ ...polygon, bottom: 0, top: 0 }))}
                  heights={false}
                  disabled={!walls.writable}
                  liveDraft={liveDraft}
                  onDraftChange={setLiveDraft}
                  onSave={(_, shapes, done) => {
                    writeAreas(shapes.map((shape) => ({ name: shape.name, corners: shape.corners })))
                    done()
                  }}
                />
              </FormSection>
            )}
          </div>
        </ScrollArea>
      </div>
    </div>
  )
}

/**
 * A square around `centre`, which a new area starts as. It is an eighth as wide as what the plan shows and at least
 * 64 blocks, so its corners are apart enough to take hold of.
 */
function starterCorners(centre: PlanPoint, shown: PlanPoint[]): PlanPoint[] {
  const xs = shown.map((point) => point.x)
  const zs = shown.map((point) => point.z)
  const span = shown.length === 0 ? 0 : Math.max(Math.max(...xs) - Math.min(...xs), Math.max(...zs) - Math.min(...zs))
  const reach = Math.max(32, Math.round(span / 16))
  return [
    { x: centre.x - reach, z: centre.z - reach },
    { x: centre.x + reach, z: centre.z - reach },
    { x: centre.x + reach, z: centre.z + reach },
    { x: centre.x - reach, z: centre.z + reach },
  ]
}

/** The corners of the selected area as rows of X and Z, in the order the wall runs. */
function Corners({
  walls,
  path,
  corners,
  selected,
  onSelect,
  onChange,
  onStart,
}: {
  walls: Walls
  path: string
  corners: PlanPoint[]
  selected: number | undefined
  onSelect: (corner: number) => void
  onChange: (corners: PlanPoint[]) => void
  /** Gives an area without corners a square to shape. */
  onStart: () => void
}) {
  const node = walls.node("worlds.polygons.corners")
  const column = (axis: "x" | "z") => ({
    key: axis,
    header: walls.node(`worlds.polygons.corners.${axis}`).label,
    track: "minmax(0,1fr)",
    render: (corner: PlanPoint, index: number) => (
      <NumberBox
        id={fieldId(walls.id, `${path}.${index}.${axis}`)}
        aria-label={t("steward.settings-kit.border-corner-axis", { index: index + 1, axis: axis.toUpperCase() })}
        aria-invalid={walls.errorAt(`${path}.${index}.${axis}`) !== undefined}
        value={corner[axis]}
        whole
        disabled={!walls.writable}
        onChange={(value) => walls.write(`${path}.${index}.${axis}`, value)}
        onProblem={(problem) => walls.unread(`${path}.${index}.${axis}`, problem)}
      />
    ),
  })
  return (
    <Field label={node.label} explanation={node.explanation} changed={walls.differs(path)} error={walls.errorAt(path)}>
      <ListEditor
        id={fieldId(walls.id, path)}
        label={node.label}
        rows={corners}
        rowKey={(_, index) => String(index)}
        rowName={(_, index) => t("steward.game.corner", { index: index + 1 })}
        disabled={!walls.writable}
        empty={t("steward.settings-kit.border-no-corners")}
        emptyAction={
          <Button type="button" variant="outline" size="sm" disabled={!walls.writable} onClick={onStart}>
            <PlusIcon aria-hidden />
            {t("steward.settings-kit.border-add-corners")}
          </Button>
        }
        selected={selected}
        onSelect={onSelect}
        columns={[column("x"), column("z")]}
        onMove={(from, to) => onChange(corners.toSpliced(from, 1).toSpliced(to, 0, corners[from] ?? { x: 0, z: 0 }))}
        onDuplicate={(index) => onChange(corners.toSpliced(index + 1, 0, corners[index] ?? { x: 0, z: 0 }))}
        onRemove={corners.length > 3 ? (index) => onChange(corners.toSpliced(index, 1)) : undefined}
        compactActions
      />
    </Field>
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
