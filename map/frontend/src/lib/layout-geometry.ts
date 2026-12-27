import type { BoundedSpotResult } from "./layout-search"
import { findSpotBounded, MAX_CANDIDATE_PROBES } from "./layout-search"
import type { BorderInfo, LivePlayer, PlayerCluster, Point2 } from "./types"
import type { BoxBounds } from "./viewport"
import { polygonBounds } from "./viewport"

export { findSpotBounded, MAX_CANDIDATE_PROBES }
export type { BoundedSpotResult }

export interface SeparableMarker {
  id: string
  x: number
  y: number
  width: number
  height: number
  offsetX?: number
  offsetY?: number
  weight: number
}

export interface PositionedMarker {
  id: string
  x: number
  y: number
}

export interface SeparationRect {
  left: number
  top: number
  right: number
  bottom: number
}

export interface PlacedObstacle {
  id: string
  hitRect: SeparationRect
  visRect: SeparationRect
  centerX: number
  centerY: number
  rank: number
}

export interface ClampBounds {
  minX: number
  maxX: number
  minY: number
  maxY: number
}

export interface BorderScreenBox {
  left: number
  top: number
  right: number
  bottom: number
  clampActive: boolean
  worldBox: BoxBounds
  worldPoints: readonly [number, number][]
}

export interface MovableNode {
  id: string
  baseX: number
  baseY: number
  x: number
  y: number
  width: number
  height: number
  visWidth: number
  visHeight: number
  offsetX?: number
  offsetY?: number
  insideBorder: boolean
  bounds: ClampBounds | null
}

const GOLDEN_ANGLE = 2.399963229728653
const FINE_GAP = 4
const COARSE_MIN_TARGET = 40
const COARSE_GAP = 2
const BORDER_CLAMP_MIN_SPAN = 100
const NAME_MEASURE_FONT = '500 12px "Inter Variable", Inter, ui-sans-serif, system-ui, sans-serif'

const nameWidthCache = new Map<string, number>()
let measureCtx: CanvasRenderingContext2D | null | undefined

/** Clears cached player name widths so font load changes or unit tests re-measure cleanly. */
export function clearPlayerPillWidthCache(): void {
  nameWidthCache.clear()
  measureCtx = undefined
}

function estimateFallbackNameWidth(name: string): number {
  let width = 0
  for (let i = 0; i < name.length; i++) {
    const ch = name[i]
    if (ch === "W") {
      width += 12.6
    } else if (ch === "M") {
      width += 11.2
    } else if (ch === "w" || ch === "m") {
      width += 10.2
    } else if (ch >= "A" && ch <= "Z") {
      width += 8.8
    } else if ("ilI1.,!|:'".includes(ch)) {
      width += 4.6
    } else if (ch === "_") {
      width += 6.6
    } else {
      width += 7.6
    }
  }
  return Math.ceil(width) + 2
}

function measureNameWidth(name: string): number {
  const cached = nameWidthCache.get(name)
  if (cached !== undefined) {
    return cached
  }
  let measured = 0
  if (typeof document !== "undefined") {
    if (measureCtx === undefined) {
      try {
        const canvas = document.createElement("canvas")
        measureCtx = canvas.getContext("2d")
      } catch {
        measureCtx = null
      }
    }
    if (measureCtx && typeof measureCtx.measureText === "function") {
      measureCtx.font = NAME_MEASURE_FONT
      measured = measureCtx.measureText(name).width
    }
  }
  const width = measured > 0 ? Math.ceil(measured) + 4 : estimateFallbackNameWidth(name)
  nameWidthCache.set(name, width)
  return width
}

/** Measures the rendered width of a full player pill in CSS pixels using cached canvas metrics. */
export function estimatePlayerPillWidth(player: Pick<LivePlayer, "name" | "flag">): number {
  const headAndPadding = 2 + 24 + 6 + 8
  const nameWidth = measureNameWidth(player.name)
  const flagWidth = player.flag ? 6 + 15 : 0
  return Math.max(60, headAndPadding + nameWidth + flagWidth)
}

