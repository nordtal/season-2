import type { ClusterSeed, PlacedSoloEntry, PlayerSpec } from "./layout-clusters"
import { placePlayerClusters, sortClusterPlayers } from "./layout-clusters"
import {
  buildSpatialComponents,
  didSoloPlayerStayPut,
  partitionComponentIntoClusters,
  placeDeferredSingletons,
} from "./layout-components"
import type { MovableNode, PlacedObstacle, PositionedMarker, SeparableMarker, SeparationRect } from "./layout-geometry"
import {
  buildBorderScreenBox,
  clampToBounds,
  clampToRadius,
  clearPlayerPillWidthCache,
  estimateClusterWidth,
  estimatePlayerPillWidth,
  findSpotBounded,
  isQualityStrictlyBetter,
  isWorldPointInsideBorder,
  makeObstacle,
  MAX_CANDIDATE_PROBES,
  markerRect,
  measureLayoutVisibilityQuality,
  paddedSize,
  pointInPolygon,
  rectsOverlap,
  relaxBoundedNodes,
  selectActiveBorderBounds,
  separateMarkers,
} from "./layout-geometry"
import { layoutLandmarks } from "./layout-landmarks"
import { seedSameScaleGroups } from "./layout-seeding"
import type { BorderInfo, LivePlayer, NpcMarker, PlayerCluster, Point2, StationMarker } from "./types"
import { SYMBOL_INDEX } from "./types"

export {
  clearPlayerPillWidthCache,
  estimateClusterWidth,
  estimatePlayerPillWidth,
  MAX_CANDIDATE_PROBES,
  pointInPolygon,
  rectsOverlap,
  separateMarkers,
}
export type { PositionedMarker, SeparableMarker, SeparationRect }

export interface MarkerLayoutInput {
  spawn: Point2
  stations: readonly StationMarker[]
  npcs: readonly NpcMarker[]
  players: readonly LivePlayer[]
  scale: number
  coarse: boolean
  border?: BorderInfo | null
  previousLayout?: MarkerLayout | null
}

export interface MarkerLayout {
  offsets: Map<string, [number, number]>
  compactPlayers: Set<string>
  compactNpcs?: Set<string>
  clusters: PlayerCluster[]
  clusteredPlayerIds: Set<string>
  rects: Map<string, SeparationRect>
  visualRects?: Map<string, SeparationRect>
  scale?: number
  placesSignature?: string
  probeStats?: { total: number; max: number }
}

function buildPlacesSignature(
  spawn: Point2,
  stations: readonly StationMarker[],
  npcs: readonly NpcMarker[],
  coarse: boolean,
  borderBox: ReturnType<typeof buildBorderScreenBox>,
): string {
  const sortedStations = stations.toSorted((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0))
  const sortedNpcs = npcs.toSorted((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0))
  const stPart = sortedStations.map((s) => `${s.id}:${s.x},${s.z}`).join(";")
  const npcPart = sortedNpcs
    .map((n) => `${n.id}:${n.x},${n.z},${n.head !== null && n.symbol !== null && n.symbol in SYMBOL_INDEX ? 1 : 0}`)
    .join(";")
  const bPart = borderBox
    ? `${borderBox.left.toFixed(2)},${borderBox.top.toFixed(2)},${borderBox.right.toFixed(2)},${borderBox.bottom.toFixed(2)},${borderBox.clampActive ? 1 : 0}`
    : "none"
  return `${coarse ? 1 : 0}|${spawn.x},${spawn.z}|${bPart}|${stPart}|${npcPart}`
}

const FULL_PILL_MIN_SCALE = 0.75
const MAX_FULL_PILL_SHIFT = 12
const FULL_PILL_PROMOTE_HYSTERESIS = 12
const RANK_PLAYER = 2

function peerGridKey(gx: number, gy: number): number {
  return (gx + 32768) * 65536 + (gy + 32768)
}

/**
 * Separates landmarks, NPCs and players in two passes with strict bounded shifts, stable IDs and clustering.
 * Pass 1 fixes Spawn and bounds colliding stations and NPCs; Pass 2 places solo players and dense crowds.
 */
