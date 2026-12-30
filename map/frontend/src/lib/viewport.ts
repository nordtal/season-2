import type { BorderInfo, Point2, TerrainBounds, TooltipSide, Viewport } from "./types"

/** Device pixels per block at every discrete zoom step. */
export const SCALE_STEPS = [0.1, 0.14, 0.2, 0.28, 0.4, 0.56, 0.75, 1, 1.5, 2, 3, 4, 6, 8, 12, 16] as const

export const DEFAULT_LEVELS = [1, 2, 4, 8] as const

export interface TileRange {
  minTx: number
  maxTx: number
  minTz: number
  maxTz: number
}

export interface TileRect {
  x0: number
  x1: number
  z0: number
  z1: number
}

export interface BoxBounds {
  minX: number
  maxX: number
  minZ: number
  maxZ: number
}

/** Picks the coarsest terrain level whose pixels are never enlarged at {@code deviceScale}. */
export function chooseLevel(deviceScale: number, levels: readonly number[] = DEFAULT_LEVELS): number {
  if (deviceScale >= 1) return 1
  for (let i = levels.length - 1; i >= 0; i--) {
    const level = levels[i]
    if (deviceScale * level < 1.0001) {
      return level
    }
  }
  return levels[0] ?? 1
}

/** Projects a world block coordinate into CSS pixels relative to the viewport. */
export function worldToScreen(wx: number, wz: number, viewport: Viewport): [number, number] {
  return [
    viewport.width / 2 + (wx - viewport.x) * viewport.scale,
    viewport.height / 2 + (wz - viewport.z) * viewport.scale,
  ]
}

/** Projects a CSS pixel point inside the viewport into world block coordinates. */
export function screenToWorld(sx: number, sz: number, viewport: Viewport): [number, number] {
  return [
    viewport.x + (sx - viewport.width / 2) / viewport.scale,
    viewport.z + (sz - viewport.height / 2) / viewport.scale,
  ]
}

/** Clamps the viewport centre to the terrain bounds and its scale to the allowed steps. */
export function clampViewport(viewport: Viewport, bounds: TerrainBounds, dpr: number): Viewport {
  const safeDpr = Math.max(dpr, 1)
  const minScale = SCALE_STEPS[0] / safeDpr
  const maxScale = SCALE_STEPS[SCALE_STEPS.length - 1] / safeDpr
  const scale = Math.min(Math.max(viewport.scale, minScale), maxScale)
  const x = Math.min(Math.max(viewport.x, bounds.minX), bounds.maxX)
  const z = Math.min(Math.max(viewport.z, bounds.minZ), bounds.maxZ)
  return { ...viewport, x, z, scale }
}

/** Zooms to {@code nextCssScale} while keeping the world point under {@code (anchorX, anchorZ)} fixed. */
export function zoomAtPoint(
  viewport: Viewport,
  nextCssScale: number,
  anchorX: number,
  anchorZ: number,
  bounds: TerrainBounds,
  dpr: number,
): Viewport {
  const clampedScale = clampViewport({ ...viewport, scale: nextCssScale }, bounds, dpr).scale
  const [wx, wz] = screenToWorld(anchorX, anchorZ, viewport)
  const nextX = wx - (anchorX - viewport.width / 2) / clampedScale
  const nextZ = wz - (anchorZ - viewport.height / 2) / clampedScale
  return clampViewport({ ...viewport, x: nextX, z: nextZ, scale: clampedScale }, bounds, dpr)
}

/** Moves one discrete step up or down in {@link SCALE_STEPS} and returns the CSS scale. */
export function stepScale(currentCssScale: number, direction: 1 | -1, dpr: number): number {
  const safeDpr = Math.max(dpr, 1)
  const deviceScale = currentCssScale * safeDpr
  if (direction > 0) {
    for (const candidate of SCALE_STEPS) {
      if (candidate > deviceScale * 1.01) {
        return candidate / safeDpr
      }
    }
    return SCALE_STEPS[SCALE_STEPS.length - 1] / safeDpr
  }
  for (let i = SCALE_STEPS.length - 1; i >= 0; i--) {
    const candidate = SCALE_STEPS[i]
    if (candidate < deviceScale * 0.99) {
      return candidate / safeDpr
    }
  }
  return SCALE_STEPS[0] / safeDpr
}