/** Returns the visual CSS width of a player cluster pill for {@code count} players. */
export function estimateClusterWidth(count: number): number {
  return 48 + String(count).length * 8
}

/** Returns whether two axis-aligned rectangles overlap by more than a sub-pixel epsilon. */
export function rectsOverlap(a: SeparationRect, b: SeparationRect, eps = 1e-4): boolean {
  return (
    Math.min(a.right, b.right) - Math.max(a.left, b.left) > eps &&
    Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top) > eps
  )
}

/** Returns the intersection area of two axis-aligned rectangles in square CSS pixels. */
export function rectOverlapArea(a: SeparationRect, b: SeparationRect): number {
  const w = Math.min(a.right, b.right) - Math.max(a.left, b.left)
  if (w <= 1e-4) return 0
  const h = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top)
  return h <= 1e-4 ? 0 : w * h
}

/** Returns the exact union area of a small list of axis-aligned rectangles. */
export function rectUnionArea(rects: readonly SeparationRect[]): number {
  const n = rects.length
  if (n === 0) return 0
  if (n === 1) {
    const r = rects[0]
    return Math.max(0, r.right - r.left) * Math.max(0, r.bottom - r.top)
  }
  const xs: number[] = []
  for (let i = 0; i < n; i++) {
    xs.push(rects[i].left, rects[i].right)
  }
  xs.sort((a, b) => a - b)
  let total = 0
  for (let xi = 0; xi + 1 < xs.length; xi++) {
    const x0 = xs[xi]
    const x1 = xs[xi + 1]
    if (x1 - x0 <= 1e-4) continue
    const midX = (x0 + x1) * 0.5
    const ys: [number, number][] = []
    for (let i = 0; i < n; i++) {
      const r = rects[i]
      if (r.left <= midX && r.right >= midX && r.bottom > r.top + 1e-4) {
        ys.push([r.top, r.bottom])
      }
    }
    if (ys.length === 0) continue
    ys.sort((a, b) => a[0] - b[0])
    let coveredY = 0
    let curTop = ys[0][0]
    let curBot = ys[0][1]
    for (let i = 1; i < ys.length; i++) {
      if (ys[i][0] <= curBot) {
        if (ys[i][1] > curBot) curBot = ys[i][1]
      } else {
        coveredY += curBot - curTop
        curTop = ys[i][0]
        curBot = ys[i][1]
      }
    }
    coveredY += curBot - curTop
    total += (x1 - x0) * coveredY
  }
  return total
}

/** Tests whether a point lies strictly inside a rectangle. */
export function pointInsideRect(x: number, y: number, rect: SeparationRect): boolean {
  return x > rect.left + 1e-4 && x < rect.right - 1e-4 && y > rect.top + 1e-4 && y < rect.bottom - 1e-4
}

/** Tests whether a world point lies inside or on the boundary of a polygon. */
export function pointInPolygon(x: number, z: number, points: readonly [number, number][]): boolean {
  if (points.length < 3) return false
  let inside = false
  for (let i = 0, j = points.length - 1; i < points.length; j = i++) {
    const xi = points[i][0]
    const zi = points[i][1]
    const xj = points[j][0]
    const zj = points[j][1]
    if (pointOnSegment(x, z, xi, zi, xj, zj)) {
      return true
    }
    const intersects = zi > z !== zj > z && x < ((xj - xi) * (z - zi)) / (zj - zi) + xi
    if (intersects) {
      inside = !inside
    }
  }
  return inside
}

function pointOnSegment(px: number, pz: number, ax: number, az: number, bx: number, bz: number): boolean {
  const eps = 1e-6
  const cross = (pz - az) * (bx - ax) - (px - ax) * (bz - az)
  if (Math.abs(cross) > eps * Math.max(1, Math.hypot(bx - ax, bz - az))) {
    return false
  }
  return (
    px >= Math.min(ax, bx) - eps &&
    px <= Math.max(ax, bx) + eps &&
    pz >= Math.min(az, bz) - eps &&
    pz <= Math.max(az, bz) + eps
  )
}

