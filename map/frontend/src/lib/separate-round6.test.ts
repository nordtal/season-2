import { describe, expect, it } from "vitest"
import { rectOverlapArea } from "./layout-geometry"
import { scaleMarkerLayout } from "./layout-zoom"
import type { MarkerLayout, SeparationRect } from "./separate"
import { clearPlayerPillWidthCache, layoutMarkers } from "./separate"
import type { BorderInfo, LivePlayer, NpcMarker, StationMarker } from "./types"
import { SCALE_STEPS } from "./viewport"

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

interface DomMarkerBox {
  id: string
  kind: "spawn" | "npc" | "player" | "cluster" | "station"
  z: number
  visRect: SeparationRect
  hitRect: SeparationRect
  centerX: number
  centerY: number
}

function sortEntries<T>(m: ReadonlyMap<string, T>): [string, T][] {
  return [...m.entries()].toSorted(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0))
}

function buildDomOrderBoxes(
  layout: MarkerLayout,
  stations: readonly StationMarker[],
  npcs: readonly NpcMarker[],
  players: readonly LivePlayer[],
  scale: number,
  coarse: boolean,
): DomMarkerBox[] {
  const boxes: DomMarkerBox[] = []
  const far = scale < 0.35
  const expandHit = (cx: number, cy: number, vis: SeparationRect): SeparationRect => {
    if (!coarse) return vis
    const w = Math.max(vis.right - vis.left, 40)
    const h = Math.max(vis.bottom - vis.top, 40)
    return { left: cx - w / 2, top: cy - h / 2, right: cx + w / 2, bottom: cy + h / 2 }
  }

  const spawnVis: SeparationRect = { left: -14, top: -14, right: 14, bottom: 14 }
  boxes.push({
    id: "spawn",
    kind: "spawn",
    z: coarse ? 4 : 2,
    visRect: spawnVis,
    hitRect: expandHit(0, 0, spawnVis),
    centerX: 0,
    centerY: 0,
  })

  for (const n of npcs) {
    const id = `npc:${n.id}`
    const off = layout.offsets.get(id) ?? [0, 0]
    const cx = (n.x - SPAWN.x) * scale + off[0]
    const cy = (n.z - SPAWN.z) * scale + off[1]
    const half = layout.compactNpcs?.has(n.id) ? 10 : 14
    const vis = { left: cx - half, top: cy - half, right: cx + half, bottom: cy + half }
    boxes.push({ id, kind: "npc", z: 2, visRect: vis, hitRect: expandHit(cx, cy, vis), centerX: cx, centerY: cy })
  }

  for (const p of players) {
    if (layout.clusteredPlayerIds.has(p.id)) continue
    const id = `player:${p.id}`
    const off = layout.offsets.get(id) ?? [0, 0]
    const cx = (p.x - SPAWN.x) * scale + off[0]
    const cy = (p.z - SPAWN.z) * scale + off[1]
    const compact = layout.compactPlayers.has(p.id)
    let vis: SeparationRect
    if (compact) {
      vis = { left: cx - 14, top: cy - 14, right: cx + 14, bottom: cy + 14 }
    } else {
      const fullVis = layout.visualRects?.get(id)
      if (!fullVis) continue
      vis = fullVis
    }
    const midX = (vis.left + vis.right) / 2
    const midY = (vis.top + vis.bottom) / 2
    boxes.push({
      id,
      kind: "player",
      z: 2,
      visRect: vis,
      hitRect: expandHit(midX, midY, vis),
      centerX: midX,
      centerY: midY,
    })
  }

  for (const c of layout.clusters) {
    const vis = layout.visualRects?.get(c.id)
    if (!vis) continue
    const cx = (vis.left + vis.right) / 2
    const cy = (vis.top + vis.bottom) / 2
    boxes.push({
      id: c.id,
      kind: "cluster",
      z: 2,
      visRect: vis,
      hitRect: expandHit(cx, cy, vis),
      centerX: cx,
      centerY: cy,
    })
  }

  for (const s of stations) {
    const id = `station:${s.id}`
    const off = layout.offsets.get(id) ?? [0, 0]
    const cx = (s.x - SPAWN.x) * scale + off[0]
    const cy = (s.z - SPAWN.z) * scale + off[1]
    const half = far ? 4 : 10
    const vis = { left: cx - half, top: cy - half, right: cx + half, bottom: cy + half }
    const z = coarse && far ? 5 : 3
    const hitRect = coarse && far ? vis : expandHit(cx, cy, vis)
    boxes.push({ id, kind: "station", z, visRect: vis, hitRect, centerX: cx, centerY: cy })
  }

  return boxes
}

