import {
  LABEL_ROOM,
  widthOf,
  type PlanCircle,
  type PlanMarker,
  type PlanPoint,
  type PlanPolygon,
  type PlanSelection,
  type PlanSize as Size,
  type PlanSquare,
  type PlanViewState as View,
} from "@/components/steward/settings-kit/plan-view-parts"

export type PlacedBox = { left: number; right: number; top: number; bottom: number }

export type PolygonLabelPlacement = {
  x: number
  y: number
  anchor: "start" | "middle" | "end"
  baseline: "auto" | "central"
}

function boxesOverlap(a: PlacedBox, b: PlacedBox): boolean {
  return a.left < b.right + 4 && a.right + 4 > b.left && a.top < b.bottom + 2 && a.bottom + 2 > b.top
}

/** Projects editable polygons to screen coordinates and computes collision-free label placements. */
export function computePolygonLabels(
  sortedPolygons: PlanPolygon[],
  selection: PlanSelection,
  toScreen: (point: PlanPoint) => { x: number; y: number },
  viewportHeight = Infinity,
): { polygon: PlanPolygon; points: { x: number; y: number }[]; box?: PlacedBox; label?: PolygonLabelPlacement }[] {
  const placed: PlacedBox[] = []
  return sortedPolygons.map((polygon) => {
    const points = polygon.corners.map(toScreen)
    const selected = selection?.polygon === polygon.id
    if (points.length > 0 && (selected || widthOf(points) >= LABEL_ROOM)) {
      const xs = points.map((point) => point.x)
      const ys = points.map((point) => point.y)
      const minX = Math.min(...xs)
      const maxX = Math.max(...xs)
      const minY = Math.min(...ys)
      const maxY = Math.max(...ys)
      const boxW = maxX - minX
      const boxH = maxY - minY
      const estWidth = Math.max(polygon.label.length * 7.2 + 8, 40)
      const lx = (minX + maxX) / 2
      const cx = xs.reduce((sum, v) => sum + v, 0) / points.length
      const cy = ys.reduce((sum, v) => sum + v, 0) / points.length
      const candidates: { label: PolygonLabelPlacement; box: PlacedBox; inBounds: boolean }[] = []
      if (boxW >= estWidth + 28 && boxH >= 40) {
        candidates.push({
          label: { x: cx, y: cy, anchor: "middle", baseline: "central" },
          box: { left: cx - estWidth / 2, right: cx + estWidth / 2, top: cy - 8, bottom: cy + 8 },
          inBounds: cy - 8 >= 20 && cy + 8 <= viewportHeight - 6,
        })
      }
      const aboveY = minY - 24
      candidates.push({
        label: { x: lx, y: aboveY, anchor: "middle", baseline: "auto" },
        box: { left: lx - estWidth / 2, right: lx + estWidth / 2, top: aboveY - 14, bottom: aboveY + 2 },
        inBounds: aboveY - 14 >= 20 && aboveY + 2 <= viewportHeight - 6,
      })
      const belowY = maxY + 26
      candidates.push({
        label: { x: lx, y: belowY, anchor: "middle", baseline: "auto" },
        box: { left: lx - estWidth / 2, right: lx + estWidth / 2, top: belowY - 14, bottom: belowY + 2 },
        inBounds: belowY - 14 >= 20 && belowY + 2 <= viewportHeight - 6,
      })
      const insideTopY = minY + 18
      candidates.push({
        label: { x: lx, y: insideTopY, anchor: "middle", baseline: "auto" },
        box: { left: lx - estWidth / 2, right: lx + estWidth / 2, top: insideTopY - 14, bottom: insideTopY + 2 },
        inBounds: insideTopY - 14 >= 20 && insideTopY + 2 <= viewportHeight - 6,
      })
      const chosen =
        candidates.find((c) => c.inBounds && !placed.some((other) => boxesOverlap(c.box, other))) ??
        candidates.find((c) => c.inBounds) ??
        candidates.find((c) => !placed.some((other) => boxesOverlap(c.box, other))) ??
        candidates[0]
      placed.push(chosen.box)
      return { polygon, points, label: chosen.label, box: chosen.box }
    }
    return { polygon, points }
  })
}

/** Places non-overlapping X-axis grid labels along the top edge of the canvas. */
export function computeXLabels(
  xs: number[],
  width: number,
  toScreen: (point: PlanPoint) => { x: number; y: number },
): { x: number; sx: number; anchor: "start" | "end"; text: string }[] {
  const result: { x: number; sx: number; anchor: "start" | "end"; text: string }[] = []
  let lastXRight = 28
  for (const x of xs) {
    const sx = toScreen({ x, z: 0 }).x
    if (sx < 28 || sx > width - 4) continue
    const text = x.toLocaleString("en")
    const estWidth = text.length * 6.8 + 6
    if (sx + 4 + estWidth <= width - 4 && sx + 4 >= lastXRight + 6) {
      result.push({ x, sx: sx + 4, anchor: "start", text })
      lastXRight = sx + 4 + estWidth
    } else if (sx - 4 - estWidth >= lastXRight + 6 && sx - 4 <= width - 4) {
      result.push({ x, sx: sx - 4, anchor: "end", text })
      lastXRight = sx - 4
    }
  }
  return result
}

