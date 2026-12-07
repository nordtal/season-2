import { XIcon } from "@/components/ui/icons"
import { useQueryClient } from "@tanstack/react-query"
import {
  useEffect,
  useEffectEvent,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent,
  type PointerEvent,
  type ReactNode,
  type RefObject,
} from "react"

import { createRasterTileBackdrop, type MapBackdropSource } from "@/components/steward/settings-kit/map-backdrop"
import {
  computePolygonLabels,
  computeXLabels,
  PlanBackdropLayers,
} from "@/components/steward/settings-kit/plan-view-layers"
import {
  extentOf,
  fitView,
  gridStep,
  hasNewerFailedTerrainAttempt,
  MAX_SCALE,
  MIN_SCALE,
  PlanChrome,
  PlanOverlayMarkers,
  polygonArea,
  PolygonHandles,
  TerrainStatusBar,
  type PlanCircle,
  type PlanExceptionMarker,
  type PlanMarker,
  type PlanPoint,
  type PlanPolygon,
  type PlanSelection,
  type PlanSize as Size,
  type PlanSquare,
  type PlanViewState as View,
} from "@/components/steward/settings-kit/plan-view-parts"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { ResponsiveDialog, ResponsiveDialogContent, ResponsiveDialogTitle } from "@/components/ui/responsive-dialog"
import { stepUpFirst, type WorldTerrain } from "@/lib/api"
import { setDraftAccount } from "@/lib/drafts"
import { clearWorldMapGoneTracking, refreshWorldMapOnGone, type GoneRefreshOutcome } from "@/lib/queries-world-map"
import { keys } from "@/lib/query-keys"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

export {
  extentOf,
  fitView,
  gridStep,
  hasNewerFailedTerrainAttempt,
  polygonArea,
  TerrainStatusBar,
  type PlanCircle,
  type PlanExceptionMarker,
  type PlanMarker,
  type PlanPoint,
  type PlanPolygon,
  type PlanSelection,
  type PlanSquare,
}

export type PlanViewProps = {
  label: string
  circles?: PlanCircle[]
  squares?: PlanSquare[]
  polygons?: PlanPolygon[]
  markers?: PlanMarker[]
  contextPolygons?: PlanPolygon[]
  contextMarkers?: PlanMarker[]
  exceptionMarkers?: PlanExceptionMarker[]
  onSelectException?: (id: string) => void
  /** Corner indices of the selected polygon with unsaved draft changes. */
  dirtyCorners?: ReadonlySet<number>
  /** Explicit points used for Fit; defaults to the extent of active shapes and markers. */
  fitPoints?: PlanPoint[]
  terrain?: WorldTerrain | null
  terrainError?: boolean
  onRetryTerrain?: () => void
  /** Optional custom backdrop source factory (used in tests or future vector renderers). */
  createBackdrop?: (
    terrain: WorldTerrain,
    onGone: (generation: string) => Promise<GoneRefreshOutcome> | void,
  ) => MapBackdropSource | null
  /** Whether the Expand map button and dialog are enabled. */
  expandable?: boolean
  /** Header controls (world switcher, Layers, DraftDot) shown in the expanded dialog top strip. */
  expandHeader?: ReactNode
  selection: PlanSelection
  disabled?: boolean
  onSelect: (selection: PlanSelection) => void
  onMoveCorner: (polygon: string, corner: number, to: PlanPoint) => void
  onInsertCorner: (polygon: string, after: number, at: PlanPoint) => void
  onRemoveCorner: (polygon: string, corner: number) => void
  className?: string
}

/**
 * Unified top-down coordinate and terrain map for Border, Spawn and Duels.
 * Renders optional terrain tiles behind the SVG grid, supports square Start border, dashed read-only context layers,
 * stacked exception markers with a Y chooser, dirty corner rings, keyboard editing, and an expanded modal view.
 */