function isBoxAbove(a: DomMarkerBox, idxA: number, b: DomMarkerBox, idxB: number): boolean {
  return b.z > a.z || (b.z === a.z && idxB > idxA)
}

function measureDomVisibility(boxes: readonly DomMarkerBox[], useHitCover: boolean, far: boolean): string[] {
  const failures: string[] = []
  for (let i = 0; i < boxes.length; i++) {
    const target = boxes[i]
    const r = target.visRect
    const w = r.right - r.left
    const h = r.bottom - r.top
    const skipFarStationCenter = (other: DomMarkerBox) =>
      far &&
      Math.hypot(target.centerX - other.centerX, target.centerY - other.centerY) <= 10 + 1e-4 &&
      ((target.kind === "spawn" && other.kind === "station") || (target.kind === "station" && other.kind === "station"))

    let free = 0
    const grid = 12
    for (let gx = 0; gx < grid; gx++) {
      for (let gy = 0; gy < grid; gy++) {
        const px = r.left + ((gx + 0.5) / grid) * w
        const py = r.top + ((gy + 0.5) / grid) * h
        let covered = false
        for (let j = 0; j < boxes.length; j++) {
          if (i === j || !isBoxAbove(target, i, boxes[j], j)) continue
          const cover = useHitCover ? boxes[j].hitRect : boxes[j].visRect
          if (px >= cover.left && px <= cover.right && py >= cover.top && py <= cover.bottom) {
            covered = true
            break
          }
        }
        if (!covered) free += 1
      }
    }
    const freeFrac = free / (grid * grid)
    let centerCoveredBy: string | null = null
    for (let j = 0; j < boxes.length; j++) {
      if (i === j || !isBoxAbove(target, i, boxes[j], j) || skipFarStationCenter(boxes[j])) continue
      const cover = useHitCover ? boxes[j].hitRect : boxes[j].visRect
      if (
        target.centerX >= cover.left &&
        target.centerX <= cover.right &&
        target.centerY >= cover.top &&
        target.centerY <= cover.bottom
      ) {
        centerCoveredBy = boxes[j].id
      }
    }
    if (freeFrac < 0.5 || centerCoveredBy !== null) {
      failures.push(`${target.id}: ${(freeFrac * 100).toFixed(0)}% free, centerBy=${centerCoveredBy ?? "none"}`)
    }
  }
  return failures
}

const VIEW_SPECS: readonly { name: string; dpr: number; coarse: boolean; defScale: number }[] = [
  { name: "d1", dpr: 1, coarse: false, defScale: 0.945 },
  { name: "d2", dpr: 2, coarse: false, defScale: 0.945 },
  { name: "t1", dpr: 1, coarse: false, defScale: 0.8064 },
  { name: "t2", dpr: 1, coarse: false, defScale: 0.8064 },
  { name: "m3", dpr: 3, coarse: true, defScale: 0.4095 },
]

function assertBitForBitEqual(a: MarkerLayout, b: MarkerLayout, label: string): void {
  expect(sortEntries(b.offsets), `${label} offsets`).toEqual(sortEntries(a.offsets))
  expect(b.clusters, `${label} clusters`).toEqual(a.clusters)
  expect([...b.compactPlayers].toSorted(), `${label} compactPlayers`).toEqual([...a.compactPlayers].toSorted())
  expect([...(b.compactNpcs ?? [])].toSorted(), `${label} compactNpcs`).toEqual([...(a.compactNpcs ?? [])].toSorted())
  expect(sortEntries(b.rects), `${label} rects`).toEqual(sortEntries(a.rects))
  expect(sortEntries(b.visualRects ?? new Map()), `${label} visualRects`).toEqual(
    sortEntries(a.visualRects ?? new Map()),
  )
}

