import type { BorderInfo, Viewport } from "./types"
import type { BoxBounds } from "./viewport"

export interface FadeGradient {
  addColorStop(offset: number, color: string): void
}

export interface FadeContext {
  fillStyle: string | FadeGradient | CanvasPattern
  strokeStyle?: string | CanvasGradient | CanvasPattern
  globalCompositeOperation?: GlobalCompositeOperation
  lineJoin?: CanvasLineJoin
  lineCap?: CanvasLineCap
  lineWidth?: number
  createLinearGradient?: (x0: number, y0: number, x1: number, y1: number) => FadeGradient
  createRadialGradient?: (x0: number, y0: number, r0: number, x1: number, y1: number, r1: number) => FadeGradient
  fillRect: (x: number, y: number, w: number, h: number) => void
  drawImage?: (image: CanvasImageSource, dx: number, dy: number) => void
  save?: () => void
  restore?: () => void
  beginPath?: () => void
  rect?: (x: number, y: number, w: number, h: number) => void
  moveTo?: (x: number, y: number) => void
  lineTo?: (x: number, y: number) => void
  closePath?: () => void
  clip?: (fillRule?: CanvasFillRule) => void
  stroke?: () => void
  fill?: () => void
}

export interface FadeCanvas {
  width: number
  height: number
  getContext(contextId: "2d"): FadeContext | null
}

/** World block span over which terrain fades from 0% to 100% outside the active border. */
export const FADE_WORLD_BLOCKS = 160

const GRADIENT_STOP_COUNT = 8
const MIN_POLYGON_RING_STEPS = 16
const MAX_POLYGON_RING_STEPS = 160

/** Derives polygon fade ring count from device-pixel fade width: one ring per 2 pixels, capped at 160. */
export function polygonRingSteps(fadePx: number): number {
  return Math.max(MIN_POLYGON_RING_STEPS, Math.min(MAX_POLYGON_RING_STEPS, Math.ceil(fadePx / 2)))
}