export function PlanView(props: PlanViewProps) {
  const [expanded, setExpanded] = useState(false)
  const [chosen, setChosen] = useState<View | null>(null)
  const [errorBackdropId, setErrorBackdropId] = useState<string | null>(null)
  const expandButtonRef = useRef<HTMLButtonElement>(null)
  const expandedFrameRef = useRef<HTMLDivElement>(null)
  const cancelExpandedDragRef = useRef<(() => boolean) | null>(null)
  const wasExpandedRef = useRef(false)
  const client = useQueryClient()
  const terrain = props.terrain ?? null
  const createBackdropProp = props.createBackdrop

  useEffect(() => {
    if (wasExpandedRef.current && !expanded) {
      expandButtonRef.current?.focus()
    }
    wasExpandedRef.current = expanded
  }, [expanded])

  const backdrop = useMemo<MapBackdropSource | null>(() => {
    if (
      terrain === null ||
      (terrain.state !== "ready" && terrain.state !== "stale") ||
      !terrain.generation ||
      !terrain.bounds
    ) {
      return null
    }
    const onGone = (staleGen: string) => refreshWorldMapOnGone(client, terrain.world, staleGen)
    if (createBackdropProp) return createBackdropProp(terrain, onGone)
    return createRasterTileBackdrop({
      world: terrain.world,
      generation: terrain.generation,
      bounds: terrain.bounds,
      tileSize: terrain.tileSize,
      onGenerationGone: onGone,
      onUnauthorized: () => {
        setDraftAccount(undefined)
        void client.invalidateQueries({ queryKey: keys.me })
      },
      onStepUp: () => stepUpFirst(),
      onTileReady: () => clearWorldMapGoneTracking(terrain.world),
    })
  }, [terrain, createBackdropProp, client])

  useEffect(() => {
    if (backdrop === null) return undefined
    const unsubscribe = backdrop.subscribe(() => {
      setErrorBackdropId(backdrop.status() === "error" ? backdrop.id : null)
    })
    return () => {
      unsubscribe()
      backdrop.dispose()
    }
  }, [backdrop])

  const backdropError = (backdrop !== null && errorBackdropId === backdrop.id) || props.terrainError === true

  const handleRetry = () => {
    setErrorBackdropId(null)
    if (terrain !== null) clearWorldMapGoneTracking(terrain.world)
    if (backdrop !== null) backdrop.retry()
    props.onRetryTerrain?.()
  }

  return (
    <>
      <MapSurface
        {...props}
        chosen={chosen}
        onViewChange={setChosen}
        backdrop={backdrop}
        backdropError={backdropError}
        onRetryBackdrop={handleRetry}
        isExpanded={false}
        onRequestExpand={props.expandable !== false ? () => setExpanded(true) : undefined}
        expandButtonRef={expandButtonRef}
      />
      {props.expandable !== false ? (
        <ResponsiveDialog open={expanded} onOpenChange={setExpanded}>
          <ResponsiveDialogContent
            showCloseButton={false}
            onOpenAutoFocus={(event) => {
              event.preventDefault()
              expandedFrameRef.current?.focus()
            }}
            onCloseAutoFocus={(event) => {
              event.preventDefault()
              expandButtonRef.current?.focus()
            }}
            onEscapeKeyDown={(event) => {
              if (cancelExpandedDragRef.current?.()) {
                event.preventDefault()
              }
            }}
            className="flex h-dvh flex-col gap-0 overflow-hidden p-0 md:h-(--spacing-map-dialog-h) md:w-(--spacing-map-dialog-w) md:max-w-none"
          >
            <div className="flex shrink-0 flex-wrap items-center justify-between gap-2 border-b border-border bg-card px-4 py-2">
              <div className="flex min-w-0 flex-wrap items-center gap-2">
                <ResponsiveDialogTitle className="sr-only">{props.label}</ResponsiveDialogTitle>
                {props.expandHeader}
              </div>
              <Hint tip={t("steward.settings-kit.plan-close-hint")}>
                <Button
                  type="button"
                  variant="outline"
                  aria-label={t("steward.settings-kit.plan-close")}
                  onClick={() => setExpanded(false)}
                >
                  <XIcon aria-hidden />
                  {t("steward.settings-kit.plan-close")}
                </Button>
              </Hint>
            </div>
            <MapSurface
              {...props}
              chosen={chosen}
              onViewChange={setChosen}
              backdrop={backdrop}
              backdropError={backdropError}
              onRetryBackdrop={handleRetry}
              isExpanded
              surfaceRef={expandedFrameRef}
              cancelDragRef={cancelExpandedDragRef}
              className="min-h-0 flex-1"
            />
          </ResponsiveDialogContent>
        </ResponsiveDialog>
      ) : null}
    </>
  )
}