/** Builds a rectangle centred at {@code (x + offsetX, y + offsetY)} with the given dimensions. */
export function markerRect(
  x: number,
  y: number,
  width: number,
  height: number,
  offsetX = 0,
  offsetY = 0,
): SeparationRect {
  const cx = x + offsetX
  const cy = y + offsetY
  return {
    left: cx - width / 2,
    top: cy - height / 2,
    right: cx + width / 2,
    bottom: cy + height / 2,
  }
}

/** Builds a placed obstacle carrying hit and visual rectangles plus priority rank. */
export function makeObstacle(
  x: number,
  y: number,
  hitWidth: number,
  hitHeight: number,
  visWidth: number,
  visHeight: number,
  rank: number,
  offsetX = 0,
  offsetY = 0,
  centerOffsetX = offsetX,
  centerOffsetY = offsetY,
  id = "",
): PlacedObstacle {
  return {
    id,
    hitRect: markerRect(x, y, hitWidth, hitHeight, offsetX, offsetY),
    visRect: markerRect(x, y, visWidth, visHeight, offsetX, offsetY),
    centerX: x + centerOffsetX,
    centerY: y + centerOffsetY,
    rank,
  }
}

/** Adds pointer-specific separation padding and minimum touch size to visual marker dimensions. */
export function paddedSize(visualWidth: number, visualHeight: number, coarse: boolean): [number, number] {
  if (coarse) {
    return [
      Math.max(visualWidth, COARSE_MIN_TARGET) + COARSE_GAP,
      Math.max(visualHeight, COARSE_MIN_TARGET) + COARSE_GAP,
    ]
  }
  return [visualWidth + FINE_GAP, visualHeight + FINE_GAP]
}

/** Projects the active border bounding box into Spawn-relative screen pixels at {@code scale}. */
export function buildBorderScreenBox(
  border: BorderInfo | null | undefined,
  spawn: Point2,
  scale: number,
): BorderScreenBox | null {
  if (!border) return null
  const worldBox = polygonBounds(border.points)
  if (!worldBox) return null
  const left = (worldBox.minX - spawn.x) * scale
  const right = (worldBox.maxX - spawn.x) * scale
  const top = (worldBox.minZ - spawn.z) * scale
  const bottom = (worldBox.maxZ - spawn.z) * scale
  const clampActive = right - left >= BORDER_CLAMP_MIN_SPAN && bottom - top >= BORDER_CLAMP_MIN_SPAN
  return { left, top, right, bottom, clampActive, worldBox, worldPoints: border.points }
}

/** Returns whether a world coordinate lies inside the active border when border clamping is active. */
export function isWorldPointInsideBorder(wx: number, wz: number, borderBox: BorderScreenBox | null): boolean {
  if (!borderBox || !borderBox.clampActive) return false
  if (
    wx < borderBox.worldBox.minX - 1e-6 ||
    wx > borderBox.worldBox.maxX + 1e-6 ||
    wz < borderBox.worldBox.minZ - 1e-6 ||
    wz > borderBox.worldBox.maxZ + 1e-6
  ) {
    return false
  }
  return pointInPolygon(wx, wz, borderBox.worldPoints)
}

/** Computes centre clamp bounds that keep a rectangle of {@code (2*halfW, 2*halfH)} inside the border. */
export function rectClampBounds(
  borderBox: BorderScreenBox,
  halfW: number,
  halfH: number,
  offsetX = 0,
  offsetY = 0,
): ClampBounds | null {
  const minX = borderBox.left + halfW - offsetX
  const maxX = borderBox.right - halfW - offsetX
  const minY = borderBox.top + halfH - offsetY
  const maxY = borderBox.bottom - halfH - offsetY
  if (minX > maxX || minY > maxY) {
    return null
  }
  return { minX, maxX, minY, maxY }
}

