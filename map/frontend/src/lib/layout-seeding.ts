import type { ClusterSeed, PlayerSpec } from "./layout-clusters"
import { buildSpatialComponents, didSoloPlayerStayPut } from "./layout-components"
import type { BorderScreenBox, PlacedObstacle, SeparationRect } from "./layout-geometry"
import {
  clampToBounds,
  estimateClusterWidth,
  findSpotBounded,
  makeObstacle,
  markerRect,
  overlapsAny,
  paddedSize,
  rectsOverlap,
  selectActiveBorderBounds,
} from "./layout-geometry"
import type { MarkerLayout } from "./separate"
import type { LivePlayer, Point2 } from "./types"

const FULL_PILL_MIN_SCALE = 0.75
const MAX_FULL_PILL_SHIFT = 12

export interface SameScaleSeedInput {
  playerSpecs: readonly PlayerSpec[]
  previousLayout: MarkerLayout
  spawn: Point2
  scale: number
  coarse: boolean
  samePlaces: boolean
  borderBox: BorderScreenBox | null
  fixedObstacles: readonly PlacedObstacle[]
  fixedHitRects: readonly SeparationRect[]
  maxPlayerShift: number
  maxClusterShift: number
  clusterRadius: number
  probeStats: { total: number; max: number }
  addSoloPlacement: (spec: PlayerSpec, x: number, y: number, compact: boolean) => void
}

export interface SameScaleSeedResult {
  clusterSeeds: ClusterSeed[]
  lockedClusterObstacles: PlacedObstacle[]
  seededPlayerIds: Set<string>
  lockedPlayerIds: Set<string>
}

/**
 * Seeds previous clusters and stationary solo players on same-scale updates before spatial regrouping.
 * Releases a cluster member only when it moves beyond hysteresis distance and has a clean solo spot.
 */
