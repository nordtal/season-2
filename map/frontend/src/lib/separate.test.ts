import { afterEach, describe, expect, it, vi } from "vitest"
import {
  clearPlayerPillWidthCache,
  estimatePlayerPillWidth,
  layoutMarkers,
  MAX_CANDIDATE_PROBES,
  rectsOverlap,
  separateMarkers,
  type MarkerLayout,
  type SeparableMarker,
  type SeparationRect,
} from "./separate"
import type { BorderInfo, LivePlayer, NpcMarker, StationMarker } from "./types"
import { SCALE_STEPS } from "./viewport"

function rectOf(item: SeparableMarker, x: number, y: number): SeparationRect {
  const cx = x + (item.offsetX ?? 0)
  const cy = y + (item.offsetY ?? 0)
  return {
    left: cx - item.width / 2,
    top: cy - item.height / 2,
    right: cx + item.width / 2,
    bottom: cy + item.height / 2,
  }
}

function makeCrowdPlayers(count: number, center = { x: 3979, z: 2188 }, radiusBlocks = 28): LivePlayer[] {
  const flags = ["germany", "austria", "switzerland", "netherlands", "unitedkingdom", null]
  return Array.from({ length: count }, (_, idx) => {
    const angle = (idx * 2.399963229728653) % (Math.PI * 2)
    const r = ((idx % 7) / 6) * radiusBlocks
    return {
      id: `p-${String(idx).padStart(3, "0")}`,
      name: idx % 5 === 0 ? `MommyWolf_${idx}` : `Player_${idx}`,
      x: center.x + Math.cos(angle) * r,
      z: center.z + Math.sin(angle) * r,
      flag: flags[idx % flags.length],
      country: flags[idx % flags.length] ? "Deutschland" : null,
    }
  })
}

function assertZeroOverlaps(rects: Map<string, SeparationRect>, context: string): void {
  const entries = [...rects.entries()]
  for (let i = 0; i < entries.length; i++) {
    for (let j = i + 1; j < entries.length; j++) {
      const [idA, rectA] = entries[i]
      const [idB, rectB] = entries[j]
      expect(rectsOverlap(rectA, rectB), `overlap between ${idA} and ${idB} (${context})`).toBe(false)
    }
  }
}

function assertShiftLimits(layout: MarkerLayout, coarse: boolean, context: string): void {
  const stationLimit = coarse ? 28.05 : 24.05
  const npcLimit = coarse ? 44.05 : 36.05
  const playerLimit = coarse ? 44.05 : 36.05
  const clusterLimit = coarse ? 56.05 : 48.05
  for (const [id, [dx, dy]] of layout.offsets.entries()) {
    const shift = Math.hypot(dx, dy)
    const limit =
      id === "spawn"
        ? 1
        : id.startsWith("station:")
          ? stationLimit
          : id.startsWith("npc:")
            ? npcLimit
            : id.startsWith("player:")
              ? playerLimit
              : clusterLimit
    expect(shift, `${id} shift (${context})`).toBeLessThanOrEqual(limit)
  }
}

const OVERLAY_STATIONS: StationMarker[] = [
  { id: "station-nordtor", name: "Nordtor Bahnhof", x: 3979, z: 2030 },
  { id: "station-markt", name: "Marktplatz", x: 4012, z: 2202 },
  { id: "station-suedhafen", name: "Suedhafen", x: 4135, z: 2340 },
]

const OVERLAY_NPCS: NpcMarker[] = [
  {
    id: "npc-finn",
    name: "Monsieur_Finn",
    x: 3980,
    z: 2194,
    colour: "#4a63d8",
    symbol: "STAR",
    head: "/api/map/npc-head/finn.png",
  },
  { id: "npc-handwerker", name: "Meister_Bram", x: 3985, z: 2186, colour: "#c89628", symbol: "PICKAXE", head: null },
  { id: "npc-kartenmacher", name: "Klara_Nord", x: 3974, z: 2192, colour: "#00707a", symbol: "EYE", head: null },
  { id: "npc-wache", name: "Torwache_Otto", x: 3992, z: 2180, colour: "#345ab4", symbol: "SHIELD", head: null },
]