/** Clamps a coordinate pair to optional rectangular bounds. */
export function clampToBounds(x: number, y: number, bounds: ClampBounds | null): [number, number] {
  if (!bounds) return [x, y]
  return [Math.min(Math.max(x, bounds.minX), bounds.maxX), Math.min(Math.max(y, bounds.minY), bounds.maxY)]
}

/** Returns whether a coordinate pair lies inside optional rectangular bounds. */
export function isWithinBounds(x: number, y: number, bounds: ClampBounds | null): boolean {
  if (!bounds) return true
  return x >= bounds.minX - 1e-4 && x <= bounds.maxX + 1e-4 && y >= bounds.minY - 1e-4 && y <= bounds.maxY + 1e-4
}

/** Clamps {@code (x, y)} within a circle of radius {@code maxShift} around {@code (baseX, baseY)}. */
export function clampToRadius(x: number, y: number, baseX: number, baseY: number, maxShift: number): [number, number] {
  const dx = x - baseX
  const dy = y - baseY
  const dist = Math.hypot(dx, dy)
  if (dist <= maxShift || dist < 1e-9) {
    return [x, y]
  }
  const ratio = maxShift / dist
  return [baseX + dx * ratio, baseY + dy * ratio]
}

/** Checks whether {@code rect} overlaps any rectangle in {@code obstacles}. */
export function overlapsAny(rect: SeparationRect, obstacles: readonly SeparationRect[]): boolean {
  for (let i = 0; i < obstacles.length; i++) {
    if (rectsOverlap(rect, obstacles[i])) {
      return true
    }
  }
  return false
}

/** Selects the active border clamp bounds that stay reachable within {@code maxShift}. */
export function selectActiveBorderBounds(
  baseX: number,
  baseY: number,
  visWidth: number,
  visHeight: number,
  offsetX: number,
  offsetY: number,
  maxShift: number,
  insideBorder: boolean,
  borderBox: BorderScreenBox | null,
  requireVisualContainment: boolean,
): ClampBounds | null {
  if (!insideBorder || !borderBox?.clampActive) return null
  const visClamp = rectClampBounds(borderBox, visWidth / 2, visHeight / 2, offsetX, offsetY)
  if (visClamp) {
    const [vx, vy] = clampToBounds(baseX, baseY, visClamp)
    if (requireVisualContainment || Math.hypot(vx - baseX, vy - baseY) <= maxShift + 1e-5) {
      return visClamp
    }
  }
  return rectClampBounds(borderBox, 0, 0, offsetX, offsetY)
}

function deterministicAngle(id: string): number {
  let hash = 2166136261
  for (let i = 0; i < id.length; i++) {
    hash ^= id.charCodeAt(i)
    hash = Math.imul(hash, 16777619)
  }
  return ((hash >>> 0) % 360) * (Math.PI / 180)
}