/** Static SVG backdrop layers: grid lines, axis labels, Start border squares, circles and read-only context shapes. */
export function PlanBackdropLayers({
  lines,
  xLabels,
  size,
  view,
  hasBackdrop,
  squares,
  circles,
  contextPolygons,
  contextMarkers,
  toScreen,
}: {
  lines: { xs: number[]; zs: number[] }
  xLabels: { x: number; sx: number; anchor: "start" | "middle" | "end"; text: string }[]
  size: Size
  view: View
  hasBackdrop: boolean
  squares: PlanSquare[]
  circles: PlanCircle[]
  contextPolygons: PlanPolygon[]
  contextMarkers: PlanMarker[]
  toScreen: (point: PlanPoint) => { x: number; y: number }
}) {
  return (
    <>
      <g aria-hidden className="pointer-events-none">
        {lines.xs.map((x) => (
          <line
            key={`x${x}`}
            x1={toScreen({ x, z: 0 }).x}
            x2={toScreen({ x, z: 0 }).x}
            y1={0}
            y2={size.height}
            className={x === 0 ? "stroke-input" : "stroke-border"}
            opacity={hasBackdrop ? 0.5 : 1}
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
            opacity={hasBackdrop ? 0.5 : 1}
          />
        ))}
        {xLabels.map((entry) => (
          <text
            key={`tx${entry.x}`}
            x={entry.sx}
            y={12}
            textAnchor={entry.anchor}
            strokeWidth={3}
            style={{ paintOrder: "stroke" }}
            className="fill-muted-foreground stroke-card text-caption tnum"
          >
            {entry.text}
          </text>
        ))}
        {lines.zs.map((z) => {
          const sy = toScreen({ x: 0, z }).y
          if (sy - 4 < 18 || sy - 4 > size.height - 4) return null
          return (
            <text
              key={`tz${z}`}
              x={4}
              y={sy - 4}
              strokeWidth={3}
              style={{ paintOrder: "stroke" }}
              className="fill-muted-foreground stroke-card text-caption tnum"
            >
              {z.toLocaleString("en")}
            </text>
          )
        })}
      </g>

      {/* Square Start border (Minecraft world border is a square, never a circle). */}
      {squares.map((square) => {
        const half = square.diameter / 2
        const topLeft = toScreen({ x: square.centre.x - half, z: square.centre.z - half })
        const side = square.diameter * view.scale
        const centre = toScreen(square.centre)
        return (
          <g key={square.id} data-square-border={square.id} aria-label={square.label} className="pointer-events-none">
            <rect
              x={topLeft.x}
              y={topLeft.y}
              width={side}
              height={side}
              className="fill-none stroke-border-strong"
              strokeWidth={1.5}
            />
            <circle cx={centre.x} cy={centre.y} r={3} className="fill-muted-foreground" />
            {side >= LABEL_ROOM ? (
              <text
                x={topLeft.x + 8}
                y={topLeft.y - 6}
                strokeWidth={3}
                style={{ paintOrder: "stroke" }}
                className="fill-muted-foreground stroke-card text-caption"
              >
                {square.label}
              </text>
            ) : null}
          </g>
        )
      })}

      {/* Legacy circles retained for any direct PlanView caller. */}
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

      {/* Read-only dashed context polygons (e.g. saved Protected areas on Border). */}
      {contextPolygons.map((polygon) => {
        const points = polygon.corners.map(toScreen)
        const first = points[0]
        return (
          <g key={`ctx-${polygon.id}`} data-context-polygon={polygon.id} className="pointer-events-none">
            <polygon
              points={points.map((point) => `${point.x},${point.y}`).join(" ")}
              className="fill-foreground/5 stroke-muted-foreground"
              strokeDasharray="6 4"
              strokeWidth={1}
            />
            {first && widthOf(points) >= LABEL_ROOM ? (
              <text
                x={first.x + 8}
                y={first.y - 8}
                strokeWidth={3}
                style={{ paintOrder: "stroke" }}
                className="fill-muted-foreground stroke-card text-caption"
              >
                {polygon.label}
              </text>
            ) : null}
          </g>
        )
      })}

      {/* Read-only context markers (e.g. saved Spawn point on Border). */}
      {contextMarkers.map((marker) => {
        const at = toScreen(marker.at)
        return (
          <g
            key={`ctx-m-${marker.id}`}
            data-context-marker={marker.id}
            aria-label={marker.label}
            className="pointer-events-none"
          >
            <rect x={at.x - 3.5} y={at.y - 3.5} width={7} height={7} className="fill-muted-foreground" />
            <text
              x={at.x + 8}
              y={at.y + 4}
              strokeWidth={3}
              style={{ paintOrder: "stroke" }}
              className="fill-muted-foreground stroke-card text-caption"
            >
              {marker.label}
            </text>
          </g>
        )
      })}
    </>
  )
}
