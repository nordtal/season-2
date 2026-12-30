import type { PlacedClusterEntry } from "./layout-clusters"
import type { BorderScreenBox, PlacedObstacle } from "./layout-geometry"
import { findSpotBounded, makeObstacle, rectOverlapArea, rectsOverlap } from "./layout-geometry"
import type { NpcPlacementMeta, StationPlacementMeta } from "./layout-landmarks"

const RANK_STATION = 6
const RANK_NPC = 4

/**
 * Builds the landmark nudger used when a player cluster cannot clear landmarks within its own shift cap.
 * Skips nudging at the same scale while places are unchanged so landmarks never move on live player ticks.
 */
export function createLandmarkNudger(params: {
  far: boolean
  samePlaces: boolean
  hasPreviousOffsets: boolean
  maxStationShift: number
  maxNpcShift: number
  maxClusterShift: number
  borderBox: BorderScreenBox | null
  spawnObs: PlacedObstacle
  fixedObstacles: PlacedObstacle[]
  stationMetaById: ReadonlyMap<string, StationPlacementMeta>
  npcMetaById: ReadonlyMap<string, NpcPlacementMeta>
  updateFixedObstacle: (idx: number, id: string, dx: number, dy: number, obs: PlacedObstacle) => void
  probeStats: { total: number; max: number }
}): (cluster: PlacedClusterEntry, dynamicObstacles: readonly PlacedObstacle[]) => string | null {
  const {
    far,
    samePlaces,
    hasPreviousOffsets,
    maxStationShift,
    maxNpcShift,
    maxClusterShift,
    borderBox,
    spawnObs,
    fixedObstacles,
    stationMetaById,
    npcMetaById,
    updateFixedObstacle,
    probeStats,
  } = params

  const nudgedLandmarkIds = new Set<string>()

  return (cluster: PlacedClusterEntry, dynamicObstacles: readonly PlacedObstacle[]): string | null => {
    if (samePlaces && hasPreviousOffsets) {
      return null
    }
    if (!far && cluster.worstOverlapId && !nudgedLandmarkIds.has(cluster.worstOverlapId)) {
      const stMeta = stationMetaById.get(cluster.worstOverlapId)
      if (stMeta) {
        nudgedLandmarkIds.add(stMeta.id)
        const otherObs: PlacedObstacle[] = []
        for (let idx = 0; idx < fixedObstacles.length; idx++) {
          if (idx !== stMeta.fixedIndex) otherObs.push(fixedObstacles[idx])
        }
        for (const dObs of dynamicObstacles) otherObs.push(dObs)
        const nudgedSpot = findSpotBounded({
          baseX: stMeta.baseX,
          baseY: stMeta.baseY,
          prefX: stMeta.baseX,
          prefY: stMeta.baseY,
          preferWarmShortCircuit: false,
          width: stMeta.w,
          height: stMeta.h,
          visWidth: stMeta.vis,
          visHeight: stMeta.vis,
          offsetX: 0,
          offsetY: 0,
          centerOffsetX: 0,
          centerOffsetY: 0,
          obstacles: otherObs,
          maxShift: maxStationShift,
          insideBorder: stMeta.inside,
          borderBox,
          strictOnly: false,
          probeStats,
        })
        if (
          nudgedSpot &&
          !nudgedSpot.centerBlocked &&
          !nudgedSpot.hitCenterBlocked &&
          (nudgedSpot.worstCoveredFrac ?? 0) <= 0.45
        ) {
          const sdx = nudgedSpot.x - stMeta.baseX
          const sdy = nudgedSpot.y - stMeta.baseY
          const newObs = makeObstacle(
            stMeta.baseX + sdx,
            stMeta.baseY + sdy,
            stMeta.w,
            stMeta.h,
            stMeta.vis,
            stMeta.vis,
            RANK_STATION,
            0,
            0,
            0,
            0,
            stMeta.id,
          )
          if (!rectsOverlap(newObs.visRect, spawnObs.visRect)) {
            updateFixedObstacle(stMeta.fixedIndex, stMeta.id, sdx, sdy, newObs)
            return stMeta.id
          }
        }
      }
    }

    let targetMeta: NpcPlacementMeta | null = null
    if (cluster.worstOverlapId && !nudgedLandmarkIds.has(cluster.worstOverlapId)) {
      targetMeta = npcMetaById.get(cluster.worstOverlapId) ?? null
    }
    if (!targetMeta) {
      let bestOverlap = 0
      for (const meta of npcMetaById.values()) {
        if (nudgedLandmarkIds.has(meta.id)) continue
        const ov = rectOverlapArea(cluster.visRect, fixedObstacles[meta.fixedIndex].visRect)
        if (ov > bestOverlap) {
          bestOverlap = ov
          targetMeta = meta
        }
      }
    }
    if (!targetMeta) {
      let bestDist = maxClusterShift + maxNpcShift
      for (const meta of npcMetaById.values()) {
        if (nudgedLandmarkIds.has(meta.id)) continue
        const obs = fixedObstacles[meta.fixedIndex]
        const d = Math.hypot(obs.centerX - cluster.x, obs.centerY - cluster.y)
        if (d < bestDist) {
          bestDist = d
          targetMeta = meta
        }
      }
    }
    if (!targetMeta) return null
    nudgedLandmarkIds.add(targetMeta.id)

    const otherObs: PlacedObstacle[] = []
    for (let idx = 0; idx < fixedObstacles.length; idx++) {
      if (idx !== targetMeta.fixedIndex) otherObs.push(fixedObstacles[idx])
    }
    for (const dObs of dynamicObstacles) otherObs.push(dObs)

    const nudgedSpot = findSpotBounded({
      baseX: targetMeta.baseX,
      baseY: targetMeta.baseY,
      prefX: targetMeta.baseX,
      prefY: targetMeta.baseY,
      preferWarmShortCircuit: false,
      width: targetMeta.w,
      height: targetMeta.h,
      visWidth: targetMeta.visW,
      visHeight: targetMeta.visH,
      offsetX: targetMeta.offX,
      offsetY: targetMeta.offY,
      centerOffsetX: 0,
      centerOffsetY: 0,
      obstacles: otherObs,
      maxShift: maxNpcShift,
      insideBorder: targetMeta.inside,
      borderBox,
      strictOnly: false,
      probeStats,
    })
    if (
      !nudgedSpot ||
      nudgedSpot.centerBlocked ||
      (nudgedSpot.hitCenterBlocked && nudgedSpot.tier === 3) ||
      (nudgedSpot.worstCoveredFrac ?? 0) > 0.45
    ) {
      return null
    }
    const ndx = nudgedSpot.x - targetMeta.baseX
    const ndy = nudgedSpot.y - targetMeta.baseY
    const newObs = makeObstacle(
      targetMeta.baseX + ndx,
      targetMeta.baseY + ndy,
      targetMeta.w,
      targetMeta.h,
      targetMeta.visW,
      targetMeta.visH,
      RANK_NPC,
      targetMeta.offX,
      targetMeta.offY,
      0,
      0,
      targetMeta.id,
    )
    if (rectsOverlap(newObs.visRect, spawnObs.visRect)) {
      return null
    }
    updateFixedObstacle(targetMeta.fixedIndex, targetMeta.id, ndx, ndy, newObs)
    if (nudgedSpot.heavyTouchCover) {
      let hitMeta =
        nudgedSpot.worstHitId && !nudgedLandmarkIds.has(nudgedSpot.worstHitId)
          ? (npcMetaById.get(nudgedSpot.worstHitId) ?? null)
          : null
      if (!hitMeta) {
        let bestHitOv = 0
        for (const meta of npcMetaById.values()) {
          if (meta.id === targetMeta.id || nudgedLandmarkIds.has(meta.id)) continue
          const mObs = fixedObstacles[meta.fixedIndex]
          const ov = rectOverlapArea(mObs.hitRect, newObs.visRect)
          if (ov > bestHitOv) {
            bestHitOv = ov
            hitMeta = meta
          }
        }
      }
      if (hitMeta) {
        nudgedLandmarkIds.add(hitMeta.id)
        const hitOtherObs: PlacedObstacle[] = []
        for (let idx = 0; idx < fixedObstacles.length; idx++) {
          if (idx !== hitMeta.fixedIndex) hitOtherObs.push(fixedObstacles[idx])
        }
        for (const dObs of dynamicObstacles) hitOtherObs.push(dObs)
        const hitSpot = findSpotBounded({
          baseX: hitMeta.baseX,
          baseY: hitMeta.baseY,
          prefX: hitMeta.baseX,
          prefY: hitMeta.baseY,
          preferWarmShortCircuit: false,
          width: hitMeta.w,
          height: hitMeta.h,
          visWidth: hitMeta.visW,
          visHeight: hitMeta.visH,
          offsetX: hitMeta.offX,
          offsetY: hitMeta.offY,
          centerOffsetX: 0,
          centerOffsetY: 0,
          obstacles: hitOtherObs,
          maxShift: maxNpcShift,
          insideBorder: hitMeta.inside,
          borderBox,
          strictOnly: false,
          probeStats,
        })
        if (hitSpot && !hitSpot.centerBlocked && !hitSpot.hitCenterBlocked && (hitSpot.worstCoveredFrac ?? 0) <= 0.45) {
          const hdx = hitSpot.x - hitMeta.baseX
          const hdy = hitSpot.y - hitMeta.baseY
          const hitNewObs = makeObstacle(
            hitMeta.baseX + hdx,
            hitMeta.baseY + hdy,
            hitMeta.w,
            hitMeta.h,
            hitMeta.visW,
            hitMeta.visH,
            RANK_NPC,
            hitMeta.offX,
            hitMeta.offY,
            0,
            0,
            hitMeta.id,
          )
          if (!rectsOverlap(hitNewObs.visRect, spawnObs.visRect)) {
            updateFixedObstacle(hitMeta.fixedIndex, hitMeta.id, hdx, hdy, hitNewObs)
          }
        }
      }
    }
    return targetMeta.id
  }
}
