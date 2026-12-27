import { describe, expect, it } from "vitest"
import type { BorderInfo, TerrainBounds, Viewport } from "./types"
import {
  DEFAULT_LEVELS,
  SCALE_STEPS,
  chooseLevel,
  defaultViewport,
  fadePanBounds,
  fadeTileBounds,
  screenToWorld,
  tileScreenRect,
  worldToScreen,
  zoomAtPoint,
} from "./viewport"

const BOUNDS: TerrainBounds = { minX: -2000, maxX: 2000, minZ: -2000, maxZ: 2000 }

describe("viewport", () => {
  it("chooses the coarsest terrain level that never enlarges source pixels at every zoom step", () => {
    const expected: Record<number, number> = {
      0.1: 8,
      0.14: 4,
      0.2: 4,
      0.28: 2,
      0.4: 2,
      0.56: 1,
      0.75: 1,
      1: 1,
      1.5: 1,
      2: 1,
      3: 1,
      4: 1,
      6: 1,
      8: 1,
      12: 1,
      16: 1,
    }
    for (const step of SCALE_STEPS) {
      expect(chooseLevel(step, DEFAULT_LEVELS)).toBe(expected[step])
    }
  })

  it("gives adjacent tiles identical shared screen edges without seams", () => {
    for (const scale of [0.14, 0.28, 0.56, 0.75, 1.5, 3]) {
      const span = 500 * chooseLevel(scale)
      const ox = 413
      const oz = -217
      for (let tx = -4; tx <= 4; tx++) {
        const left = tileScreenRect(tx, 0, span, scale, ox, oz)
        const right = tileScreenRect(tx + 1, 0, span, scale, ox, oz)
        expect(left.x1).toBe(right.x0)
      }
      for (let tz = -4; tz <= 4; tz++) {
        const top = tileScreenRect(0, tz, span, scale, ox, oz)
        const bottom = tileScreenRect(0, tz + 1, span, scale, ox, oz)
        expect(top.z1).toBe(bottom.z0)
      }
    }
  })

  it("keeps the world point under the anchor fixed when zooming", () => {
    const start: Viewport = { x: 120, z: -85, scale: 1.5, width: 1440, height: 900 }
    const anchorX = 980
    const anchorZ = 310
    const [wxBefore, wzBefore] = screenToWorld(anchorX, anchorZ, start)

    const zoomedIn = zoomAtPoint(start, 3, anchorX, anchorZ, BOUNDS, 1)
    const [sxAfter, szAfter] = worldToScreen(wxBefore, wzBefore, zoomedIn)
    expect(sxAfter).toBeCloseTo(anchorX, 6)
    expect(szAfter).toBeCloseTo(anchorZ, 6)

    const zoomedOut = zoomAtPoint(zoomedIn, 0.5, anchorX, anchorZ, BOUNDS, 1)
    const [sxOut, szOut] = worldToScreen(wxBefore, wzBefore, zoomedOut)
    expect(sxOut).toBeCloseTo(anchorX, 6)
    expect(szOut).toBeCloseTo(anchorZ, 6)
  })

  it("frames the active border at 42 percent of the shorter side on desktop and mobile", () => {
    const border: BorderInfo = {
      name: "Grenzbereich I",
      points: [
        [-200, -150],
        [400, -150],
        [400, 450],
        [-200, 450],
      ],
    }
    const spawn = { x: 0, z: 0 }

    const desktop = defaultViewport(1440, 900, border, spawn, BOUNDS, 2)
    expect(desktop.x).toBe(100)
    expect(desktop.z).toBe(150)
    expect(desktop.scale).toBeCloseTo((900 * 0.42) / 600, 6)

    const mobile = defaultViewport(390, 844, border, spawn, BOUNDS, 3)
    expect(mobile.x).toBe(100)
    expect(mobile.z).toBe(150)
    expect(mobile.scale).toBeCloseTo((390 * 0.42) / 600, 6)
  })

  it("clamps pan bounds to active border plus fade or next border when larger, and tile bounds to active plus fade", () => {
    const terrain: TerrainBounds = { minX: 0, maxX: 9984, minZ: 0, maxZ: 9984 }
    const settlement: BorderInfo = {
      name: "400 \u00d7 400",
      points: [
        [3779, 1988],
        [4179, 1988],
        [4179, 2388],
        [3779, 2388],
      ],
    }
    const expanse: BorderInfo = {
      name: "900 \u00d7 900",
      points: [
        [3529, 1738],
        [4429, 1738],
        [4429, 2638],
        [3529, 2638],
      ],
    }
    const departure: BorderInfo = {
      name: "42 \u00d7 42",
      points: [
        [3958, 2167],
        [4000, 2167],
        [4000, 2209],
        [3958, 2209],
      ],
    }
    const foothold: BorderInfo = {
      name: "100 \u00d7 100",
      points: [
        [3929, 2138],
        [4029, 2138],
        [4029, 2238],
        [3929, 2238],
      ],
    }

    // Next border larger than active plus 160 expands pan bounds to the next border.
    expect(fadePanBounds(terrain, settlement, expanse, 160)).toEqual({
      minX: 3529,
      maxX: 4429,
      minZ: 1738,
      maxZ: 2638,
    })

    // Active plus 160 larger than next border keeps pan bounds at active plus 160.
    expect(fadePanBounds(terrain, departure, foothold, 160)).toEqual({
      minX: 3798,
      maxX: 4160,
      minZ: 2007,
      maxZ: 2369,
    })

    // Without a next border, pan bounds use active plus 160.
    expect(fadePanBounds(terrain, settlement, null, 160)).toEqual({
      minX: 3619,
      maxX: 4339,
      minZ: 1828,
      maxZ: 2548,
    })

    // Tile bounds follow active + 160 when a border is present and full terrain when border is null.
    expect(fadeTileBounds(terrain, settlement, 160)).toEqual({
      minX: 3619,
      maxX: 4339,
      minZ: 1828,
      maxZ: 2548,
    })
    expect(fadeTileBounds(terrain, null, 160)).toEqual(terrain)
  })
})