const OVERLAY_PLAYERS: LivePlayer[] = [
  { id: "069a79f4-44e9-4726-a5be-fca90e38aaf5", name: "Notch", x: 3979, z: 2188, flag: "sweden", country: "Schweden" },
  {
    id: "853c80ef-3c37-49fd-aa49-938b674adae6",
    name: "jeb_",
    x: 3980,
    z: 2189,
    flag: "unitedkingdom",
    country: "Vereinigtes Königreich",
  },
  {
    id: "61699b2e-d327-4a01-9f1e-0ea8c3f06bc6",
    name: "Dinnerbone",
    x: 3981,
    z: 2187,
    flag: "unitedstates",
    country: "Vereinigte Staaten",
  },
  {
    id: "c7da90d5-6a05-4217-b94a-7d427cbbcad8",
    name: "Trxsson",
    x: 3977,
    z: 2186,
    flag: "germany",
    country: "Deutschland",
  },
  {
    id: "a1b2c3d4-0001-4000-8000-000000000001",
    name: "Mila_AT",
    x: 3978,
    z: 2190,
    flag: "austria",
    country: "Österreich",
  },
  {
    id: "a1b2c3d4-0002-4000-8000-000000000002",
    name: "Lukas_CH",
    x: 4016,
    z: 2206,
    flag: "switzerland",
    country: "Schweiz",
  },
  { id: "a1b2c3d4-0003-4000-8000-000000000003", name: "Sora_JP", x: 4090, z: 2150, flag: "japan", country: "Japan" },
  {
    id: "a1b2c3d4-0004-4000-8000-000000000004",
    name: "Elise_FR",
    x: 3880,
    z: 2140,
    flag: "france",
    country: "Frankreich",
  },
  {
    id: "a1b2c3d4-0005-4000-8000-000000000005",
    name: "Bram_NL",
    x: 4110,
    z: 2270,
    flag: "netherlands",
    country: "Niederlande",
  },
  { id: "a1b2c3d4-0006-4000-8000-000000000006", name: "Kuba_PL", x: 3840, z: 2310, flag: "poland", country: "Polen" },
  { id: "a1b2c3d4-0007-4000-8000-000000000007", name: "Mateo_ES", x: 4132, z: 2338, flag: "spain", country: "Spanien" },
  { id: "a1b2c3d4-0008-4000-8000-000000000008", name: "Wanderer", x: 3979, z: 2034, flag: null, country: null },
]