export function layoutMarkers(input: MarkerLayoutInput): MarkerLayout {
  const far = input.scale < 0.35
  const borderBox = buildBorderScreenBox(input.border, input.spawn, input.scale)
  const placesSignature = buildPlacesSignature(input.spawn, input.stations, input.npcs, input.coarse, borderBox)
  const sameScale =
    input.previousLayout !== null &&
    input.previousLayout !== undefined &&
    input.previousLayout.scale !== undefined &&
    Math.abs(input.previousLayout.scale - input.scale) < 1e-6
  const samePlaces = sameScale && input.previousLayout?.placesSignature === placesSignature
  const startCompactNpcs =
    far && sameScale && Boolean(input.previousLayout?.compactNpcs && input.previousLayout.compactNpcs.size > 0)

  const primary = runLayoutPass(input, startCompactNpcs, borderBox, placesSignature, samePlaces, false)
  const hasPrevious = input.previousLayout !== null && input.previousLayout !== undefined
  const canTryCompact = far && !startCompactNpcs && input.npcs.length > 0
  if (!samePlaces && !hasPrevious && !canTryCompact) {
    return primary
  }

  const primaryQuality = measureLayoutVisibilityQuality(primary, input.spawn, input.scale, input.coarse)
  const primaryClean =
    primaryQuality.blockedCenters === 0 && primaryQuality.heavyCovered === 0 && primaryQuality.totalVisualOverlap <= 0.5
  if (primaryClean) {
    return primary
  }

  let best = primary
  let bestQuality = primaryQuality

  if (samePlaces || hasPrevious) {
    const unlocked = runLayoutPass(input, startCompactNpcs, borderBox, placesSignature, false, true)
    const unlockedQuality = measureLayoutVisibilityQuality(unlocked, input.spawn, input.scale, input.coarse)
    if (isQualityStrictlyBetter(unlockedQuality, bestQuality)) {
      best = unlocked
      bestQuality = unlockedQuality
    }
  }

  if (
    canTryCompact &&
    (bestQuality.blockedCenters > 0 || bestQuality.heavyCovered > 0 || bestQuality.totalVisualOverlap > 0.5)
  ) {
    const compact = runLayoutPass(input, true, borderBox, placesSignature, false, true)
    const compactQuality = measureLayoutVisibilityQuality(compact, input.spawn, input.scale, input.coarse)
    if (isQualityStrictlyBetter(compactQuality, bestQuality)) {
      best = compact
    }
  }

  return best
}