describe("same-scale landmark stability, touch hit visibility and pinch scaling", () => {
  it("returns bit-for-bit identical layouts on same-scale repeat updates across every zoom step and re-places when places change", () => {
    for (const v of VIEW_SPECS) {
      const scales = [
        v.defScale,
        ...SCALE_STEPS.map((s) => s / v.dpr)
          .filter((s) => s < v.defScale)
          .toReversed(),
      ]
      let chained: MarkerLayout | null = null
      for (const scale of scales) {
        const input = {
          spawn: SPAWN,
          npcs: OVERLAY_NPCS,
          stations: OVERLAY_STATIONS,
          players: OVERLAY_PLAYERS,
          scale,
          coarse: v.coarse,
          border: LIVE_BORDER,
        }
        const cold = layoutMarkers(input)
        const repeatCold = layoutMarkers({ ...input, previousLayout: cold })
        assertBitForBitEqual(cold, repeatCold, `${v.name}-cold @${scale.toFixed(3)}`)

        chained = layoutMarkers({ ...input, previousLayout: chained })
        const repeatChained = layoutMarkers({ ...input, previousLayout: chained })
        assertBitForBitEqual(chained, repeatChained, `${v.name}-chain @${scale.toFixed(3)}`)
      }
    }

    const baseInput = {
      spawn: SPAWN,
      npcs: OVERLAY_NPCS,
      stations: OVERLAY_STATIONS,
      players: OVERLAY_PLAYERS,
      scale: 0.945,
      coarse: false,
      border: LIVE_BORDER,
    }
    const base = layoutMarkers(baseInput)
    const extraNpc: NpcMarker = {
      id: "npc-extra",
      name: "Bote_Lina",
      x: 3981,
      z: 2193,
      colour: "#2d7d46",
      symbol: "BOOK",
      head: null,
    }
    const withAdded = layoutMarkers({ ...baseInput, npcs: [...OVERLAY_NPCS, extraNpc], previousLayout: base })
    expect(withAdded.placesSignature).not.toBe(base.placesSignature)
    expect(withAdded.offsets.has("npc:npc-extra")).toBe(true)

    const withRemoved = layoutMarkers({
      ...baseInput,
      npcs: OVERLAY_NPCS.filter((n) => n.id !== "npc-wache"),
      previousLayout: base,
    })
    expect(withRemoved.placesSignature).not.toBe(base.placesSignature)
    expect(withRemoved.offsets.has("npc:npc-wache")).toBe(false)

    const withMoved = layoutMarkers({
      ...baseInput,
      npcs: OVERLAY_NPCS.map((n) => (n.id === FINN.id ? { ...n, x: n.x + 20 } : n)),
      previousLayout: base,
    })
    expect(withMoved.placesSignature).not.toBe(base.placesSignature)
  })

  it("keeps every marker centre free and at least half visible across every zoom step on d1, d2, t1, t2 and m3 with and without previousLayout", () => {
    const allFailures: string[] = []
    for (const v of VIEW_SPECS) {
      const downScales = [
        v.defScale,
        ...SCALE_STEPS.map((s) => s / v.dpr)
          .filter((s) => s < v.defScale)
          .toReversed(),
      ]
      const upScales = downScales.toReversed().slice(1)
      const checkLayout = (tag: string, scale: number, layout: MarkerLayout) => {
        const far = scale < 0.35
        if (far) {
          for (const st of OVERLAY_STATIONS) {
            const off = layout.offsets.get(`station:${st.id}`)
            if (!off || Math.hypot(off[0], off[1]) > 1e-6) {
              allFailures.push(`FAR-PIN ${tag} @${scale.toFixed(3)}: ${st.id} shifted ${JSON.stringify(off)}`)
            }
          }
        }
        const boxes = buildDomOrderBoxes(layout, OVERLAY_STATIONS, OVERLAY_NPCS, OVERLAY_PLAYERS, scale, v.coarse)
        const visFail = measureDomVisibility(boxes, false, far)
        const hitFail = v.coarse ? measureDomVisibility(boxes, true, far) : []
        if (visFail.length > 0) {
          allFailures.push(`VIS ${tag} @${scale.toFixed(3)}: ${visFail.join("; ")}`)
        }
        if (hitFail.length > 0) {
          allFailures.push(`HIT ${tag} @${scale.toFixed(3)}: ${hitFail.join("; ")}`)
        }
      }

      for (const scale of downScales) {
        const input = {
          spawn: SPAWN,
          npcs: OVERLAY_NPCS,
          stations: OVERLAY_STATIONS,
          players: OVERLAY_PLAYERS,
          scale,
          coarse: v.coarse,
          border: LIVE_BORDER,
        }
        const cold = layoutMarkers(input)
        checkLayout(`${v.name}-cold`, scale, cold)
        const repeat = layoutMarkers({ ...input, previousLayout: cold })
        checkLayout(`${v.name}-repeat`, scale, repeat)
      }

      let prev: MarkerLayout | null = null
      for (const scale of [...downScales, ...upScales]) {
        const cur = layoutMarkers({
          spawn: SPAWN,
          npcs: OVERLAY_NPCS,
          stations: OVERLAY_STATIONS,
          players: OVERLAY_PLAYERS,
          scale,
          coarse: v.coarse,
          border: LIVE_BORDER,
          previousLayout: prev,
        })
        checkLayout(`${v.name}-chain`, scale, cur)
        prev = cur
      }
    }
    expect(allFailures).toEqual([])
  })

  it("unlocks landmarks when players arrive after initial world load across every zoom step on d1, d2, t1, t2 and m3", () => {
    const allFailures: string[] = []
    for (const v of VIEW_SPECS) {
      const scales = [
        v.defScale,
        ...SCALE_STEPS.map((s) => s / v.dpr)
          .filter((s) => s < v.defScale)
          .toReversed(),
      ]
      for (const scale of scales) {
        const far = scale < 0.35
        const noPlayers = layoutMarkers({
          spawn: SPAWN,
          npcs: OVERLAY_NPCS,
          stations: OVERLAY_STATIONS,
          players: [],
          scale,
          coarse: v.coarse,
          border: LIVE_BORDER,
        })
        const arrived = layoutMarkers({
          spawn: SPAWN,
          npcs: OVERLAY_NPCS,
          stations: OVERLAY_STATIONS,
          players: OVERLAY_PLAYERS,
          scale,
          coarse: v.coarse,
          border: LIVE_BORDER,
          previousLayout: noPlayers,
        })

        const boxes = buildDomOrderBoxes(arrived, OVERLAY_STATIONS, OVERLAY_NPCS, OVERLAY_PLAYERS, scale, v.coarse)
        const visFail = measureDomVisibility(boxes, false, far)
        const hitFail = v.coarse ? measureDomVisibility(boxes, true, far) : []
        if (visFail.length > 0) {
          allFailures.push(`VIS ${v.name} @${scale.toFixed(3)}: ${visFail.join("; ")}`)
        }
        if (hitFail.length > 0) {
          allFailures.push(`HIT ${v.name} @${scale.toFixed(3)}: ${hitFail.join("; ")}`)
        }

        if (scale === v.defScale && (v.name === "d1" || v.name === "d2" || v.name === "m3")) {
          const visEntries = [...(arrived.visualRects?.entries() ?? [])]
          for (let i = 0; i < visEntries.length; i++) {
            for (let j = i + 1; j < visEntries.length; j++) {
              const ov = rectOverlapArea(visEntries[i][1], visEntries[j][1])
              if (ov > 0.5) {
                allFailures.push(
                  `DEFAULT-OVERLAP ${v.name}: ${visEntries[i][0]} x ${visEntries[j][0]} = ${ov.toFixed(1)}px2`,
                )
              }
            }
          }
        }
      }
    }
    expect(allFailures).toEqual([])
  })

  it("keeps marker offsets unchanged and within strict shift limits during 2.4x, 4x and 10x pinch without changing topology", () => {
    const startScale = 0.4095
    const startLayout = layoutMarkers({
      spawn: SPAWN,
      npcs: OVERLAY_NPCS,
      stations: OVERLAY_STATIONS,
      players: OVERLAY_PLAYERS,
      scale: startScale,
      coarse: true,
      border: LIVE_BORDER,
    })
    const world = { spawn: SPAWN, stations: OVERLAY_STATIONS, npcs: OVERLAY_NPCS, players: OVERLAY_PLAYERS }
    for (const factor of [0.5, 2.4, 4, 10]) {
      const currentScale = startScale * factor
      const far = currentScale < 0.35
      const scaled = scaleMarkerLayout(startLayout, startScale, currentScale, world)
      expect(scaled.clusters).toBe(startLayout.clusters)
      expect(scaled.compactPlayers).toBe(startLayout.compactPlayers)
      expect(scaled.compactNpcs).toBe(startLayout.compactNpcs)
      for (const [id, [ox, oy]] of startLayout.offsets) {
        const nextOff = scaled.offsets.get(id)
        expect(nextOff).toBeDefined()
        const expectedOx = far && id.startsWith("station:") ? 0 : ox
        const expectedOy = far && id.startsWith("station:") ? 0 : oy
        expect(nextOff![0], `${id} x at ${factor}x pinch`).toBeCloseTo(expectedOx, 5)
        expect(nextOff![1], `${id} y at ${factor}x pinch`).toBeCloseTo(expectedOy, 5)

        const shift = Math.hypot(nextOff![0], nextOff![1])
        const cap =
          id === "spawn" ? 0 : id.startsWith("station:") ? (far ? 0 : 28) : id.startsWith("cluster:") ? 56 : 44
        expect(shift, `${id} at ${factor}x pinch`).toBeLessThanOrEqual(cap + 1e-4)
      }

      const finnStartRect = startLayout.visualRects?.get(`npc:${FINN.id}`)
      const finnScaledRect = scaled.visualRects?.get(`npc:${FINN.id}`)
      expect(finnStartRect).toBeDefined()
      expect(finnScaledRect).toBeDefined()
      const expectedDx = (FINN.x - SPAWN.x) * (currentScale - startScale)
      const expectedDy = (FINN.z - SPAWN.z) * (currentScale - startScale)
      expect(finnScaledRect!.left - finnStartRect!.left).toBeCloseTo(expectedDx, 5)
      expect(finnScaledRect!.top - finnStartRect!.top).toBeCloseTo(expectedDy, 5)
    }

    const farScale = startScale * 0.5
    const farScaled = scaleMarkerLayout(startLayout, startScale, farScale, world)
    for (const st of OVERLAY_STATIONS) {
      const stOff = farScaled.offsets.get(`station:${st.id}`)
      expect(stOff).toEqual([0, 0])
      const stVis = farScaled.visualRects?.get(`station:${st.id}`)
      expect(stVis).toBeDefined()
      expect((stVis!.left + stVis!.right) / 2).toBeCloseTo((st.x - SPAWN.x) * farScale, 5)
      expect((stVis!.top + stVis!.bottom) / 2).toBeCloseTo((st.z - SPAWN.z) * farScale, 5)
    }
  })

  it("keeps cluster position stable during 4-block member walks after arrival and avoids player-cluster overlaps across 15 updates with 500 players", () => {
    const scale = 0.945
    const noPlayers = layoutMarkers({
      spawn: SPAWN,
      npcs: OVERLAY_NPCS,
      stations: OVERLAY_STATIONS,
      players: [],
      scale,
      coarse: false,
      border: LIVE_BORDER,
    })
    const initial = layoutMarkers({
      spawn: SPAWN,
      npcs: OVERLAY_NPCS,
      stations: OVERLAY_STATIONS,
      players: OVERLAY_PLAYERS,
      scale,
      coarse: false,
      border: LIVE_BORDER,
      previousLayout: noPlayers,
    })

    for (const [dx, dz] of [
      [1, 0],
      [0, -1],
    ] as const) {
      let prev = initial
      for (let step = 1; step <= 4; step++) {
        const moved = OVERLAY_PLAYERS.map((p) =>
          p.name === "Notch" ? { ...p, x: p.x + dx * step, z: p.z + dz * step } : p,
        )
        const cur = layoutMarkers({
          spawn: SPAWN,
          npcs: OVERLAY_NPCS,
          stations: OVERLAY_STATIONS,
          players: moved,
          scale,
          coarse: false,
          border: LIVE_BORDER,
          previousLayout: prev,
        })
        for (const c of cur.clusters) {
          const pc = prev.clusters.find((x) => x.id === c.id)
          if (!pc || pc.players.length !== c.players.length) continue
          const o1 = prev.offsets.get(c.id)!
          const o2 = cur.offsets.get(c.id)!
          const jump = Math.hypot((c.x - pc.x) * scale + (o2[0] - o1[0]), (c.z - pc.z) * scale + (o2[1] - o1[1]))
          expect(jump, `Notch (${dx},${dz}) step ${step}`).toBeLessThanOrEqual(20)
        }
        prev = cur
      }
    }

    let seed = 77
    const rnd = () => {
      seed = (seed * 48271) % 2147483647
      return seed / 2147483647
    }
    let crowd: LivePlayer[] = Array.from({ length: 500 }, (_, i) => ({
      id: `a1b2c3d4-0000-4000-8000-${String(i).padStart(12, "0")}`,
      name: `Spieler_${i}`,
      x: Math.round(SPAWN.x + (rnd() - 0.5) * 400),
      z: Math.round(SPAWN.z + (rnd() - 0.5) * 400),
      flag: i % 2 ? "germany" : null,
      country: null,
    }))
    let prevCrowd = layoutMarkers({
      spawn: SPAWN,
      npcs: [FINN],
      stations: [],
      players: [],
      scale,
      coarse: false,
      border: LIVE_BORDER,
    })
    for (let step = 0; step < 15; step++) {
      const cur = layoutMarkers({
        spawn: SPAWN,
        npcs: [FINN],
        stations: [],
        players: crowd,
        scale,
        coarse: false,
        border: LIVE_BORDER,
        previousLayout: prevCrowd,
      })
      const dynamicRects: [string, SeparationRect][] = []
      for (const [id, rect] of cur.visualRects?.entries() ?? []) {
        if (id.startsWith("player:") || id.startsWith("cluster:")) {
          dynamicRects.push([id, rect])
        }
      }
      for (let i = 0; i < dynamicRects.length; i++) {
        for (let j = i + 1; j < dynamicRects.length; j++) {
          expect(
            rectOverlapArea(dynamicRects[i][1], dynamicRects[j][1]),
            `step ${step} ${dynamicRects[i][0]} x ${dynamicRects[j][0]}`,
          ).toBeLessThanOrEqual(1)
        }
      }
      prevCrowd = cur
      crowd = crowd.map((p) =>
        rnd() < 0.3
          ? {
              ...p,
              x: Math.max(3779, Math.min(4179, p.x + Math.round((rnd() - 0.5) * 6))),
              z: Math.max(1988, Math.min(2388, p.z + Math.round((rnd() - 0.5) * 6))),
            }
          : p,
      )
    }
  })

  it("matches from-scratch NPC and clear solo player offsets when zooming in step by step across d1, d2 and m3 on live and overlay fixtures", () => {
    const zoomViews = VIEW_SPECS.filter((v) => v.name === "d1" || v.name === "d2" || v.name === "m3")
    const fixtures = [
      { name: "live", stations: [] as StationMarker[], npcs: [FINN], players: [] as LivePlayer[] },
      { name: "overlay", stations: OVERLAY_STATIONS, npcs: OVERLAY_NPCS, players: OVERLAY_PLAYERS },
    ]
    const failures: string[] = []
    let checkedClearNpcs = 0
    let checkedClearPlayers = 0

    for (const fixture of fixtures) {
      for (const v of zoomViews) {
        const zoomInScales = [v.defScale, ...SCALE_STEPS.map((s) => s / v.dpr).filter((s) => s > v.defScale)]
        let prev: MarkerLayout | null = null
        for (const scale of zoomInScales) {
          const baseInput = {
            spawn: SPAWN,
            stations: fixture.stations,
            npcs: fixture.npcs,
            players: fixture.players,
            scale,
            coarse: v.coarse,
            border: LIVE_BORDER,
          }
          const chained = layoutMarkers({ ...baseInput, previousLayout: prev })
          const scratch = layoutMarkers({ ...baseInput, previousLayout: null })

          for (const npc of fixture.npcs) {
            const id = `npc:${npc.id}`
            const chainedOff = chained.offsets.get(id)
            const scratchOff = scratch.offsets.get(id)
            if (!chainedOff || !scratchOff) {
              failures.push(`${fixture.name} ${v.name} @${scale.toFixed(3)} ${id}: missing offset`)
              continue
            }
            const diff = Math.hypot(chainedOff[0] - scratchOff[0], chainedOff[1] - scratchOff[1])
            if (diff > 1e-4) {
              failures.push(
                `${fixture.name} ${v.name} @${scale.toFixed(3)} ${id}: chained=${JSON.stringify(chainedOff)} scratch=${JSON.stringify(scratchOff)}`,
              )
            }
            if (Math.hypot(scratchOff[0], scratchOff[1]) <= 1e-4) {
              checkedClearNpcs += 1
              const chainedShift = Math.hypot(chainedOff[0], chainedOff[1])
              if (chainedShift > 1e-4) {
                failures.push(`${fixture.name} ${v.name} @${scale.toFixed(3)} ${id}: clear shift ${chainedShift}`)
              }
            }
          }

          for (const player of fixture.players) {
            if (scratch.clusteredPlayerIds.has(player.id)) continue
            const id = `player:${player.id}`
            const scratchOff = scratch.offsets.get(id)
            const chainedOff = chained.offsets.get(id)
            if (chained.clusteredPlayerIds.has(player.id) || !chainedOff || !scratchOff) {
              failures.push(`${fixture.name} ${v.name} @${scale.toFixed(3)} ${player.name}: clustering mismatch`)
              continue
            }
            const diff = Math.hypot(chainedOff[0] - scratchOff[0], chainedOff[1] - scratchOff[1])
            if (diff > 1e-4) {
              failures.push(
                `${fixture.name} ${v.name} @${scale.toFixed(3)} ${player.name}: chained=${JSON.stringify(chainedOff)} scratch=${JSON.stringify(scratchOff)}`,
              )
            }
            if (Math.hypot(scratchOff[0], scratchOff[1]) <= 1e-4) {
              checkedClearPlayers += 1
              const chainedShift = Math.hypot(chainedOff[0], chainedOff[1])
              if (chainedShift > 1e-4) {
                failures.push(
                  `${fixture.name} ${v.name} @${scale.toFixed(3)} ${player.name}: clear shift ${chainedShift}`,
                )
              }
            }
          }

          prev = chained
        }

        if ((v.name === "d1" || (v.name === "d2" && fixture.name === "live")) && prev) {
          for (const npc of fixture.npcs) {
            const off = prev.offsets.get(`npc:${npc.id}`)!
            const shift = Math.hypot(off[0], off[1])
            if (shift > 1e-4) {
              failures.push(`${fixture.name} ${v.name} max zoom npc:${npc.id}: shift ${shift}`)
            }
          }
        }
      }
    }

    expect(failures).toEqual([])
    expect(checkedClearNpcs).toBeGreaterThan(0)
    expect(checkedClearPlayers).toBeGreaterThan(0)
  })

  it("keeps m3 default view stable and within glance tolerance across the places -> players -> fonts sequence", () => {
    const m3 = VIEW_SPECS.find((v) => v.name === "m3")!
    const baseInput = {
      spawn: SPAWN,
      stations: OVERLAY_STATIONS,
      npcs: OVERLAY_NPCS,
      scale: m3.defScale,
      coarse: m3.coarse,
      border: LIVE_BORDER,
    }

    const afterPlaces = layoutMarkers({ ...baseInput, players: [] })
    const afterPlayers = layoutMarkers({ ...baseInput, players: OVERLAY_PLAYERS, previousLayout: afterPlaces })
    clearPlayerPillWidthCache()
    const afterFonts = layoutMarkers({ ...baseInput, players: OVERLAY_PLAYERS, previousLayout: afterPlayers })

    assertBitForBitEqual(afterPlayers, afterFonts, "m3 places->players->fonts")

    const boxes = buildDomOrderBoxes(
      afterFonts,
      OVERLAY_STATIONS,
      OVERLAY_NPCS,
      OVERLAY_PLAYERS,
      m3.defScale,
      m3.coarse,
    )
    expect(measureDomVisibility(boxes, false, false)).toEqual([])
    expect(measureDomVisibility(boxes, true, false)).toEqual([])

    const visEntries = [...(afterFonts.visualRects?.entries() ?? [])]
    for (let i = 0; i < visEntries.length; i++) {
      const [idA, rectA] = visEntries[i]
      const areaA = Math.max(1, (rectA.right - rectA.left) * (rectA.bottom - rectA.top))
      for (let j = i + 1; j < visEntries.length; j++) {
        const [idB, rectB] = visEntries[j]
        const areaB = Math.max(1, (rectB.right - rectB.left) * (rectB.bottom - rectB.top))
        const overlap = rectOverlapArea(rectA, rectB)
        const frac = overlap / Math.min(areaA, areaB)
        expect(frac, `m3 default ${idA} x ${idB}`).toBeLessThanOrEqual(0.15)
      }
    }
  })
})
