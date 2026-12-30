import type { PlacedClusterEntry } from "./layout-clusters"
import type { BorderScreenBox, MovableNode, PlacedObstacle, SeparationRect } from "./layout-geometry"
import {
  clampToBounds,
  findSpotBounded,
  isWorldPointInsideBorder,
  makeObstacle,
  markerRect,
  paddedSize,
  rectsOverlap,
  relaxBoundedNodes,
  selectActiveBorderBounds,
} from "./layout-geometry"
import { createLandmarkNudger } from "./layout-landmark-nudge"
import type { NpcMarker, Point2, StationMarker } from "./types"
import { SYMBOL_INDEX } from "./types"

const RANK_SPAWN = 100
const RANK_STATION = 6
const RANK_NPC = 4

export interface NpcPlacementMeta {
  npc: NpcMarker
  id: string
  baseX: number
  baseY: number
  w: number
  h: number
  visW: number
  visH: number
  offX: number
  offY: number
  inside: boolean
  fixedIndex: number
}

export interface StationPlacementMeta {
  id: string
  baseX: number
  baseY: number
  w: number
  h: number
  vis: number
  inside: boolean
  fixedIndex: number
}

export interface LandmarkPassResult {
  spawnObs: PlacedObstacle
  fixedObstacles: PlacedObstacle[]
  fixedHitRects: SeparationRect[]
  offsets: Map<string, [number, number]>
  rects: Map<string, SeparationRect>
  visualRects: Map<string, SeparationRect>
  compactNpcs: Set<string>
  nudgeNpcForCluster: (cluster: PlacedClusterEntry, clusterObstacles: readonly PlacedObstacle[]) => string | null
}

/**
 * Places Spawn, stations and NPCs strictly within their shift limits and active border bounds.
 * Keeps far stations pinned on rails and preserves landmark offsets at the same scale while places are unchanged.
 */
