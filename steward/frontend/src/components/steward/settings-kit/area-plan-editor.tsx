import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useEffect, useRef, type ReactNode } from "react"

import { Field } from "@/components/steward/field"
import { FormSection } from "@/components/steward/form-section"
import { ListRow } from "@/components/steward/list-row"
import { Segmented } from "@/components/steward/segmented"
import { NumberBox } from "@/components/steward/settings-kit/fields"
import { ListEditor } from "@/components/steward/settings-kit/list-editor"
import {
  PlanView,
  type PlanCircle,
  type PlanMarker,
  type PlanPoint,
  type PlanPolygon,
  type PlanSelection,
} from "@/components/steward/settings-kit/plan-view"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { ScrollArea } from "@/components/ui/scroll-area"
import { t } from "@/lib/texts"

/** A square around `centre` for a newly created area, sized from the shown plan extent. */
export function starterCorners(centre: PlanPoint, shown: PlanPoint[], minReach = 32): PlanPoint[] {
  const xs = shown.map((point) => point.x)
  const zs = shown.map((point) => point.z)
  const span = shown.length === 0 ? 0 : Math.max(Math.max(...xs) - Math.min(...xs), Math.max(...zs) - Math.min(...zs))
  const reach = Math.max(minReach, Math.round(span / 16))
  const cx = Math.floor(centre.x)
  const cz = Math.floor(centre.z)
  return [
    { x: cx - reach, z: cz - reach },
    { x: cx + reach, z: cz - reach },
    { x: cx + reach, z: cz + reach },
    { x: cx - reach, z: cz + reach },
  ]
}

export type AreaCornersConfig = {
  id: string
  label: string
  explanation?: string
  changed?: boolean
  error?: string
  rows: PlanPoint[]
  disabled: boolean
  xHeader?: string
  zHeader?: string
  cornerId: (index: number, axis: "x" | "z") => string
  cornerError: (index: number, axis: "x" | "z") => string | undefined
  onCornerChange: (index: number, axis: "x" | "z", value: number) => void
  onCornerProblem: (index: number, axis: "x" | "z", problem: string | null) => void
  onChange: (corners: PlanPoint[]) => void
  onStart: () => void
}

export type SelectedAreaConfig = {
  id: string
  title: string
  disabled: boolean
  /** Element id to focus when an area is chosen from the inspector list. */
  focusId?: string
  removeLabel: string
  onRemove: () => void
  fields: ReactNode
  corners: AreaCornersConfig
}

export type AreaGroupConfig = {
  id: string
  title: string
  disabled: boolean
  areas: { id: string; label: string; cornerCount: number }[]
  addLabel?: string
  onAdd: () => void
  /** Wraps the area list rows and add button in a Field with explanation and error state. */
  field?: {
    id: string
    label: string
    explanation?: string
    changed?: boolean
    error?: string
  }
}

export type ListsSectionConfig = {
  title: string
  actions?: ReactNode
  before?: ReactNode
  empty?: ReactNode
}

/**
 * Shared 2D area plan editor for Border, Spawn and Duels: world tabs, interactive SVG plan, area lists,
 * selected-area inspector with standardized corner reorder/duplicate/add/remove, and in-game capture controls.
 */