export function seedSameScaleGroups(input: SameScaleSeedInput): SameScaleSeedResult {
  const {
    playerSpecs,
    previousLayout,
    spawn,
    scale,
    coarse,
    samePlaces,
    borderBox,
    fixedObstacles,
    fixedHitRects,
    maxPlayerShift,
    maxClusterShift,
    clusterRadius,
    probeStats,
    addSoloPlacement,
  } = input

  const clusterSeeds: ClusterSeed[] = []
  const lockedClusterObstacles: PlacedObstacle[] = []
  const seededPlayerIds = new Set<string>()
  const lockedPlayerIds = new Set<string>()
  const releaseDist = clusterRadius + 16

  const specByPlayerId = new Map<string, PlayerSpec>()
  for (const spec of playerSpecs) specByPlayerId.set(spec.player.id, spec)

  const prevClusterObstacles: PlacedObstacle[] = []
  for (const prevCluster of previousLayout.clusters) {
    const prevOff = previousLayout.offsets.get(prevCluster.id)
    if (!prevOff) continue
    const visW = estimateClusterWidth(prevCluster.players.length)
    const [w, h] = paddedSize(visW, 28, coarse)
    const px = (prevCluster.x - spawn.x) * scale + prevOff[0]
    const py = (prevCluster.z - spawn.z) * scale + prevOff[1]
    prevClusterObstacles.push(makeObstacle(px, py, w, h, visW, 28, 3, 0, 0, 0, 0, prevCluster.id))
  }

  for (const prevCluster of previousLayout.clusters) {
    const prevMembers = new Map<string, LivePlayer>()
    for (const p of prevCluster.players) prevMembers.set(p.id, p)
    const retained: PlayerSpec[] = []
    for (const p of prevCluster.players) {
      const current = specByPlayerId.get(p.id)
      if (current && !seededPlayerIds.has(current.player.id)) {
        retained.push(current)
      }
    }
    if (retained.length < 2) continue

    const exactSame =
      retained.length === prevCluster.players.length &&
      retained.every((m) => {
        const prev = prevMembers.get(m.player.id)
        return prev !== undefined && Math.hypot(m.player.x - prev.x, m.player.z - prev.z) < 1e-4
      })

    const prevOff = previousLayout.offsets.get(prevCluster.id)
    const prevDrawnX = prevOff ? (prevCluster.x - spawn.x) * scale + prevOff[0] : undefined
    const prevDrawnY = prevOff ? (prevCluster.z - spawn.z) * scale + prevOff[1] : undefined

    if (exactSame && prevDrawnX !== undefined && prevDrawnY !== undefined) {
      const baseX = retained.reduce((acc, m) => acc + m.baseX, 0) / retained.length
      const baseY = retained.reduce((acc, m) => acc + m.baseY, 0) / retained.length
      if (Math.hypot(prevDrawnX - baseX, prevDrawnY - baseY) <= maxClusterShift + 1e-4) {
        const visW = estimateClusterWidth(retained.length)
        const [w, h] = paddedSize(visW, 28, coarse)
        const obs = makeObstacle(prevDrawnX, prevDrawnY, w, h, visW, 28, 3, 0, 0, 0, 0, prevCluster.id)
        const clusterInsideBorder = retained.every((m) => m.insideBorder)
        const activeBounds = selectActiveBorderBounds(
          baseX,
          baseY,
          visW,
          28,
          0,
          0,
          maxClusterShift,
          clusterInsideBorder,
          borderBox,
          false,
        )
        const [clampedX, clampedY] = clampToBounds(prevDrawnX, prevDrawnY, activeBounds)
        const insideBorder = Math.hypot(clampedX - prevDrawnX, clampedY - prevDrawnY) < 1e-3
        const hitsFreshLandmark = !samePlaces && fixedObstacles.some((f) => rectsOverlap(obs.visRect, f.visRect))
        if (insideBorder && !hitsFreshLandmark) {
          clusterSeeds.push({ members: retained, prevCluster, locked: true, lockedX: prevDrawnX, lockedY: prevDrawnY })
          lockedClusterObstacles.push(obs)
          for (const m of retained) seededPlayerIds.add(m.player.id)
          continue
        }
      }
    }

    const kept: PlayerSpec[] = []
    let maxMovedPx = 0
    for (const m of retained) {
      const prev = prevMembers.get(m.player.id)
      const movedPx = prev ? Math.hypot(m.player.x - prev.x, m.player.z - prev.z) * scale : 0
      if (movedPx > maxMovedPx) maxMovedPx = movedPx
      if (movedPx > 1e-4 && retained.length > 1) {
        let sumX = 0
        let sumY = 0
        let count = 0
        for (const other of retained) {
          if (other.player.id === m.player.id) continue
          sumX += other.baseX
          sumY += other.baseY
          count += 1
        }
        const distFromRest = count > 0 ? Math.hypot(m.baseX - sumX / count, m.baseY - sumY / count) : 0
        if (distFromRest > releaseDist) {
          const releaseSpot = findSpotBounded({
            baseX: m.baseX,
            baseY: m.baseY,
            prefX: m.baseX,
            prefY: m.baseY,
            preferWarmShortCircuit: false,
            width: m.compactW,
            height: m.compactH,
            visWidth: m.compactVisW,
            visHeight: m.compactVisH,
            offsetX: m.compactOffsetX,
            offsetY: m.compactOffsetY,
            centerOffsetX: 0,
            centerOffsetY: 0,
            obstacles: [...fixedObstacles, ...prevClusterObstacles],
            maxShift: maxPlayerShift,
            insideBorder: m.insideBorder,
            borderBox,
            strictOnly: true,
            probeStats,
          })
          if (releaseSpot) {
            continue
          }
        }
      }
      kept.push(m)
    }

    if (kept.length < 2) continue

    if (maxMovedPx > releaseDist * 0.5) {
      const splitComps = buildSpatialComponents(kept, maxClusterShift * 2 + 16)
      if (splitComps.length > 1) {
        for (const sub of splitComps) {
          if (sub.length >= 2) {
            clusterSeeds.push({ members: sub, prevCluster: null, locked: false })
            for (const m of sub) seededPlayerIds.add(m.player.id)
          }
        }
        continue
      }
    }

    clusterSeeds.push({ members: kept, prevCluster, locked: false })
    for (const m of kept) seededPlayerIds.add(m.player.id)
  }

  // Lock stationary solo players so unrelated steps never shift or flip them.
  const usedHits: SeparationRect[] = [...fixedHitRects, ...lockedClusterObstacles.map((o) => o.hitRect)]
  const usedDynamicVis: SeparationRect[] = samePlaces
    ? lockedClusterObstacles.map((o) => o.visRect)
    : [...fixedObstacles.map((o) => o.visRect), ...lockedClusterObstacles.map((o) => o.visRect)]
  for (const spec of playerSpecs) {
    if (seededPlayerIds.has(spec.player.id) || previousLayout.clusteredPlayerIds.has(spec.player.id)) continue
    const wasCompact = previousLayout.compactPlayers.has(spec.player.id)
    if (!wasCompact && scale < FULL_PILL_MIN_SCALE) continue
    const prevOff = didSoloPlayerStayPut(spec, previousLayout, wasCompact)
    if (!prevOff) continue
    const limit = wasCompact ? maxPlayerShift : MAX_FULL_PILL_SHIFT
    if (Math.hypot(prevOff[0], prevOff[1]) > limit + 1e-4) continue
    const px = spec.baseX + prevOff[0]
    const py = spec.baseY + prevOff[1]
    const bounds = selectActiveBorderBounds(
      spec.baseX,
      spec.baseY,
      wasCompact ? spec.compactVisW : spec.fullVisW,
      wasCompact ? spec.compactVisH : 28,
      wasCompact ? spec.compactOffsetX : spec.fullOffsetX,
      wasCompact ? spec.compactOffsetY : 0,
      limit,
      spec.insideBorder,
      borderBox,
      !wasCompact,
    )
    const [cx, cy] = clampToBounds(px, py, bounds)
    if (Math.hypot(cx - px, cy - py) >= 1e-3) continue
    const hitRect = wasCompact
      ? markerRect(cx, cy, spec.compactW, spec.compactH, spec.compactOffsetX, spec.compactOffsetY)
      : markerRect(cx, cy, spec.fullW, spec.fullH, spec.fullOffsetX, 0)
    const visRect = wasCompact
      ? markerRect(cx, cy, spec.compactVisW, spec.compactVisH, spec.compactOffsetX, spec.compactOffsetY)
      : markerRect(cx, cy, spec.fullVisW, 28, spec.fullOffsetX, 0)
    const clean = !overlapsAny(hitRect, usedHits) || (wasCompact && !overlapsAny(visRect, usedDynamicVis))
    if (clean) {
      addSoloPlacement(spec, cx, cy, wasCompact)
      lockedPlayerIds.add(spec.id)
      usedHits.push(hitRect)
      usedDynamicVis.push(visRect)
    }
  }

  return { clusterSeeds, lockedClusterObstacles, seededPlayerIds, lockedPlayerIds }
}
