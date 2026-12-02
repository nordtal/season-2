import { Button } from "@/components/ui/button"
import { MinusIcon, PlusIcon } from "@/components/ui/icons"
import { useEffect, useEffectEvent, useMemo, useRef, useState, type KeyboardEvent, type PointerEvent } from "react"

import { Toolbar, ToolbarButton } from "@/components/steward/toolbar"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

export type PlanPoint = { x: number; z: number }

export type PlanCircle = { id: string; label: string; centre: PlanPoint; diameter: number }

export type PlanPolygon = { id: string; label: string; corners: PlanPoint[]; disabled?: boolean }

export type PlanMarker = { id: string; label: string; at: PlanPoint }

/** The selected polygon and, where one is picked, its corner. */
export type PlanSelection = { polygon: string; corner?: number } | null

type View = { x: number; z: number; scale: number }

type Size = { width: number; height: number }

const PADDING = 48
/** The width in pixels a shape needs on the plan before its name is drawn, so names of small shapes do not pile up. */
const LABEL_ROOM = 64
const STEPS = [1, 2, 5]

/** The view that shows every shape with room around it. With no shape it shows the blocks around the origin. */
export function fitView(points: PlanPoint[], size: Size): View {
  if (points.length === 0) return { x: 0, z: 0, scale: 1 }
  const xs = points.map((point) => point.x)
  const zs = points.map((point) => point.z)
  const [minX, maxX, minZ, maxZ] = [Math.min(...xs), Math.max(...xs), Math.min(...zs), Math.max(...zs)]
  const scale = Math.min(
    Math.max(size.width - 2 * PADDING, 1) / Math.max(maxX - minX, 16),
    Math.max(size.height - 2 * PADDING, 1) / Math.max(maxZ - minZ, 16),
  )
  return { x: (minX + maxX) / 2, z: (minZ + maxZ) / 2, scale }
}

/** The distance between grid lines in blocks: the smallest of 1, 2 and 5 times a power of ten that keeps them apart. */
export function gridStep(scale: number, apart = 64): number {
  const wanted = apart / scale
  const power = 10 ** Math.floor(Math.log10(wanted))
  return (STEPS.find((step) => step * power >= wanted) ?? 10) * power
}

function widthOf(points: { x: number }[]): number {
  const xs = points.map((point) => point.x)
  return xs.length === 0 ? 0 : Math.max(...xs) - Math.min(...xs)
}

/** Unsigned planar area of a polygon in square blocks, used to paint larger shapes underneath smaller ones. */
export function polygonArea(corners: readonly PlanPoint[]): number {
  if (corners.length < 3) return 0
  let sum = 0
  for (let i = 0; i < corners.length; i++) {
    const a = corners[i]
    const b = corners[(i + 1) % corners.length]
    sum += a.x * b.z - b.x * a.z
  }
  return Math.abs(sum) / 2
}

/** Every point a set of shapes reaches, for fitting the view. */
export function extentOf(circles: PlanCircle[], polygons: PlanPolygon[], markers: PlanMarker[]): PlanPoint[] {
  return [
    ...circles.flatMap(({ centre, diameter }) => [
      { x: centre.x - diameter / 2, z: centre.z - diameter / 2 },
      { x: centre.x + diameter / 2, z: centre.z + diameter / 2 },
    ]),
    ...polygons.flatMap((polygon) => polygon.corners),
    ...markers.map((marker) => marker.at),
  ]
}

/**
 * A top-down drawing of a world's coordinates on a grid, north up. It draws circles, polygons and points. A corner
 * moves by drag or by the arrow keys, and Insert and Delete add and remove one.
 */
