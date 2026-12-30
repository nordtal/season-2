import type { ClusterSeed, PlacedSoloEntry, PlayerSpec, PreviousLayoutRef } from "./layout-clusters"
import type { BorderScreenBox, PlacedObstacle } from "./layout-geometry"
import { findSpotBounded, makeObstacle } from "./layout-geometry"

const RANK_PLAYER = 2

function gridKey(gx: number, gy: number): number {
  return (gx + 32768) * 65536 + (gy + 32768)
}

/** Groups nearby compact player candidates into deterministic spatial components in linear time. */
export function buildSpatialComponents(specs: readonly PlayerSpec[], linkDist: number): PlayerSpec[][] {
  if (specs.length === 0) return []
  let cellSize = Math.max(linkDist, 1)
  for (let i = 0; i < specs.length; i++) {
    if (specs[i].compactW > cellSize) cellSize = specs[i].compactW
    if (specs[i].compactH > cellSize) cellSize = specs[i].compactH
  }

  const grid = new Map<number, number[]>()
  for (let i = 0; i < specs.length; i++) {
    const gx = Math.floor(specs[i].baseX / cellSize)
    const gy = Math.floor(specs[i].baseY / cellSize)
    const key = gridKey(gx, gy)
    const bucket = grid.get(key)
    if (bucket) bucket.push(i)
    else grid.set(key, [i])
  }

  const visited = new Uint8Array(specs.length)
  const components: PlayerSpec[][] = []
  for (let i = 0; i < specs.length; i++) {
    if (visited[i]) continue
    visited[i] = 1
    const queue = [i]
    const group: PlayerSpec[] = []
    while (queue.length > 0) {
      const idx = queue.pop()!
      const cur = specs[idx]
      group.push(cur)
      const gx = Math.floor(cur.baseX / cellSize)
      const gy = Math.floor(cur.baseY / cellSize)
      for (let dx = -1; dx <= 1; dx++) {
        for (let dy = -1; dy <= 1; dy++) {
          const cell = grid.get(gridKey(gx + dx, gy + dy))
          if (!cell) continue
          for (let c = 0; c < cell.length; c++) {
            const j = cell[c]
            if (visited[j]) continue
            const other = specs[j]
            if (
              Math.abs(cur.baseX - other.baseX) < Math.max(linkDist, (cur.compactW + other.compactW) / 2) &&
              Math.abs(cur.baseY - other.baseY) < Math.max(linkDist, (cur.compactH + other.compactH) / 2)
            ) {
              visited[j] = 1
              queue.push(j)
            }
          }
        }
      }
    }
    group.sort((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0))
    components.push(group)
  }
  components.sort((a, b) => (a[0].id < b[0].id ? -1 : a[0].id > b[0].id ? 1 : 0))
  return components
}

/** Partitions a crowded player component into local radial buckets using a spatial hash grid. */
export function partitionComponentIntoClusters(group: readonly PlayerSpec[], radius: number): PlayerSpec[][] {
  if (group.length === 0) return []
  const cellSize = Math.max(radius, 1)
  const grid = new Map<number, number[]>()
  for (let i = 0; i < group.length; i++) {
    const gx = Math.floor(group[i].baseX / cellSize)
    const gy = Math.floor(group[i].baseY / cellSize)
    const key = gridKey(gx, gy)
    const cell = grid.get(key)
    if (cell) cell.push(i)
    else grid.set(key, [i])
  }

  const assigned = new Uint8Array(group.length)
  const buckets: PlayerSpec[][] = []
  for (let seedIdx = 0; seedIdx < group.length; seedIdx++) {
    if (assigned[seedIdx]) continue
    assigned[seedIdx] = 1
    const seed = group[seedIdx]
    const bucket = [seed]
    let sumX = seed.baseX
    let sumY = seed.baseY
    let changed = true
    while (changed) {
      changed = false
      const cx = sumX / bucket.length
      const cy = sumY / bucket.length
      const gx = Math.floor(cx / cellSize)
      const gy = Math.floor(cy / cellSize)
      for (let dx = -1; dx <= 1; dx++) {
        for (let dy = -1; dy <= 1; dy++) {
          const cell = grid.get(gridKey(gx + dx, gy + dy))
          if (!cell) continue
          for (let c = 0; c < cell.length; c++) {
            const j = cell[c]
            if (assigned[j]) continue
            const cand = group[j]
            if (Math.hypot(cand.baseX - cx, cand.baseY - cy) <= radius) {
              assigned[j] = 1
              bucket.push(cand)
              sumX += cand.baseX
              sumY += cand.baseY
              changed = true
            }
          }
        }
      }
    }
    bucket.sort((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0))
    buckets.push(bucket)
  }
  return buckets
}