/** Alias exported for callers referencing the unified map component by name. */
export const WorldMapCanvas = PlanView

function MapSurface({
  label,
  circles = [],
  squares = [],
  polygons = [],
  markers = [],
  contextPolygons = [],
  contextMarkers = [],
  exceptionMarkers = [],
  onSelectException,
  dirtyCorners,
  fitPoints,
  chosen,
  onViewChange: setView,
  backdrop,
  backdropError,
  onRetryBackdrop,
  isExpanded,
  onRequestExpand,
  expandButtonRef,
  surfaceRef,
  cancelDragRef,
  selection,
  disabled = false,
  onSelect,
  onMoveCorner,
  onInsertCorner,
  onRemoveCorner,
  className,
}: PlanViewProps & {
  chosen: View | null
  onViewChange: (next: View | null) => void
  backdrop: MapBackdropSource | null
  backdropError: boolean
  onRetryBackdrop: () => void
  isExpanded: boolean
  onRequestExpand?: () => void
  expandButtonRef?: RefObject<HTMLButtonElement | null>
  surfaceRef?: RefObject<HTMLDivElement | null>
  cancelDragRef?: RefObject<(() => boolean) | null>
}) {
  const frame = useRef<HTMLDivElement>(null)
  const canvasRef = useRef<HTMLCanvasElement>(null)
  const [size, setSize] = useState<Size>({ width: 640, height: 480 })
  const [cursor, setCursor] = useState<PlanPoint | null>(null)
  const [backdropTick, setBackdropTick] = useState(0)
  const [openStackKey, setOpenStackKey] = useState<string | null>(null)
  const [draftCorner, setDraftCorner] = useState<{ polygon: string; corner: number; point: PlanPoint } | null>(null)
  const activePointers = useRef<Map<number, { x: number; y: number }>>(new Map())
  const pinchStart = useRef<{ dist: number; view: View } | null>(null)
  const drag = useRef<
    | { kind: "pan"; from: PlanPoint; view: View }
    | { kind: "corner"; polygon: string; corner: number; origin: PlanPoint; current: PlanPoint }
    | null
  >(null)

  const cancelCornerDrag = useEffectEvent((): boolean => {
    if (drag.current?.kind !== "corner") return false
    drag.current = null
    setDraftCorner(null)
    return true
  })

  useEffect(() => {
    if (!cancelDragRef) return undefined
    cancelDragRef.current = () => cancelCornerDrag()
    return () => {
      cancelDragRef.current = null
    }
  }, [cancelDragRef])

  useEffect(() => {
    if (isExpanded) {
      frame.current?.focus()
    }
  }, [isExpanded])

  const extent = useMemo(
    () => fitPoints ?? extentOf(circles, polygons, markers, squares),
    [fitPoints, circles, polygons, markers, squares],
  )
  const view = chosen ?? fitView(extent, size)

  const onWheelZoom = useEffectEvent((event: WheelEvent) => {
    if (!isExpanded && !event.ctrlKey && !event.metaKey) return
    event.preventDefault()
    const factor = event.deltaY < 0 ? 1.2 : 1 / 1.2
    const nextScale = Math.min(Math.max(view.scale * factor, MIN_SCALE), MAX_SCALE)
    const box = frame.current?.getBoundingClientRect()
    const relX = event.clientX - (box?.left ?? 0) - size.width / 2
    const relY = event.clientY - (box?.top ?? 0) - size.height / 2
    const worldX = relX / view.scale + view.x
    const worldZ = relY / view.scale + view.z
    setView({
      x: worldX - relX / nextScale,
      z: worldZ - relY / nextScale,
      scale: nextScale,
    })
  })

  useEffect(() => {
    const element = frame.current
    if (element === null || typeof ResizeObserver === "undefined") return undefined
    const observer = new ResizeObserver(([entry]) => {
      if (entry && entry.contentRect.width > 0 && entry.contentRect.height > 0) {
        setSize({ width: entry.contentRect.width, height: entry.contentRect.height })
      }
    })
    observer.observe(element)
    return () => observer.disconnect()
  }, [])

  useEffect(() => {
    const element = frame.current
    if (element === null) return undefined
    const listener = (event: WheelEvent) => onWheelZoom(event)
    element.addEventListener("wheel", listener, { passive: false })
    return () => element.removeEventListener("wheel", listener)
  }, [])

  useEffect(() => {
    if (backdrop === null) return undefined
    return backdrop.subscribe(() => setBackdropTick((n) => n + 1))
  }, [backdrop])

  useEffect(() => {
    const canvas = canvasRef.current
    if (canvas === null || backdropTick < 0) return
    const ctx = canvas.getContext("2d")
    if (ctx === null) return
    const dpr = typeof window !== "undefined" ? Math.min(window.devicePixelRatio || 1, 2) : 1
    const pixelW = Math.max(1, Math.round(size.width * dpr))
    const pixelH = Math.max(1, Math.round(size.height * dpr))
    if (canvas.width !== pixelW) canvas.width = pixelW
    if (canvas.height !== pixelH) canvas.height = pixelH
    if (backdrop === null) {
      ctx.setTransform(1, 0, 0, 1, 0, 0)
      ctx.clearRect(0, 0, pixelW, pixelH)
      return
    }
    backdrop.draw(ctx, { x: view.x, z: view.z, scale: view.scale, width: size.width, height: size.height }, dpr)
  }, [backdrop, view.x, view.z, view.scale, size.width, size.height, backdropTick])

  const effectivePolygons = useMemo(() => {
    if (draftCorner === null) return polygons
    return polygons.map((polygon) =>
      polygon.id === draftCorner.polygon
        ? {
            ...polygon,
            corners: polygon.corners.map((corner, index) =>
              index === draftCorner.corner ? draftCorner.point : corner,
            ),
          }
        : polygon,
    )
  }, [polygons, draftCorner])

  const sortedPolygons = effectivePolygons
    .map((polygon, index) => ({ polygon, index, area: polygonArea(polygon.corners) }))
    .toSorted((a, b) => b.area - a.area || a.index - b.index)
    .map((entry) => entry.polygon)

  const exceptionStacks = (() => {
    const grouped = new Map<string, { x: number; z: number; items: PlanExceptionMarker[] }>()
    for (const marker of exceptionMarkers) {
      const key = `${marker.x},${marker.z}`
      const existing = grouped.get(key)
      if (existing) existing.items.push(marker)
      else grouped.set(key, { x: marker.x, z: marker.z, items: [marker] })
    }
    return [...grouped.entries()].map(([key, group]) => ({
      key,
      x: group.x,
      z: group.z,
      items: group.items.toSorted((a, b) => a.y - b.y),
    }))
  })()

  const toScreen = (point: PlanPoint) => ({
    x: (point.x - view.x) * view.scale + size.width / 2,
    y: (point.z - view.z) * view.scale + size.height / 2,
  })
  const toWorld = (event: { clientX: number; clientY: number }): PlanPoint => {
    const box = frame.current?.getBoundingClientRect()
    return {
      x: Math.round((event.clientX - (box?.left ?? 0) - size.width / 2) / view.scale + view.x),
      z: Math.round((event.clientY - (box?.top ?? 0) - size.height / 2) / view.scale + view.z),
    }
  }
  const zoom = (factor: number) =>
    setView({ ...view, scale: Math.min(Math.max(view.scale * factor, MIN_SCALE), MAX_SCALE) })

  const step = gridStep(view.scale)
  const lines = useMemo(() => {
    const half = { x: size.width / 2 / view.scale, z: size.height / 2 / view.scale }
    const along = (centre: number, reach: number) => {
      const found: number[] = []
      for (let at = Math.ceil((centre - reach) / step) * step; at <= centre + reach; at += step) {
        found.push(at === 0 ? 0 : at)
      }
      return found
    }
    return { xs: along(view.x, half.x), zs: along(view.z, half.z) }
  }, [view, size, step])

  const onPointerDownSvg = (event: PointerEvent<SVGSVGElement>) => {
    if (!isExpanded && event.pointerType === "touch") return
    activePointers.current.set(event.pointerId, { x: event.clientX, y: event.clientY })
    if (isExpanded && activePointers.current.size === 2) {
      // Second finger cancels any active corner drag cleanly, restoring original coordinates, and begins pinch zoom.
      drag.current = null
      setDraftCorner(null)
      const [a, b] = [...activePointers.current.values()]
      pinchStart.current = { dist: Math.hypot(a.x - b.x, a.y - b.y) || 1, view }
      return
    }
    if (event.target !== event.currentTarget) return
    event.currentTarget.setPointerCapture?.(event.pointerId)
    drag.current = { kind: "pan", from: { x: event.clientX, z: event.clientY }, view }
    onSelect(null)
  }

  const onPointerMove = (event: PointerEvent<SVGSVGElement>) => {
    setCursor(toWorld(event))
    if (activePointers.current.has(event.pointerId)) {
      activePointers.current.set(event.pointerId, { x: event.clientX, y: event.clientY })
    }
    if (isExpanded && pinchStart.current !== null && activePointers.current.size === 2) {
      const [a, b] = [...activePointers.current.values()]
      const dist = Math.hypot(a.x - b.x, a.y - b.y)
      if (dist > 0) {
        const factor = dist / pinchStart.current.dist
        setView({
          ...pinchStart.current.view,
          scale: Math.min(Math.max(pinchStart.current.view.scale * factor, MIN_SCALE), MAX_SCALE),
        })
      }
      return
    }
    const held = drag.current
    if (held === null) return
    if (held.kind === "pan") {
      setView({
        ...held.view,
        x: held.view.x - (event.clientX - held.from.x) / held.view.scale,
        z: held.view.z - (event.clientY - held.from.z) / held.view.scale,
      })
    } else {
      const nextPoint = toWorld(event)
      held.current = nextPoint
      setDraftCorner({ polygon: held.polygon, corner: held.corner, point: nextPoint })
    }
  }

  const commitPointer = (event: PointerEvent<SVGSVGElement>) => {
    activePointers.current.delete(event.pointerId)
    if (activePointers.current.size < 2) pinchStart.current = null
    const held = drag.current
    drag.current = null
    setDraftCorner(null)
    if (held?.kind === "corner" && (held.current.x !== held.origin.x || held.current.z !== held.origin.z)) {
      onMoveCorner(held.polygon, held.corner, held.current)
    }
  }

  const cancelPointer = (event: PointerEvent<SVGSVGElement>) => {
    activePointers.current.delete(event.pointerId)
    if (activePointers.current.size < 2) pinchStart.current = null
    drag.current = null
    setDraftCorner(null)
  }

  const startCornerPointer = (event: PointerEvent<SVGGElement>, targetPolygon: PlanPolygon, index: number) => {
    if (disabled || targetPolygon.disabled) return
    event.stopPropagation()
    onSelect({ polygon: targetPolygon.id, corner: index })
    if (!isExpanded && event.pointerType === "touch") return
    const origin = targetPolygon.corners[index]
    if (origin === undefined) return
    activePointers.current.set(event.pointerId, { x: event.clientX, y: event.clientY })
    if (isExpanded && activePointers.current.size === 2) {
      drag.current = null
      setDraftCorner(null)
      const [a, b] = [...activePointers.current.values()]
      pinchStart.current = { dist: Math.hypot(a.x - b.x, a.y - b.y) || 1, view }
      return
    }
    event.currentTarget.ownerSVGElement?.setPointerCapture?.(event.pointerId)
    drag.current = { kind: "corner", polygon: targetPolygon.id, corner: index, origin, current: origin }
    setDraftCorner({ polygon: targetPolygon.id, corner: index, point: origin })
  }

  const onCanvasKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    if (event.key === "Escape" && cancelCornerDrag()) {
      event.preventDefault()
      event.stopPropagation()
      return
    }
    if (event.target !== event.currentTarget) return
    const panPx = event.shiftKey ? 192 : 48
    if (event.key === "ArrowLeft") {
      event.preventDefault()
      setView({ ...view, x: view.x - panPx / view.scale })
    } else if (event.key === "ArrowRight") {
      event.preventDefault()
      setView({ ...view, x: view.x + panPx / view.scale })
    } else if (event.key === "ArrowUp") {
      event.preventDefault()
      setView({ ...view, z: view.z - panPx / view.scale })
    } else if (event.key === "ArrowDown") {
      event.preventDefault()
      setView({ ...view, z: view.z + panPx / view.scale })
    } else if (event.key === "+" || event.key === "=") {
      event.preventDefault()
      zoom(1.5)
    } else if (event.key === "-") {
      event.preventDefault()
      zoom(1 / 1.5)
    } else if (event.key === "0") {
      event.preventDefault()
      setView(null)
    } else if (event.key === "Enter" && selection?.polygon !== undefined && !disabled) {
      const targetCorner = selection.corner ?? 0
      const handle = frame.current?.querySelector<HTMLElement>(
        `[data-corners-for="${CSS.escape(selection.polygon)}"] [data-corner="${targetCorner}"]`,
      )
      if (handle) {
        event.preventDefault()
        handle.focus()
      }
    }
  }

  const onCornerKey = (event: KeyboardEvent<SVGGElement>, polygon: PlanPolygon, index: number) => {
    if (event.key === "Escape") {
      event.preventDefault()
      event.stopPropagation()
      frame.current?.focus()
      return
    }
    if (event.altKey && (event.key === "ArrowLeft" || event.key === "ArrowRight")) {
      event.preventDefault()
      const total = polygon.corners.length
      if (total === 0) return
      const nextIndex = (index + (event.key === "ArrowRight" ? 1 : -1) + total) % total
      onSelect({ polygon: polygon.id, corner: nextIndex })
      requestAnimationFrame(() => {
        frame.current
          ?.querySelector<HTMLElement>(`[data-corners-for="${CSS.escape(polygon.id)}"] [data-corner="${nextIndex}"]`)
          ?.focus()
      })
      return
    }
    if (disabled || polygon.disabled) return
    const corner = polygon.corners[index]
    if (corner === undefined) return
    const by = event.shiftKey ? 10 : 1
    const moves: Record<string, PlanPoint> = {
      ArrowLeft: { x: -by, z: 0 },
      ArrowRight: { x: by, z: 0 },
      ArrowUp: { x: 0, z: -by },
      ArrowDown: { x: 0, z: by },
    }
    const move = moves[event.key]
    if (move !== undefined) {
      event.preventDefault()
      onMoveCorner(polygon.id, index, { x: corner.x + move.x, z: corner.z + move.z })
    } else if (event.key === "Insert" || event.key === "Enter") {
      event.preventDefault()
      const next = polygon.corners[(index + 1) % polygon.corners.length] ?? corner
      onInsertCorner(polygon.id, index, {
        x: Math.round((corner.x + next.x) / 2),
        z: Math.round((corner.z + next.z) / 2),
      })
    } else if (event.key === "Delete" || event.key === "Backspace") {
      event.preventDefault()
      onRemoveCorner(polygon.id, index)
    }
  }

  const polygonLabels = computePolygonLabels(sortedPolygons, selection, toScreen, size, squares.length > 0)
  const xLabels = computeXLabels(lines.xs, size.width, toScreen)

  const selectedHandlePoint = (() => {
    if (draftCorner !== null) return draftCorner.point
    if (selection?.polygon === undefined || selection.corner === undefined) return null
    const poly = effectivePolygons.find((entry) => entry.id === selection.polygon)
    return poly?.corners[selection.corner] ?? null
  })()
  const readout = cursor ?? selectedHandlePoint ?? { x: Math.round(view.x), z: Math.round(view.z) }
  const noSelectionTip =
    selection === null && !disabled
      ? t(isExpanded ? "steward.settings-kit.plan-select-area-map-hint" : "steward.settings-kit.plan-select-area-hint")
      : undefined

  return (
    <Hint tip={noSelectionTip}>
      <div
        ref={(element) => {
          frame.current = element
          if (surfaceRef) surfaceRef.current = element
        }}
        tabIndex={0}
        role="region"
        aria-label={label}
        data-slot="plan-view"
        onKeyDown={onCanvasKeyDown}
        className={cn(
          "relative min-w-0 flex-1 overflow-hidden bg-card outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset",
          !isExpanded && "h-72 sm:h-80 lg:h-auto lg:min-h-80",
          className,
        )}
      >
        <canvas ref={canvasRef} aria-hidden className="pointer-events-none absolute inset-0 size-full" />
        <svg
          role="group"
          aria-label={label}
          width={size.width}
          height={size.height}
          className={cn("relative block select-none", isExpanded ? "touch-none" : "touch-pan-y")}
          onPointerDown={onPointerDownSvg}
          onPointerMove={onPointerMove}
          onPointerUp={commitPointer}
          onPointerCancel={cancelPointer}
          onLostPointerCapture={cancelPointer}
          onPointerLeave={() => setCursor(null)}
        >
          <PlanBackdropLayers
            lines={lines}
            xLabels={xLabels}
            size={size}
            view={view}
            hasBackdrop={backdrop !== null}
            squares={squares}
            circles={circles}
            contextPolygons={contextPolygons}
            contextMarkers={contextMarkers}
            toScreen={toScreen}
          />

          {/* Editable polygons (when no exception markers exist, selected handles sit right after their polygon so smaller inner polygons stay clickable). */}
          {polygonLabels.map(({ polygon, points, label: labelPos }) => {
            const selected = selection?.polygon === polygon.id
            return (
              <g key={polygon.id}>
                <g data-polygon={polygon.id}>
                  <polygon
                    points={points.map((point) => `${point.x},${point.y}`).join(" ")}
                    className={cn(
                      "cursor-pointer",
                      selected ? "fill-primary/15 stroke-primary" : "fill-foreground/5 stroke-foreground/60",
                    )}
                    strokeWidth={selected ? 2 : 1}
                    onPointerDown={() => onSelect({ polygon: polygon.id })}
                  />
                  {labelPos ? (
                    <text
                      x={labelPos.x}
                      y={labelPos.y}
                      textAnchor={labelPos.anchor}
                      dominantBaseline={labelPos.baseline}
                      strokeWidth={3}
                      style={{ paintOrder: "stroke" }}
                      className={cn(
                        "pointer-events-none stroke-card text-caption",
                        selected ? "fill-primary-text" : "fill-foreground",
                      )}
                    >
                      {polygon.label}
                    </text>
                  ) : null}
                </g>
                {selected && exceptionStacks.length === 0 ? (
                  <PolygonHandles
                    polygon={polygon}
                    points={points}
                    selection={selection}
                    disabled={disabled}
                    isExpanded={isExpanded}
                    dirtyCorners={dirtyCorners}
                    onSelect={onSelect}
                    onCornerKey={onCornerKey}
                    onCornerPointerDown={startCornerPointer}
                  />
                ) : null}
              </g>
            )
          })}

          <PlanOverlayMarkers
            markers={markers}
            exceptionStacks={exceptionStacks}
            polygonBoxes={polygonLabels.flatMap((entry) => (entry.box ? [entry.box] : []))}
            size={size}
            toScreen={toScreen}
            onSelectException={onSelectException}
            onOpenStack={setOpenStackKey}
          />

          {/* When exception markers are present, selected handles paint last so they win hit-testing over exceptions. */}
          {exceptionStacks.length > 0
            ? polygonLabels.map(({ polygon, points }) =>
                selection?.polygon === polygon.id ? (
                  <PolygonHandles
                    key={`handles-${polygon.id}`}
                    polygon={polygon}
                    points={points}
                    selection={selection}
                    disabled={disabled}
                    isExpanded={isExpanded}
                    dirtyCorners={dirtyCorners}
                    onSelect={onSelect}
                    onCornerKey={onCornerKey}
                    onCornerPointerDown={startCornerPointer}
                  />
                ) : null,
              )
            : null}
        </svg>

        <PlanChrome
          openStack={exceptionStacks.find((stack) => stack.key === openStackKey)}
          toScreen={toScreen}
          onCloseStack={() => setOpenStackKey(null)}
          onReturnFocusToCanvas={() => frame.current?.focus()}
          onSelectException={onSelectException}
          squares={squares}
          backdropError={backdropError}
          onRetryBackdrop={onRetryBackdrop}
          readout={readout}
          onZoom={zoom}
          onFit={() => setView(null)}
          onRequestExpand={onRequestExpand}
          expandButtonRef={expandButtonRef}
        />
      </div>
    </Hint>
  )
}
