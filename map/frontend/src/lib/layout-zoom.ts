import type { MarkerLayout, SeparationRect } from "./separate"
import type { LivePlayer, NpcMarker, PlayerCluster, Point2, StationMarker } from "./types"

function shiftRect(rect: SeparationRect, dx: number, dy: number): SeparationRect {
  return {
    left: rect.left + dx,
    top: rect.top + dy,
    right: rect.right + dx,
    bottom: rect.bottom + dy,
  }
}

function findMatchingStartCluster(
  target: PlayerCluster,
  startClusters: readonly PlayerCluster[],
): PlayerCluster | null {
  for (const sc of startClusters) {
    if (sc.id === target.id) return sc
  }
  const targetIds = new Set(target.players.map((p) => p.id))
  let best: PlayerCluster | null = null
  let bestOverlap = 0
  for (const sc of startClusters) {
    let overlap = 0
    for (const p of sc.players) {
      if (targetIds.has(p.id)) overlap += 1
    }
    if (overlap > bestOverlap) {
      bestOverlap = overlap
      best = sc
    }
  }
  return best
}

/**
 * Interpolates marker offsets smoothly between {@code startLayout} and {@code targetLayout} across a zoom animation.
 * Keeps target topology fixed for the whole transition so markers never jump or regroup mid-zoom.
 */
export function interpolateMarkerLayout(params: {
  startLayout: MarkerLayout
  targetLayout: MarkerLayout
  startScale: number
  targetScale: number
  progress: number
  spawn: Point2
  players: readonly LivePlayer[]
}): MarkerLayout {
  const { startLayout, targetLayout, startScale, targetScale, progress, spawn, players } = params
  const t = Math.min(1, Math.max(0, progress))
  if (t >= 1 - 1e-6) {
    return targetLayout
  }

  const curScale = startScale + (targetScale - startScale) * t
  const offsets = new Map<string, [number, number]>()
  const rects = new Map<string, SeparationRect>()
  const visualRects = targetLayout.visualRects ? new Map<string, SeparationRect>() : undefined

  const startClusterByPlayer = new Map<string, PlayerCluster>()
  for (const sc of startLayout.clusters) {
    for (const member of sc.players) {
      startClusterByPlayer.set(member.id, sc)
    }
  }

  const playerById = new Map<string, LivePlayer>()
  for (const p of players) {
    playerById.set(p.id, p)
  }

  const startPlayerDrawnRel = (player: LivePlayer): [number, number] => {
    const startCluster = startClusterByPlayer.get(player.id)
    if (startCluster) {
      const off = startLayout.offsets.get(startCluster.id) ?? [0, 0]
      return [(startCluster.x - spawn.x) * startScale + off[0], (startCluster.z - spawn.z) * startScale + off[1]]
    }
    const off = startLayout.offsets.get(`player:${player.id}`) ?? [0, 0]
    return [(player.x - spawn.x) * startScale + off[0], (player.z - spawn.z) * startScale + off[1]]
  }

  const targetClusterById = new Map<string, PlayerCluster>()
  for (const tc of targetLayout.clusters) {
    targetClusterById.set(tc.id, tc)
  }

  for (const [id, targetOff] of targetLayout.offsets.entries()) {
    let curOff: [number, number]

    if (id.startsWith("cluster:")) {
      const targetCluster = targetClusterById.get(id)
      if (targetCluster) {
        const startCluster = findMatchingStartCluster(targetCluster, startLayout.clusters)
        let startRelX: number
        let startRelY: number
        if (startCluster) {
          const sOff = startLayout.offsets.get(startCluster.id) ?? [0, 0]
          startRelX = (startCluster.x - spawn.x) * startScale + sOff[0]
          startRelY = (startCluster.z - spawn.z) * startScale + sOff[1]
        } else {
          let sumX = 0
          let sumY = 0
          for (const member of targetCluster.players) {
            const [rx, ry] = startPlayerDrawnRel(member)
            sumX += rx
            sumY += ry
          }
          const n = Math.max(1, targetCluster.players.length)
          startRelX = sumX / n
          startRelY = sumY / n
        }
        const targetRelX = (targetCluster.x - spawn.x) * targetScale + targetOff[0]
        const targetRelY = (targetCluster.z - spawn.z) * targetScale + targetOff[1]
        const curRelX = startRelX + (targetRelX - startRelX) * t
        const curRelY = startRelY + (targetRelY - startRelY) * t
        curOff = [curRelX - (targetCluster.x - spawn.x) * curScale, curRelY - (targetCluster.z - spawn.z) * curScale]
      } else {
        const sOff = startLayout.offsets.get(id) ?? targetOff
        curOff = [sOff[0] + (targetOff[0] - sOff[0]) * t, sOff[1] + (targetOff[1] - sOff[1]) * t]
      }
    } else if (id.startsWith("player:")) {
      const playerId = id.slice("player:".length)
      const player = playerById.get(playerId)
      const fromCluster = startClusterByPlayer.get(playerId)
      if (player && fromCluster) {
        const [startRelX, startRelY] = startPlayerDrawnRel(player)
        const targetRelX = (player.x - spawn.x) * targetScale + targetOff[0]
        const targetRelY = (player.z - spawn.z) * targetScale + targetOff[1]
        const curRelX = startRelX + (targetRelX - startRelX) * t
        const curRelY = startRelY + (targetRelY - startRelY) * t
        curOff = [curRelX - (player.x - spawn.x) * curScale, curRelY - (player.z - spawn.z) * curScale]
      } else {
        const sOff = startLayout.offsets.get(id) ?? targetOff
        curOff = [sOff[0] + (targetOff[0] - sOff[0]) * t, sOff[1] + (targetOff[1] - sOff[1]) * t]
      }
    } else {
      const sOff = startLayout.offsets.get(id) ?? targetOff
      curOff = [sOff[0] + (targetOff[0] - sOff[0]) * t, sOff[1] + (targetOff[1] - sOff[1]) * t]
    }

    offsets.set(id, curOff)
    const ddx = curOff[0] - targetOff[0]
    const ddy = curOff[1] - targetOff[1]
    const targetRect = targetLayout.rects.get(id)
    if (targetRect) {
      rects.set(id, shiftRect(targetRect, ddx, ddy))
    }
    if (visualRects && targetLayout.visualRects) {
      const targetVis = targetLayout.visualRects.get(id)
      if (targetVis) {
        visualRects.set(id, shiftRect(targetVis, ddx, ddy))
      }
    }
  }

  return {
    offsets,
    compactPlayers: targetLayout.compactPlayers,
    compactNpcs: targetLayout.compactNpcs,
    clusters: targetLayout.clusters,
    clusteredPlayerIds: targetLayout.clusteredPlayerIds,
    rects,
    visualRects,
    scale: curScale,
    placesSignature: targetLayout.placesSignature,
    probeStats: targetLayout.probeStats,
  }
}