/** Snaps a free CSS scale to the nearest discrete step in {@link SCALE_STEPS}. */
export function nearestScaleStep(currentCssScale: number, dpr: number): number {
  const safeDpr = Math.max(dpr, 1)
  const deviceScale = currentCssScale * safeDpr
  const logCur = Math.log(Math.max(deviceScale, SCALE_STEPS[0]))
  let best: number = SCALE_STEPS[0]
  let bestDiff = Infinity
  for (const candidate of SCALE_STEPS) {
    const diff = Math.abs(Math.log(candidate) - logCur)
    if (diff < bestDiff) {
      bestDiff = diff
      best = candidate
    }
  }
  return best / safeDpr
}

/** Computes the inclusive tile range intersecting both the visible viewport and the terrain bounds. */
export function visibleTileRange(
  viewport: Viewport,
  bounds: TerrainBounds,
  tileSize: number,
  level: number,
): TileRange | null {
  const span = tileSize * level
  if (viewport.width <= 0 || viewport.height <= 0 || viewport.scale <= 0 || span <= 0) {
    return null
  }
  const halfW = viewport.width / 2 / viewport.scale
  const halfH = viewport.height / 2 / viewport.scale
  const left = Math.max(bounds.minX, Math.floor(viewport.x - halfW))
  const right = Math.min(bounds.maxX - 1, Math.ceil(viewport.x + halfW))
  const top = Math.max(bounds.minZ, Math.floor(viewport.z - halfH))
  const bottom = Math.min(bounds.maxZ - 1, Math.ceil(viewport.z + halfH))
  if (left > right || top > bottom) {
    return null
  }
  return {
    minTx: Math.floor(left / span),
    maxTx: Math.floor(right / span),
    minTz: Math.floor(top / span),
    maxTz: Math.floor(bottom / span),
  }
}

/** Rounds every tile edge to whole device pixels so adjacent tiles share an identical boundary. */
export function tileScreenRect(
  tx: number,
  tz: number,
  span: number,
  deviceScale: number,
  ox: number,
  oz: number,
): TileRect {
  return {
    x0: Math.round(tx * span * deviceScale) + ox,
    x1: Math.round((tx + 1) * span * deviceScale) + ox,
    z0: Math.round(tz * span * deviceScale) + oz,
    z1: Math.round((tz + 1) * span * deviceScale) + oz,
  }
}

/** Computes the bounding box of a polygon's coordinate list. */
export function polygonBounds(points: readonly [number, number][]): BoxBounds | null {
  if (points.length === 0) return null
  let minX = Infinity
  let maxX = -Infinity
  let minZ = Infinity
  let maxZ = -Infinity
  for (const [x, z] of points) {
    if (x < minX) minX = x
    if (x > maxX) maxX = x
    if (z < minZ) minZ = z
    if (z > maxZ) maxZ = z
  }
  return { minX, maxX, minZ, maxZ }
}