/** Relaxes movable nodes against fixed obstacles and each other while clamping shift and border bounds. */
export function relaxBoundedNodes(
  nodes: MovableNode[],
  fixedObstacles: readonly SeparationRect[],
  maxShift: number,
  maxPasses: number,
): boolean {
  for (let pass = 0; pass < maxPasses; pass++) {
    let moved = false
    for (let i = 0; i < nodes.length; i++) {
      const node = nodes[i]
      const nOffX = node.offsetX ?? 0
      const nOffY = node.offsetY ?? 0
      for (let k = 0; k < fixedObstacles.length; k++) {
        const obs = fixedObstacles[k]
        const obsCx = (obs.left + obs.right) / 2
        const obsCy = (obs.top + obs.bottom) / 2
        const dx = node.x + nOffX - obsCx
        const dy = node.y + nOffY - obsCy
        const reqX = (node.width + (obs.right - obs.left)) / 2
        const reqY = (node.height + (obs.bottom - obs.top)) / 2
        const overlapX = reqX - Math.abs(dx)
        const overlapY = reqY - Math.abs(dy)
        if (overlapX <= 1e-4 || overlapY <= 1e-4) continue
        const dist = Math.hypot(dx, dy)
        const ux = dist > 1e-6 ? dx / dist : Math.cos(deterministicAngle(node.id))
        const uy = dist > 1e-6 ? dy / dist : Math.sin(deterministicAngle(node.id))
        const tX = Math.abs(ux) > 1e-9 ? overlapX / Math.abs(ux) : Infinity
        const tY = Math.abs(uy) > 1e-9 ? overlapY / Math.abs(uy) : Infinity
        const push = Math.min(tX, tY) + 0.02
        const [rx, ry] = clampToRadius(node.x + ux * push, node.y + uy * push, node.baseX, node.baseY, maxShift)
        const [cx, cy] = clampToBounds(rx, ry, node.bounds)
        if (
          Math.hypot(cx - node.baseX, cy - node.baseY) <= maxShift + 1e-5 &&
          Math.hypot(cx - node.x, cy - node.y) > 1e-4
        ) {
          node.x = cx
          node.y = cy
          moved = true
        }
      }
      for (let j = i + 1; j < nodes.length; j++) {
        const other = nodes[j]
        const oOffX = other.offsetX ?? 0
        const oOffY = other.offsetY ?? 0
        const dx = other.x + oOffX - (node.x + nOffX)
        const dy = other.y + oOffY - (node.y + nOffY)
        const reqX = (node.width + other.width) / 2
        const reqY = (node.height + other.height) / 2
        const overlapX = reqX - Math.abs(dx)
        const overlapY = reqY - Math.abs(dy)
        if (overlapX <= 1e-4 || overlapY <= 1e-4) continue
        const dist = Math.hypot(dx, dy)
        const ux = dist > 1e-6 ? dx / dist : Math.cos((j - i) * GOLDEN_ANGLE)
        const uy = dist > 1e-6 ? dy / dist : Math.sin((j - i) * GOLDEN_ANGLE)
        const tX = Math.abs(ux) > 1e-9 ? overlapX / Math.abs(ux) : Infinity
        const tY = Math.abs(uy) > 1e-9 ? overlapY / Math.abs(uy) : Infinity
        const push = (Math.min(tX, tY) + 0.02) * 0.5
        const [axR, ayR] = clampToRadius(node.x - ux * push, node.y - uy * push, node.baseX, node.baseY, maxShift)
        const [ax, ay] = clampToBounds(axR, ayR, node.bounds)
        const [bxR, byR] = clampToRadius(other.x + ux * push, other.y + uy * push, other.baseX, other.baseY, maxShift)
        const [bx, by] = clampToBounds(bxR, byR, other.bounds)
        if (
          Math.hypot(ax - node.baseX, ay - node.baseY) <= maxShift + 1e-5 &&
          Math.hypot(ax - node.x, ay - node.y) > 1e-4
        ) {
          node.x = ax
          node.y = ay
          moved = true
        }
        if (
          Math.hypot(bx - other.baseX, by - other.baseY) <= maxShift + 1e-5 &&
          Math.hypot(bx - other.x, by - other.y) > 1e-4
        ) {
          other.x = bx
          other.y = by
          moved = true
        }
      }
    }
    if (!moved) break
  }

  for (let i = 0; i < nodes.length; i++) {
    const node = nodes[i]
    if (Math.hypot(node.x - node.baseX, node.y - node.baseY) > maxShift + 1e-4) return false
    const rA = markerRect(node.x, node.y, node.width, node.height, node.offsetX ?? 0, node.offsetY ?? 0)
    if (overlapsAny(rA, fixedObstacles)) return false
    for (let j = i + 1; j < nodes.length; j++) {
      const o = nodes[j]
      const rB = markerRect(o.x, o.y, o.width, o.height, o.offsetX ?? 0, o.offsetY ?? 0)
      if (rectsOverlap(rA, rB)) return false
    }
  }
  return true
}

/**
 * Resolves rectangle overlaps across markers using weighted pushes along real direction vectors.
 * Sorts items by id so output is independent of input order and stops early once no rectangles overlap.
 */
