import { describe, expect, it } from "vitest"
import { consumeWheelStep, resolveTooltipTarget, type WheelAccumulator } from "./resolve-tooltip"
import type { MarkerLayout } from "./separate"
import type { LivePlayer, Viewport, WorldDocument } from "./types"

const world: WorldDocument = {
  terrain: {
    generation: "g1",
    tileSize: 500,
    levels: [1, 2, 4, 8],
    bounds: { minX: 0, minZ: 0, maxX: 9984, maxZ: 9984 },
  },
  spawn: { x: 3979, z: 2188 },
  border: {
    name: "Siedlung",
    points: [
      [3779, 1988],
      [4179, 1988],
      [4179, 2388],
      [3779, 2388],
    ],
  },
  nextBorder: null,
  progress: null,
  npcs: [{ id: "finn", name: "Finn", x: 3980, z: 2194, colour: "#4a63d8", symbol: "STAR", head: null }],
  stations: [{ id: "st-1", name: "Marktplatz", x: 4000, z: 2200 }],
  rails: [],
}

const players: LivePlayer[] = [{ id: "p1", name: "Notch", x: 3990, z: 2190, flag: "germany", country: "Deutschland" }]

const layout: MarkerLayout = {
  offsets: new Map([["npc:finn", [14, -9]]]),
  compactPlayers: new Set(),
  clusters: [],
  clusteredPlayerIds: new Set(),
  rects: new Map(),
}

describe("resolveTooltipTarget", () => {
  it("anchors tooltips on the separated marker position and follows viewport panning", () => {
    const firstView: Viewport = { x: 3979, z: 2188, scale: 1, width: 1000, height: 800 }
    const first = resolveTooltipTarget(
      { kind: "npc", id: "finn", triggerId: "npc:finn" },
      world,
      players,
      firstView,
      layout,
    )
    expect(first).not.toBeNull()
    expect(first!.anchorX).toBeCloseTo(500 + 1 + 14, 4)
    expect(first!.anchorY).toBeCloseTo(400 + 6 - 9, 4)

    const pannedView: Viewport = { x: 4029, z: 2188, scale: 1, width: 1000, height: 800 }
    const second = resolveTooltipTarget(
      { kind: "npc", id: "finn", triggerId: "npc:finn" },
      world,
      players,
      pannedView,
      layout,
    )
    expect(second!.anchorX).toBeCloseTo(first!.anchorX - 50, 4)
    expect(second!.anchorY).toBeCloseTo(first!.anchorY, 4)
  })

  it("resolves a clustered player selection to its containing cluster tooltip", () => {
    const view: Viewport = { x: 3979, z: 2188, scale: 1, width: 1000, height: 800 }
    const clusterLayout: MarkerLayout = {
      offsets: new Map([["cluster:p1", [20, -15]]]),
      compactPlayers: new Set(),
      clusters: [{ id: "cluster:p1", x: 3990, z: 2190, players }],
      clusteredPlayerIds: new Set(["p1"]),
      rects: new Map(),
    }
    const target = resolveTooltipTarget(
      { kind: "player", id: "p1", triggerId: "player:p1" },
      world,
      players,
      view,
      clusterLayout,
    )
    expect(target).toMatchObject({
      kind: "cluster",
      triggerId: "cluster:p1",
      highlightPlayerId: "p1",
    })
    expect(target?.anchorX).toBeCloseTo(500 + 11 + 20, 4)
    expect(target?.anchorY).toBeCloseTo(400 + 2 - 15, 4)
  })
})

describe("consumeWheelStep", () => {
  it("ignores zero deltaY and does not overshoot on fine trackpad events", () => {
    const state: WheelAccumulator = { accum: 0, lastTime: 0 }
    expect(consumeWheelStep(state, 0, 0, 100)).toBe(0)

    let steps = 0
    for (let i = 0; i < 12; i++) {
      steps += consumeWheelStep(state, -4, 0, 100 + i * 10)
    }
    expect(steps).toBe(0)

    steps += consumeWheelStep(state, -16, 0, 230)
    expect(steps).toBe(1)

    expect(consumeWheelStep(state, 120, 0, 250)).toBe(-1)
  })
})