export function AreaPlanEditor({
  layout = "section",
  worlds,
  activeWorld,
  onWorldChange,
  worldActions,
  planLabel,
  circles = [],
  polygons,
  markers = [],
  selection,
  planDisabled = false,
  onSelect,
  onMoveCorner,
  onInsertCorner,
  onRemoveCorner,
  belowPlan,
  areaGroups,
  selectedArea,
  inspectorBetween,
  inspectorBeforeLists,
  inspectorAfterLists,
  listsSection,
  inGameEditor,
}: {
  layout?: "fill" | "section"
  worlds: string[]
  activeWorld: string
  onWorldChange: (world: string) => void
  worldActions?: ReactNode
  planLabel: string
  circles?: PlanCircle[]
  polygons: PlanPolygon[]
  markers?: PlanMarker[]
  selection: PlanSelection
  planDisabled?: boolean
  onSelect: (selection: PlanSelection) => void
  onMoveCorner: (polygon: string, corner: number, to: PlanPoint) => void
  onInsertCorner: (polygon: string, after: number, at: PlanPoint) => void
  onRemoveCorner: (polygon: string, corner: number) => void
  belowPlan?: ReactNode
  areaGroups: AreaGroupConfig[]
  selectedArea: SelectedAreaConfig | null
  /** Optional section rendered between the selected area inspector and the area list (used by Border). */
  inspectorBetween?: ReactNode
  /** Optional content rendered directly above the area lists (e.g. world enable switch or empty state). */
  inspectorBeforeLists?: ReactNode
  /** Optional content rendered below the area lists and before in-game editor controls. */
  inspectorAfterLists?: ReactNode
  /** Wraps the area lists and in-game editor in a titled FormSection or empty state. */
  listsSection?: ListsSectionConfig
  inGameEditor?: ReactNode
}) {
  const inspector = useRef<HTMLDivElement>(null)
  const focusSelected = useRef(false)
  const selectedId = selection?.polygon ?? null
  const focusTargetId = selectedArea?.focusId

  useEffect(() => {
    if (selectedId === null) return
    const viewport = inspector.current?.querySelector<HTMLElement>('[data-slot="scroll-area-viewport"]')
    if (viewport) viewport.scrollTop = 0
    if (focusSelected.current && focusTargetId) {
      focusSelected.current = false
      document.getElementById(focusTargetId)?.focus()
    }
  }, [selectedId, focusTargetId])

  const pickFromList = (id: string) => {
    if (selectedId === id) {
      const viewport = inspector.current?.querySelector<HTMLElement>('[data-slot="scroll-area-viewport"]')
      if (viewport) viewport.scrollTop = 0
      if (focusTargetId) document.getElementById(focusTargetId)?.focus()
      return
    }
    focusSelected.current = true
    onSelect({ polygon: id })
  }

  const worldBar = (
    <div className="flex shrink-0 flex-wrap items-center gap-2">
      {worlds.length > 0 ? (
        <Segmented
          ariaLabel={t("steward.game.area-world")}
          value={activeWorld}
          options={worlds.map((world) => ({ value: world, label: world }))}
          onChange={onWorldChange}
        />
      ) : null}
      {worldActions}
    </div>
  )

  const plan = (
    <PlanView
      key={activeWorld}
      label={planLabel}
      circles={circles}
      polygons={polygons}
      markers={markers}
      selection={selection}
      disabled={planDisabled}
      onSelect={onSelect}
      onMoveCorner={onMoveCorner}
      onInsertCorner={onInsertCorner}
      onRemoveCorner={onRemoveCorner}
    />
  )

  const selectedBlock = selectedArea ? (
    layout === "fill" ? (
      <FormSection
        title={selectedArea.title}
        columns={1}
        actions={
          <RemoveButton
            label={selectedArea.removeLabel}
            disabled={selectedArea.disabled}
            onClick={selectedArea.onRemove}
          />
        }
      >
        {selectedArea.fields}
        <CornersEditor
          corners={selectedArea.corners}
          selected={selection?.corner}
          onSelect={(corner) => onSelect({ polygon: selectedArea.id, corner })}
        />
      </FormSection>
    ) : (
      <div className="flex flex-col gap-3 border-t border-border pt-3">
        <div className="flex items-center justify-between gap-2">
          <span className="truncate text-label font-medium">{selectedArea.title}</span>
          <RemoveButton
            label={selectedArea.removeLabel}
            disabled={selectedArea.disabled}
            onClick={selectedArea.onRemove}
          />
        </div>
        {selectedArea.fields}
        <CornersEditor
          corners={selectedArea.corners}
          selected={selection?.corner}
          onSelect={(corner) => onSelect({ polygon: selectedArea.id, corner })}
        />
      </div>
    )
  ) : null

  const groupLists = areaGroups.map((group) => {
    const rows = (
      <div className="flex flex-col">
        {group.areas.map((entry) => (
          <ListRow
            key={entry.id}
            selected={selectedId === entry.id}
            trailing={t("steward.settings-kit.border-corners", { count: entry.cornerCount })}
            onClick={() => pickFromList(entry.id)}
          >
            {entry.label}
          </ListRow>
        ))}
        {layout === "fill" ? (
          <Button
            type="button"
            variant="outline"
            size="sm"
            className="mt-2 self-start"
            disabled={group.disabled}
            onClick={group.onAdd}
          >
            <PlusIcon aria-hidden />
            {group.addLabel ?? t("steward.settings.add")}
          </Button>
        ) : null}
      </div>
    )

    if (layout === "fill") {
      return (
        <div key={group.id} className="flex flex-col gap-2">
          {group.field ? (
            <Field
              id={group.field.id}
              label={group.field.label}
              explanation={group.field.explanation}
              changed={group.field.changed}
              error={group.field.error}
            >
              <div id={group.field.id} tabIndex={-1} className="outline-none">
                {rows}
              </div>
            </Field>
          ) : (
            rows
          )}
        </div>
      )
    }

    return (
      <div key={group.id} className="flex flex-col gap-1.5">
        <div className="flex items-center justify-between gap-2">
          <span className="text-label font-medium">{group.title}</span>
          <Button type="button" variant="outline" size="sm" disabled={group.disabled} onClick={group.onAdd}>
            <PlusIcon aria-hidden />
            {group.addLabel ?? t("steward.settings.add")}
          </Button>
        </div>
        {rows}
      </div>
    )
  })

  if (layout === "fill") {
    const listsBlock = (
      <>
        {inspectorBeforeLists}
        {groupLists}
        {inspectorAfterLists}
        {inGameEditor}
      </>
    )
    const sectionContent = listsSection ? (
      listsSection.empty !== undefined ? (
        listsSection.empty
      ) : (
        <FormSection title={listsSection.title} columns={1} actions={listsSection.actions}>
          {listsSection.before}
          {listsBlock}
        </FormSection>
      )
    ) : (
      listsBlock
    )
    return (
      <div className="flex min-h-0 flex-1 flex-col lg:flex-row">
        <div className="flex min-h-96 min-w-0 flex-1 flex-col">
          <div className="border-b border-border px-4 py-2">{worldBar}</div>
          {plan}
          {belowPlan}
        </div>
        <div
          ref={inspector}
          className="flex min-h-0 shrink-0 border-t border-border bg-card lg:w-80 lg:border-t-0 lg:border-l 2xl:w-inspector"
        >
          <ScrollArea className="min-h-0 flex-1">
            <div className="flex flex-col gap-6 p-4">
              {selectedBlock}
              {inspectorBetween}
              {sectionContent}
            </div>
          </ScrollArea>
        </div>
      </div>
    )
  }

  return (
    <div className="flex flex-col gap-3">
      {worldBar}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-[minmax(0,1fr)_20rem]">
        <div className="flex min-h-80 flex-col overflow-clip rounded-md border border-border">
          {plan}
          {belowPlan}
        </div>
        <div ref={inspector} className="flex flex-col gap-4 rounded-md border border-border p-3">
          {inspectorBeforeLists}
          {groupLists}
          {selectedBlock}
          {inspectorAfterLists}
          {inGameEditor ? <div className="border-t border-border pt-3">{inGameEditor}</div> : null}
        </div>
      </div>
    </div>
  )
}

