import { describe, expect, it } from "vitest"
import { interpolateMarkerLayout } from "./layout-zoom"
import type { MarkerLayout, SeparationRect } from "./separate"
import { layoutMarkers, rectsOverlap } from "./separate"
import type { BorderInfo, LivePlayer, NpcMarker, StationMarker } from "./types"

const SPAWN = { x: 3979, z: 2188 }
const LIVE_BORDER: BorderInfo = {
  name: "Siedlung",
  points: [
    [3779, 1988],
    [4179, 1988],
    [4179, 2388],
    [3779, 2388],
  ],
}
const FINN: NpcMarker = {
  id: "6f1c3c5e-6a43-4c1b-9a7e-2a5d8c0b3e41",
  name: "Monsieur_Finn",
  x: 3980,
  z: 2194,
  colour: "#a83232",
  symbol: "CHEST",
  head: "/heads/finn.png",
}
const OVERLAY_STATIONS: StationMarker[] = [
  { id: "station-nordtor", name: "Nordtor Bahnhof", x: 3979, z: 2030 },
  { id: "station-markt", name: "Marktplatz", x: 4012, z: 2202 },
  { id: "station-suedhafen", name: "Suedhafen", x: 4135, z: 2340 },
]
const OVERLAY_NPCS: NpcMarker[] = [
  FINN,
  { id: "npc-handwerker", name: "Meister_Bram", x: 3985, z: 2186, colour: "#c89628", symbol: "PICKAXE", head: null },
  { id: "npc-kartenmacher", name: "Klara_Nord", x: 3974, z: 2192, colour: "#00707a", symbol: "EYE", head: null },
  { id: "npc-wache", name: "Torwache_Otto", x: 3992, z: 2180, colour: "#345ab4", symbol: "SHIELD", head: null },
]
const OVERLAY_PLAYERS: LivePlayer[] = [
  { id: "069a79f4-44e9-4726-a5be-fca90e38aaf5", name: "Notch", x: 3979, z: 2188, flag: null, country: null },
  { id: "853c80ef-3c37-49fd-aa49-938b674adae6", name: "jeb_", x: 3980, z: 2189, flag: "unitedkingdom", country: null },
  {
    id: "61699b2e-d327-4a01-9f1e-0ea8c3f06bc6",
    name: "Dinnerbone",
    x: 3981,
    z: 2187,
    flag: "unitedstates",
    country: null,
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
  { id: "a1b2c3d4-0003-4000-8000-000000000003", name: "Sora_JP", x: 4090, z: 2150, flag: null, country: null },
  { id: "a1b2c3d4-0004-4000-8000-000000000004", name: "Elise_FR", x: 3880, z: 2140, flag: null, country: null },
  {
    id: "a1b2c3d4-0005-4000-8000-000000000005",
    name: "Bram_NL",
    x: 4110,
    z: 2270,
    flag: "netherlands",
    country: "Niederlande",
  },
  { id: "a1b2c3d4-0006-4000-8000-000000000006", name: "Kuba_PL", x: 3840, z: 2310, flag: null, country: null },
  { id: "a1b2c3d4-0007-4000-8000-000000000007", name: "Mateo_ES", x: 4132, z: 2338, flag: null, country: null },
  { id: "a1b2c3d4-0008-4000-8000-000000000008", name: "Wanderer", x: 3979, z: 2034, flag: null, country: null },
]

const FLICKER_LIVE_D1_150_30_COORDS: readonly [number, number][] = [
  [3939, 2196],
  [3983, 2197],
  [3935, 2254],
  [3944, 2194],
  [4004, 2253],
  [3943, 2188],
  [4047, 2226],
  [4043, 2139],
  [3923, 2167],
  [4040, 2227],
  [4050, 2261],
  [4031, 2140],
  [3908, 2259],
  [4054, 2182],
  [4006, 2199],
  [4027, 2172],
  [3994, 2203],
  [3993, 2212],
  [3966, 2149],
  [3981, 2224],
  [3973, 2114],
  [3965, 2224],
  [3921, 2198],
  [3922, 2119],
  [3983, 2143],
  [3999, 2119],
  [4041, 2146],
  [3905, 2221],
  [3951, 2144],
  [3907, 2216],
]

const FLICKER_OVER_T1_250_60_COORDS: readonly [number, number][] = [
  [4041, 2091],
  [3892, 2242],
  [4067, 2229],
  [3988, 2289],
  [3941, 2217],
  [4027, 2179],
  [4083, 2088],
  [3931, 2090],
  [4059, 2286],
  [3945, 2281],
  [4044, 2080],
  [3966, 2176],
  [4082, 2114],
  [3914, 2206],
  [3905, 2169],
  [3962, 2311],
  [3906, 2299],
  [3917, 2087],
  [4031, 2078],
  [4070, 2229],
  [3941, 2300],
  [4101, 2269],
  [3959, 2306],
  [3884, 2276],
  [3954, 2162],
  [4088, 2154],
  [4040, 2180],
  [3966, 2079],
  [3949, 2264],
  [3908, 2200],
  [4050, 2234],
  [4077, 2272],
  [4039, 2204],
  [3861, 2280],
  [3877, 2193],
  [3878, 2099],
  [4001, 2233],
  [3869, 2139],
  [3979, 2150],
  [3926, 2142],
  [4038, 2308],
  [3896, 2103],
  [4029, 2311],
  [4091, 2069],
  [3993, 2149],
  [3878, 2127],
  [4004, 2220],
  [3993, 2164],
  [4006, 2119],
  [3994, 2236],
  [3856, 2136],
  [3987, 2142],
  [3860, 2131],
  [4073, 2077],
  [3986, 2234],
  [3892, 2165],
  [3874, 2294],
  [3856, 2105],
  [3944, 2288],
  [4079, 2134],
]

function playersFromCoords(coords: readonly [number, number][]): LivePlayer[] {
  return coords.map(([x, z], i) => ({
    id: `a1b2c3d4-0000-4000-8000-${String(i).padStart(12, "0")}`,
    name: `Spieler_${i}`,
    x,
    z,
    flag: i % 2 === 1 ? "germany" : null,
    country: i % 2 === 1 ? "Deutschland" : null,
  }))
}

function makeSeededCrowd(count: number, spread: number, seedStart = 99): LivePlayer[] {
  let seed = seedStart
  const rnd = () => {
    seed = (seed * 48271) % 2147483647
    return seed / 2147483647
  }
  return Array.from({ length: count }, (_, i) => ({
    id: `a1b2c3d4-0000-4000-8000-${String(i).padStart(12, "0")}`,
    name: `Spieler_${i}`,
    x: Math.round(SPAWN.x + (rnd() - 0.5) * spread),
    z: Math.round(SPAWN.z + (rnd() - 0.5) * spread),
    flag: i % 2 === 1 ? "germany" : null,
    country: i % 2 === 1 ? "Deutschland" : null,
  }))
}

function markerWorldPos(
  layout: MarkerLayout,
  id: string,
  npcs: readonly NpcMarker[],
  stations: readonly StationMarker[],
  players: readonly LivePlayer[],
  scale: number,
): [number, number] | null {
  const off = layout.offsets.get(id)
  if (!off) return null
  if (id === "spawn") return [SPAWN.x * scale + off[0], SPAWN.z * scale + off[1]]
  if (id.startsWith("npc:")) {
    const npc = npcs.find((n) => `npc:${n.id}` === id)
    return npc ? [npc.x * scale + off[0], npc.z * scale + off[1]] : null
  }
  if (id.startsWith("station:")) {
    const station = stations.find((s) => `station:${s.id}` === id)
    return station ? [station.x * scale + off[0], station.z * scale + off[1]] : null
  }
  if (id.startsWith("player:")) {
    const player = players.find((p) => `player:${p.id}` === id)
    return player ? [player.x * scale + off[0], player.z * scale + off[1]] : null
  }
  const cluster = layout.clusters.find((c) => c.id === id)
  return cluster ? [cluster.x * scale + off[0], cluster.z * scale + off[1]] : null
}

describe("marker layout stability, visibility, scale and zoom transitions", () => {
  it("produces zero flicker across repeated updates and unrelated distant motion on saved flicker cases", () => {
    const liveCase = playersFromCoords(FLICKER_LIVE_D1_150_30_COORDS)
    const overCase = playersFromCoords(FLICKER_OVER_T1_250_60_COORDS)

    const cases: Array<{
      name: string
      players: LivePlayer[]
      npcs: NpcMarker[]
      stations: StationMarker[]
      scale: number
      coarse: boolean
    }> = [
      { name: "live-d1-150-30", players: liveCase, npcs: [FINN], stations: [], scale: 0.945, coarse: false },
      {
        name: "over-t1-250-60",
        players: overCase,
        npcs: OVERLAY_NPCS,
        stations: OVERLAY_STATIONS,
        scale: 0.8064,
        coarse: false,
      },
    ]

    for (const c of cases) {
      let cur = layoutMarkers({
        spawn: SPAWN,
        npcs: c.npcs,
        stations: c.stations,
        players: c.players,
        scale: c.scale,
        coarse: c.coarse,
        border: LIVE_BORDER,
      })
      for (let i = 0; i < 8; i++) {
        const next = layoutMarkers({
          spawn: SPAWN,
          npcs: c.npcs,
          stations: c.stations,
          players: c.players,
          scale: c.scale,
          coarse: c.coarse,
          border: LIVE_BORDER,
          previousLayout: cur,
        })
        let maxShift = 0
        let pops = 0
        for (const id of new Set([...cur.offsets.keys(), ...next.offsets.keys()])) {
          const p = markerWorldPos(cur, id, c.npcs, c.stations, c.players, c.scale)
          const q = markerWorldPos(next, id, c.npcs, c.stations, c.players, c.scale)
          if (!p || !q) pops += 1
          else maxShift = Math.max(maxShift, Math.hypot(p[0] - q[0], p[1] - q[1]))
        }
        expect({ case: c.name, iter: i, maxShift, pops }).toEqual({ case: c.name, iter: i, maxShift: 0, pops: 0 })
        cur = next
      }

      // Adding a far-away moving player outside the border must not disturb any existing marker.
      const outsider: LivePlayer = {
        id: "ffffffff-0000-4000-8000-000000000099",
        name: "FarScout",
        x: 4500,
        z: 2500,
        flag: null,
        country: null,
      }
      const withOutsider = layoutMarkers({
        spawn: SPAWN,
        npcs: c.npcs,
        stations: c.stations,
        players: [...c.players, outsider],
        scale: c.scale,
        coarse: c.coarse,
        border: LIVE_BORDER,
        previousLayout: cur,
      })
      const movedOutsider = layoutMarkers({
        spawn: SPAWN,
        npcs: c.npcs,
        stations: c.stations,
        players: [...c.players, { ...outsider, x: outsider.x + 1 }],
        scale: c.scale,
        coarse: c.coarse,
        border: LIVE_BORDER,
        previousLayout: withOutsider,
      })
      for (const id of withOutsider.offsets.keys()) {
        if (id === `player:${outsider.id}`) continue
        const p = markerWorldPos(withOutsider, id, c.npcs, c.stations, [...c.players, outsider], c.scale)
        const q = markerWorldPos(movedOutsider, id, c.npcs, c.stations, [...c.players, outsider], c.scale)
        expect(p).not.toBeNull()
        expect(q).not.toBeNull()
        expect(Math.hypot(p![0] - q![0], p![1] - q![1])).toBe(0)
      }
    }
  })

  it("keeps unrelated markers stable on 1-block steps for all 12 overlay players across 4 directions on live and overlay places", () => {
    const views: Array<[string, number, boolean]> = [
      ["d1", 0.945, false],
      ["t1", 0.8064, false],
      ["m3", 0.4095, true],
    ]
    const placeSets: Array<[string, readonly NpcMarker[], readonly StationMarker[]]> = [
      ["live", [FINN], []],
      ["overlay", OVERLAY_NPCS, OVERLAY_STATIONS],
    ]
    const dirs: Array<[number, number]> = [
      [1, 0],
      [-1, 0],
      [0, 1],
      [0, -1],
    ]
    const problems: string[] = []
    for (const [placeLabel, npcs, stations] of placeSets) {
      for (const [vn, scale, coarse] of views) {
        const base = layoutMarkers({
          spawn: SPAWN,
          npcs,
          stations,
          players: OVERLAY_PLAYERS,
          scale,
          coarse,
          border: LIVE_BORDER,
        })
        for (let idx = 0; idx < OVERLAY_PLAYERS.length; idx++) {
          for (const [dx, dz] of dirs) {
            const moved = OVERLAY_PLAYERS.map((p, i) => (i === idx ? { ...p, x: p.x + dx, z: p.z + dz } : p))
            const next = layoutMarkers({
              spawn: SPAWN,
              npcs,
              stations,
              players: moved,
              scale,
              coarse,
              border: LIVE_BORDER,
              previousLayout: base,
            })
            const movedId = OVERLAY_PLAYERS[idx].id
            const mine = (id: string) =>
              id === `player:${movedId}` ||
              [base, next].some((l) => l.clusters.find((c) => c.id === id)?.players.some((p) => p.id === movedId))
            for (const id of new Set([...base.offsets.keys(), ...next.offsets.keys()])) {
              if (mine(id)) continue
              const p = markerWorldPos(base, id, npcs, stations, OVERLAY_PLAYERS, scale)
              const q = markerWorldPos(next, id, npcs, stations, moved, scale)
              if (!p || !q) {
                problems.push(`${placeLabel}/${vn} ${OVERLAY_PLAYERS[idx].name} (${dx},${dz}) pop ${id}`)
              } else {
                const d = Math.hypot(p[0] - q[0], p[1] - q[1])
                if (d > 4) {
                  problems.push(
                    `${placeLabel}/${vn} ${OVERLAY_PLAYERS[idx].name} (${dx},${dz}) ${id} moved ${d.toFixed(1)}px`,
                  )
                }
              }
            }
          }
        }
      }
    }
    expect(problems).toEqual([])
  })

  it("keeps zero visual overlap in default d1, t1 and m3 views and pins Marktplatz on its rail when visually clear", () => {
    const checks: Array<[string, number, boolean, boolean]> = [
      ["d1", 0.945, false, true],
      ["t1", 0.8064, false, true],
      ["m3", 0.4095, true, false],
      ["m3-zoomed", 0.85, true, true],
    ]
    for (const [vn, scale, coarse, expectPinned] of checks) {
      const layout = layoutMarkers({
        spawn: SPAWN,
        npcs: OVERLAY_NPCS,
        stations: OVERLAY_STATIONS,
        players: OVERLAY_PLAYERS,
        scale,
        coarse,
        border: LIVE_BORDER,
      })
      const entries = [...(layout.visualRects?.entries() ?? [])]
      const overlaps: string[] = []
      for (let i = 0; i < entries.length; i++) {
        for (let j = i + 1; j < entries.length; j++) {
          if (rectsOverlap(entries[i][1], entries[j][1])) {
            overlaps.push(`${vn}: ${entries[i][0]} <-> ${entries[j][0]}`)
          }
        }
      }
      expect(overlaps).toEqual([])
      const marktOffset = layout.offsets.get("station:station-markt")
      expect(marktOffset).toBeDefined()
      expect(expectPinned ? marktOffset : [0, 0]).toEqual([0, 0])
    }
  })

  it("accounts for every player once with zero pill overlaps and fast layout for 200 and 500 players", () => {
    for (const n of [200, 500]) {
      const players = makeSeededCrowd(n, 400, 99 + n)
      for (const [, scale, coarse] of [
        ["d1", 0.945, false],
        ["t1", 0.8064, false],
        ["m3", 0.4095, true],
      ] as const) {
        const t0 = performance.now()
        const layout = layoutMarkers({
          spawn: SPAWN,
          npcs: OVERLAY_NPCS,
          stations: OVERLAY_STATIONS,
          players,
          scale,
          coarse,
          border: LIVE_BORDER,
        })
        const elapsedMs = performance.now() - t0
        expect(elapsedMs).toBeLessThan(500)
        expect(layout.probeStats?.max ?? 0).toBeLessThanOrEqual(64)

        const counts = new Map<string, number>()
        for (const p of players) counts.set(p.id, 0)
        for (const c of layout.clusters) {
          for (const p of c.players) {
            counts.set(p.id, (counts.get(p.id) ?? 0) + 1)
          }
        }
        for (const p of players) {
          if (layout.offsets.has(`player:${p.id}`)) {
            counts.set(p.id, (counts.get(p.id) ?? 0) + 1)
          }
        }
        for (const [, count] of counts) {
          expect(count).toBe(1)
        }

        const dynRects: SeparationRect[] = []
        for (const c of layout.clusters) {
          const r = layout.visualRects?.get(c.id)
          if (r) dynRects.push(r)
        }
        for (const p of players) {
          const id = `player:${p.id}`
          if (layout.offsets.has(id)) {
            const r = layout.visualRects?.get(id)
            if (r) dynRects.push(r)
          }
        }
        for (let i = 0; i < dynRects.length; i++) {
          for (let j = i + 1; j < dynRects.length; j++) {
            expect(rectsOverlap(dynRects[i], dynRects[j])).toBe(false)
          }
        }
      }
    }
  })

  it("interpolates marker layouts smoothly across zoom transitions without mid-zoom topology jumps", () => {
    const crowd = makeSeededCrowd(40, 250, 77)
    const transitions: Array<[number, number]> = [
      [0.945, 0.4095],
      [0.4095, 1.5],
    ]
    for (const [startScale, targetScale] of transitions) {
      const startLayout = layoutMarkers({
        spawn: SPAWN,
        npcs: OVERLAY_NPCS,
        stations: OVERLAY_STATIONS,
        players: crowd,
        scale: startScale,
        coarse: false,
        border: LIVE_BORDER,
      })
      const targetLayout = layoutMarkers({
        spawn: SPAWN,
        npcs: OVERLAY_NPCS,
        stations: OVERLAY_STATIONS,
        players: crowd,
        scale: targetScale,
        coarse: false,
        border: LIVE_BORDER,
      })
      const steps = 16
      let prev = interpolateMarkerLayout({
        startLayout,
        targetLayout,
        startScale,
        targetScale,
        progress: 0,
        spawn: SPAWN,
        players: crowd,
      })
      for (let s = 1; s <= steps; s++) {
        const progress = s / steps
        const cur = interpolateMarkerLayout({
          startLayout,
          targetLayout,
          startScale,
          targetScale,
          progress,
          spawn: SPAWN,
          players: crowd,
        })
        expect(cur.clusters).toBe(targetLayout.clusters)
        for (const [id, curOff] of cur.offsets) {
          const prevOff = prev.offsets.get(id)
          expect(prevOff).toBeDefined()
          expect(Math.hypot(curOff[0] - prevOff![0], curOff[1] - prevOff![1])).toBeLessThan(15)
        }
        prev = cur
      }
      expect(prev).toBe(targetLayout)
    }
  })
})
