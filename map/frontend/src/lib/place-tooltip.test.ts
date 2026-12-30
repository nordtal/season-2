import { describe, expect, it } from "vitest"
import { placeTooltip, type Rect } from "./place-tooltip"
import { borderOutsideSides } from "./viewport"

describe("placeTooltip", () => {
  it("places on top when space is open", () => {
    const result = placeTooltip({
      anchorX: 500,
      anchorY: 400,
      gap: 10,
      width: 180,
      height: 60,
      viewportWidth: 1000,
      viewportHeight: 800,
    })
    expect(result.side).toBe("top")
    expect(result.left).toBe(410)
    expect(result.top).toBe(330)
  })

  it("falls back to bottom, right, and left when preferred sides overflow", () => {
    const bottom = placeTooltip({
      anchorX: 500,
      anchorY: 30,
      gap: 10,
      width: 180,
      height: 60,
      viewportWidth: 1000,
      viewportHeight: 800,
    })
    expect(bottom.side).toBe("bottom")
    expect(bottom.top).toBe(40)

    const right = placeTooltip({
      anchorX: 30,
      anchorY: 400,
      gap: 10,
      width: 180,
      height: 60,
      viewportWidth: 1000,
      viewportHeight: 800,
      sides: ["left", "right"],
    })
    expect(right.side).toBe("right")
    expect(right.left).toBe(40)

    const left = placeTooltip({
      anchorX: 970,
      anchorY: 400,
      gap: 10,
      width: 180,
      height: 60,
      viewportWidth: 1000,
      viewportHeight: 800,
      sides: ["right", "left"],
    })
    expect(left.side).toBe("left")
    expect(left.left).toBe(780)
  })

  it("stays inside viewport margins near a corner", () => {
    const corner = placeTooltip({
      anchorX: 20,
      anchorY: 20,
      gap: 10,
      width: 200,
      height: 80,
      viewportWidth: 390,
      viewportHeight: 844,
    })
    expect(corner.left).toBeGreaterThanOrEqual(12)
    expect(corner.top).toBeGreaterThanOrEqual(12)
    expect(corner.left + 200).toBeLessThanOrEqual(390 - 12)
    expect(corner.top + 80).toBeLessThanOrEqual(844 - 12)
  })

  it("avoids covering an obstacle when another side is clear", () => {
    const obstacleAbove: Rect = { left: 420, top: 320, right: 580, bottom: 390 }
    const result = placeTooltip({
      anchorX: 500,
      anchorY: 400,
      gap: 10,
      width: 180,
      height: 60,
      viewportWidth: 1000,
      viewportHeight: 800,
      obstacles: [obstacleAbove],
    })
    expect(result.side).toBe("bottom")
  })

  it("clamps cleanly inside the viewport when no side fits without overflowing", () => {
    const tight = placeTooltip({
      anchorX: 100,
      anchorY: 60,
      gap: 10,
      width: 180,
      height: 90,
      viewportWidth: 204,
      viewportHeight: 120,
    })
    expect(tight.left).toBe(12)
    expect(tight.top).toBe(12)
  })

  it("flips a right-border tooltip away from markers when the outside side overflows", () => {
    const sides = borderOutsideSides(
      700,
      450,
      {
        name: "Siedlung",
        points: [
          [3779, 1988],
          [4179, 1988],
          [4179, 2388],
          [3779, 2388],
        ],
      },
      { x: 3979, z: 2188, scale: 1.5, width: 768, height: 900 },
    )
    expect(sides).toHaveLength(4)
    const markersInside: Rect = { left: 460, top: 410, right: 640, bottom: 490 }
    const placed = placeTooltip({
      anchorX: 700,
      anchorY: 450,
      gap: 16,
      width: 224,
      height: 140,
      viewportWidth: 768,
      viewportHeight: 900,
      sides,
      obstacles: [markersInside],
    })
    expect(placed.side === "top" || placed.side === "bottom").toBe(true)
  })

  it("measures gap from anchorRect edges and never covers its own wide player pill or edge cluster", () => {
    // Wide player pill (114x28) anchored at head centre (500, 400); top and bottom are blocked by other markers.
    const pillRect: Rect = { left: 486, top: 386, right: 600, bottom: 414 }
    const blockers: Rect[] = [
      { left: 450, top: 300, right: 650, bottom: 382 },
      { left: 450, top: 418, right: 650, bottom: 500 },
    ]
    const placedPill = placeTooltip({
      anchorX: 500,
      anchorY: 400,
      anchorRect: pillRect,
      gap: 8,
      width: 140,
      height: 54,
      viewportWidth: 1000,
      viewportHeight: 800,
      obstacles: blockers,
    })
    expect(placedPill.side === "right" || placedPill.side === "left").toBe(true)
    const tipBox: Rect = {
      left: placedPill.left,
      top: placedPill.top,
      right: placedPill.left + 140,
      bottom: placedPill.top + 54,
    }
    const overlapW = Math.max(0, Math.min(tipBox.right, pillRect.right) - Math.max(tipBox.left, pillRect.left))
    const overlapH = Math.max(0, Math.min(tipBox.bottom, pillRect.bottom) - Math.max(tipBox.top, pillRect.top))
    expect(overlapW * overlapH).toBe(0)

    // Cluster near the top-right edge must place below or left without covering its own cluster pill.
    const edgeCluster: Rect = { left: 310, top: 20, right: 374, bottom: 48 }
    const placedCluster = placeTooltip({
      anchorX: 342,
      anchorY: 34,
      anchorRect: edgeCluster,
      gap: 8,
      width: 170,
      height: 180,
      viewportWidth: 390,
      viewportHeight: 844,
    })
    const clusterTip: Rect = {
      left: placedCluster.left,
      top: placedCluster.top,
      right: placedCluster.left + 170,
      bottom: placedCluster.top + 180,
    }
    const cOverW = Math.max(
      0,
      Math.min(clusterTip.right, edgeCluster.right) - Math.max(clusterTip.left, edgeCluster.left),
    )
    const cOverH = Math.max(
      0,
      Math.min(clusterTip.bottom, edgeCluster.bottom) - Math.max(clusterTip.top, edgeCluster.top),
    )
    expect(cOverW * cOverH).toBe(0)
  })
})