describe("separateMarkers", () => {
  it("pushes coincident markers apart with zero rectangle overlap", () => {
    const items: SeparableMarker[] = [
      { id: "a", x: 100, y: 100, width: 32, height: 32, weight: 1 },
      { id: "b", x: 100, y: 100, width: 32, height: 32, weight: 1 },
    ]
    const out = separateMarkers(items)
    const a = out.get("a")!
    const b = out.get("b")!
    expect(rectsOverlap(rectOf(items[0], a.x, a.y), rectOf(items[1], b.x, b.y))).toBe(false)
    expect((a.x + b.x) / 2).toBeCloseTo(100, 4)
    expect((a.y + b.y) / 2).toBeCloseTo(100, 4)
  })

  it("preserves the real direction vector for sub-pixel distances so tiles never swap sides", () => {
    const items: SeparableMarker[] = [
      { id: "spawn", x: 0, y: 0, width: 32, height: 32, weight: 0.5 },
      { id: "npc:finn", x: 0.1, y: 0.6, width: 32, height: 32, weight: 1 },
    ]
    const out = separateMarkers(items)
    const spawn = out.get("spawn")!
    const finn = out.get("npc:finn")!
    expect(rectsOverlap(rectOf(items[0], spawn.x, spawn.y), rectOf(items[1], finn.x, finn.y))).toBe(false)
    expect(finn.x).toBeGreaterThan(spawn.x)
    expect(finn.y).toBeGreaterThan(spawn.y)
  })

  it("keeps fixed stations stationary while moving Spawn half as far as NPCs and players", () => {
    const items: SeparableMarker[] = [
      { id: "station:main", x: 0, y: 0, width: 30, height: 30, weight: 0 },
      { id: "npc:wache", x: 10, y: 0, width: 32, height: 32, weight: 1 },
    ]
    const out = separateMarkers(items)
    expect(out.get("station:main")).toEqual({ id: "station:main", x: 0, y: 0 })
    expect(out.get("npc:wache")!.x).toBeGreaterThanOrEqual(31)

    const spawnAndNpc: SeparableMarker[] = [
      { id: "spawn", x: 0, y: 0, width: 32, height: 32, weight: 0.5 },
      { id: "npc:a", x: 10, y: 0, width: 32, height: 32, weight: 1 },
    ]
    const weighted = separateMarkers(spawnAndNpc)
    const spawnShift = Math.abs(weighted.get("spawn")!.x)
    const npcShift = Math.abs(weighted.get("npc:a")!.x - 10)
    expect(npcShift / spawnShift).toBeCloseTo(2, 2)
  })

  it("separates two colliding fixed stations equally", () => {
    const items: SeparableMarker[] = [
      { id: "station:a", x: 0, y: 0, width: 30, height: 30, weight: 0 },
      { id: "station:b", x: 5, y: 0, width: 30, height: 30, weight: 0 },
    ]
    const out = separateMarkers(items)
    const a = out.get("station:a")!
    const b = out.get("station:b")!
    expect(rectsOverlap(rectOf(items[0], a.x, a.y), rectOf(items[1], b.x, b.y))).toBe(false)
    expect(Math.abs(a.x)).toBeCloseTo(Math.abs(b.x - 5), 4)
  })

  it("returns identical results regardless of input order", () => {
    const items: SeparableMarker[] = [
      { id: "c", x: 205, y: 100, width: 32, height: 32, weight: 1 },
      { id: "a", x: 200, y: 100, width: 32, height: 32, weight: 1 },
      { id: "b", x: 202, y: 104, width: 32, height: 32, weight: 1 },
    ]
    const first = separateMarkers(items)
    const reversed = separateMarkers(items.toReversed())
    for (const id of ["a", "b", "c"]) {
      expect(first.get(id)!.x).toBeCloseTo(reversed.get(id)!.x, 6)
      expect(first.get(id)!.y).toBeCloseTo(reversed.get(id)!.y, 6)
    }
  })
})