export function separateMarkers(items: readonly SeparableMarker[], maxPasses = 64): Map<string, PositionedMarker> {
  interface MutableMarker {
    id: string
    x: number
    y: number
    width: number
    height: number
    offsetX: number
    offsetY: number
    weight: number
  }

  const active: MutableMarker[] = items.map((item) => ({
    id: item.id,
    x: item.x,
    y: item.y,
    width: item.width,
    height: item.height,
    offsetX: item.offsetX ?? 0,
    offsetY: item.offsetY ?? 0,
    weight: item.weight,
  }))

  active.sort((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0))

  for (let pass = 0; pass < maxPasses; pass++) {
    let moved = false
    for (let i = 0; i < active.length; i++) {
      for (let j = i + 1; j < active.length; j++) {
        const a = active[i]
        const b = active[j]
        const dx = b.x + b.offsetX - (a.x + a.offsetX)
        const dy = b.y + b.offsetY - (a.y + a.offsetY)
        const reqX = (a.width + b.width) / 2
        const reqY = (a.height + b.height) / 2
        const overlapX = reqX - Math.abs(dx)
        const overlapY = reqY - Math.abs(dy)
        if (overlapX <= 1e-4 || overlapY <= 1e-4) continue
        const dist = Math.hypot(dx, dy)
        const ux = dist > 1e-6 ? dx / dist : Math.cos((j - i - 1) * GOLDEN_ANGLE)
        const uy = dist > 1e-6 ? dy / dist : Math.sin((j - i - 1) * GOLDEN_ANGLE)
        const tX = Math.abs(ux) > 1e-9 ? overlapX / Math.abs(ux) : Infinity
        const tY = Math.abs(uy) > 1e-9 ? overlapY / Math.abs(uy) : Infinity
        const push = Math.min(tX, tY) + 0.01
        const totalWeight = a.weight + b.weight
        const shareA = totalWeight > 0 ? a.weight / totalWeight : 0.5
        const shareB = totalWeight > 0 ? b.weight / totalWeight : 0.5
        a.x -= ux * push * shareA
        a.y -= uy * push * shareA
        b.x += ux * push * shareB
        b.y += uy * push * shareB
        if (pass >= 16) {
          let px = -uy
          let py = ux
          if (px < 0 || (px === 0 && py < 0)) {
            px = -px
            py = -py
          }
          const escape = Math.min(Math.max(overlapX, overlapY), 12) * 0.5
          if (shareA > 0 && shareB === 0) {
            const sign = a.x * px + a.y * py < 0 ? -1 : 1
            a.x += px * escape * sign
            a.y += py * escape * sign
          } else if (shareB > 0 && shareA === 0) {
            const sign = b.x * px + b.y * py < 0 ? -1 : 1
            b.x += px * escape * sign
            b.y += py * escape * sign
          } else {
            a.x -= px * escape * shareA
            a.y -= py * escape * shareA
            b.x += px * escape * shareB
            b.y += py * escape * shareB
          }
        }
        moved = true
      }
    }
    if (!moved) break
  }

  const result = new Map<string, PositionedMarker>()
  for (const entry of active) {
    result.set(entry.id, { id: entry.id, x: entry.x, y: entry.y })
  }
  return result
}

export interface LayoutVisibilityQuality {
  blockedCenters: number
  heavyCovered: number
  totalVisualOverlap: number
}

function markerDomMeta(id: string, coarse: boolean, far: boolean): { z: number; order: number; expandTouch: boolean } {
  if (id === "spawn") return { z: coarse ? 4 : 2, order: 0, expandTouch: coarse }
  if (id.startsWith("npc:")) return { z: 2, order: 1, expandTouch: coarse }
  if (id.startsWith("player:")) return { z: 2, order: 2, expandTouch: coarse }
  if (id.startsWith("cluster:")) return { z: 2, order: 3, expandTouch: coarse }
  if (id.startsWith("station:")) return { z: coarse && far ? 5 : 3, order: 4, expandTouch: coarse && !far }
  return { z: 2, order: 5, expandTouch: coarse }
}