export function layoutLandmarks(params: {
  spawn: Point2
  stations: readonly StationMarker[]
  npcs: readonly NpcMarker[]
  scale: number
  coarse: boolean
  samePlaces: boolean
  compactNpcTiles: boolean
  borderBox: BorderScreenBox | null
  previousOffsets?: ReadonlyMap<string, [number, number]>
  probeStats: { total: number; max: number }
}): LandmarkPassResult {
  const { spawn, stations, npcs, scale, coarse, samePlaces, compactNpcTiles, borderBox, previousOffsets, probeStats } =
    params
  const far = scale < 0.35
  const maxStationShift = coarse ? 28 : 24
  const maxNpcShift = coarse ? 44 : 36
  const maxClusterShift = coarse ? 56 : 48

  const offsets = new Map<string, [number, number]>()
  const rects = new Map<string, SeparationRect>()
  const visualRects = new Map<string, SeparationRect>()
  const compactNpcs = new Set<string>()
  const fixedObstacles: PlacedObstacle[] = []
  const fixedHitRects: SeparationRect[] = []
  const fixedVisRects: SeparationRect[] = []

  const addFixedObstacle = (id: string, dx: number, dy: number, obs: PlacedObstacle): number => {
    offsets.set(id, [dx, dy])
    rects.set(id, obs.hitRect)
    visualRects.set(id, obs.visRect)
    const idx = fixedObstacles.length
    fixedObstacles.push(obs)
    fixedHitRects.push(obs.hitRect)
    fixedVisRects.push(obs.visRect)
    return idx
  }

  const updateFixedObstacle = (idx: number, id: string, dx: number, dy: number, obs: PlacedObstacle) => {
    offsets.set(id, [dx, dy])
    rects.set(id, obs.hitRect)
    visualRects.set(id, obs.visRect)
    fixedObstacles[idx] = obs
    fixedHitRects[idx] = obs.hitRect
    fixedVisRects[idx] = obs.visRect
  }

  // Pass 1a: Spawn stays pinned at (0, 0).
  const [spawnW, spawnH] = paddedSize(28, 28, coarse)
  const spawnObs = makeObstacle(0, 0, spawnW, spawnH, 28, 28, RANK_SPAWN, 0, 0, 0, 0, "spawn")
  addFixedObstacle("spawn", 0, 0, spawnObs)

  // Pass 1b: Far stations stay pinned at [0, 0]; near stations stay pinned unless colliding with Spawn or each other.
  const stationVis = far ? 10 : 24
  const [stationW, stationH] = paddedSize(stationVis, stationVis, coarse)
  const sortedStations = stations.toSorted((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0))
  const stationMetaById = new Map<string, StationPlacementMeta>()
  const stationEntries = sortedStations.map((station) => {
    const baseX = (station.x - spawn.x) * scale
    const baseY = (station.z - spawn.z) * scale
    const inside = isWorldPointInsideBorder(station.x, station.z, borderBox)
    return {
      station,
      id: `station:${station.id}`,
      baseX,
      baseY,
      inside,
      baseVisRect: markerRect(baseX, baseY, stationVis, stationVis),
      collidesWithStation: false,
      collidesWithSpawn: false,
    }
  })

  const canReuseStations =
    !far && samePlaces && previousOffsets !== undefined && stationEntries.every((st) => previousOffsets.has(st.id))

  if (far) {
    for (const st of stationEntries) {
      const obs = makeObstacle(
        st.baseX,
        st.baseY,
        stationW,
        stationH,
        stationVis,
        stationVis,
        RANK_STATION,
        0,
        0,
        0,
        0,
        st.id,
      )
      addFixedObstacle(st.id, 0, 0, obs)
    }
  } else if (canReuseStations && previousOffsets) {
    for (const st of stationEntries) {
      const prevOff = previousOffsets.get(st.id)!
      const px = st.baseX + prevOff[0]
      const py = st.baseY + prevOff[1]
      const obs = makeObstacle(px, py, stationW, stationH, stationVis, stationVis, RANK_STATION, 0, 0, 0, 0, st.id)
      const fixedIndex = addFixedObstacle(st.id, prevOff[0], prevOff[1], obs)
      if (Math.hypot(prevOff[0], prevOff[1]) > 1e-4) {
        stationMetaById.set(st.id, {
          id: st.id,
          baseX: st.baseX,
          baseY: st.baseY,
          w: stationW,
          h: stationH,
          vis: stationVis,
          inside: st.inside,
          fixedIndex,
        })
      }
    }
  } else {
    for (let i = 0; i < stationEntries.length; i++) {
      if (rectsOverlap(stationEntries[i].baseVisRect, spawnObs.visRect)) {
        stationEntries[i].collidesWithSpawn = true
      }
      for (let j = i + 1; j < stationEntries.length; j++) {
        if (rectsOverlap(stationEntries[i].baseVisRect, stationEntries[j].baseVisRect)) {
          stationEntries[i].collidesWithStation = true
          stationEntries[j].collidesWithStation = true
        }
      }
    }

    for (const st of stationEntries) {
      if (!st.collidesWithStation && !st.collidesWithSpawn) {
        const obs = makeObstacle(
          st.baseX,
          st.baseY,
          stationW,
          stationH,
          stationVis,
          stationVis,
          RANK_STATION,
          0,
          0,
          0,
          0,
          st.id,
        )
        addFixedObstacle(st.id, 0, 0, obs)
      }
    }

    const collidingStations = stationEntries
      .filter((st) => st.collidesWithStation || st.collidesWithSpawn)
      .toSorted((a, b) => Number(b.collidesWithSpawn) - Number(a.collidesWithSpawn))
    if (collidingStations.length > 0) {
      const visOnlyStations = !coarse && collidingStations.every((st) => !st.collidesWithStation)
      const relaxW = visOnlyStations ? stationVis + 1 : stationW
      const relaxH = visOnlyStations ? stationVis + 1 : stationH
      const stationNodes: MovableNode[] = collidingStations.map((st) => {
        const bounds = selectActiveBorderBounds(
          st.baseX,
          st.baseY,
          stationVis,
          stationVis,
          0,
          0,
          maxStationShift,
          st.inside,
          borderBox,
          false,
        )
        const [sx, sy] = clampToBounds(st.baseX, st.baseY, bounds)
        return {
          id: st.id,
          baseX: st.baseX,
          baseY: st.baseY,
          x: sx,
          y: sy,
          width: relaxW,
          height: relaxH,
          visWidth: stationVis,
          visHeight: stationVis,
          insideBorder: st.inside,
          bounds,
        }
      })

      const relaxObstacles = visOnlyStations ? fixedVisRects : fixedHitRects
      if (relaxBoundedNodes(stationNodes, relaxObstacles, maxStationShift, 32)) {
        for (const node of stationNodes) {
          const dx = node.x - node.baseX
          const dy = node.y - node.baseY
          const obs = makeObstacle(
            node.baseX + dx,
            node.baseY + dy,
            stationW,
            stationH,
            stationVis,
            stationVis,
            RANK_STATION,
            0,
            0,
            0,
            0,
            node.id,
          )
          const fixedIndex = addFixedObstacle(node.id, dx, dy, obs)
          stationMetaById.set(node.id, {
            id: node.id,
            baseX: node.baseX,
            baseY: node.baseY,
            w: stationW,
            h: stationH,
            vis: stationVis,
            inside: node.insideBorder,
            fixedIndex,
          })
        }
      } else {
        const visObstacles = fixedObstacles.map((o) =>
          makeObstacle(
            (o.visRect.left + o.visRect.right) / 2,
            (o.visRect.top + o.visRect.bottom) / 2,
            o.visRect.right - o.visRect.left,
            o.visRect.bottom - o.visRect.top,
            o.visRect.right - o.visRect.left,
            o.visRect.bottom - o.visRect.top,
            o.rank,
            0,
            0,
            0,
            0,
            o.id,
          ),
        )
        for (const node of stationNodes) {
          const spot = findSpotBounded({
            baseX: node.baseX,
            baseY: node.baseY,
            prefX: node.baseX,
            prefY: node.baseY,
            preferWarmShortCircuit: false,
            width: visOnlyStations ? stationVis + 1 : node.width,
            height: visOnlyStations ? stationVis + 1 : node.height,
            visWidth: node.visWidth,
            visHeight: node.visHeight,
            obstacles: visOnlyStations ? visObstacles : fixedObstacles,
            maxShift: maxStationShift,
            insideBorder: node.insideBorder,
            borderBox,
            strictOnly: false,
            probeStats,
          })
          const px = spot ? spot.x : node.baseX
          const py = spot ? spot.y : node.baseY
          const dx = px - node.baseX
          const dy = py - node.baseY
          const obs = makeObstacle(
            node.baseX + dx,
            node.baseY + dy,
            stationW,
            stationH,
            stationVis,
            stationVis,
            RANK_STATION,
            0,
            0,
            0,
            0,
            node.id,
          )
          const fixedIndex = addFixedObstacle(node.id, dx, dy, obs)
          stationMetaById.set(node.id, {
            id: node.id,
            baseX: node.baseX,
            baseY: node.baseY,
            w: stationW,
            h: stationH,
            vis: stationVis,
            inside: node.insideBorder,
            fixedIndex,
          })
          visObstacles.push(
            makeObstacle(px, py, stationVis, stationVis, stationVis, stationVis, RANK_STATION, 0, 0, 0, 0, node.id),
          )
        }
      }
    }
  }

  // Pass 1c: NPCs separate with asymmetric badge extents strictly within maxNpcShift.
  const sortedNpcs = npcs.toSorted((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0))
  const npcMetaById = new Map<string, NpcPlacementMeta>()
  const npcNodes: MovableNode[] = sortedNpcs.map((npc) => {
    const hasBadge = npc.head !== null && npc.symbol !== null && npc.symbol in SYMBOL_INDEX
    const vis = compactNpcTiles ? (hasBadge ? 25 : 20) : hasBadge ? 35 : 28
    const off = hasBadge ? (compactNpcTiles ? 2.5 : 3.5) : 0
    if (compactNpcTiles) compactNpcs.add(npc.id)
    const [w, h] = paddedSize(vis, vis, coarse)
    const baseX = (npc.x - spawn.x) * scale
    const baseY = (npc.z - spawn.z) * scale
    const inside = isWorldPointInsideBorder(npc.x, npc.z, borderBox)
    const bounds = selectActiveBorderBounds(baseX, baseY, vis, vis, off, off, maxNpcShift, inside, borderBox, false)
    const id = `npc:${npc.id}`
    const [sx, sy] = clampToBounds(baseX, baseY, bounds)
    return {
      id,
      baseX,
      baseY,
      x: sx,
      y: sy,
      width: w,
      height: h,
      visWidth: vis,
      visHeight: vis,
      offsetX: off,
      offsetY: off,
      insideBorder: inside,
      bounds,
    }
  })

  const canReuseNpcs =
    samePlaces && previousOffsets !== undefined && npcNodes.every((node) => previousOffsets.has(node.id))

  if (canReuseNpcs && previousOffsets) {
    for (let i = 0; i < npcNodes.length; i++) {
      const node = npcNodes[i]
      const prevOff = previousOffsets.get(node.id)!
      const offX = node.offsetX ?? 0
      const offY = node.offsetY ?? 0
      const px = node.baseX + prevOff[0]
      const py = node.baseY + prevOff[1]
      const obs = makeObstacle(
        px,
        py,
        node.width,
        node.height,
        node.visWidth,
        node.visHeight,
        RANK_NPC,
        offX,
        offY,
        0,
        0,
        node.id,
      )
      const fixedIndex = addFixedObstacle(node.id, prevOff[0], prevOff[1], obs)
      npcMetaById.set(node.id, {
        npc: sortedNpcs[i],
        id: node.id,
        baseX: node.baseX,
        baseY: node.baseY,
        w: node.width,
        h: node.height,
        visW: node.visWidth,
        visH: node.visHeight,
        offX,
        offY,
        inside: node.insideBorder,
        fixedIndex,
      })
    }
  } else if (relaxBoundedNodes(npcNodes, fixedHitRects, maxNpcShift, 32)) {
    for (let i = 0; i < npcNodes.length; i++) {
      const node = npcNodes[i]
      const offX = node.offsetX ?? 0
      const offY = node.offsetY ?? 0
      const dx = node.x - node.baseX
      const dy = node.y - node.baseY
      const obs = makeObstacle(
        node.baseX + dx,
        node.baseY + dy,
        node.width,
        node.height,
        node.visWidth,
        node.visHeight,
        RANK_NPC,
        offX,
        offY,
        0,
        0,
        node.id,
      )
      const fixedIndex = addFixedObstacle(node.id, dx, dy, obs)
      npcMetaById.set(node.id, {
        npc: sortedNpcs[i],
        id: node.id,
        baseX: node.baseX,
        baseY: node.baseY,
        w: node.width,
        h: node.height,
        visW: node.visWidth,
        visH: node.visHeight,
        offX,
        offY,
        inside: node.insideBorder,
        fixedIndex,
      })
    }
  } else {
    const nudgedInPass1 = new Set<string>()
    for (let i = 0; i < npcNodes.length; i++) {
      const node = npcNodes[i]
      const offX = node.offsetX ?? 0
      const offY = node.offsetY ?? 0
      const prefX = node.baseX
      const prefY = node.baseY
      let spot = findSpotBounded({
        baseX: node.baseX,
        baseY: node.baseY,
        prefX,
        prefY,
        preferWarmShortCircuit: false,
        width: node.width,
        height: node.height,
        visWidth: node.visWidth,
        visHeight: node.visHeight,
        offsetX: offX,
        offsetY: offY,
        centerOffsetX: 0,
        centerOffsetY: 0,
        obstacles: fixedObstacles,
        maxShift: maxNpcShift,
        insideBorder: node.insideBorder,
        borderBox,
        strictOnly: false,
        probeStats,
      })

      if (spot && spot.tier === 3 && spot.worstOverlapId && !nudgedInPass1.has(spot.worstOverlapId)) {
        const blockerMeta = npcMetaById.get(spot.worstOverlapId)
        if (blockerMeta) {
          nudgedInPass1.add(blockerMeta.id)
          const tentativeCur = makeObstacle(
            spot.x,
            spot.y,
            node.width,
            node.height,
            node.visWidth,
            node.visHeight,
            RANK_NPC,
            offX,
            offY,
            0,
            0,
            node.id,
          )
          const otherObs = fixedObstacles.filter((_, idx) => idx !== blockerMeta.fixedIndex)
          otherObs.push(tentativeCur)
          const nudgedSpot = findSpotBounded({
            baseX: blockerMeta.baseX,
            baseY: blockerMeta.baseY,
            prefX: blockerMeta.baseX,
            prefY: blockerMeta.baseY,
            preferWarmShortCircuit: false,
            width: blockerMeta.w,
            height: blockerMeta.h,
            visWidth: blockerMeta.visW,
            visHeight: blockerMeta.visH,
            offsetX: blockerMeta.offX,
            offsetY: blockerMeta.offY,
            centerOffsetX: 0,
            centerOffsetY: 0,
            obstacles: otherObs,
            maxShift: maxNpcShift,
            insideBorder: blockerMeta.inside,
            borderBox,
            strictOnly: false,
            probeStats,
          })
          if (nudgedSpot && !nudgedSpot.centerBlocked && (nudgedSpot.worstCoveredFrac ?? 0) <= 0.45) {
            const oldObs = fixedObstacles[blockerMeta.fixedIndex]
            const oldOff = offsets.get(blockerMeta.id)!
            const newBlockerObs = makeObstacle(
              nudgedSpot.x,
              nudgedSpot.y,
              blockerMeta.w,
              blockerMeta.h,
              blockerMeta.visW,
              blockerMeta.visH,
              RANK_NPC,
              blockerMeta.offX,
              blockerMeta.offY,
              0,
              0,
              blockerMeta.id,
            )
            updateFixedObstacle(
              blockerMeta.fixedIndex,
              blockerMeta.id,
              nudgedSpot.x - blockerMeta.baseX,
              nudgedSpot.y - blockerMeta.baseY,
              newBlockerObs,
            )
            const retrySpot = findSpotBounded({
              baseX: node.baseX,
              baseY: node.baseY,
              prefX,
              prefY,
              preferWarmShortCircuit: false,
              width: node.width,
              height: node.height,
              visWidth: node.visWidth,
              visHeight: node.visHeight,
              offsetX: offX,
              offsetY: offY,
              centerOffsetX: 0,
              centerOffsetY: 0,
              obstacles: fixedObstacles,
              maxShift: maxNpcShift,
              insideBorder: node.insideBorder,
              borderBox,
              strictOnly: false,
              probeStats,
            })
            const improved =
              retrySpot &&
              (retrySpot.tier < spot.tier ||
                (!retrySpot.centerBlocked && spot.centerBlocked) ||
                (retrySpot.worstCoveredFrac ?? 0) < (spot.worstCoveredFrac ?? 0) - 0.05)
            if (improved) {
              spot = retrySpot
            } else {
              updateFixedObstacle(blockerMeta.fixedIndex, blockerMeta.id, oldOff[0], oldOff[1], oldObs)
            }
          }
        }
      }

      const px = spot ? spot.x : node.baseX
      const py = spot ? spot.y : node.baseY
      const dx = px - node.baseX
      const dy = py - node.baseY
      const obs = makeObstacle(
        node.baseX + dx,
        node.baseY + dy,
        node.width,
        node.height,
        node.visWidth,
        node.visHeight,
        RANK_NPC,
        offX,
        offY,
        0,
        0,
        node.id,
      )
      const fixedIndex = addFixedObstacle(node.id, dx, dy, obs)
      npcMetaById.set(node.id, {
        npc: sortedNpcs[i],
        id: node.id,
        baseX: node.baseX,
        baseY: node.baseY,
        w: node.width,
        h: node.height,
        visW: node.visWidth,
        visH: node.visHeight,
        offX,
        offY,
        inside: node.insideBorder,
        fixedIndex,
      })
    }
  }

  const nudgeNpcForCluster = createLandmarkNudger({
    far,
    samePlaces,
    hasPreviousOffsets: previousOffsets !== undefined,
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
  })

  return {
    spawnObs,
    fixedObstacles,
    fixedHitRects,
    offsets,
    rects,
    visualRects,
    compactNpcs,
    nudgeNpcForCluster,
  }
}