describe("layoutMarkers", () => {
  const spawn = { x: 3979, z: 2188 }
  const border: BorderInfo = {
    name: "Siedlung",
    points: [
      [3779, 1988],
      [4179, 1988],
      [4179, 2388],
      [3779, 2388],
    ],
  }
  const stations: StationMarker[] = [
    { id: "st-spawn", name: "Spawn", x: 3979, z: 2232 },
    { id: "st-market", name: "Marktplatz", x: 4035, z: 2188 },
    { id: "st-north", name: "Nordtor", x: 3979, z: 2130 },
  ]
  const npcs: NpcMarker[] = [
    { id: "finn", name: "Finn", x: 3980, z: 2194, colour: "#4a63d8", symbol: "STAR", head: "/api/map/npc-head/a.png" },
    { id: "wache", name: "Wache", x: 3982, z: 2190, colour: "#3fb98a", symbol: "SHIELD", head: null },
  ]
  const crowdPlayers: LivePlayer[] = [
    { id: "p1", name: "Notch", x: 3979, z: 2189, flag: "germany", country: "Deutschland" },
    { id: "p2", name: "jeb_", x: 3981, z: 2191, flag: "austria", country: "Österreich" },
    { id: "p3", name: "Alex", x: 3977, z: 2187, flag: "switzerland", country: "Schweiz" },
    { id: "p4", name: "Steve", x: 3983, z: 2192, flag: "netherlands", country: "Niederlande" },
    { id: "p5", name: "Maren", x: 3976, z: 2195, flag: "unitedkingdom", country: "Vereinigtes Königreich" },
    { id: "p6", name: "Lukas", x: 3985, z: 2186, flag: null, country: null },
    { id: "p-solo", name: "Wanderer", x: 4500, z: 2600, flag: "germany", country: "Deutschland" },
  ]

  afterEach(() => {
    clearPlayerPillWidthCache()
    vi.restoreAllMocks()
  })

  it("compacts or clusters crowded players and leaves an isolated player as a full pill from scale 0.75 upward", () => {
    const atDefault = layoutMarkers({
      spawn,
      stations,
      npcs,
      players: crowdPlayers,
      scale: 0.945,
      coarse: false,
      border,
    })
    for (const crowdedId of ["p1", "p2", "p3", "p4", "p5", "p6"]) {
      expect(atDefault.compactPlayers.has(crowdedId) || atDefault.clusteredPlayerIds.has(crowdedId)).toBe(true)
    }
    expect(atDefault.compactPlayers.has("p-solo")).toBe(false)
    expect(atDefault.clusteredPlayerIds.has("p-solo")).toBe(false)

    const belowThreshold = layoutMarkers({
      spawn,
      stations,
      npcs,
      players: crowdPlayers,
      scale: 0.56,
      coarse: false,
      border,
    })
    expect(belowThreshold.compactPlayers.has("p-solo")).toBe(true)
  })

  it("enforces strict shift limits and keeps Spawn visually clear across every scale step on fine and coarse pointers", () => {
    for (const coarse of [false, true]) {
      for (const scale of SCALE_STEPS) {
        const layout = layoutMarkers({
          spawn,
          stations,
          npcs,
          players: crowdPlayers,
          scale,
          coarse,
          border,
        })
        expect(layout.rects.size).toBeGreaterThan(0)
        assertShiftLimits(layout, coarse, `6 players scale=${scale} coarse=${coarse}`)
        const spawnVis = layout.visualRects!.get("spawn")!
        for (const [id, rect] of layout.visualRects!.entries()) {
          if (id === "spawn") continue
          if (scale < 0.35 && id.startsWith("station:")) continue
          expect(
            rectsOverlap(spawnVis, rect),
            `spawn visual overlap with ${id} at scale=${scale} coarse=${coarse}`,
          ).toBe(false)
        }
        if (scale >= 1.5) {
          assertZeroOverlaps(layout.visualRects!, `6 players visual scale=${scale} coarse=${coarse}`)
        }
      }
    }
  })

  it("keeps Spawn fixed within 1 px and resolves 40 and 80 players within strict shift limits on desktop and touch", () => {
    for (const count of [12, 40, 80]) {
      const heavyCrowd = makeCrowdPlayers(count)
      for (const [scale, coarse] of [
        [0.945, false] as const,
        [0.41, true] as const,
        [0.1, true] as const,
        [2, false] as const,
      ]) {
        const layout = layoutMarkers({
          spawn,
          stations,
          npcs,
          players: heavyCrowd,
          scale,
          coarse,
          border,
        })
        assertShiftLimits(layout, coarse, `${count} players scale=${scale} coarse=${coarse}`)
        const spawnVis = layout.visualRects!.get("spawn")!
        for (const [id, rect] of layout.visualRects!.entries()) {
          if (id === "spawn") continue
          if (scale < 0.35 && id.startsWith("station:")) continue
          expect(
            rectsOverlap(spawnVis, rect),
            `spawn visual overlap with ${id} (${count} players scale=${scale})`,
          ).toBe(false)
        }

        // Every player must be accounted for either solo or inside a cluster.
        const clusteredCount = layout.clusters.reduce((sum, c) => sum + c.players.length, 0)
        const soloCount = heavyCrowd.filter((p) => !layout.clusteredPlayerIds.has(p.id)).length
        expect(clusteredCount + soloCount).toBe(count)
        expect(layout.clusters.length).toBeGreaterThan(0)
      }
    }

    // Also verify strict shift limits and bounded probes with 40 players across every discrete scale step.
    const forty = makeCrowdPlayers(40)
    for (const coarse of [false, true]) {
      for (const scale of SCALE_STEPS) {
        const layout = layoutMarkers({ spawn, stations, npcs, players: forty, scale, coarse, border })
        assertShiftLimits(layout, coarse, `40 players scale=${scale} coarse=${coarse}`)
        expect(layout.probeStats!.max).toBeLessThanOrEqual(MAX_CANDIDATE_PROBES)
      }
    }
  })

  it("keeps markers inside the active border within its bounds and keeps NPCs unaffected by players", () => {
    const realisticBorder: BorderInfo = {
      name: "Siedlung",
      points: [
        [3729, 1938],
        [4229, 1938],
        [4229, 2438],
        [3729, 2438],
      ],
    }
    const realisticStations: StationMarker[] = [
      { id: "st-east", name: "Osttor", x: 4190, z: 2188 },
      { id: "st-north", name: "Nordtor", x: 3979, z: 1978 },
    ]
    const forty = makeCrowdPlayers(40)
    for (const [scale, coarse, npcLimit, clusterLimit] of [
      [0.945, false, 36.5, 48.5] as const,
      [0.41, true, 44.5, 56.5] as const,
    ]) {
      const baseWithoutPlayers = layoutMarkers({
        spawn,
        stations: realisticStations,
        npcs,
        players: [],
        scale,
        coarse,
        border: realisticBorder,
      })
      const withPlayers = layoutMarkers({
        spawn,
        stations: realisticStations,
        npcs,
        players: forty,
        scale,
        coarse,
        border: realisticBorder,
      })

      // Pass 1 (Spawn, stations, NPCs) is completely independent of players.
      for (const id of ["spawn", "station:st-east", "station:st-north", "npc:finn", "npc:wache"]) {
        expect(withPlayers.offsets.get(id)).toEqual(baseWithoutPlayers.offsets.get(id))
      }

      // Active border spans >= 100 px, so every inside marker stays inside [-halfSpan, +halfSpan].
      const halfSpan = 250 * scale
      for (const [id, rect] of withPlayers.rects.entries()) {
        const cx = (rect.left + rect.right) / 2
        const cy = (rect.top + rect.bottom) / 2
        expect(cx, `${id} cx inside border`).toBeGreaterThanOrEqual(-halfSpan - 1e-4)
        expect(cx, `${id} cx inside border`).toBeLessThanOrEqual(halfSpan + 1e-4)
        expect(cy, `${id} cy inside border`).toBeGreaterThanOrEqual(-halfSpan - 1e-4)
        expect(cy, `${id} cy inside border`).toBeLessThanOrEqual(halfSpan + 1e-4)
      }

      for (const npc of npcs) {
        const d = withPlayers.offsets.get(`npc:${npc.id}`)!
        expect(Math.hypot(d[0], d[1])).toBeLessThanOrEqual(npcLimit)
      }
      for (const cluster of withPlayers.clusters) {
        const d = withPlayers.offsets.get(cluster.id)!
        expect(Math.hypot(d[0], d[1])).toBeLessThanOrEqual(clusterLimit)
      }
    }
  })

  it("moves no unaffected marker by more than 4 px when one player steps by 1 block", () => {
    const wide80 = makeCrowdPlayers(80, spawn, 190)
    for (const [scale, coarse, initialPlayers, useStations, useNpcs] of [
      [0.945, false, crowdPlayers, stations, npcs] as const,
      [0.41, true, makeCrowdPlayers(24), stations, npcs] as const,
      [0.945, false, makeCrowdPlayers(24), stations, npcs] as const,
      [4, false, makeCrowdPlayers(40), OVERLAY_STATIONS, OVERLAY_NPCS] as const,
      [4, false, makeCrowdPlayers(80), OVERLAY_STATIONS, OVERLAY_NPCS] as const,
      [0.945, false, wide80, OVERLAY_STATIONS, OVERLAY_NPCS] as const,
      [1, true, wide80, OVERLAY_STATIONS, OVERLAY_NPCS] as const,
    ]) {
      const step0 = layoutMarkers({
        spawn,
        stations: useStations,
        npcs: useNpcs,
        players: initialPlayers,
        scale,
        coarse,
        border,
      })
      const movedPlayers = initialPlayers.map((p, idx) => (idx === 0 ? { ...p, x: p.x + 1 } : p))
      const step1 = layoutMarkers({
        spawn,
        stations: useStations,
        npcs: useNpcs,
        players: movedPlayers,
        scale,
        coarse,
        border,
        previousLayout: step0,
      })

      for (const [id, rect0] of step0.rects.entries()) {
        if (id === `player:${initialPlayers[0].id}`) continue
        const rect1 = step1.rects.get(id)
        if (!rect1) continue
        const cx0 = (rect0.left + rect0.right) / 2
        const cy0 = (rect0.top + rect0.bottom) / 2
        const cx1 = (rect1.left + rect1.right) / 2
        const cy1 = (rect1.top + rect1.bottom) / 2
        expect(Math.hypot(cx1 - cx0, cy1 - cy0), `${id} jump at scale=${scale} coarse=${coarse}`).toBeLessThanOrEqual(4)
      }
    }
  })

  it("keeps overlay places at d1, t1 and m3 within strict shift limits and inside the active border", () => {
    const wide80 = makeCrowdPlayers(80, spawn, 190)
    for (const [label, scale, coarse, testPlayers] of [
      ["d1 default", 0.945, false, OVERLAY_PLAYERS] as const,
      ["t1 default", 0.806, false, OVERLAY_PLAYERS] as const,
      ["m3 default", 0.4095, true, OVERLAY_PLAYERS] as const,
      ["d1 0.28", 0.28, false, OVERLAY_PLAYERS] as const,
      ["m3 0.25", 0.25, true, OVERLAY_PLAYERS] as const,
      ["t1 default 80-wide", 0.806, false, wide80] as const,
      ["m3 default 80-wide", 0.4095, true, wide80] as const,
    ]) {
      const layout = layoutMarkers({
        spawn,
        stations: OVERLAY_STATIONS,
        npcs: OVERLAY_NPCS,
        players: testPlayers,
        scale,
        coarse,
        border,
      })
      assertShiftLimits(layout, coarse, label)
      const halfSpan = 200 * scale
      for (const [id, rect] of layout.visualRects!.entries()) {
        expect(rect.left, `${id} left inside border (${label})`).toBeGreaterThanOrEqual(-halfSpan - 0.1)
        expect(rect.right, `${id} right inside border (${label})`).toBeLessThanOrEqual(halfSpan + 0.1)
        expect(rect.top, `${id} top inside border (${label})`).toBeGreaterThanOrEqual(-halfSpan - 0.1)
        expect(rect.bottom, `${id} bottom inside border (${label})`).toBeLessThanOrEqual(halfSpan + 0.1)
      }
    }
    // Non-colliding stations at d1 stay pinned at 0 px.
    const d1 = layoutMarkers({
      spawn,
      stations: OVERLAY_STATIONS,
      npcs: OVERLAY_NPCS,
      players: OVERLAY_PLAYERS,
      scale: 0.945,
      coarse: false,
      border,
    })
    for (const st of OVERLAY_STATIONS) {
      expect(d1.offsets.get(`station:${st.id}`)).toEqual([0, 0])
    }
  })

  it("bounds colliding station separation within 28 px on touch and 24 px on fine pointers", () => {
    const denseStations: StationMarker[] = Array.from({ length: 12 }, (_, idx) => ({
      id: `st-${String(idx).padStart(2, "0")}`,
      name: `Bahnhof ${idx}`,
      x: spawn.x + (idx - 5.5) * 60,
      z: spawn.z,
    }))
    for (const [scale, coarse] of [
      [0.35, true] as const,
      [0.5, true] as const,
      [0.67, true] as const,
      [0.35, false] as const,
    ]) {
      const layout = layoutMarkers({
        spawn,
        stations: denseStations,
        npcs: [],
        players: [],
        scale,
        coarse,
      })
      assertShiftLimits(layout, coarse, `12 stations scale=${scale} coarse=${coarse}`)
      assertZeroOverlaps(layout.visualRects!, `12 stations visual scale=${scale} coarse=${coarse}`)
      expect(layout.offsets.size).toBe(denseStations.length + 1)
    }
    // Below scale 0.35, far stations stay pinned at [0, 0] so rails never zigzag.
    for (const coarse of [false, true]) {
      const farLayout = layoutMarkers({
        spawn,
        stations: denseStations,
        npcs: [],
        players: [],
        scale: 0.25,
        coarse,
      })
      for (const st of denseStations) {
        expect(farLayout.offsets.get(`station:${st.id}`)).toEqual([0, 0])
      }
    }
  })

  it("preserves cluster ID when the lowest-ID member leaves or a lower-ID member joins, and gives each split one ID", () => {
    const initial: LivePlayer[] = [
      { id: "p-002", name: "Berta", x: 3979, z: 2188, flag: null, country: null },
      { id: "p-003", name: "Clara", x: 3979, z: 2188, flag: null, country: null },
      { id: "p-004", name: "Dora", x: 3979, z: 2188, flag: null, country: null },
      { id: "p-005", name: "Emil", x: 3979, z: 2188, flag: null, country: null },
      { id: "p-006", name: "Fritz", x: 3979, z: 2188, flag: null, country: null },
      { id: "p-007", name: "Gustav", x: 3979, z: 2188, flag: null, country: null },
    ]
    const layout0 = layoutMarkers({ spawn, stations: [], npcs: [], players: initial, scale: 1, coarse: false, border })
    expect(layout0.clusters).toHaveLength(1)
    const originalId = layout0.clusters[0].id

    // Remove the lowest-ID member (p-002): cluster must keep its exact original ID.
    const withoutLowest = initial.slice(1)
    const layout1 = layoutMarkers({
      spawn,
      stations: [],
      npcs: [],
      players: withoutLowest,
      scale: 1,
      coarse: false,
      border,
      previousLayout: layout0,
    })
    expect(layout1.clusters).toHaveLength(1)
    expect(layout1.clusters[0].id).toBe(originalId)

    // Add a member with an even lower ID (p-001): cluster must still keep originalId.
    const withLowerJoin: LivePlayer[] = [
      { id: "p-001", name: "Anton", x: 3979, z: 2188, flag: null, country: null },
      ...withoutLowest,
    ]
    const layout2 = layoutMarkers({
      spawn,
      stations: [],
      npcs: [],
      players: withLowerJoin,
      scale: 1,
      coarse: false,
      border,
      previousLayout: layout1,
    })
    expect(layout2.clusters).toHaveLength(1)
    expect(layout2.clusters[0].id).toBe(originalId)

    // Split a 20-player cluster into two dense halves (8 left, 12 right): the larger half keeps originalId and the other gets a unique ID.
    const twentyInitial: LivePlayer[] = Array.from({ length: 20 }, (_, i) => ({
      id: `s-${String(i).padStart(2, "0")}`,
      name: `Split_${i}`,
      x: 3979,
      z: 2188,
      flag: null,
      country: null,
    }))
    const splitBase = layoutMarkers({
      spawn,
      stations: [],
      npcs: [],
      players: twentyInitial,
      scale: 1,
      coarse: false,
      border,
    })
    expect(splitBase.clusters).toHaveLength(1)
    const splitOriginId = splitBase.clusters[0].id

    const splitPlayers: LivePlayer[] = twentyInitial.map((p, idx) => ({
      ...p,
      x: idx < 8 ? 3830 : 4120,
      z: 2188,
    }))
    const layout3 = layoutMarkers({
      spawn,
      stations: [],
      npcs: [],
      players: splitPlayers,
      scale: 1,
      coarse: false,
      border,
      previousLayout: splitBase,
    })
    expect(layout3.clusters).toHaveLength(2)
    const ids = layout3.clusters.map((c) => c.id)
    expect(new Set(ids).size).toBe(2)
    const larger = layout3.clusters.find((c) => c.players.length === 12)!
    expect(larger.id).toBe(splitOriginId)
  })

  it("bounds candidate probes and finishes layout quickly at CSS scale 0.25 on touch with overlay", () => {
    const input = {
      spawn,
      stations: OVERLAY_STATIONS,
      npcs: OVERLAY_NPCS,
      players: OVERLAY_PLAYERS,
      scale: 0.25,
      coarse: true,
      border,
    }
    // Warm up JIT before measuring so contended CI runners do not time first-call compilation.
    layoutMarkers(input)
    const start = performance.now()
    const layout = layoutMarkers(input)
    const elapsedMs = performance.now() - start
    expect(layout.probeStats!.max).toBeLessThanOrEqual(MAX_CANDIDATE_PROBES)
    expect(layout.probeStats!.total).toBeLessThanOrEqual(MAX_CANDIDATE_PROBES * 16)
    expect(elapsedMs).toBeLessThan(250)
    assertShiftLimits(layout, true, "H4 overlay scale=0.25 coarse")
  })

  it("allocates at least 42 px separation rectangles for every marker on coarse pointers", () => {
    for (const scale of SCALE_STEPS) {
      const layout = layoutMarkers({
        spawn,
        stations,
        npcs,
        players: crowdPlayers,
        scale,
        coarse: true,
        border,
      })
      for (const [id, rect] of layout.rects.entries()) {
        expect(rect.right - rect.left, `${id} width on coarse`).toBeGreaterThanOrEqual(42 - 1e-9)
        expect(rect.bottom - rect.top, `${id} height on coarse`).toBeGreaterThanOrEqual(42 - 1e-9)
      }
    }
  })

  it("keeps non-colliding stations pinned on their exact rail coordinates", () => {
    const layout = layoutMarkers({
      spawn,
      stations,
      npcs,
      players: crowdPlayers,
      scale: 1,
      coarse: false,
      border,
    })
    for (const station of stations) {
      const delta = layout.offsets.get(`station:${station.id}`)!
      expect(delta[0]).toBe(0)
      expect(delta[1]).toBe(0)
    }
  })

  it("measures wide player names with canvas metrics and prevents pill overlap", () => {
    clearPlayerPillWidthCache()
    const wideName = "WWWWWWWWWWWWWWWW"
    const fallbackWidth = estimatePlayerPillWidth({ name: wideName, flag: "germany" })
    expect(fallbackWidth).toBeGreaterThanOrEqual(245)

    // Verify cached canvas measureText path when canvas 2D context is available.
    clearPlayerPillWidthCache()
    const measureText = vi.fn<(text: string) => { width: number }>((text) => ({
      width: text === wideName ? 196 : text.length * 8,
    }))
    const originalGetContext = Object.getOwnPropertyDescriptor(HTMLCanvasElement.prototype, "getContext")
    Object.defineProperty(HTMLCanvasElement.prototype, "getContext", {
      configurable: true,
      value: () => ({ font: "", measureText }),
    })

    try {
      const measuredFirst = estimatePlayerPillWidth({ name: wideName, flag: "germany" })
      const measuredSecond = estimatePlayerPillWidth({ name: wideName, flag: "germany" })
      expect(measuredFirst).toBe(40 + 200 + 21)
      expect(measuredSecond).toBe(measuredFirst)
      expect(measureText).toHaveBeenCalledTimes(1)
    } finally {
      if (originalGetContext) {
        Object.defineProperty(HTMLCanvasElement.prototype, "getContext", originalGetContext)
      }
    }

    // Two wide-name players 200 px apart must compact instead of letting the left pill cover the right player.
    const widePair: LivePlayer[] = [
      { id: "w1", name: wideName, x: 4500, z: 2600, flag: "germany", country: "Deutschland" },
      { id: "w2", name: "MommyWolf_WWM", x: 4700, z: 2600, flag: "germany", country: "Deutschland" },
    ]
    const layout = layoutMarkers({
      spawn,
      stations: [],
      npcs: [],
      players: widePair,
      scale: 1,
      coarse: false,
    })
    expect(layout.compactPlayers.has("w1")).toBe(true)
    assertZeroOverlaps(layout.rects, "wide pill pair")
  })
})
