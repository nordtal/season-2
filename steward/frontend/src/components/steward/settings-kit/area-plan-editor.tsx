import { LayoutIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useEffect, useRef, useState, type ReactNode } from "react"

import { DraftDot } from "@/components/steward/draft-dot"
import { Field } from "@/components/steward/field"
import { FormSection } from "@/components/steward/form-section"
import { ListRow } from "@/components/steward/list-row"
import { Segmented } from "@/components/steward/segmented"
import {
  CornersEditor,
  useAreaCornerValidation,
  useMinimumCornersValidation,
  type AreaCornersConfig,
  type CornerKeyActions,
} from "@/components/steward/settings-kit/corners-editor"
import {
  PlanView,
  TerrainStatusBar,
  type PlanCircle,
  type PlanExceptionMarker,
  type PlanMarker,
  type PlanPoint,
  type PlanPolygon,
  type PlanSelection,
  type PlanSquare,
  type PlanViewProps,
} from "@/components/steward/settings-kit/plan-view"
import { Hint } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { WorldIcon } from "@/components/steward/world-icon"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import { ScrollArea } from "@/components/ui/scroll-area"
import { Switch } from "@/components/ui/switch"
import type { WorldTerrain } from "@/lib/api"
import { t } from "@/lib/texts"

export { useAreaCornerValidation, useMinimumCornersValidation, type AreaCornersConfig }

/** A toggleable read-only or reference layer shown in the map's Layers popover. */
export type PlanLayerOption = {
  id: string
  label: string
  checked: boolean
  onChange: (checked: boolean) => void
  /** Marks layers backed by saved values of another settings group. */
  saved?: boolean
  /** Marks a context layer whose backing query failed. */
  error?: boolean
  onRetry?: () => void
}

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
  /** Optional DOM id on the list container when `field` is omitted, so search jumps can focus and highlight it. */
  anchorId?: string
  title: string
  disabled: boolean
  areas: { id: string; label: string; cornerCount: number }[]
  addLabel?: string
  onAdd: () => void
  /** Optional in-game editor controls rendered directly under this area group (used by Duels). */
  footer?: ReactNode
  /** Wraps the area list rows and add button in a Field with explanation and error state. */
  field?: {
    id: string
    label: string
    help?: string
    explanation?: string
    changed?: boolean
    error?: string
  }
}

export type ListsSectionConfig = {
  title: ReactNode
  actions?: ReactNode
  before?: ReactNode
  empty?: ReactNode
}

/**
 * Shared 2D area plan editor for Border, Spawn and Duels: container-queried split layout (left ScrollArea form and
 * right terrain map) or stacked layout, WorldIcon world tabs, Layers popover, interactive terrain map, area lists,
 * selected-area inspector with per-axis corner undo, and in-game capture controls.
 */