/** Computes the pan clamp box: active border plus fade unioned with next border, clipped to terrain bounds. */
export function fadePanBounds(
  terrainBounds: TerrainBounds,
  border: BorderInfo | null,
  nextBorder: BorderInfo | null,
  fadeBlocks: number,
): TerrainBounds {
  const activeBox = border ? polygonBounds(border.points) : null
  if (!activeBox) return terrainBounds
  let minX = activeBox.minX - fadeBlocks
  let maxX = activeBox.maxX + fadeBlocks
  let minZ = activeBox.minZ - fadeBlocks
  let maxZ = activeBox.maxZ + fadeBlocks
  const nextBox = nextBorder ? polygonBounds(nextBorder.points) : null
  if (nextBox) {
    minX = Math.min(minX, nextBox.minX)
    maxX = Math.max(maxX, nextBox.maxX)
    minZ = Math.min(minZ, nextBox.minZ)
    maxZ = Math.max(maxZ, nextBox.maxZ)
  }
  const clampedMinX = Math.max(terrainBounds.minX, minX)
  const clampedMaxX = Math.min(terrainBounds.maxX, maxX)
  const clampedMinZ = Math.max(terrainBounds.minZ, minZ)
  const clampedMaxZ = Math.min(terrainBounds.maxZ, maxZ)
  if (clampedMinX > clampedMaxX || clampedMinZ > clampedMaxZ) {
    return terrainBounds
  }
  return { minX: clampedMinX, maxX: clampedMaxX, minZ: clampedMinZ, maxZ: clampedMaxZ }
}

/** Computes tile loading bounds restricted to active border plus fade, or full terrain bounds when border is absent. */
export function fadeTileBounds(
  terrainBounds: TerrainBounds,
  border: BorderInfo | null,
  fadeBlocks: number,
): TerrainBounds {
  const activeBox = border ? polygonBounds(border.points) : null
  if (!activeBox) return terrainBounds
  const minX = Math.max(terrainBounds.minX, Math.floor(activeBox.minX - fadeBlocks))
  const maxX = Math.min(terrainBounds.maxX, Math.ceil(activeBox.maxX + fadeBlocks))
  const minZ = Math.max(terrainBounds.minZ, Math.floor(activeBox.minZ - fadeBlocks))
  const maxZ = Math.min(terrainBounds.maxZ, Math.ceil(activeBox.maxZ + fadeBlocks))
  if (minX >= maxX || minZ >= maxZ) {
    return { minX: 0, maxX: 0, minZ: 0, maxZ: 0 }
  }
  return { minX, maxX, minZ, maxZ }
}

/** Returns the default view: centred on the active border, covering 42 % of the shorter viewport side. */
export function defaultViewport(
  width: number,
  height: number,
  border: BorderInfo | null,
  spawn: Point2,
  bounds: TerrainBounds,
  dpr: number,
): Viewport {
  const box = border ? polygonBounds(border.points) : null
  const cx = box ? (box.minX + box.maxX) / 2 : spawn.x
  const cz = box ? (box.minZ + box.maxZ) / 2 : spawn.z
  const extent = box ? Math.max(box.maxX - box.minX, box.maxZ - box.minZ, 1) : 400
  const targetScale = (Math.min(width, height) * 0.42) / extent
  return clampViewport({ x: cx, z: cz, scale: targetScale, width, height }, bounds, dpr)
}

/** Returns the preferred tooltip sides for a point on the active border, outside first and inside second. */
export function borderOutsideSides(
  screenX: number,
  screenY: number,
  border: BorderInfo,
  viewport: Viewport,
): TooltipSide[] {
  const box = polygonBounds(border.points)
  if (!box) return ["top", "bottom", "right", "left"]
  const [leftX, topY] = worldToScreen(box.minX, box.minZ, viewport)
  const [rightX, bottomY] = worldToScreen(box.maxX, box.maxZ, viewport)
  const candidates: [TooltipSide, number][] = [
    ["left", Math.abs(screenX - leftX)],
    ["top", Math.abs(screenY - topY)],
    ["right", Math.abs(screenX - rightX)],
    ["bottom", Math.abs(screenY - bottomY)],
  ]
  candidates.sort((a, b) => a[1] - b[1])
  const nearest = candidates[0][0]
  const opposite: Record<TooltipSide, TooltipSide> = {
    left: "right",
    right: "left",
    top: "bottom",
    bottom: "top",
  }
  const rest: TooltipSide[] = nearest === "left" || nearest === "right" ? ["top", "bottom"] : ["left", "right"]
  return [nearest, opposite[nearest], ...rest]
}