export interface ScaleLayoutWorld {
  spawn: Point2
  stations?: readonly StationMarker[]
  npcs?: readonly NpcMarker[]
  players?: readonly LivePlayer[]
}

/**
 * Rebuilds marker hit and visual rectangles for an active pinch without regrouping or growing offsets.
 * Keeps separation offsets fixed while world positions scale, pinning stations to [0, 0] while {@code currentScale < 0.35}.
 */
export function scaleMarkerLayout(
  startLayout: MarkerLayout,
  startScale: number,
  currentScale: number,
  world?: ScaleLayoutWorld,
): MarkerLayout {
  const ratio = startScale > 1e-9 ? currentScale / startScale : 1
  if (Math.abs(ratio - 1) < 1e-6) {
    return startLayout
  }

  const basePositions = new Map<string, [number, number]>()
  basePositions.set("spawn", [0, 0])
  if (world) {
    const { spawn, stations, npcs, players } = world
    if (stations) {
      for (const s of stations) {
        basePositions.set(`station:${s.id}`, [(s.x - spawn.x) * startScale, (s.z - spawn.z) * startScale])
      }
    }
    if (npcs) {
      for (const n of npcs) {
        basePositions.set(`npc:${n.id}`, [(n.x - spawn.x) * startScale, (n.z - spawn.z) * startScale])
      }
    }
    if (players) {
      for (const p of players) {
        basePositions.set(`player:${p.id}`, [(p.x - spawn.x) * startScale, (p.z - spawn.z) * startScale])
      }
    }
    for (const c of startLayout.clusters) {
      basePositions.set(c.id, [(c.x - spawn.x) * startScale, (c.z - spawn.z) * startScale])
    }
  }

  const far = currentScale < 0.35
  const offsets = new Map<string, [number, number]>()
  for (const [id, off] of startLayout.offsets.entries()) {
    if (far && id.startsWith("station:")) {
      offsets.set(id, [0, 0])
    } else {
      offsets.set(id, [off[0], off[1]])
    }
  }

  const shiftForScaledBase = (id: string, rect: SeparationRect): SeparationRect => {
    const startOff = startLayout.offsets.get(id) ?? [0, 0]
    const nextOff = offsets.get(id) ?? startOff
    const knownBase = basePositions.get(id)
    let baseX: number
    let baseY: number
    if (knownBase) {
      baseX = knownBase[0]
      baseY = knownBase[1]
    } else {
      baseX = (rect.left + rect.right) / 2 - startOff[0]
      baseY = (rect.top + rect.bottom) / 2 - startOff[1]
    }
    return shiftRect(
      rect,
      baseX * (ratio - 1) + (nextOff[0] - startOff[0]),
      baseY * (ratio - 1) + (nextOff[1] - startOff[1]),
    )
  }

  const rects = new Map<string, SeparationRect>()
  for (const [id, rect] of startLayout.rects.entries()) {
    rects.set(id, shiftForScaledBase(id, rect))
  }
  const visualRects = startLayout.visualRects ? new Map<string, SeparationRect>() : undefined
  if (visualRects && startLayout.visualRects) {
    for (const [id, rect] of startLayout.visualRects.entries()) {
      visualRects.set(id, shiftForScaledBase(id, rect))
    }
  }
  return {
    offsets,
    compactPlayers: startLayout.compactPlayers,
    compactNpcs: startLayout.compactNpcs,
    clusters: startLayout.clusters,
    clusteredPlayerIds: startLayout.clusteredPlayerIds,
    rects,
    visualRects,
    scale: currentScale,
    placesSignature: startLayout.placesSignature,
    probeStats: startLayout.probeStats,
  }
}