function runLayoutPass(
  input: MarkerLayoutInput,
  compactNpcTiles: boolean,
  borderBox: ReturnType<typeof buildBorderScreenBox>,
  placesSignature: string,
  samePlaces: boolean,
  ignorePreviousLandmarks: boolean,
): MarkerLayout {
  const { spawn, stations, npcs, players, scale, coarse, previousLayout } = input
  const maxPlayerShift = coarse ? 44 : 36
  const maxClusterShift = coarse ? 56 : 48
  const sameScale =
    previousLayout !== null &&
    previousLayout !== undefined &&
    previousLayout.scale !== undefined &&
    Math.abs(previousLayout.scale - scale) < 1e-6
  const probeStats = { total: 0, max: 0 }

  // Pass 1: Spawn, stations and NPCs.
  const landmarks = layoutLandmarks({
    spawn,
    stations,
    npcs,
    scale,
    coarse,
    samePlaces,
    compactNpcTiles,
    borderBox,
    previousOffsets: ignorePreviousLandmarks ? undefined : previousLayout?.offsets,
    probeStats,
  })
  const { fixedObstacles, fixedHitRects, offsets, rects, visualRects, compactNpcs, nudgeNpcForCluster } = landmarks
  const compactPlayers = new Set<string>()
  const clusteredPlayerIds = new Set<string>()

  // Pass 2: Players and deterministic player clusters.
  const sortedPlayers = players.toSorted((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0))
  const playerSpecs: PlayerSpec[] = sortedPlayers.map((player) => {
    const baseX = (player.x - spawn.x) * scale
    const baseY = (player.z - spawn.z) * scale
    const pillWidth = estimatePlayerPillWidth(player)
    const [fullW, fullH] = paddedSize(pillWidth, 28, coarse)
    const fullOffsetX = pillWidth / 2 - 14
    const compactVisW = player.flag ? 33 : 28
    const compactVisH = player.flag ? 33 : 28
    const compactOffsetX = player.flag ? 2.5 : 0
    const compactOffsetY = player.flag ? 2.5 : 0
    const [compactW, compactH] = paddedSize(compactVisW, compactVisH, coarse)
    return {
      player,
      id: `player:${player.id}`,
      baseX,
      baseY,
      insideBorder: isWorldPointInsideBorder(player.x, player.z, borderBox),
      fullVisW: pillWidth,
      fullW,
      fullH,
      fullOffsetX,
      compactVisW,
      compactVisH,
      compactOffsetX,
      compactOffsetY,
      compactW,
      compactH,
      fullRect: markerRect(baseX, baseY, fullW, fullH, fullOffsetX, 0),
      compactRect: markerRect(baseX, baseY, compactW, compactH, compactOffsetX, compactOffsetY),
    }
  })

  const placedSolo = new Map<string, PlacedSoloEntry>()
  const clusterSeeds: ClusterSeed[] = []
  const lockedClusterObstacles: PlacedObstacle[] = []
  const seededPlayerIds = new Set<string>()
  const lockedPlayerIds = new Set<string>()

  const addSoloPlacement = (spec: PlayerSpec, x: number, y: number, compact: boolean) => {
    const obs = compact
      ? makeObstacle(
          x,
          y,
          spec.compactW,
          spec.compactH,
          spec.compactVisW,
          spec.compactVisH,
          RANK_PLAYER,
          spec.compactOffsetX,
          spec.compactOffsetY,
          0,
          0,
          spec.id,
        )
      : makeObstacle(
          x,
          y,
          spec.fullW,
          spec.fullH,
          spec.fullVisW,
          28,
          RANK_PLAYER,
          spec.fullOffsetX,
          0,
          spec.fullOffsetX,
          0,
          spec.id,
        )
    placedSolo.set(spec.id, { spec, x, y, rect: obs.hitRect, visRect: obs.visRect, obstacle: obs, compact })
  }

  const allPlacedObstacles = (): PlacedObstacle[] => {
    const obs = [...fixedObstacles, ...lockedClusterObstacles]
    for (const entry of placedSolo.values()) obs.push(entry.obstacle)
    return obs
  }

  const allPlacedHitRects = (): SeparationRect[] => {
    const obs = [...fixedHitRects]
    for (let i = 0; i < lockedClusterObstacles.length; i++) obs.push(lockedClusterObstacles[i].hitRect)
    for (const entry of placedSolo.values()) obs.push(entry.rect)
    return obs
  }

  const clusterRadius = coarse ? 44 : 32

  // Step 2.0: On same-scale updates, seed previous groups first before buildSpatialComponents.
  if (sameScale && previousLayout) {
    const seeded = seedSameScaleGroups({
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
    })
    clusterSeeds.push(...seeded.clusterSeeds)
    lockedClusterObstacles.push(...seeded.lockedClusterObstacles)
    for (const id of seeded.seededPlayerIds) seededPlayerIds.add(id)
    for (const id of seeded.lockedPlayerIds) lockedPlayerIds.add(id)
  }

  // Step 2.1: Full pills for unseeded, unlocked players using an O(N) spatial grid.
  const compactCandidates: PlayerSpec[] = []
  const peerCellSize = 260
  const peerGrid = new Map<number, PlayerSpec[]>()
  if (scale >= FULL_PILL_MIN_SCALE) {
    for (const spec of playerSpecs) {
      const key = peerGridKey(Math.floor(spec.baseX / peerCellSize), Math.floor(spec.baseY / peerCellSize))
      const bucket = peerGrid.get(key)
      if (bucket) bucket.push(spec)
      else peerGrid.set(key, [spec])
    }
  }

  for (const spec of playerSpecs) {
    if (seededPlayerIds.has(spec.player.id) || lockedPlayerIds.has(spec.id)) continue
    if (scale < FULL_PILL_MIN_SCALE) {
      compactCandidates.push(spec)
      continue
    }

    const gx = Math.floor(spec.baseX / peerCellSize)
    const gy = Math.floor(spec.baseY / peerCellSize)
    const nearbyPeers: PlayerSpec[] = []
    let tightNeighbors = 0
    for (let dx = -1; dx <= 1; dx++) {
      for (let dy = -1; dy <= 1; dy++) {
        const cell = peerGrid.get(peerGridKey(gx + dx, gy + dy))
        if (!cell) continue
        for (let c = 0; c < cell.length; c++) {
          const other = cell[c]
          if (other.id === spec.id) continue
          if (Math.abs(other.baseX - spec.baseX) <= 140 && Math.abs(other.baseY - spec.baseY) <= 60) {
            tightNeighbors += 1
          }
          nearbyPeers.push(other)
        }
      }
    }
    if (tightNeighbors >= 12) {
      compactCandidates.push(spec)
      continue
    }

    const peerObstacles = allPlacedObstacles()
    for (let j = 0; j < nearbyPeers.length; j++) {
      const other = nearbyPeers[j]
      if (!placedSolo.has(other.id) && !seededPlayerIds.has(other.player.id)) {
        peerObstacles.push(
          makeObstacle(
            other.baseX,
            other.baseY,
            other.compactW,
            other.compactH,
            other.compactVisW,
            other.compactVisH,
            RANK_PLAYER,
            other.compactOffsetX,
            other.compactOffsetY,
            0,
            0,
            other.id,
          ),
          makeObstacle(
            other.baseX,
            other.baseY,
            other.fullW,
            other.fullH,
            other.fullVisW,
            28,
            RANK_PLAYER,
            other.fullOffsetX,
            0,
            other.fullOffsetX,
            0,
            other.id,
          ),
        )
      }
    }

    const wasStationaryCompact =
      sameScale &&
      previousLayout !== null &&
      previousLayout !== undefined &&
      previousLayout.compactPlayers.has(spec.player.id) &&
      !previousLayout.clusteredPlayerIds.has(spec.player.id) &&
      didSoloPlayerStayPut(spec, previousLayout, true) !== null

    const prevOff =
      sameScale &&
      previousLayout &&
      !previousLayout.compactPlayers.has(spec.player.id) &&
      !previousLayout.clusteredPlayerIds.has(spec.player.id)
        ? previousLayout.offsets.get(spec.id)
        : undefined
    const checkW = wasStationaryCompact ? spec.fullW + FULL_PILL_PROMOTE_HYSTERESIS : spec.fullW
    const checkH = wasStationaryCompact ? spec.fullH + FULL_PILL_PROMOTE_HYSTERESIS : spec.fullH
    const spot = findSpotBounded({
      baseX: spec.baseX,
      baseY: spec.baseY,
      prefX: prevOff ? spec.baseX + prevOff[0] : spec.baseX,
      prefY: prevOff ? spec.baseY + prevOff[1] : spec.baseY,
      preferWarmShortCircuit: sameScale,
      width: checkW,
      height: checkH,
      visWidth: spec.fullVisW,
      visHeight: 28,
      offsetX: spec.fullOffsetX,
      offsetY: 0,
      centerOffsetX: spec.fullOffsetX,
      centerOffsetY: 0,
      obstacles: peerObstacles,
      maxShift: MAX_FULL_PILL_SHIFT,
      insideBorder: spec.insideBorder,
      borderBox,
      strictOnly: true,
      probeStats,
    })
    if (spot) {
      addSoloPlacement(spec, spot.x, spot.y, false)
    } else {
      compactCandidates.push(spec)
    }
  }

  // Step 2.2: Spatial components of unseeded compact candidates with O(N) pre-clustering.
  const components = buildSpatialComponents(compactCandidates, coarse ? 44 : 38)
  const deferredSingletons: PlayerSpec[] = []

  const tryPlaceComponentSolo = (
    group: readonly PlayerSpec[],
  ): { placed: { spec: PlayerSpec; x: number; y: number }[]; failed: PlayerSpec[] } => {
    if (group.length > 10) {
      return { placed: [], failed: [...group] }
    }
    const baseObstacles = allPlacedObstacles()
    const baseHitRects = allPlacedHitRects()

    if (sameScale && previousLayout) {
      const placedWarm: { spec: PlayerSpec; x: number; y: number }[] = []
      const failedWarm: PlayerSpec[] = []
      const usedObs = [...baseObstacles]
      for (const spec of group) {
        const prevOff = previousLayout.offsets.get(spec.id)
        const [prefX, prefY] = prevOff
          ? clampToRadius(spec.baseX + prevOff[0], spec.baseY + prevOff[1], spec.baseX, spec.baseY, maxPlayerShift)
          : [spec.baseX, spec.baseY]
        const spot = findSpotBounded({
          baseX: spec.baseX,
          baseY: spec.baseY,
          prefX,
          prefY,
          preferWarmShortCircuit: sameScale,
          width: spec.compactW,
          height: spec.compactH,
          visWidth: spec.compactVisW,
          visHeight: spec.compactVisH,
          offsetX: spec.compactOffsetX,
          offsetY: spec.compactOffsetY,
          centerOffsetX: 0,
          centerOffsetY: 0,
          obstacles: usedObs,
          maxShift: maxPlayerShift,
          insideBorder: spec.insideBorder,
          borderBox,
          strictOnly: true,
          probeStats,
        })
        if (spot) {
          placedWarm.push({ spec, x: spot.x, y: spot.y })
          usedObs.push(
            makeObstacle(
              spot.x,
              spot.y,
              spec.compactW,
              spec.compactH,
              spec.compactVisW,
              spec.compactVisH,
              RANK_PLAYER,
              spec.compactOffsetX,
              spec.compactOffsetY,
              0,
              0,
              spec.id,
            ),
          )
        } else {
          failedWarm.push(spec)
        }
      }
      if (failedWarm.length === 0) {
        return { placed: placedWarm, failed: [] }
      }
    }

    const nodes: MovableNode[] = group.map((spec) => {
      const prevOff = sameScale ? previousLayout?.offsets.get(spec.id) : undefined
      const [rx, ry] = clampToRadius(
        prevOff ? spec.baseX + prevOff[0] : spec.baseX,
        prevOff ? spec.baseY + prevOff[1] : spec.baseY,
        spec.baseX,
        spec.baseY,
        maxPlayerShift,
      )
      const bounds = selectActiveBorderBounds(
        spec.baseX,
        spec.baseY,
        spec.compactVisW,
        spec.compactVisH,
        spec.compactOffsetX,
        spec.compactOffsetY,
        maxPlayerShift,
        spec.insideBorder,
        borderBox,
        true,
      )
      const [cx, cy] = clampToBounds(rx, ry, bounds)
      return {
        id: spec.id,
        baseX: spec.baseX,
        baseY: spec.baseY,
        x: cx,
        y: cy,
        width: spec.compactW,
        height: spec.compactH,
        visWidth: spec.compactVisW,
        visHeight: spec.compactVisH,
        offsetX: spec.compactOffsetX,
        offsetY: spec.compactOffsetY,
        insideBorder: spec.insideBorder,
        bounds,
      }
    })

    if (relaxBoundedNodes(nodes, baseHitRects, maxPlayerShift, 32)) {
      return {
        placed: nodes.map((node, idx) => ({ spec: group[idx], x: node.x, y: node.y })),
        failed: [],
      }
    }

    if (group.length <= 8) {
      const seqObs = [...baseObstacles]
      const placedSeq: { spec: PlayerSpec; x: number; y: number }[] = []
      for (const spec of group) {
        const prevOff = sameScale ? previousLayout?.offsets.get(spec.id) : undefined
        const [prefX, prefY] = prevOff
          ? clampToRadius(spec.baseX + prevOff[0], spec.baseY + prevOff[1], spec.baseX, spec.baseY, maxPlayerShift)
          : [spec.baseX, spec.baseY]
        const spot = findSpotBounded({
          baseX: spec.baseX,
          baseY: spec.baseY,
          prefX,
          prefY,
          preferWarmShortCircuit: sameScale,
          width: spec.compactW,
          height: spec.compactH,
          visWidth: spec.compactVisW,
          visHeight: spec.compactVisH,
          offsetX: spec.compactOffsetX,
          offsetY: spec.compactOffsetY,
          centerOffsetX: 0,
          centerOffsetY: 0,
          obstacles: seqObs,
          maxShift: maxPlayerShift,
          insideBorder: spec.insideBorder,
          borderBox,
          strictOnly: true,
          probeStats,
        })
        if (!spot) {
          return { placed: [], failed: [...group] }
        }
        placedSeq.push({ spec, x: spot.x, y: spot.y })
        seqObs.push(
          makeObstacle(
            spot.x,
            spot.y,
            spec.compactW,
            spec.compactH,
            spec.compactVisW,
            spec.compactVisH,
            RANK_PLAYER,
            spec.compactOffsetX,
            spec.compactOffsetY,
            0,
            0,
            spec.id,
          ),
        )
      }
      return { placed: placedSeq, failed: [] }
    }

    return { placed: [], failed: [...group] }
  }

  for (const group of components) {
    const attempt = tryPlaceComponentSolo(group)
    for (const item of attempt.placed) {
      addSoloPlacement(item.spec, item.x, item.y, true)
    }
    if (attempt.failed.length === 0) continue
    if (attempt.failed.length === 1) {
      deferredSingletons.push(attempt.failed[0])
      continue
    }
    const buckets = partitionComponentIntoClusters(attempt.failed, clusterRadius)
    const multiBuckets: PlayerSpec[][] = []
    const singletons: PlayerSpec[] = []
    for (const bucket of buckets) {
      if (bucket.length >= 2) multiBuckets.push(bucket)
      else singletons.push(bucket[0])
    }
    for (const solo of singletons) {
      const soloAttempt = tryPlaceComponentSolo([solo])
      if (soloAttempt.failed.length === 0 && soloAttempt.placed.length === 1) {
        addSoloPlacement(solo, soloAttempt.placed[0].x, soloAttempt.placed[0].y, true)
      } else if (multiBuckets.length > 0) {
        let bestIdx = 0
        let bestDist = Infinity
        for (let b = 0; b < multiBuckets.length; b++) {
          const cx = multiBuckets[b].reduce((acc, s) => acc + s.baseX, 0) / multiBuckets[b].length
          const cy = multiBuckets[b].reduce((acc, s) => acc + s.baseY, 0) / multiBuckets[b].length
          const d = Math.hypot(solo.baseX - cx, solo.baseY - cy)
          if (d < bestDist) {
            bestDist = d
            bestIdx = b
          }
        }
        if (bestDist <= maxClusterShift * 2.5) {
          multiBuckets[bestIdx].push(solo)
        } else {
          deferredSingletons.push(solo)
        }
      } else {
        deferredSingletons.push(solo)
      }
    }
    for (const bucket of multiBuckets) {
      if (bucket.length === 1) deferredSingletons.push(bucket[0])
      else clusterSeeds.push({ members: bucket, prevCluster: null, locked: false })
    }
  }

  placeDeferredSingletons({
    deferredSingletons,
    clusterSeeds,
    placedSolo,
    fixedObstacles,
    lockedClusterObstacles,
    maxPlayerShift,
    maxClusterShift,
    borderBox,
    probeStats,
  })

  const placedClusters = placePlayerClusters({
    clusterSeeds,
    placedSolo,
    fixedObstacles,
    spawn,
    scale,
    coarse,
    sameScale,
    maxClusterShift,
    borderBox,
    previousLayout,
    probeStats,
    nudgeNpcForCluster,
  })

  for (const entry of placedSolo.values()) {
    offsets.set(entry.spec.id, [entry.x - entry.spec.baseX, entry.y - entry.spec.baseY])
    rects.set(entry.spec.id, entry.rect)
    visualRects.set(entry.spec.id, entry.visRect)
    if (entry.compact) compactPlayers.add(entry.spec.player.id)
  }

  const clusters: PlayerCluster[] = []
  for (const entry of placedClusters) {
    const sortedMembers = sortClusterPlayers(entry.members)
    for (const p of sortedMembers) clusteredPlayerIds.add(p.id)
    offsets.set(entry.id, [entry.x - entry.baseX, entry.y - entry.baseY])
    rects.set(entry.id, entry.rect)
    visualRects.set(entry.id, entry.visRect)
    clusters.push({ id: entry.id, x: entry.worldX, z: entry.worldZ, players: sortedMembers })
  }

  return {
    offsets,
    compactPlayers,
    compactNpcs: compactNpcs.size > 0 ? compactNpcs : undefined,
    clusters,
    clusteredPlayerIds,
    rects,
    visualRects,
    scale,
    placesSignature,
    probeStats,
  }
}
