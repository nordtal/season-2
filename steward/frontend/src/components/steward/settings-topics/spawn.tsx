import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useQueryClient } from "@tanstack/react-query"
import { useEffect, useEffectEvent, useRef, useState } from "react"
import { toast } from "sonner"

import { Field } from "@/components/steward/field"
import { FormSection } from "@/components/steward/form-section"
import { AreaEditorPanel, type LiveDraft } from "@/components/steward/game-groups/border-editor"
import {
  CaptureBlockedNote,
  CaptureSessionControls,
  CaptureStartButton,
  captureBlockedBy,
  useCaptureReadiness,
} from "@/components/steward/game-groups/in-game-capture"
import { availableWorlds3d, shapesFrom3d, withShapes3d } from "@/components/steward/game-groups/model"
import { TakePosition } from "@/components/steward/game-groups/take-position"
import { ListRow } from "@/components/steward/list-row"
import { Segmented } from "@/components/steward/segmented"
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
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { api, errorMessage, type CommandAsked, type CommandRun, type SpawnExceptionBlock } from "@/lib/api"
import { askUntilDone, finalRun, RunNotDone } from "@/lib/queries-commands"
import { keys } from "@/lib/query-keys"
import { fieldId } from "@/lib/setting-groups"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

type ExceptionRow = SettingGroupState<"smp/spawn-exceptions">["values"]["entries"][number]

function posKey(world: string, x: number, y: number, z: number): string {
  return `${world}:${x},${y},${z}`
}

function isSpawnExceptionBlock(value: unknown): value is SpawnExceptionBlock {
  return (
    typeof value === "object" &&
    value !== null &&
    "world" in value &&
    typeof value.world === "string" &&
    "x" in value &&
    typeof value.x === "number" &&
    "y" in value &&
    typeof value.y === "number" &&
    "z" in value &&
    typeof value.z === "number" &&
    "kind" in value &&
    (value.kind === "DOOR" || value.kind === "TRAPDOOR") &&
    "facing" in value &&
    (value.facing === "NORTH" || value.facing === "SOUTH" || value.facing === "EAST" || value.facing === "WEST") &&
    "defaultOpen" in value &&
    typeof value.defaultOpen === "boolean"
  )
}

function blocksOf(run: CommandRun): SpawnExceptionBlock[] | undefined {
  const entries = run.answer?.entries
  if (!Array.isArray(entries) || !entries.every(isSpawnExceptionBlock)) return undefined
  return entries
}

function toFacing(value: string): SpawnExceptionBlock["facing"] {
  if (value === "SOUTH" || value === "EAST" || value === "WEST") return value
  return "NORTH"
}

function blocksFromRows(rows: readonly ExceptionRow[]): SpawnExceptionBlock[] {
  return rows.map((entry) => ({
    world: entry.world,
    x: entry.x,
    y: entry.y,
    z: entry.z,
    kind: entry.kind === "TRAPDOOR" ? "TRAPDOOR" : "DOOR",
    facing: toFacing(entry.facing),
    defaultOpen: entry["default-state"] === "OPEN",
  }))
}

/** Merges captured blocks with existing rows, keeping labels, reset settings and icon side. */
export function mergeCapturedExceptions(
  existing: readonly ExceptionRow[],
  captured: readonly SpawnExceptionBlock[],
): ExceptionRow[] {
  const byPos = new Map(existing.map((entry) => [posKey(entry.world, entry.x, entry.y, entry.z), entry]))
  return captured.map((block): ExceptionRow => {
    const prior = byPos.get(posKey(block.world, block.x, block.y, block.z))
    if (prior !== undefined) {
      return {
        ...prior,
        kind: block.kind,
        facing: block.facing,
      }
    }
    return {
      world: block.world,
      x: block.x,
      y: block.y,
      z: block.z,
      label: "",
      kind: block.kind,
      facing: block.facing,
      "default-state": block.defaultOpen ? "OPEN" : "CLOSED",
      "reset-mode": "STAY",
      "reset-minutes": 0,
      "reset-seconds": 0,
      "icon-side": "BOTH",
    }
  })
}