/** Returns whether {@code candidate} has strictly better visibility quality than {@code baseline}. */
export function isQualityStrictlyBetter(
  candidate: LayoutVisibilityQuality,
  baseline: LayoutVisibilityQuality,
): boolean {
  if (candidate.blockedCenters !== baseline.blockedCenters) {
    return candidate.blockedCenters < baseline.blockedCenters
  }
  if (candidate.heavyCovered !== baseline.heavyCovered) {
    return candidate.heavyCovered < baseline.heavyCovered
  }
  return candidate.totalVisualOverlap < baseline.totalVisualOverlap - 0.5
}

/** Measures blocked marker centres, heavy touch coverage and total tile plus badge visual overlap. */
export function measureLayoutVisibilityQuality(
  layout: {
    offsets: ReadonlyMap<string, [number, number]>
    visualRects?: ReadonlyMap<string, SeparationRect>
    clusters: readonly PlayerCluster[]
  },
  spawn: Point2,
  scale: number,
  coarse: boolean,
): LayoutVisibilityQuality {
  const vis = layout.visualRects
  if (!vis || vis.size <= 1) return { blockedCenters: 0, heavyCovered: 0, totalVisualOverlap: 0 }
  const far = scale < 0.35
  const entries = [...vis.entries()]
  const centers = new Map<string, [number, number]>()
  const coverRects = new Map<string, SeparationRect>()
  const metaById = new Map<string, { z: number; order: number; expandTouch: boolean }>()
  for (const [id, rect] of entries) {
    const off = layout.offsets.get(id)
    const cx = id === "spawn" && off ? off[0] : (rect.left + rect.right) / 2
    const cy = id === "spawn" && off ? off[1] : (rect.top + rect.bottom) / 2
    const meta = markerDomMeta(id, coarse, far)
    centers.set(id, [cx, cy])
    metaById.set(id, meta)
    if (meta.expandTouch) {
      const halfW = Math.max(20, (rect.right - rect.left) / 2)
      const halfH = Math.max(20, (rect.bottom - rect.top) / 2)
      coverRects.set(id, { left: cx - halfW, top: cy - halfH, right: cx + halfW, bottom: cy + halfH })
    } else {
      coverRects.set(id, rect)
    }
  }
  for (const cluster of layout.clusters) {
    const off = layout.offsets.get(cluster.id)
    if (off) {
      centers.set(cluster.id, [(cluster.x - spawn.x) * scale + off[0], (cluster.z - spawn.z) * scale + off[1]])
    }
  }

  let blockedCenters = 0
  let heavyCovered = 0
  let totalVisualOverlap = 0
  for (let i = 0; i < entries.length; i++) {
    const [idA, rectA] = entries[i]
    const areaA = Math.max(1, (rectA.right - rectA.left) * (rectA.bottom - rectA.top))
    const centerA = centers.get(idA)!
    const metaA = metaById.get(idA)!
    const aPinnedFar = far && (idA === "spawn" || idA.startsWith("station:"))
    let maxCoveredA = 0
    let centerHitA = false
    for (let j = 0; j < entries.length; j++) {
      if (i === j) continue
      const [idB, rectB] = entries[j]
      if (aPinnedFar && (idB === "spawn" || idB.startsWith("station:"))) continue
      const visOv = rectOverlapArea(rectA, rectB)
      if (i < j && visOv > 0) totalVisualOverlap += visOv
      const metaB = metaById.get(idB)!
      const bAboveA =
        metaB.z > metaA.z ||
        (metaB.z === metaA.z && (metaB.order > metaA.order || (metaB.order === metaA.order && j > i)))
      const coverB = bAboveA ? coverRects.get(idB)! : rectB
      const cov = rectOverlapArea(rectA, coverB)
      if (cov <= 0) continue
      maxCoveredA = Math.max(maxCoveredA, cov / areaA)
      if (pointInsideRect(centerA[0], centerA[1], coverB)) {
        centerHitA = true
      }
    }
    if (centerHitA) blockedCenters += 1
    if (maxCoveredA > 0.45) heavyCovered += 1
  }
  return { blockedCenters, heavyCovered, totalVisualOverlap }
}
