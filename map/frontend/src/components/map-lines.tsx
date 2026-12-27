import type { MouseEvent as ReactMouseEvent } from "react"
import type { BorderInfo, StationMarker, Viewport } from "@/lib/types"
import { worldToScreen } from "@/lib/viewport"

export interface MapLinesProps {
  viewport: Viewport
  border: BorderInfo | null
  nextBorder: BorderInfo | null
  rails: [number, number][][]
  stations?: readonly StationMarker[]
  offsets?: ReadonlyMap<string, [number, number]>
  onBorderHover: (clientX: number, clientY: number) => void
  onBorderLeave: () => void
}

function toPath(
  points: readonly [number, number][],
  viewport: Viewport,
  close: boolean,
  stationShifts?: readonly { x: number; z: number; dx: number; dy: number }[],
): string {
  if (points.length === 0) return ""
  const parts = points.map(([x, z]) => {
    let [sx, sz] = worldToScreen(x, z, viewport)
    if (stationShifts) {
      for (let i = 0; i < stationShifts.length; i++) {
        const s = stationShifts[i]
        if (Math.abs(x - s.x) < 0.5 && Math.abs(z - s.z) < 0.5) {
          sx += s.dx
          sz += s.dy
          break
        }
      }
    }
    return `${sx.toFixed(1)} ${sz.toFixed(1)}`
  })
  return `M${parts.join("L")}${close ? "Z" : ""}`
}

function segmentIntersectsViewport(
  x0: number,
  y0: number,
  x1: number,
  y1: number,
  width: number,
  height: number,
): boolean {
  if (width <= 0 || height <= 0) return false
  const dx = x1 - x0
  const dy = y1 - y0
  let t0 = 0
  let t1 = 1
  const checks: [number, number][] = [
    [-dx, x0],
    [dx, width - x0],
    [-dy, y0],
    [dy, height - y0],
  ]
  for (const [p, q] of checks) {
    if (Math.abs(p) < 1e-9) {
      if (q < 0) return false
    } else {
      const r = q / p
      if (p < 0) {
        if (r > t1) return false
        if (r > t0) t0 = r
      } else {
        if (r < t0) return false
        if (r < t1) t1 = r
      }
    }
  }
  return t0 <= t1
}

/** Returns whether any edge of {@code points} intersects the visible viewport rectangle. */
export function isBorderLineVisible(points: readonly [number, number][], viewport: Viewport): boolean {
  if (points.length < 2) return false
  for (let i = 0; i < points.length; i++) {
    const [ax, az] = points[i]
    const [bx, bz] = points[(i + 1) % points.length]
    const [x0, y0] = worldToScreen(ax, az, viewport)
    const [x1, y1] = worldToScreen(bx, bz, viewport)
    if (segmentIntersectsViewport(x0, y0, x1, y1, viewport.width, viewport.height)) {
      return true
    }
  }
  return false
}

/** Draws next-border preview, rails and active border lines in one SVG layer. */
export function MapLines({
  viewport,
  border,
  nextBorder,
  rails,
  stations,
  offsets,
  onBorderHover,
  onBorderLeave,
}: MapLinesProps) {
  const activePath = border ? toPath(border.points, viewport, true) : ""
  const nextPath = nextBorder ? toPath(nextBorder.points, viewport, true) : ""
  const nextLineVisible = nextBorder ? isBorderLineVisible(nextBorder.points, viewport) : false
  const stationShifts: { x: number; z: number; dx: number; dy: number }[] = []
  if (stations && offsets) {
    for (const st of stations) {
      const delta = offsets.get(`station:${st.id}`)
      if (delta && Math.hypot(delta[0], delta[1]) > 1e-4) {
        stationShifts.push({ x: st.x, z: st.z, dx: delta[0], dy: delta[1] })
      }
    }
  }

  const handleMove = (event: ReactMouseEvent<SVGPathElement>) => {
    onBorderHover(event.clientX, event.clientY)
  }

  return (
    <svg className="map-layer map-svg" aria-hidden="true">
      {activePath && nextPath && nextLineVisible ? (
        <path className="map-next-fade" d={`${nextPath}${activePath}`} fillRule="evenodd" fill="var(--map-next-fill)" />
      ) : null}

      <g>
        {rails.map((line, idx) => {
          const d = toPath(line, viewport, false, stationShifts.length > 0 ? stationShifts : undefined)
          if (!d) return null
          return (
            <g key={idx}>
              <path
                className="map-line"
                d={d}
                stroke="var(--outline)"
                strokeOpacity={0.75}
                strokeWidth={6}
                strokeLinejoin="round"
                strokeLinecap="round"
              />
              <path
                className="map-line"
                d={d}
                stroke="var(--primary-text)"
                strokeWidth={3}
                strokeLinejoin="round"
                strokeLinecap="round"
              />
            </g>
          )
        })}
      </g>

      {nextPath ? (
        <g className="map-next-fade" data-layer="next-border">
          <path className="map-line" d={nextPath} stroke="var(--outline)" strokeOpacity={0.5} strokeWidth={4} />
          <path
            className="map-line"
            d={nextPath}
            stroke="var(--foreground)"
            strokeOpacity={0.75}
            strokeWidth={1.5}
            strokeDasharray="8 6"
          />
        </g>
      ) : null}

      {activePath ? (
        <g data-layer="active-border">
          <path className="map-line" d={activePath} stroke="var(--outline)" strokeOpacity={0.7} strokeWidth={5} />
          <path className="map-line" d={activePath} stroke="var(--foreground)" strokeWidth={2} />
          <path
            className="map-border-hit"
            data-hit="active-border"
            d={activePath}
            onMouseMove={handleMove}
            onMouseEnter={handleMove}
            onMouseLeave={onBorderLeave}
          />
        </g>
      ) : null}
    </svg>
  )
}