/** Returns the previous offset when a solo player's world position did not change since {@code previousLayout}. */
export function didSoloPlayerStayPut(
  spec: PlayerSpec,
  previousLayout: PreviousLayoutRef,
  wasCompact: boolean,
): [number, number] | null {
  const prevOff = previousLayout.offsets.get(spec.id)
  const prevRect = previousLayout.rects.get(spec.id)
  if (!prevOff || !prevRect) return null
  const expectedCx = spec.baseX + prevOff[0] + (wasCompact ? spec.compactOffsetX : spec.fullOffsetX)
  const expectedCy = spec.baseY + prevOff[1] + (wasCompact ? spec.compactOffsetY : 0)
  const prevCx = (prevRect.left + prevRect.right) / 2
  const prevCy = (prevRect.top + prevRect.bottom) / 2
  if (Math.hypot(expectedCx - prevCx, expectedCy - prevCy) < 1e-3) {
    return prevOff
  }
  return null
}

/** Merges deferred solo players into nearby clusters or solo pairs, or places them strictly within {@code maxPlayerShift}. */
export function placeDeferredSingletons(params: {
  deferredSingletons: readonly PlayerSpec[]
  clusterSeeds: ClusterSeed[]
  placedSolo: Map<string, PlacedSoloEntry>
  fixedObstacles: readonly PlacedObstacle[]
  lockedClusterObstacles: readonly PlacedObstacle[]
  maxPlayerShift: number
  maxClusterShift: number
  borderBox: BorderScreenBox | null
  probeStats: { total: number; max: number }
}): void {
  const {
    deferredSingletons,
    clusterSeeds,
    placedSolo,
    fixedObstacles,
    lockedClusterObstacles,
    maxPlayerShift,
    maxClusterShift,
    borderBox,
    probeStats,
  } = params

  const currentObstacles = (): PlacedObstacle[] => {
    const obs = [...fixedObstacles, ...lockedClusterObstacles]
    for (const entry of placedSolo.values()) obs.push(entry.obstacle)
    return obs
  }

  const addCompactSolo = (spec: PlayerSpec, x: number, y: number) => {
    const obs = makeObstacle(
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
    placedSolo.set(spec.id, { spec, x, y, rect: obs.hitRect, visRect: obs.visRect, obstacle: obs, compact: true })
  }

  for (const solo of deferredSingletons) {
    const strictSpot = findSpotBounded({
      baseX: solo.baseX,
      baseY: solo.baseY,
      prefX: solo.baseX,
      prefY: solo.baseY,
      preferWarmShortCircuit: false,
      width: solo.compactW,
      height: solo.compactH,
      visWidth: solo.compactVisW,
      visHeight: solo.compactVisH,
      offsetX: solo.compactOffsetX,
      offsetY: solo.compactOffsetY,
      centerOffsetX: 0,
      centerOffsetY: 0,
      obstacles: currentObstacles(),
      maxShift: maxPlayerShift,
      insideBorder: solo.insideBorder,
      borderBox,
      strictOnly: true,
      probeStats,
    })
    if (strictSpot) {
      addCompactSolo(solo, strictSpot.x, strictSpot.y)
      continue
    }

    let nearestClusterIdx = -1
    let nearestClusterDist = Infinity
    for (let c = 0; c < clusterSeeds.length; c++) {
      const members = clusterSeeds[c].members
      const cx = members.reduce((acc, s) => acc + s.baseX, 0) / members.length
      const cy = members.reduce((acc, s) => acc + s.baseY, 0) / members.length
      const d = Math.hypot(solo.baseX - cx, solo.baseY - cy)
      if (d < nearestClusterDist) {
        nearestClusterDist = d
        nearestClusterIdx = c
      }
    }
    if (nearestClusterIdx >= 0 && nearestClusterDist <= maxClusterShift * 2.5) {
      clusterSeeds[nearestClusterIdx].members.push(solo)
      clusterSeeds[nearestClusterIdx].locked = false
      continue
    }

    let nearestSoloKey: string | null = null
    let nearestSoloDist = Infinity
    for (const [key, entry] of placedSolo.entries()) {
      const d = Math.hypot(solo.baseX - entry.spec.baseX, solo.baseY - entry.spec.baseY)
      if (d <= maxPlayerShift * 2 && d < nearestSoloDist) {
        nearestSoloDist = d
        nearestSoloKey = key
      }
    }
    if (nearestSoloKey !== null) {
      const absorbed = placedSolo.get(nearestSoloKey)!
      placedSolo.delete(nearestSoloKey)
      clusterSeeds.push({ members: [absorbed.spec, solo], prevCluster: null, locked: false })
      continue
    }

    const boundedSpot = findSpotBounded({
      baseX: solo.baseX,
      baseY: solo.baseY,
      prefX: solo.baseX,
      prefY: solo.baseY,
      preferWarmShortCircuit: false,
      width: solo.compactW,
      height: solo.compactH,
      visWidth: solo.compactVisW,
      visHeight: solo.compactVisH,
      offsetX: solo.compactOffsetX,
      offsetY: solo.compactOffsetY,
      centerOffsetX: 0,
      centerOffsetY: 0,
      obstacles: currentObstacles(),
      maxShift: maxPlayerShift,
      insideBorder: solo.insideBorder,
      borderBox,
      strictOnly: false,
      probeStats,
    })
    const px = boundedSpot ? boundedSpot.x : solo.baseX
    const py = boundedSpot ? boundedSpot.y : solo.baseY
    addCompactSolo(solo, px, py)
  }
}