/** Returns the human-readable labels for FRONT and BACK icon sides in the block's default state. */
export function iconSideLabels(kind: string, facing: string, defaultState: string): { front: string; back: string } {
  const defaultOpen = defaultState === "OPEN"
  const northSouthFacing = facing === "NORTH" || facing === "SOUTH"
  if (kind === "TRAPDOOR") {
    if (!defaultOpen) {
      return { front: t("steward.game.side-top"), back: t("steward.game.side-bottom") }
    }
    return northSouthFacing
      ? { front: t("steward.game.side-north"), back: t("steward.game.side-south") }
      : { front: t("steward.game.side-east"), back: t("steward.game.side-west") }
  }
  const northSouthDefault = defaultOpen !== northSouthFacing
  return northSouthDefault
    ? { front: t("steward.game.side-north"), back: t("steward.game.side-south") }
    : { front: t("steward.game.side-east"), back: t("steward.game.side-west") }
}

async function ask(client: ReturnType<typeof useQueryClient>, path: string, body: unknown): Promise<CommandRun> {
  const asked = await api<CommandAsked>(path, { method: "POST", body })
  return finalRun(client, asked.id)
}

/** Protected spawn areas on a 2D coordinate plan, the first-join spawn point, and door/trapdoor exceptions. */
export function SpawnSettings({ title, focus }: TopicViewProps) {
  const spawn = useSettingGroup("smp/spawn")
  const exceptions = useSettingGroup("smp/spawn-exceptions")
  const worlds = useSettingGroup("smp/worlds")
  return (
    <SettingsWorkspace title={title} groups={[spawn, exceptions]} focus={focus}>
      <SpawnPlan spawn={spawn} configuredWorlds={worlds.values} />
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

function SpawnPlan({
  spawn,
  configuredWorlds,
}: {
  spawn: SettingGroupState<"smp/spawn">
  configuredWorlds: SettingGroupState<"smp/worlds">["values"]
}) {
  const areas = spawn.get("protected-areas")
  const spot = spawn.values["nordtal-spawn"]
  const worlds = availableWorlds3d(areas, configuredWorlds, spot.world)
  const [chosenWorld, setChosenWorld] = useState<string | null>(null)
  const activeWorld = chosenWorld && worlds.includes(chosenWorld) ? chosenWorld : (worlds[0] ?? "nordtal")
  const worldAreas = areas.map((area, index) => ({ area, index })).filter(({ area }) => area.world === activeWorld)

  const [selection, select] = useState<PlanSelection>(
    worldAreas.length > 0 ? { polygon: String(worldAreas[0].index) } : null,
  )
  const [liveDraft, setLiveDraft] = useState<LiveDraft | null>(null)
  const locked = spawn.environmentOverridden("protected-areas")
  const disabled = !spawn.writable || locked
  const areaIndex = selection === null ? null : Number(selection.polygon)
  const current = areaIndex !== null && areas[areaIndex]?.world === activeWorld ? areas[areaIndex] : undefined

  const polygons: PlanPolygon[] = worldAreas.map(({ area, index }) => ({
    id: String(index),
    label: area.name || t("steward.game.area-numbered", { index: index + 1 }),
    corners: area.corners,
  }))
  const markers: PlanMarker[] =
    spot.world === activeWorld
      ? [{ id: "spawn", label: t("steward.settings-kit.spawn-marker"), at: { x: spot.x, z: spot.z } }]
      : []
  const writeCorners = (index: number, corners: PlanPoint[]) => spawn.write(`protected-areas.${index}.corners`, corners)

  return (
    <FormSection title={spawn.node("protected-areas").label} columns={1}>
      <div className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <Segmented
            ariaLabel={t("steward.game.area-world")}
            value={activeWorld}
            options={worlds.map((world) => ({ value: world, label: world }))}
            onChange={(next) => {
              setChosenWorld(next)
              const first = areas.findIndex((area) => area.world === next)
              select(first >= 0 ? { polygon: String(first) } : null)
            }}
          />
        </div>
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-[minmax(0,1fr)_20rem]">
          <div className="flex min-h-80 flex-col overflow-clip rounded-md border border-border">
            <PlanView
              key={activeWorld}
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
                      world: activeWorld,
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
              {worldAreas.map(({ area, index }) => (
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
                          onChange={(value) =>
                            spawn.write(`protected-areas.${areaIndex}.corners.${idx}.${axis}`, value)
                          }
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
            <div className="border-t border-border pt-3">
              <AreaEditorPanel
                worlds={[activeWorld]}
                shapesForWorld={(world) => shapesFrom3d(areas, world)}
                heights
                disabled={disabled}
                liveDraft={liveDraft}
                onDraftChange={setLiveDraft}
                onSave={(world, shapes, done) => {
                  spawn.write("protected-areas", withShapes3d(areas, world, shapes))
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

function SpawnExceptions({ exceptions }: { exceptions: SettingGroupState<"smp/spawn-exceptions"> }) {
  const client = useQueryClient()
  const rows = exceptions.get("entries")
  const [chosen, choose] = useState<number | null>(null)
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const locked = exceptions.environmentOverridden("entries")
  const disabled = !exceptions.writable || locked
  const current = selected === null ? undefined : rows[selected]
  const at = (key: string): `${string}.${number}.${string}` => `entries.${selected ?? 0}.${key}`

  const readiness = useCaptureReadiness()
  const [capturing, setCapturing] = useState(false)
  const [pending, setPending] = useState<"start" | "save" | "discard" | null>(null)
  const probed = useRef(false)

  const syncDraft = useEffectEvent(async () => {
    try {
      const done = await ask(client, "/api/smp/spawn-exceptions-draft", { step: "READ" })
      if (done.status === "DONE") {
        const blocks = blocksOf(done)
        if (blocks !== undefined) {
          setCapturing(true)
          exceptions.write("entries", mergeCapturedExceptions(rows, blocks))
        }
      } else if (done.status === "REFUSED" && done.reason === "NO_SPAWN_EXCEPTION_DRAFT") {
        setCapturing(false)
      }
    } catch {
      // Silent background probe: leave current state untouched on transient errors.
    }
  })

  useEffect(() => {
    if (disabled || readiness.data?.taker !== "READY" || probed.current) return
    probed.current = true
    void syncDraft()
  }, [disabled, readiness.data?.taker])

  useEffect(() => {
    if (!capturing || disabled) return undefined
    const onFocus = () => void syncDraft()
    window.addEventListener("focus", onFocus)
    return () => window.removeEventListener("focus", onFocus)
  }, [capturing, disabled])

  const runCapture = async (
    action: "start" | "save" | "discard",
    path: string,
    body: unknown,
  ): Promise<CommandRun | undefined> => {
    setPending(action)
    try {
      return await askUntilDone(client, path, body)
    } catch (error) {
      if (error instanceof RunNotDone) {
        if (error.run.status === "REFUSED" && error.run.reason === "NO_SPAWN_EXCEPTION_DRAFT") setCapturing(false)
        void client.invalidateQueries({ queryKey: keys.captureReadiness })
        const description =
          action === "start" && error.run.status === "EXPIRED"
            ? t("steward.game.spawn-exceptions-capture-timeout")
            : error.message
        toast.error(t("steward.game.spawn-exceptions-capture-failed"), { description })
      } else {
        toast.error(t("steward.game.spawn-exceptions-capture-failed"), { description: errorMessage(error) })
      }
    } finally {
      setPending(null)
    }
    return undefined
  }

  const startCapture = async () => {
    if (await runCapture("start", "/api/smp/spawn-exceptions-editor", { entries: blocksFromRows(rows) })) {
      setCapturing(true)
    }
  }

  const doneCapture = async () => {
    const read = await runCapture("save", "/api/smp/spawn-exceptions-draft", { step: "READ" })
    const blocks = read ? blocksOf(read) : undefined
    if (blocks === undefined) return
    exceptions.write("entries", mergeCapturedExceptions(rows, blocks))
    if (await runCapture("save", "/api/smp/spawn-exceptions-draft", { step: "CLOSE" })) {
      setCapturing(false)
    }
  }

  const cancelCapture = async () => {
    if (await runCapture("discard", "/api/smp/spawn-exceptions-draft", { step: "CLOSE" })) {
      setCapturing(false)
    }
  }

  const blocked = captureBlockedBy(readiness.data)
  const captureOff = disabled || pending !== null || blocked !== null

  const add = () => {
    exceptions.write("entries", [...rows, exceptions.node("entries").defaults ?? {}])
    choose(rows.length)
  }

  const sides = current ? iconSideLabels(current.kind, current.facing, current["default-state"]) : null
  const iconSidePath = at("icon-side")
  const iconSideNode = exceptions.node("entries.icon-side")

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-col gap-2">
        <div className="grid grid-cols-1 items-start">
          <div className={`col-start-1 row-start-1 ${capturing ? "invisible" : ""}`} aria-hidden={capturing}>
            <CaptureStartButton
              label={
                pending === "start" ? t("steward.game.starting-capture") : t("steward.game.select-spawn-exceptions")
              }
              disabled={captureOff}
              busy={pending === "start"}
              onStart={() => void startCapture()}
            />
          </div>
          <div className={`col-start-1 row-start-1 ${capturing ? "" : "invisible"}`} aria-hidden={!capturing}>
            <CaptureSessionControls
              notice={t("steward.game.selecting-spawn-exceptions")}
              disabled={captureOff}
              busyAction={pending === "save" ? "done" : pending === "discard" ? "cancel" : null}
              cancelLabel={t("steward.game.discard-areas")}
              doneLabel={t("steward.game.save-areas")}
              onCancel={() => void cancelCapture()}
              onDone={() => void doneCapture()}
            />
          </div>
        </div>
        <CaptureBlockedNote blocked={blocked} disabled={disabled} />
      </div>

      <ListInspector
        id={fieldId(exceptions.id, "entries")}
        label={exceptions.node("entries").label}
        rows={rows}
        rowKey={(_, index) => String(index)}
        renderLabel={(entry) => (
          <span className="flex min-w-0 items-center gap-2">
            <Badge variant="secondary" className="shrink-0">
              {entry.kind === "TRAPDOOR" ? t("steward.game.trapdoor") : t("steward.game.door")}
            </Badge>
            <span className="truncate">{entry.label || `${entry.x}, ${entry.y}, ${entry.z}`}</span>
          </span>
        )}
        renderDetail={(entry) => (
          <span className="tnum">
            {entry.world} {entry.x} {entry.y} {entry.z}
          </span>
        )}
        selected={selected}
        onSelect={choose}
        empty={t("steward.game.no-spawn-exceptions")}
        actions={
          <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={add}>
            <PlusIcon aria-hidden />
            {t("steward.settings.add")}
          </Button>
        }
        inspectorTitle={selected === null ? "" : current?.label || t("steward.settings-kit.spawn-exception-fallback")}
        inspectorActions={
          selected === null ? null : (
            <Hint tip={t("steward.form.remove-named", { name: current?.label || String(selected + 1) })}>
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                disabled={disabled}
                aria-label={t("steward.form.remove-named", { name: current?.label || String(selected + 1) })}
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
          <TextSetting
            group={exceptions}
            path={at("label")}
            placeholder={t("steward.game.label-placeholder")}
            width="full"
            className="col-span-2"
          />
          <ReferenceSetting group={exceptions} path={at("world")} width="full" className="col-span-2" />
          <NumberSetting group={exceptions} path={at("x")} width="full" />
          <NumberSetting group={exceptions} path={at("y")} width="full" />
          <NumberSetting group={exceptions} path={at("z")} width="full" />
          <SelectSetting group={exceptions} path={at("kind")} width="full" />
          <SelectSetting group={exceptions} path={at("facing")} width="full" />
          <SelectSetting group={exceptions} path={at("default-state")} width="full" />
          <SelectSetting group={exceptions} path={at("reset-mode")} width="full" />
          {current?.["reset-mode"] === "AUTO_RESET" ? (
            <>
              <NumberSetting group={exceptions} path={at("reset-minutes")} width="full" />
              <NumberSetting group={exceptions} path={at("reset-seconds")} width="full" />
            </>
          ) : null}
          {current && sides ? (
            <Field
              id={fieldId(exceptions.id, iconSidePath)}
              label={iconSideNode.label}
              explanation={iconSideNode.explanation || undefined}
              changed={exceptions.differs(iconSidePath)}
              error={exceptions.errorAt(iconSidePath)}
            >
              <Select
                value={current["icon-side"] || "BOTH"}
                disabled={disabled}
                onValueChange={(value) => exceptions.write(iconSidePath, value)}
              >
                <SelectTrigger id={fieldId(exceptions.id, iconSidePath)} className="w-full">
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value="BOTH">{t("steward.game.side-both")}</SelectItem>
                  <SelectItem value="FRONT">{sides.front}</SelectItem>
                  <SelectItem value="BACK">{sides.back}</SelectItem>
                  <SelectItem value="NONE">{t("steward.game.side-none")}</SelectItem>
                </SelectContent>
              </Select>
            </Field>
          ) : null}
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
    </div>
  )
}