export function AreaPlanEditor({
  layout = "section",
  worlds,
  activeWorld,
  draftWorld = null,
  hasUnsavedChanges = false,
  onWorldChange,
  worldActions,
  planLabel,
  circles = [],
  squares = [],
  polygons,
  markers = [],
  playerMarker = null,
  contextPolygons = [],
  contextMarkers = [],
  exceptionMarkers = [],
  onSelectException,
  fitPoints,
  terrain = null,
  terrainLoading = false,
  terrainError = false,
  onRetryTerrain,
  createBackdrop,
  layers = [],
  selection,
  planDisabled = false,
  onSelect,
  onMoveCorner,
  onInsertCorner,
  onRemoveCorner,
  belowPlan,
  areaGroups,
  selectedArea,
  inspectorBefore,
  inspectorBetween,
  inspectorBeforeLists,
  inspectorAfterLists,
  inspectorAfter,
  listsSection,
  inGameEditor,
}: {
  layout?: "split" | "fill" | "section"
  worlds: string[]
  activeWorld: string
  /** World currently held by an open in-game draft; marks its switcher option with DraftDot. */
  draftWorld?: string | null
  /** Marks the expanded map top strip with DraftDot while the page draft holds unsaved changes. */
  hasUnsavedChanges?: boolean
  onWorldChange: (world: string) => void
  worldActions?: ReactNode
  planLabel: string
  circles?: PlanCircle[]
  squares?: PlanSquare[]
  polygons: PlanPolygon[]
  markers?: PlanMarker[]
  /** Optional live in-game player marker rendered on the 2D SVG plan. */
  playerMarker?: PlanMarker | null
  contextPolygons?: PlanPolygon[]
  contextMarkers?: PlanMarker[]
  exceptionMarkers?: PlanExceptionMarker[]
  onSelectException?: (id: string) => void
  fitPoints?: PlanPoint[]
  terrain?: WorldTerrain | null
  terrainLoading?: boolean
  terrainError?: boolean
  onRetryTerrain?: () => void
  createBackdrop?: PlanViewProps["createBackdrop"]
  layers?: PlanLayerOption[]
  selection: PlanSelection
  planDisabled?: boolean
  onSelect: (selection: PlanSelection) => void
  onMoveCorner: (polygon: string, corner: number, to: PlanPoint) => void
  onInsertCorner: (polygon: string, after: number, at: PlanPoint) => void
  onRemoveCorner: (polygon: string, corner: number) => void
  belowPlan?: ReactNode
  areaGroups: AreaGroupConfig[]
  selectedArea: SelectedAreaConfig | null
  /** Optional content rendered at the top of the left inspector column. */
  inspectorBefore?: ReactNode
  /** Optional section rendered between the selected area inspector and the area list (used by Border). */
  inspectorBetween?: ReactNode
  /** Optional content rendered directly above the area lists (e.g. world enable switch or empty state). */
  inspectorBeforeLists?: ReactNode
  /** Optional content rendered below the area lists and before in-game editor controls. */
  inspectorAfterLists?: ReactNode
  /** Optional content rendered at the bottom of the left inspector column (e.g. Spawn point and exceptions). */
  inspectorAfter?: ReactNode
  /** Wraps the area lists and in-game editor in a titled FormSection or empty state. */
  listsSection?: ListsSectionConfig
  inGameEditor?: ReactNode
}) {
  const inspector = useRef<HTMLDivElement>(null)
  const focusSelected = useRef(false)
  const cornerKeyActionsRef = useRef<CornerKeyActions | null>(null)
  const selectedId = selection?.polygon ?? null
  const focusTargetId = selectedArea?.focusId
  const [dirtyCorners, setDirtyCorners] = useState<ReadonlySet<number>>(() => new Set())
  const split = layout === "split" || layout === "fill"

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

  const worldSwitcher =
    worlds.length > 0 ? (
      <Segmented
        ariaLabel={t("steward.game.area-world")}
        value={activeWorld}
        options={worlds.map((world) => {
          const label = (
            <span className="inline-flex items-center gap-1.5">
              <WorldIcon world={world} />
              <span className="font-mono">{world}</span>
              {draftWorld === world ? (
                <DraftDot label={t("steward.settings-kit.plan-world-draft-dot", { world })} />
              ) : null}
            </span>
          )
          return { value: world, label, compactLabel: label }
        })}
        onChange={onWorldChange}
      />
    ) : null

  const layersPopover =
    layers.length > 0 ? (
      <Popover>
        <PopoverTrigger asChild>
          <Button type="button" variant="outline">
            <LayoutIcon aria-hidden />
            {t("steward.settings-kit.plan-layers")}
          </Button>
        </PopoverTrigger>
        <PopoverContent align="end" className="w-72 p-3">
          <div className="flex flex-col gap-2.5">
            {layers.map((layer) => (
              <div key={layer.id} className="flex flex-col gap-1">
                <label className="flex cursor-pointer items-center justify-between gap-2 text-body">
                  <span className="flex min-w-0 items-center gap-1.5">
                    <span className="truncate">{layer.label}</span>
                    {layer.saved ? (
                      <Badge variant="secondary" className="text-caption font-normal">
                        {t("steward.settings-kit.plan-layer-saved")}
                      </Badge>
                    ) : null}
                  </span>
                  <Switch
                    size="sm"
                    checked={layer.checked && !layer.error}
                    disabled={layer.error}
                    onCheckedChange={layer.onChange}
                  />
                </label>
                {layer.error ? (
                  <div className="flex items-center justify-between gap-2 text-caption text-warning">
                    <span className="inline-flex items-center gap-1">
                      <TERM_ICON.warning aria-hidden className="size-3 shrink-0" />
                      {t("steward.settings-kit.plan-layer-failed", { layer: layer.label })}
                    </span>
                    {layer.onRetry ? (
                      <Button type="button" variant="ghost" className="h-6 px-2 text-caption" onClick={layer.onRetry}>
                        {t("steward.settings-kit.plan-terrain-retry")}
                      </Button>
                    ) : null}
                  </div>
                ) : null}
              </div>
            ))}
          </div>
        </PopoverContent>
      </Popover>
    ) : null

  const failedLayers = layers.filter((layer) => layer.error)

  const worldBar = (
    <div className="flex shrink-0 flex-wrap items-center justify-between gap-1.5">
      <div className="flex flex-wrap items-center gap-1.5">
        {worldSwitcher}
        {worldActions}
        <TerrainStatusBar terrain={terrain} loading={terrainLoading} error={terrainError} onRetry={onRetryTerrain} />
        {failedLayers.map((layer) => (
          <div key={layer.id} className="inline-flex items-center gap-1.5 text-caption text-warning">
            <TERM_ICON.warning aria-hidden className="size-3 shrink-0" />
            <span>{t("steward.settings-kit.plan-layer-failed", { layer: layer.label })}</span>
            {layer.onRetry ? (
              <Button type="button" variant="ghost" className="h-6 px-2 text-caption" onClick={layer.onRetry}>
                {t("steward.settings-kit.plan-terrain-retry")}
              </Button>
            ) : null}
          </div>
        ))}
      </div>
      {layersPopover ? <div className="flex shrink-0 items-center gap-2">{layersPopover}</div> : null}
    </div>
  )

  const expandHeader = (
    <div className="flex flex-wrap items-center gap-2">
      {worldSwitcher}
      {layersPopover}
      {hasUnsavedChanges ? (
        <Hint tip={t("steward.settings-kit.unsaved-change")}>
          <span className="inline-flex items-center">
            <DraftDot label={t("steward.settings-kit.unsaved-change")} />
          </span>
        </Hint>
      ) : null}
    </div>
  )

  const plan = (
    <PlanView
      key={activeWorld}
      label={planLabel}
      circles={circles}
      squares={squares}
      polygons={polygons}
      markers={markers}
      playerMarker={playerMarker}
      contextPolygons={contextPolygons}
      contextMarkers={contextMarkers}
      exceptionMarkers={exceptionMarkers}
      onSelectException={onSelectException}
      dirtyCorners={selectedArea ? dirtyCorners : undefined}
      fitPoints={fitPoints}
      terrain={terrain}
      terrainError={terrainError}
      onRetryTerrain={onRetryTerrain}
      createBackdrop={createBackdrop}
      expandHeader={expandHeader}
      selection={selection}
      disabled={planDisabled}
      onSelect={onSelect}
      onMoveCorner={onMoveCorner}
      onInsertCorner={(polygon, after, at) => {
        if (selectedArea && selectedArea.id === polygon) {
          cornerKeyActionsRef.current?.insertAt(after + 1)
        }
        onInsertCorner(polygon, after, at)
      }}
      onRemoveCorner={(polygon, corner) => {
        if (selectedArea && selectedArea.id === polygon && selectedArea.corners.rows.length > 3) {
          cornerKeyActionsRef.current?.removeAt(corner)
        }
        onRemoveCorner(polygon, corner)
      }}
    />
  )

  const selectedBlock = selectedArea ? (
    split ? (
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
          corners={{ ...selectedArea.corners, onDirtyIndicesChange: setDirtyCorners }}
          selected={selection?.corner}
          onSelect={(corner) => onSelect({ polygon: selectedArea.id, corner })}
          keyActionsRef={cornerKeyActionsRef}
        />
      </FormSection>
    ) : (
      <div className="flex flex-col gap-3 border-t border-border pt-3">
        <div className="flex items-center justify-between gap-2">
          <span className="truncate text-body font-medium">{selectedArea.title}</span>
          <RemoveButton
            label={selectedArea.removeLabel}
            disabled={selectedArea.disabled}
            onClick={selectedArea.onRemove}
          />
        </div>
        {selectedArea.fields}
        <CornersEditor
          corners={{ ...selectedArea.corners, onDirtyIndicesChange: setDirtyCorners }}
          selected={selection?.corner}
          onSelect={(corner) => onSelect({ polygon: selectedArea.id, corner })}
          keyActionsRef={cornerKeyActionsRef}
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
        {split ? (
          <Button
            type="button"
            variant="outline"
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

    if (split) {
      return (
        <div
          key={group.id}
          id={group.field ? undefined : group.anchorId}
          tabIndex={!group.field && group.anchorId ? -1 : undefined}
          className="flex flex-col gap-2 outline-none"
        >
          {group.field ? (
            <Field
              id={group.field.id}
              label={group.field.label}
              help={group.field.help}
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
          {group.footer}
        </div>
      )
    }

    return (
      <div
        key={group.id}
        id={group.anchorId}
        tabIndex={group.anchorId ? -1 : undefined}
        className="flex flex-col gap-2 outline-none"
      >
        <div className="flex items-center justify-between gap-2">
          <span className="text-body font-medium">{group.title}</span>
          <Button type="button" variant="outline" disabled={group.disabled} onClick={group.onAdd}>
            <PlusIcon aria-hidden />
            {group.addLabel ?? t("steward.settings.add")}
          </Button>
        </div>
        {rows}
        {group.footer}
      </div>
    )
  })

  if (split) {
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
      <div className="@container flex min-h-0 flex-1 flex-col">
        <div className="flex min-h-0 flex-1 flex-col @map-split:flex-row">
          <div
            ref={inspector}
            className="order-2 flex min-h-0 shrink-0 border-t border-border bg-card @map-split:order-1 @map-split:w-88 @5xl:w-inspector @map-split:border-t-0 @map-split:border-r"
          >
            <ScrollArea className="min-h-0 flex-1">
              <div className="flex flex-col gap-6 p-4">
                {inspectorBefore}
                {selectedBlock}
                {inspectorBetween}
                {sectionContent}
                {inspectorAfter}
              </div>
            </ScrollArea>
          </div>
          <div className="order-1 flex min-w-0 flex-1 flex-col @map-split:order-2 @map-split:min-w-min-map">
            <div className="@container border-b border-border px-3 py-2">{worldBar}</div>
            <div className="flex h-72 min-w-0 flex-col sm:h-80 @map-split:h-auto @map-split:min-h-80 @map-split:flex-1">
              {plan}
            </div>
            {belowPlan}
          </div>
        </div>
      </div>
    )
  }

  return (
    <div className="flex flex-col gap-3">
      {worldBar}
      <div className="flex flex-col gap-4">
        <div className="flex h-72 flex-col overflow-clip rounded-lg border border-border sm:h-80">
          {plan}
          {belowPlan}
        </div>
        <div ref={inspector} className="flex flex-col gap-4 rounded-lg border border-border p-3">
          {inspectorBefore}
          {inspectorBeforeLists}
          {groupLists}
          {selectedBlock}
          {inspectorAfterLists}
          {inGameEditor ? <div className="border-t border-border pt-3">{inGameEditor}</div> : null}
          {inspectorAfter}
        </div>
      </div>
    </div>
  )
}

function RemoveButton({ label, disabled, onClick }: { label: string; disabled: boolean; onClick: () => void }) {
  return (
    <Hint tip={label}>
      <Button type="button" variant="ghost" size="icon" aria-label={label} disabled={disabled} onClick={onClick}>
        <TrashIcon aria-hidden />
      </Button>
    </Hint>
  )
}
