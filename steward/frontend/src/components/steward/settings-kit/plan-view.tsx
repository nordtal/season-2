import { Button } from "@/components/ui/button"
import { MinusIcon, PlusIcon } from "@/components/ui/icons"
import { useEffect, useMemo, useRef, useState, type KeyboardEvent, type PointerEvent } from "react"

import { Toolbar, ToolbarButton } from "@/components/steward/toolbar"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

export type PlanPoint = { x: number; z: number }

export type PlanCircle = { id: string; label: string; centre: PlanPoint; diameter: number }

export type PlanPolygon = { id: string; label: string; corners: PlanPoint[] }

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

  useEffect(() => {
    const element = frame.current
    if (element === null || typeof ResizeObserver === "undefined") return undefined
    const observer = new ResizeObserver(([entry]) => {
      if (entry) setSize({ width: entry.contentRect.width, height: entry.contentRect.height })
    })
    observer.observe(element)
    return () => observer.disconnect()
  }, [])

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
    if (disabled) return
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
        onWheel={(event) => zoom(event.deltaY < 0 ? 1.2 : 1 / 1.2)}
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
          {lines.xs.map((x) => (
            <text
              key={`tx${x}`}
              x={toScreen({ x, z: 0 }).x + 4}
              y={12}
              className="fill-muted-foreground text-caption tnum"
            >
              {x.toLocaleString("en")}
            </text>
          ))}
          {lines.zs.map((z) => (
            <text
              key={`tz${z}`}
              x={4}
              y={toScreen({ x: 0, z }).y - 4}
              className="fill-muted-foreground text-caption tnum"
            >
              {z.toLocaleString("en")}
            </text>
          ))}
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
        {polygons.map((polygon) => {
          const selected = selection?.polygon === polygon.id
          const points = polygon.corners.map(toScreen)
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
              {first && (selected || widthOf(points) >= LABEL_ROOM) ? (
                <text
                  x={first.x + 8}
                  y={first.y - 8}
                  className={cn("pointer-events-none text-caption", selected ? "fill-primary-text" : "fill-foreground")}
                >
                  {polygon.label}
                </text>
              ) : null}
              {selected
                ? points.map((point, index) => {
                    const corner = polygon.corners[index]
                    const held = selection.corner === index
                    return (
                      <g
                        key={index}
                        role="button"
                        tabIndex={disabled ? -1 : 0}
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
                          if (disabled) return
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
                  })
                : null}
            </g>
          )
        })}
        {(() => {
          type PlacedBox = { left: number; right: number; top: number; bottom: number }
          const placed: PlacedBox[] = []
          const labelHeight = 14
          const margin = 8
          return markers.map((marker) => {
            const at = toScreen(marker.at)
            const estWidth = Math.max(marker.label.length * 6.5, 40)
            let anchor: "start" | "end" | "middle" = "start"
            let lx = at.x + 8
            let ly = at.y + 4
            if (lx + estWidth > size.width - margin) {
              if (at.x - 8 - estWidth >= margin) {
                anchor = "end"
                lx = at.x - 8
              } else {
                anchor = "middle"
                lx = Math.min(Math.max(at.x, estWidth / 2 + margin), size.width - estWidth / 2 - margin)
                ly = at.y - 10
              }
            }
            const left = anchor === "start" ? lx : anchor === "end" ? lx - estWidth : lx - estWidth / 2
            const right = left + estWidth
            ly = Math.min(Math.max(ly, labelHeight + margin), size.height - margin)
            const collides = (y: number) =>
              placed.some(
                (box) => left < box.right + 4 && right + 4 > box.left && y - labelHeight < box.bottom && y > box.top,
              )
            for (let stepIdx = 0; stepIdx < 6 && collides(ly); stepIdx++) {
              const down = ly + labelHeight + 2
              const up = ly - labelHeight - 2
              if (down <= size.height - margin) ly = down
              else if (up >= labelHeight + margin) ly = up
              else break
            }
            placed.push({ left, right, top: ly - labelHeight, bottom: ly })
            return (
              <g key={marker.id} aria-label={marker.label} className="pointer-events-none">
                <rect x={at.x - 4} y={at.y - 4} width={8} height={8} className="fill-foreground" />
                <text x={lx} y={ly} textAnchor={anchor} className="fill-foreground text-caption">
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