function CornersEditor({
  corners,
  selected,
  onSelect,
}: {
  corners: AreaCornersConfig
  selected: number | undefined
  onSelect: (corner: number) => void
}) {
  const addCorner = () => {
    const list = corners.rows
    if (list.length === 0) {
      corners.onStart()
      return
    }
    const last = list[list.length - 1]
    const first = list[0]
    const next = { x: Math.round((last.x + first.x) / 2), z: Math.round((last.z + first.z) / 2) }
    corners.onChange([...list, next])
    onSelect(list.length)
  }

  const column = (axis: "x" | "z") => ({
    key: axis,
    header: axis === "x" ? (corners.xHeader ?? "X") : (corners.zHeader ?? "Z"),
    track: "minmax(0,1fr)",
    render: (corner: PlanPoint, index: number) => (
      <NumberBox
        id={corners.cornerId(index, axis)}
        aria-label={t("steward.settings-kit.border-corner-axis", { index: index + 1, axis: axis.toUpperCase() })}
        aria-invalid={corners.cornerError(index, axis) !== undefined}
        value={corner[axis]}
        whole
        disabled={corners.disabled}
        onChange={(value) => corners.onCornerChange(index, axis, value)}
        onProblem={(problem) => corners.onCornerProblem(index, axis, problem)}
      />
    ),
  })

  return (
    <Field label={corners.label} explanation={corners.explanation} changed={corners.changed} error={corners.error}>
      <div className="flex flex-col gap-2">
        <ListEditor
          id={corners.id}
          label={corners.label}
          rows={corners.rows}
          rowKey={(_, index) => String(index)}
          rowName={(_, index) => t("steward.game.corner", { index: index + 1 })}
          disabled={corners.disabled}
          empty={t("steward.settings-kit.border-no-corners")}
          emptyAction={
            <Button type="button" variant="outline" size="sm" disabled={corners.disabled} onClick={corners.onStart}>
              <PlusIcon aria-hidden />
              {t("steward.settings-kit.border-add-corners")}
            </Button>
          }
          selected={selected}
          onSelect={onSelect}
          columns={[column("x"), column("z")]}
          onMove={(from, to) =>
            corners.onChange(corners.rows.toSpliced(from, 1).toSpliced(to, 0, corners.rows[from] ?? { x: 0, z: 0 }))
          }
          onDuplicate={(index) =>
            corners.onChange(corners.rows.toSpliced(index + 1, 0, corners.rows[index] ?? { x: 0, z: 0 }))
          }
          onRemove={corners.rows.length > 3 ? (index) => corners.onChange(corners.rows.toSpliced(index, 1)) : undefined}
          compactActions
        />
        {corners.rows.length > 0 ? (
          <Button
            type="button"
            variant="outline"
            size="sm"
            className="self-start"
            disabled={corners.disabled}
            onClick={addCorner}
          >
            <PlusIcon aria-hidden />
            {t("steward.settings.add")}
          </Button>
        ) : null}
      </div>
    </Field>
  )
}

function RemoveButton({ label, disabled, onClick }: { label: string; disabled: boolean; onClick: () => void }) {
  return (
    <Hint tip={label}>
      <Button type="button" variant="ghost" size="icon-sm" aria-label={label} disabled={disabled} onClick={onClick}>
        <TrashIcon aria-hidden />
      </Button>
    </Hint>
  )
}
