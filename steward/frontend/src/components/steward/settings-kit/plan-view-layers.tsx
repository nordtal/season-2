import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import {
  LABEL_ROOM,
  PLAN_SAFE_LEFT,
  PLAN_SAFE_MARGIN,
  PLAN_SAFE_TOP,
  boxesOverlap,
  chromeObstacles,
  widthOf,
  withinSafeBounds,
  type PlacedBox,
  type PlanCircle,
  type PlanMarker,
  type PlanPoint,
  type PlanPolygon,
  type PlanSelection,
  type PlanSize as Size,
  type PlanSquare,
  type PlanViewState as View,
} from "@/components/steward/settings-kit/plan-view-parts"

export { PLAN_SAFE_LEFT, PLAN_SAFE_MARGIN, PLAN_SAFE_TOP, chromeObstacles, type PlacedBox }

export type PolygonLabelPlacement = {
  x: number
  y: number
  anchor: "start" | "middle" | "end"
  baseline: "auto" | "central"
}

/** Projects editable polygons to screen coordinates and computes collision-free label placements. */
export function computePolygonLabels(
  sortedPolygons: PlanPolygon[],
  selection: PlanSelection,
  toScreen: (point: PlanPoint) => { x: number; y: number },
  viewport: Size | number = Infinity,
  hasSquares = false,
): { polygon: PlanPolygon; points: { x: number; y: number }[]; box?: PlacedBox; label?: PolygonLabelPlacement }[] {
  const size: Size = typeof viewport === "number" ? { width: Infinity, height: viewport } : viewport
  const placed: PlacedBox[] = [...chromeObstacles(size, hasSquares)]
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
      const clampCenterX = (x: number) =>
        Number.isFinite(size.width)
          ? Math.min(
              Math.max(x, PLAN_SAFE_LEFT + estWidth / 2),
              Math.max(PLAN_SAFE_LEFT + estWidth / 2, size.width - PLAN_SAFE_MARGIN - estWidth / 2),
            )
          : x
      const lx = clampCenterX((minX + maxX) / 2)
      const cx = clampCenterX(xs.reduce((sum, v) => sum + v, 0) / points.length)
      const cy = ys.reduce((sum, v) => sum + v, 0) / points.length
      const candidates: { label: PolygonLabelPlacement; box: PlacedBox; inBounds: boolean }[] = []
      const pushCandidate = (x: number, y: number, baseline: "auto" | "central") => {
        const box: PlacedBox =
          baseline === "central"
            ? { left: x - estWidth / 2, right: x + estWidth / 2, top: y - 8, bottom: y + 8 }
            : { left: x - estWidth / 2, right: x + estWidth / 2, top: y - 14, bottom: y + 2 }
        candidates.push({
          label: { x, y, anchor: "middle", baseline },
          box,
          inBounds: withinSafeBounds(box, size),
        })
      }
      if (boxW >= estWidth + 28 && boxH >= 40) {
        pushCandidate(cx, cy, "central")
      }
      pushCandidate(lx, minY - 24, "auto")
      pushCandidate(lx, maxY + 26, "auto")
      pushCandidate(lx, minY + 18, "auto")
      pushCandidate(lx, maxY - 12, "auto")
      if (Number.isFinite(size.height)) {
        const safeAboveChrome = Math.max(PLAN_SAFE_TOP + 14, Math.min(cy, size.height - 54))
        pushCandidate(lx, safeAboveChrome, "auto")
        pushCandidate(clampCenterX(minX + estWidth / 2 + 6), safeAboveChrome, "auto")
      }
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
        const labelX = Math.max(PLAN_SAFE_LEFT, topLeft.x + 8)
        const labelY = topLeft.y - 6 < PLAN_SAFE_TOP + 12 ? topLeft.y + 14 : topLeft.y - 6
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
                x={labelX}
                y={labelY}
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
        const estWidth = Math.max(polygon.label.length * 7.2 + 8, 40)
        const labelX = first
          ? Math.min(
              Math.max(first.x + 8, PLAN_SAFE_LEFT),
              Math.max(PLAN_SAFE_LEFT, size.width - PLAN_SAFE_MARGIN - estWidth),
            )
          : PLAN_SAFE_LEFT
        const labelY = first
          ? Math.min(Math.max(first.y - 8, PLAN_SAFE_TOP + 12), Math.max(PLAN_SAFE_TOP + 12, size.height - 52))
          : PLAN_SAFE_TOP + 12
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
                x={labelX}
                y={labelY}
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
        const estWidth = Math.max(marker.label.length * 7.2 + 8, 44)
        const labelX = Math.min(
          Math.max(at.x + 8, PLAN_SAFE_LEFT),
          Math.max(PLAN_SAFE_LEFT, size.width - PLAN_SAFE_MARGIN - estWidth),
        )
        const labelY = Math.min(Math.max(at.y + 4, PLAN_SAFE_TOP + 12), Math.max(PLAN_SAFE_TOP + 12, size.height - 52))
        return (
          <g
            key={`ctx-m-${marker.id}`}
            data-context-marker={marker.id}
            aria-label={marker.label}
            className="pointer-events-none"
          >
            <rect x={at.x - 3.5} y={at.y - 3.5} width={7} height={7} className="fill-muted-foreground" />
            <text
              x={labelX}
              y={labelY}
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

/** Renders one editable or live-preview polygon outline with its optional name and 3D Y-height caption. */
export function PlanPolygonShape({
  polygon,
  points,
  labelPos,
  selected,
  onSelect,
}: {
  polygon: PlanPolygon
  points: { x: number; y: number }[]
  labelPos?: PolygonLabelPlacement
  selected: boolean
  onSelect: () => void
}) {
  const heightLabel = polygon.heights
    ? t("steward.game.game-draft-height", { bottom: polygon.heights.bottom, top: polygon.heights.top })
    : null
  return (
    <g
      data-polygon={polygon.id}
      data-invalid-polygon={polygon.invalid ? "true" : undefined}
      data-warning-polygon={polygon.warning ? "true" : undefined}
      data-live-polygon={polygon.live ? "true" : undefined}
    >
      <polygon
        points={points.map((point) => `${point.x},${point.y}`).join(" ")}
        className={cn(
          "cursor-pointer",
          polygon.invalid
            ? "fill-destructive/15 stroke-destructive"
            : polygon.warning
              ? selected || polygon.live
                ? "fill-primary/15 stroke-warning"
                : "fill-foreground/5 stroke-warning"
              : selected || polygon.live
                ? "fill-primary/15 stroke-primary"
                : "fill-foreground/5 stroke-foreground/60",
        )}
        strokeWidth={selected || polygon.live || polygon.invalid ? 2 : 1}
        onPointerDown={onSelect}
      />
      {labelPos ? (
        <>
          <text
            x={labelPos.x}
            y={labelPos.y}
            textAnchor={labelPos.anchor}
            dominantBaseline={labelPos.baseline}
            strokeWidth={3}
            style={{ paintOrder: "stroke" }}
            className={cn(
              "pointer-events-none stroke-card text-caption",
              polygon.invalid
                ? "fill-destructive-text"
                : selected || polygon.live
                  ? "fill-primary-text"
                  : "fill-foreground",
            )}
          >
            {polygon.label}
          </text>
          {heightLabel ? (
            <text
              x={labelPos.x}
              y={labelPos.y + 13}
              textAnchor={labelPos.anchor}
              dominantBaseline={labelPos.baseline}
              strokeWidth={3}
              style={{ paintOrder: "stroke" }}
              className={cn(
                "pointer-events-none stroke-card text-badge tnum",
                polygon.invalid ? "fill-destructive-text" : "fill-muted-foreground",
              )}
            >
              {heightLabel}
            </text>
          ) : null}
        </>
      ) : null}
    </g>
  )
}