/** Parses a CSS hex or rgb color into an RGB triple, defaulting to `#101010`. */
export function parseRgbColor(cssColor: string): [number, number, number] {
  const trimmed = cssColor.trim()
  const shortHex = /^#([0-9a-f]{3})$/i.exec(trimmed)
  if (shortHex) {
    const h = shortHex[1]
    return [Number.parseInt(h[0] + h[0], 16), Number.parseInt(h[1] + h[1], 16), Number.parseInt(h[2] + h[2], 16)]
  }
  const fullHex = /^#([0-9a-f]{6})$/i.exec(trimmed)
  if (fullHex) {
    const h = fullHex[1]
    return [Number.parseInt(h.slice(0, 2), 16), Number.parseInt(h.slice(2, 4), 16), Number.parseInt(h.slice(4, 6), 16)]
  }
  const rgbMatch = /^rgba?\(\s*(\d+)\s*[, ]\s*(\d+)\s*[, ]\s*(\d+)/i.exec(trimmed)
  if (rgbMatch) {
    return [
      Math.min(255, Number.parseInt(rgbMatch[1], 10)),
      Math.min(255, Number.parseInt(rgbMatch[2], 10)),
      Math.min(255, Number.parseInt(rgbMatch[3], 10)),
    ]
  }
  return [16, 16, 16]
}

/** Smoothstep easing from 0 at the border edge to 1 at the outer fade boundary. */
export function easeFogAlpha(t: number): number {
  const clamped = Math.min(Math.max(t, 0), 1)
  return clamped * clamped * (3 - 2 * clamped)
}

/** Returns the bounding box when {@code points} forms an axis-aligned rectangle, or null for general polygons. */
export function extractAxisAlignedRect(points: readonly [number, number][]): BoxBounds | null {
  const cleaned: [number, number][] = []
  for (const pt of points) {
    const prev = cleaned[cleaned.length - 1]
    if (!prev || prev[0] !== pt[0] || prev[1] !== pt[1]) {
      cleaned.push(pt)
    }
  }
  if (cleaned.length > 1) {
    const first = cleaned[0]
    const last = cleaned[cleaned.length - 1]
    if (first[0] === last[0] && first[1] === last[1]) {
      cleaned.pop()
    }
  }
  if (cleaned.length !== 4) {
    return null
  }
  let minX = Infinity
  let maxX = -Infinity
  let minZ = Infinity
  let maxZ = -Infinity
  for (const [x, z] of cleaned) {
    if (x < minX) minX = x
    if (x > maxX) maxX = x
    if (z < minZ) minZ = z
    if (z > maxZ) maxZ = z
  }
  if (!(maxX > minX && maxZ > minZ)) {
    return null
  }
  const seen = new Set<string>()
  for (let i = 0; i < 4; i++) {
    const [x, z] = cleaned[i]
    const [nx, nz] = cleaned[(i + 1) % 4]
    if ((x !== minX && x !== maxX) || (z !== minZ && z !== maxZ)) {
      return null
    }
    if (x !== nx && z !== nz) {
      return null
    }
    seen.add(`${x},${z}`)
  }
  return seen.size === 4 ? { minX, maxX, minZ, maxZ } : null
}

function addFogStops(gradient: FadeGradient, r: number, gr: number, b: number): void {
  for (let i = 0; i <= GRADIENT_STOP_COUNT; i++) {
    const t = i / GRADIENT_STOP_COUNT
    const alpha = easeFogAlpha(t)
    gradient.addColorStop(t, `rgba(${r}, ${gr}, ${b}, ${alpha.toFixed(4)})`)
  }
}

function fillClipped(
  g: FadeContext,
  x0: number,
  y0: number,
  x1: number,
  y1: number,
  pixelW: number,
  pixelH: number,
  style: string | FadeGradient,
): void {
  const cx0 = Math.max(0, x0)
  const cy0 = Math.max(0, y0)
  const cx1 = Math.min(pixelW, x1)
  const cy1 = Math.min(pixelH, y1)
  if (cx1 <= cx0 || cy1 <= cy0) {
    return
  }
  g.fillStyle = style
  g.fillRect(cx0, cy0, cx1 - cx0, cy1 - cy0)
}

function hasVisibleArea(x0: number, y0: number, x1: number, y1: number, pixelW: number, pixelH: number): boolean {
  return Math.min(pixelW, x1) > Math.max(0, x0) && Math.min(pixelH, y1) > Math.max(0, y0)
}

function paintRectFade(
  g: FadeContext,
  pixelW: number,
  pixelH: number,
  rect: BoxBounds,
  viewport: Viewport,
  safeDpr: number,
  rgb: [number, number, number],
): void {
  const [r, gr, b] = rgb
  const solid = `rgb(${r}, ${gr}, ${b})`
  const deviceScale = viewport.scale * safeDpr
  const fadePx = FADE_WORLD_BLOCKS * deviceScale
  const ix0 = Math.round((viewport.width / 2 + (rect.minX - viewport.x) * viewport.scale) * safeDpr)
  const ix1 = Math.round((viewport.width / 2 + (rect.maxX - viewport.x) * viewport.scale) * safeDpr)
  const iy0 = Math.round((viewport.height / 2 + (rect.minZ - viewport.z) * viewport.scale) * safeDpr)
  const iy1 = Math.round((viewport.height / 2 + (rect.maxZ - viewport.z) * viewport.scale) * safeDpr)

  if (fadePx <= 0.5 || typeof g.createLinearGradient !== "function" || typeof g.createRadialGradient !== "function") {
    fillClipped(g, 0, 0, pixelW, iy0, pixelW, pixelH, solid)
    fillClipped(g, 0, iy1, pixelW, pixelH, pixelW, pixelH, solid)
    fillClipped(g, 0, iy0, ix0, iy1, pixelW, pixelH, solid)
    fillClipped(g, ix1, iy0, pixelW, iy1, pixelW, pixelH, solid)
    return
  }

  const oL = Math.floor(ix0 - fadePx)
  const oR = Math.ceil(ix1 + fadePx)
  const oT = Math.floor(iy0 - fadePx)
  const oB = Math.ceil(iy1 + fadePx)

  // Solid outer void beyond the 160-block fade distance.
  fillClipped(g, 0, 0, pixelW, oT, pixelW, pixelH, solid)
  fillClipped(g, 0, oB, pixelW, pixelH, pixelW, pixelH, solid)
  fillClipped(g, 0, oT, oL, oB, pixelW, pixelH, solid)
  fillClipped(g, oR, oT, pixelW, oB, pixelW, pixelH, solid)

  // Four straight edge strips using linear gradients anchored at the snapped border edges.
  if (hasVisibleArea(ix0, oT, ix1, iy0, pixelW, pixelH)) {
    const grad = g.createLinearGradient(0, iy0, 0, iy0 - fadePx)
    addFogStops(grad, r, gr, b)
    fillClipped(g, ix0, oT, ix1, iy0, pixelW, pixelH, grad)
  }
  if (hasVisibleArea(ix0, iy1, ix1, oB, pixelW, pixelH)) {
    const grad = g.createLinearGradient(0, iy1, 0, iy1 + fadePx)
    addFogStops(grad, r, gr, b)
    fillClipped(g, ix0, iy1, ix1, oB, pixelW, pixelH, grad)
  }
  if (hasVisibleArea(oL, iy0, ix0, iy1, pixelW, pixelH)) {
    const grad = g.createLinearGradient(ix0, 0, ix0 - fadePx, 0)
    addFogStops(grad, r, gr, b)
    fillClipped(g, oL, iy0, ix0, iy1, pixelW, pixelH, grad)
  }
  if (hasVisibleArea(ix1, iy0, oR, iy1, pixelW, pixelH)) {
    const grad = g.createLinearGradient(ix1, 0, ix1 + fadePx, 0)
    addFogStops(grad, r, gr, b)
    fillClipped(g, ix1, iy0, oR, iy1, pixelW, pixelH, grad)
  }

  // Four corners using radial gradients centred on the snapped vertices for exact Euclidean continuity.
  if (hasVisibleArea(oL, oT, ix0, iy0, pixelW, pixelH)) {
    const grad = g.createRadialGradient(ix0, iy0, 0, ix0, iy0, fadePx)
    addFogStops(grad, r, gr, b)
    fillClipped(g, oL, oT, ix0, iy0, pixelW, pixelH, grad)
  }
  if (hasVisibleArea(ix1, oT, oR, iy0, pixelW, pixelH)) {
    const grad = g.createRadialGradient(ix1, iy0, 0, ix1, iy0, fadePx)
    addFogStops(grad, r, gr, b)
    fillClipped(g, ix1, oT, oR, iy0, pixelW, pixelH, grad)
  }
  if (hasVisibleArea(oL, iy1, ix0, oB, pixelW, pixelH)) {
    const grad = g.createRadialGradient(ix0, iy1, 0, ix0, iy1, fadePx)
    addFogStops(grad, r, gr, b)
    fillClipped(g, oL, iy1, ix0, oB, pixelW, pixelH, grad)
  }
  if (hasVisibleArea(ix1, iy1, oR, oB, pixelW, pixelH)) {
    const grad = g.createRadialGradient(ix1, iy1, 0, ix1, iy1, fadePx)
    addFogStops(grad, r, gr, b)
    fillClipped(g, ix1, iy1, oR, oB, pixelW, pixelH, grad)
  }
}

function tracePolygon(g: FadeContext, points: readonly [number, number][], viewport: Viewport, safeDpr: number): void {
  for (let i = 0; i < points.length; i++) {
    const sx = (viewport.width / 2 + (points[i][0] - viewport.x) * viewport.scale) * safeDpr
    const sy = (viewport.height / 2 + (points[i][1] - viewport.z) * viewport.scale) * safeDpr
    if (i === 0) {
      g.moveTo?.(sx, sy)
    } else {
      g.lineTo?.(sx, sy)
    }
  }
  g.closePath?.()
}

function paintPolygonFade(
  g: FadeContext,
  pixelW: number,
  pixelH: number,
  points: readonly [number, number][],
  viewport: Viewport,
  safeDpr: number,
  rgb: [number, number, number],
  offscreenFog?: HTMLCanvasElement | null,
): void {
  if (points.length < 3) return
  const [r, gr, b] = rgb
  const solid = `rgb(${r}, ${gr}, ${b})`
  const fadePx = FADE_WORLD_BLOCKS * viewport.scale * safeDpr
  const fogCanvas = offscreenFog ?? (typeof document !== "undefined" ? document.createElement("canvas") : null)
  const fogCtx = fogCanvas?.getContext("2d") ?? null

  if (
    !fogCanvas ||
    !fogCtx ||
    fadePx <= 0.5 ||
    typeof fogCtx.stroke !== "function" ||
    typeof g.drawImage !== "function"
  ) {
    if (typeof g.save !== "function" || typeof g.beginPath !== "function") return
    g.save()
    g.beginPath()
    g.rect?.(0, 0, pixelW, pixelH)
    tracePolygon(g, points, viewport, safeDpr)
    g.clip?.("evenodd")
    g.fillStyle = solid
    g.fillRect(0, 0, pixelW, pixelH)
    g.restore?.()
    return
  }

  if (fogCanvas.width !== pixelW || fogCanvas.height !== pixelH) {
    fogCanvas.width = pixelW
    fogCanvas.height = pixelH
  }
  fogCtx.save()
  fogCtx.globalCompositeOperation = "source-over"
  fogCtx.fillStyle = solid
  fogCtx.fillRect(0, 0, pixelW, pixelH)

  fogCtx.globalCompositeOperation = "destination-out"
  fogCtx.lineJoin = "round"
  fogCtx.lineCap = "round"

  const ringSteps = polygonRingSteps(fadePx)
  let currentAlpha = 1
  for (let i = ringSteps - 1; i >= 1; i--) {
    const t = i / ringSteps
    const targetAlpha = easeFogAlpha(t)
    const eraseAlpha = currentAlpha > 1e-4 ? Math.min(1, Math.max(0, 1 - targetAlpha / currentAlpha)) : 1
    const quantized = Math.round(eraseAlpha * 255)
    if (quantized >= 1) {
      fogCtx.beginPath()
      tracePolygon(fogCtx, points, viewport, safeDpr)
      fogCtx.lineWidth = 2 * fadePx * t
      fogCtx.strokeStyle = `rgba(0, 0, 0, ${(quantized / 255).toFixed(4)})`
      fogCtx.stroke()
      currentAlpha *= 1 - quantized / 255
    }
  }

  fogCtx.beginPath()
  tracePolygon(fogCtx, points, viewport, safeDpr)
  fogCtx.fillStyle = "rgba(0, 0, 0, 1)"
  fogCtx.fill()
  fogCtx.restore()

  g.drawImage(fogCanvas, 0, 0)
}

/** Paints a seamless Euclidean fog-of-war fade into `#101010` over 160 blocks outside {@code border}. */
export function paintBorderFade(
  g: FadeContext,
  pixelW: number,
  pixelH: number,
  border: BorderInfo,
  viewport: Viewport,
  safeDpr: number,
  bgColor: string,
  offscreenFog?: HTMLCanvasElement | null,
): void {
  const rgb = parseRgbColor(bgColor)
  const rect = extractAxisAlignedRect(border.points)
  if (rect) {
    paintRectFade(g, pixelW, pixelH, rect, viewport, safeDpr, rgb)
    return
  }
  paintPolygonFade(g, pixelW, pixelH, border.points, viewport, safeDpr, rgb, offscreenFog)
}