export function PlanView({
  label,
  circles = [],
  polygons = [],
  markers = [],
  selection,
  disabled = false,
  onSelect,
  onMoveCorner,
  onInsertCorner,
  onRemoveCorner,
  className,
}: {
  label: string
  circles?: PlanCircle[]
  polygons?: PlanPolygon[]
  markers?: PlanMarker[]
  selection: PlanSelection
  disabled?: boolean
  onSelect: (selection: PlanSelection) => void
  onMoveCorner: (polygon: string, corner: number, to: PlanPoint) => void
  onInsertCorner: (polygon: string, after: number, at: PlanPoint) => void
  onRemoveCorner: (polygon: string, corner: number) => void
  className?: string
}) {
  const frame = useRef<HTMLDivElement>(null)
  const [size, setSize] = useState<Size>({ width: 640, height: 480 })
  const [chosen, setView] = useState<View | null>(null)
  const drag = useRef<
    { kind: "pan"; from: PlanPoint; view: View } | { kind: "corner"; polygon: string; corner: number } | null
  >(null)
  const extent = useMemo(() => extentOf(circles, polygons, markers), [circles, polygons, markers])
  const view = chosen ?? fitView(extent, size)

  const onWheelZoom = useEffectEvent((event: WheelEvent) => {
    if (!event.ctrlKey && !event.metaKey) return
    event.preventDefault()
    const factor = event.deltaY < 0 ? 1.2 : 1 / 1.2
    setView({ ...view, scale: Math.min(Math.max(view.scale * factor, 0.005), 64) })
  })

  useEffect(() => {
    const element = frame.current
    if (element === null || typeof ResizeObserver === "undefined") return undefined
    const observer = new ResizeObserver(([entry]) => {
      if (entry) setSize({ width: entry.contentRect.width, height: entry.contentRect.height })
    })
    observer.observe(element)
    return () => observer.disconnect()
  }, [])

  useEffect(() => {
    const element = frame.current
    if (element === null) return undefined
    // Require Ctrl/Meta+Wheel so normal page scrolling never hijacks zoom or scrolls both at once.
    const listener = (event: WheelEvent) => onWheelZoom(event)
    element.addEventListener("wheel", listener, { passive: false })
    return () => element.removeEventListener("wheel", listener)
  }, [])

  const sortedPolygons = useMemo(
    () =>
      polygons
        .map((polygon, index) => ({ polygon, index, area: polygonArea(polygon.corners) }))
        .toSorted((a, b) => b.area - a.area || a.index - b.index)
        .map((entry) => entry.polygon),
    [polygons],
  )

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
  const zoom = (factor: number) => setView({ ...view, scale: Math.min(Math.max(view.scale * factor, 0.005), 64) })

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

  const onPointerMove = (event: PointerEvent<SVGSVGElement>) => {
    const held = drag.current
    if (held === null) return
    if (held.kind === "pan") {
      setView({
        ...held.view,
        x: held.view.x - (event.clientX - held.from.x) / held.view.scale,
        z: held.view.z - (event.clientY - held.from.z) / held.view.scale,
      })
    } else {
      onMoveCorner(held.polygon, held.corner, toWorld(event))
    }
  }

  const onCornerKey = (event: KeyboardEvent<SVGGElement>, polygon: PlanPolygon, index: number) => {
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

  type PlacedBox = { left: number; right: number; top: number; bottom: number }
  const polygonLabels: { polygon: PlanPolygon; points: { x: number; y: number }[]; box?: PlacedBox }[] =
    sortedPolygons.map((polygon) => {
      const points = polygon.corners.map(toScreen)
      const first = points[0]
      const selected = selection?.polygon === polygon.id
      if (first && (selected || widthOf(points) >= LABEL_ROOM)) {
        const estWidth = Math.max(polygon.label.length * 7.2 + 8, 40)
        return {
          polygon,
          points,
          box: { left: first.x + 8, right: first.x + 8 + estWidth, top: first.y - 22, bottom: first.y - 6 },
        }
      }
      return { polygon, points }
    })

  const xLabels: { x: number; sx: number; anchor: "start" | "end"; text: string }[] = []
  let lastXRight = 28
  for (const x of lines.xs) {
    const sx = toScreen({ x, z: 0 }).x
    if (sx < 28 || sx > size.width - 4) continue
    const text = x.toLocaleString("en")
    const estWidth = text.length * 6.8 + 6
    if (sx + 4 + estWidth <= size.width - 4 && sx + 4 >= lastXRight + 6) {
      xLabels.push({ x, sx: sx + 4, anchor: "start", text })
      lastXRight = sx + 4 + estWidth
    } else if (sx - 4 - estWidth >= lastXRight + 6 && sx - 4 <= size.width - 4) {
      xLabels.push({ x, sx: sx - 4, anchor: "end", text })
      lastXRight = sx - 4
    }
  }

  return (
    <div
      ref={frame}
      data-slot="plan-view"
      className={cn("relative min-h-64 min-w-0 flex-1 overflow-hidden bg-card", className)}
    >
      <svg
        role="group"
        aria-label={label}
        width={size.width}
        height={size.height}
        className="block touch-none select-none"
        onPointerDown={(event) => {
          if (event.target !== event.currentTarget) return
          event.currentTarget.setPointerCapture(event.pointerId)
          drag.current = { kind: "pan", from: { x: event.clientX, z: event.clientY }, view }
          onSelect(null)
        }}
        onPointerMove={onPointerMove}
        onPointerUp={() => (drag.current = null)}
        onPointerCancel={() => (drag.current = null)}
      >
        <g aria-hidden className="pointer-events-none">
          {lines.xs.map((x) => (
            <line
              key={`x${x}`}
              x1={toScreen({ x, z: 0 }).x}
              x2={toScreen({ x, z: 0 }).x}
              y1={0}
              y2={size.height}
              className={x === 0 ? "stroke-input" : "stroke-border"}
            />
          ))}
          {lines.zs.map((z) => (
            <line
              key={`z${z}`}
              y1={toScreen({ x: 0, z }).y}
              y2={toScreen({ x: 0, z }).y}
              x1={0}
              x2={size.width}
              className={z === 0 ? "stroke-input" : "stroke-border"}
            />
          ))}
          {xLabels.map((entry) => (
            <text
              key={`tx${entry.x}`}
              x={entry.sx}
              y={12}
              textAnchor={entry.anchor}
              className="fill-muted-foreground text-caption tnum"
            >
              {entry.text}
            </text>
          ))}
          {lines.zs.map((z) => {
            const sy = toScreen({ x: 0, z }).y
            if (sy - 4 < 18 || sy - 4 > size.height - 4) return null
            return (
              <text key={`tz${z}`} x={4} y={sy - 4} className="fill-muted-foreground text-caption tnum">
                {z.toLocaleString("en")}
              </text>
            )
          })}
        </g>
        {circles.map((circle) => {
          const centre = toScreen(circle.centre)
          const radius = (circle.diameter / 2) * view.scale
          return (
            <g key={circle.id} aria-label={circle.label} className="pointer-events-none">
              <circle
                cx={centre.x}
                cy={centre.y}
                r={radius}
                className="fill-none stroke-muted-foreground"
                strokeDasharray="6 4"
              />
              <circle cx={centre.x} cy={centre.y} r={3} className="fill-muted-foreground" />
              {2 * radius >= LABEL_ROOM ? (
                <text x={centre.x + 8} y={centre.y - radius - 6} className="fill-muted-foreground text-caption">
                  {circle.label}
                </text>
              ) : null}
            </g>
          )
        })}
        {polygonLabels.map(({ polygon, points, box }) => {
          const selected = selection?.polygon === polygon.id
          const first = points[0]
          return (
            <g key={polygon.id} data-polygon={polygon.id}>
              <polygon
                points={points.map((point) => `${point.x},${point.y}`).join(" ")}
                className={cn(
                  "cursor-pointer",
                  selected ? "fill-primary/15 stroke-primary" : "fill-foreground/5 stroke-foreground/60",
                )}
                strokeWidth={selected ? 2 : 1}
                onPointerDown={() => onSelect({ polygon: polygon.id })}
              />
              {first && box ? (
                <text
                  x={first.x + 8}
                  y={first.y - 8}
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
              {selected ? (
                <g data-corners-for={polygon.id}>
                  {points.map((point, index) => {
                    const corner = polygon.corners[index]
                    const held = selection?.corner === index
                    const locked = disabled || polygon.disabled === true
                    return (
                      <g
                        key={index}
                        role="button"
                        tabIndex={locked ? -1 : 0}
                        data-corner={index}
                        aria-label={t("steward.settings-kit.plan-corner", {
                          index: index + 1,
                          area: polygon.label,
                          x: corner?.x ?? 0,
                          z: corner?.z ?? 0,
                        })}
                        aria-pressed={held}
                        className="cursor-move outline-none focus-visible:[&>circle:last-child]:stroke-ring focus-visible:[&>circle:last-child]:stroke-2"
                        onFocus={() => onSelect({ polygon: polygon.id, corner: index })}
                        onKeyDown={(event) => onCornerKey(event, polygon, index)}
                        onPointerDown={(event) => {
                          if (locked) return
                          event.stopPropagation()
                          event.currentTarget.ownerSVGElement?.setPointerCapture(event.pointerId)
                          drag.current = { kind: "corner", polygon: polygon.id, corner: index }
                          onSelect({ polygon: polygon.id, corner: index })
                        }}
                      >
                        <circle cx={point.x} cy={point.y} r={12} className="fill-transparent" />
                        <circle
                          cx={point.x}
                          cy={point.y}
                          r={held ? 6 : 5}
                          className={held ? "fill-primary stroke-foreground" : "fill-background stroke-primary"}
                          strokeWidth={2}
                        />
                      </g>
                    )
                  })}
                </g>
              ) : null}
            </g>
          )
        })}
        {(() => {
          const placed: PlacedBox[] = polygonLabels.flatMap((entry) => (entry.box ? [entry.box] : []))
          const labelHeight = 16
          const margin = 8
          const markerPoints = markers.map((marker) => ({ marker, at: toScreen(marker.at) }))
          for (const { at } of markerPoints) {
            placed.push({ left: at.x - 5, right: at.x + 5, top: at.y - 5, bottom: at.y + 5 })
          }
          const overlaps = (candidate: PlacedBox) =>
            placed.some(
              (box) =>
                candidate.left < box.right + 4 &&
                candidate.right + 4 > box.left &&
                candidate.top < box.bottom + 2 &&
                candidate.bottom + 2 > box.top,
            )
          const inBounds = (candidate: PlacedBox) =>
            candidate.left >= margin &&
            candidate.right <= size.width - margin &&
            candidate.top >= margin &&
            candidate.bottom <= size.height - margin
          const boxFor = (lx: number, ly: number, anchor: "start" | "end" | "middle", estWidth: number): PlacedBox => {
            const left = anchor === "start" ? lx : anchor === "end" ? lx - estWidth : lx - estWidth / 2
            return { left, right: left + estWidth, top: ly - labelHeight, bottom: ly }
          }
          return markerPoints.map(({ marker, at }) => {
            const estWidth = Math.max(marker.label.length * 7.6 + 8, 48)
            const clampMidX = Math.min(Math.max(at.x, estWidth / 2 + margin), size.width - estWidth / 2 - margin)
            const clampY = (y: number) => Math.min(Math.max(y, labelHeight + margin), size.height - margin)
            const candidates: { lx: number; ly: number; anchor: "start" | "end" | "middle" }[] = [
              { lx: at.x + 8, ly: clampY(at.y + 4), anchor: "start" },
              { lx: at.x - 8, ly: clampY(at.y + 4), anchor: "end" },
              { lx: clampMidX, ly: clampY(at.y - 10), anchor: "middle" },
              { lx: clampMidX, ly: clampY(at.y + 18), anchor: "middle" },
            ]
            for (let k = 1; k <= 8; k++) {
              const offset = k * (labelHeight + 3)
              candidates.push({ lx: clampMidX, ly: clampY(at.y - 10 - offset), anchor: "middle" })
              candidates.push({ lx: clampMidX, ly: clampY(at.y + 18 + offset), anchor: "middle" })
              candidates.push({ lx: at.x + 8, ly: clampY(at.y + 4 + offset), anchor: "start" })
              candidates.push({ lx: at.x - 8, ly: clampY(at.y + 4 - offset), anchor: "end" })
            }
            const chosenPlacement =
              candidates.find((cand) => {
                const b = boxFor(cand.lx, cand.ly, cand.anchor, estWidth)
                return inBounds(b) && !overlaps(b)
              }) ??
              candidates.find((cand) => !overlaps(boxFor(cand.lx, cand.ly, cand.anchor, estWidth))) ??
              candidates[0]
            placed.push(boxFor(chosenPlacement.lx, chosenPlacement.ly, chosenPlacement.anchor, estWidth))
            return (
              <g key={marker.id} aria-label={marker.label} className="pointer-events-none">
                <rect x={at.x - 4} y={at.y - 4} width={8} height={8} className="fill-foreground" />
                <text
                  x={chosenPlacement.lx}
                  y={chosenPlacement.ly}
                  textAnchor={chosenPlacement.anchor}
                  strokeWidth={3}
                  style={{ paintOrder: "stroke" }}
                  className="fill-foreground stroke-card text-caption"
                >
                  {marker.label}
                </text>
              </g>
            )
          })
        })()}
      </svg>
      <Toolbar
        aria-label={t("steward.settings-kit.plan-view")}
        className="absolute right-2 bottom-2 rounded-lg border border-border bg-popover p-1 shadow-sm"
      >
        <ToolbarButton
          label={t("steward.settings-kit.plan-zoom-out")}
          size="icon-sm"
          variant="ghost"
          onClick={() => zoom(1 / 1.5)}
        >
          <MinusIcon aria-hidden />
        </ToolbarButton>
        <ToolbarButton
          label={t("steward.settings-kit.plan-zoom-in")}
          size="icon-sm"
          variant="ghost"
          onClick={() => zoom(1.5)}
        >
          <PlusIcon aria-hidden />
        </ToolbarButton>
        <Button type="button" size="sm" variant="ghost" onClick={() => setView(null)}>
          {t("steward.settings-kit.plan-fit")}
        </Button>
      </Toolbar>
    </div>
  )
}
