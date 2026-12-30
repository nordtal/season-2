import type { TooltipSide } from "./types"

export interface Rect {
  left: number
  top: number
  right: number
  bottom: number
}

export interface TooltipPlacementInput {
  anchorX: number
  anchorY: number
  anchorRect?: Rect
  gap: number
  width: number
  height: number
  viewportWidth: number
  viewportHeight: number
  sides?: readonly TooltipSide[]
  obstacles?: readonly Rect[]
  margin?: number
}

export interface TooltipPlacement {
  side: TooltipSide
  left: number
  top: number
}

const DEFAULT_SIDES: readonly TooltipSide[] = ["top", "bottom", "right", "left"]

/** Returns the pixel area where two rectangles intersect. */
export function overlapArea(a: Rect, b: Rect): number {
  const w = Math.max(0, Math.min(a.right, b.right) - Math.max(a.left, b.left))
  const h = Math.max(0, Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top))
  return w * h
}

/** Picks the tooltip side that fits inside the viewport and covers neither its anchor nor other markers. */
export function placeTooltip(input: TooltipPlacementInput): TooltipPlacement {
  const sides = input.sides && input.sides.length > 0 ? input.sides : DEFAULT_SIDES
  const obstacles = input.obstacles ?? []
  const margin = input.margin ?? 12
  const { anchorX, anchorY, anchorRect, gap, width, height, viewportWidth, viewportHeight } = input
  const refCenterX = anchorRect ? (anchorRect.left + anchorRect.right) / 2 : anchorX
  const refCenterY = anchorRect ? (anchorRect.top + anchorRect.bottom) / 2 : anchorY

  let best: { side: TooltipSide; left: number; top: number; cost: number; overflow: number } | null = null

  for (const side of sides) {
    let left =
      side === "left"
        ? (anchorRect ? anchorRect.left : anchorX) - width - gap
        : side === "right"
          ? (anchorRect ? anchorRect.right : anchorX) + gap
          : refCenterX - width / 2
    let top =
      side === "top"
        ? (anchorRect ? anchorRect.top : anchorY) - height - gap
        : side === "bottom"
          ? (anchorRect ? anchorRect.bottom : anchorY) + gap
          : refCenterY - height / 2

    if (side === "top" || side === "bottom") {
      left = clampAxis(left, margin, viewportWidth - width - margin)
    } else {
      top = clampAxis(top, margin, viewportHeight - height - margin)
    }

    const overflow =
      Math.max(0, margin - left) +
      Math.max(0, margin - top) +
      Math.max(0, left + width - (viewportWidth - margin)) +
      Math.max(0, top + height - (viewportHeight - margin))

    const clampedLeft = overflow > 0 ? clampAxis(left, margin, viewportWidth - width - margin) : left
    const clampedTop = overflow > 0 ? clampAxis(top, margin, viewportHeight - height - margin) : top
    const box: Rect = {
      left: clampedLeft,
      top: clampedTop,
      right: clampedLeft + width,
      bottom: clampedTop + height,
    }
    let cover = anchorRect ? overlapArea(box, anchorRect) * 1000 : 0
    for (const obstacle of obstacles) {
      cover += overlapArea(box, obstacle)
    }

    const cost = overflow > 0 ? 1e9 + overflow * 1e4 + cover : cover
    if (best === null || cost < best.cost) {
      best = { side, left, top, cost, overflow }
    }
  }

  const chosen = best ?? { side: sides[0], left: margin, top: margin, overflow: 0 }
  if (chosen.overflow > 0) {
    return {
      side: chosen.side,
      left: Math.round(clampAxis(chosen.left, margin, viewportWidth - width - margin)),
      top: Math.round(clampAxis(chosen.top, margin, viewportHeight - height - margin)),
    }
  }
  return {
    side: chosen.side,
    left: Math.round(chosen.left),
    top: Math.round(chosen.top),
  }
}

function clampAxis(value: number, min: number, max: number): number {
  if (max < min) return min
  return Math.min(Math.max(value, min), max)
}
