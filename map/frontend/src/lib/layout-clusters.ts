import type { BorderScreenBox, PlacedObstacle, SeparationRect } from "./layout-geometry"
import {
  clampToRadius,
  estimateClusterWidth,
  findSpotBounded,
  makeObstacle,
  paddedSize,
  rectsOverlap,
} from "./layout-geometry"
import type { LivePlayer, PlayerCluster, Point2 } from "./types"

export interface PlayerSpec {
  player: LivePlayer
  id: string
  baseX: number
  baseY: number
  insideBorder: boolean
  fullVisW: number
  fullW: number
  fullH: number
  fullOffsetX: number
  compactVisW: number
  compactVisH: number
  compactOffsetX: number
  compactOffsetY: number
  compactW: number
  compactH: number
  fullRect: SeparationRect
  compactRect: SeparationRect
}

export interface PlacedSoloEntry {
  spec: PlayerSpec
  x: number
  y: number
  rect: SeparationRect
  visRect: SeparationRect
  obstacle: PlacedObstacle
  compact: boolean
}

export interface ClusterSeed {
  members: PlayerSpec[]
  prevCluster: PlayerCluster | null
  locked: boolean
  lockedX?: number
  lockedY?: number
}

export interface ClusterAssignment {
  id: string
  prevCluster: PlayerCluster | null
}

export interface PlacedClusterEntry {
  id: string
  members: PlayerSpec[]
  worldX: number
  worldZ: number
  baseX: number
  baseY: number
  x: number
  y: number
  rect: SeparationRect
  visRect: SeparationRect
  tier: 1 | 2 | 3
  worstOverlapId?: string
  worstCoveredFrac?: number
  centerBlocked?: boolean
}

export interface PreviousLayoutRef {
  offsets: Map<string, [number, number]>
  rects: Map<string, SeparationRect>
  visualRects?: Map<string, SeparationRect>
  clusters: PlayerCluster[]
}

const RANK_CLUSTER = 3

/** Derives a deterministic fallback cluster identifier avoiding already-assigned IDs. */
export function makeFallbackClusterId(members: readonly PlayerSpec[], usedIds?: ReadonlySet<string>): string {
  const sorted = members.toSorted((a, b) => (a.player.id < b.player.id ? -1 : a.player.id > b.player.id ? 1 : 0))
  if (!usedIds) {
    return `cluster:${sorted[0].player.id}`
  }
  for (const spec of sorted) {
    const candidate = `cluster:${spec.player.id}`
    if (!usedIds.has(candidate)) {
      return candidate
    }
  }
  const base = `cluster:${sorted[0].player.id}`
  let suffix = 2
  while (usedIds.has(`${base}:${suffix}`)) {
    suffix += 1
  }
  return `${base}:${suffix}`
}

/** Matches clusters to previous-layout clusters by largest member overlap so IDs stay stable across updates. */
export function assignClusterIds(
  groups: readonly PlayerSpec[][],
  previousLayout: PreviousLayoutRef | null | undefined,
  reservedIds?: ReadonlySet<string>,
): ClusterAssignment[] {
  const result: (ClusterAssignment | null)[] = Array.from({ length: groups.length }, () => null)
  const usedIds = new Set<string>(reservedIds)
  const prevClusters = previousLayout?.clusters ?? []

  if (prevClusters.length > 0 && groups.length > 0) {
    const groupSets = groups.map((group) => new Set(group.map((m) => m.player.id)))
    const fallbackIds = groups.map((group) => makeFallbackClusterId(group))
    const matches: { overlap: number; groupIdx: number; prev: PlayerCluster; fallbackId: string }[] = []

    for (let gIdx = 0; gIdx < groups.length; gIdx++) {
      const memberIds = groupSets[gIdx]
      for (const prev of prevClusters) {
        if (usedIds.has(prev.id)) continue
        let overlap = 0
        for (const player of prev.players) {
          if (memberIds.has(player.id)) overlap += 1
        }
        if (overlap > 0) {
          matches.push({ overlap, groupIdx: gIdx, prev, fallbackId: fallbackIds[gIdx] })
        }
      }
    }

    matches.sort((a, b) => {
      if (b.overlap !== a.overlap) return b.overlap - a.overlap
      if (a.prev.id !== b.prev.id) return a.prev.id < b.prev.id ? -1 : 1
      return a.fallbackId < b.fallbackId ? -1 : a.fallbackId > b.fallbackId ? 1 : 0
    })

    for (const match of matches) {
      if (result[match.groupIdx] !== null || usedIds.has(match.prev.id)) {
        continue
      }
      result[match.groupIdx] = { id: match.prev.id, prevCluster: match.prev }
      usedIds.add(match.prev.id)
    }
  }

  return groups.map((group, idx) => {
    const assigned = result[idx]
    if (assigned) return assigned
    const id = makeFallbackClusterId(group, usedIds)
    usedIds.add(id)
    return { id, prevCluster: null }
  })
}

/** Sorts cluster members alphabetically by display name with player ID as tie-breaker. */
export function sortClusterPlayers(members: readonly PlayerSpec[]): LivePlayer[] {
  return members
    .toSorted((a, b) => {
      const byName = a.player.name.localeCompare(b.player.name, "de", { sensitivity: "base" })
      if (byName !== 0) return byName
      return a.player.id < b.player.id ? -1 : a.player.id > b.player.id ? 1 : 0
    })
    .map((spec) => spec.player)
}

interface ClusterSlot {
  id: string
  members: PlayerSpec[]
  prevCluster: PlayerCluster | null
  worldX: number
  worldZ: number
  baseX: number
  baseY: number
  visW: number
  w: number
  h: number
  inside: boolean
  locked: boolean
  dirty: boolean
  placed: PlacedClusterEntry | null
  obstacle: PlacedObstacle | null
}

function makeSlot(
  seed: ClusterSeed,
  spawn: Point2,
  scale: number,
  coarse: boolean,
  borderBox: BorderScreenBox | null,
): ClusterSlot {
  const members = seed.members.toSorted((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0))
  const worldX = members.reduce((acc, m) => acc + m.player.x, 0) / members.length
  const worldZ = members.reduce((acc, m) => acc + m.player.z, 0) / members.length
  const baseX = (worldX - spawn.x) * scale
  const baseY = (worldZ - spawn.z) * scale
  const visW = estimateClusterWidth(members.length)
  const [w, h] = paddedSize(visW, 28, coarse)
  const inside = borderBox !== null && borderBox.clampActive && members.every((m) => m.insideBorder)

  if (seed.locked && seed.prevCluster && seed.lockedX !== undefined && seed.lockedY !== undefined) {
    const obs = makeObstacle(seed.lockedX, seed.lockedY, w, h, visW, 28, RANK_CLUSTER, 0, 0, 0, 0, seed.prevCluster.id)
    const placed: PlacedClusterEntry = {
      id: seed.prevCluster.id,
      members,
      worldX,
      worldZ,
      baseX,
      baseY,
      x: seed.lockedX,
      y: seed.lockedY,
      rect: obs.hitRect,
      visRect: obs.visRect,
      tier: 1,
    }
    return {
      id: seed.prevCluster.id,
      members,
      prevCluster: seed.prevCluster,
      worldX,
      worldZ,
      baseX,
      baseY,
      visW,
      w,
      h,
      inside,
      locked: true,
      dirty: false,
      placed,
      obstacle: obs,
    }
  }

  return {
    id: seed.prevCluster?.id ?? makeFallbackClusterId(members),
    members,
    prevCluster: seed.prevCluster,
    worldX,
    worldZ,
    baseX,
    baseY,
    visW,
    w,
    h,
    inside,
    locked: false,
    dirty: true,
    placed: null,
    obstacle: null,
  }
}

function assignSlotIds(slots: ClusterSlot[], previousLayout: PreviousLayoutRef | null | undefined): void {
  const reserved = new Set<string>()
  const unlockedIndices: number[] = []
  const unlockedGroups: PlayerSpec[][] = []

  for (let i = 0; i < slots.length; i++) {
    if (slots[i].locked) {
      reserved.add(slots[i].id)
    } else {
      unlockedIndices.push(i)
      unlockedGroups.push(slots[i].members)
    }
  }

  const assignments = assignClusterIds(unlockedGroups, previousLayout, reserved)
  for (let k = 0; k < unlockedIndices.length; k++) {
    const slot = slots[unlockedIndices[k]]
    slot.id = assignments[k].id
    slot.prevCluster = assignments[k].prevCluster
    if (slot.placed) slot.placed.id = slot.id
    if (slot.obstacle) slot.obstacle.id = slot.id
  }
}

/**
 * Places player clusters with batched merges, incremental re-placement and bounded NPC nudging.
 * Converges unconditionally so every input cluster is placed with zero dropped players.
 */
export function placePlayerClusters(params: {
  clusterSeeds: readonly ClusterSeed[]
  placedSolo: Map<string, PlacedSoloEntry>
  fixedObstacles: readonly PlacedObstacle[]
  spawn: Point2
  scale: number
  coarse: boolean
  sameScale: boolean
  maxClusterShift: number
  borderBox: BorderScreenBox | null
  previousLayout: PreviousLayoutRef | null | undefined
  probeStats: { total: number; max: number }
  nudgeNpcForCluster?: (cluster: PlacedClusterEntry, clusterObstacles: readonly PlacedObstacle[]) => string | null
}): PlacedClusterEntry[] {
  const {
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
  } = params

  if (clusterSeeds.length === 0) return []

  let slots: ClusterSlot[] = clusterSeeds.map((seed) => makeSlot(seed, spawn, scale, coarse, borderBox))
  slots.sort((a, b) => {
    if (a.locked !== b.locked) return a.locked ? -1 : 1
    const idA = makeFallbackClusterId(a.members)
    const idB = makeFallbackClusterId(b.members)
    return idA < idB ? -1 : idA > idB ? 1 : 0
  })
  assignSlotIds(slots, previousLayout)

  const placeDirtySlots = () => {
    for (let i = 0; i < slots.length; i++) {
      const slot = slots[i]
      if (!slot.dirty) continue

      const obstacles: PlacedObstacle[] = [...fixedObstacles]
      for (const entry of placedSolo.values()) obstacles.push(entry.obstacle)
      for (let j = 0; j < slots.length; j++) {
        if (i === j) continue
        const otherObs = slots[j].obstacle
        if (otherObs) obstacles.push(otherObs)
      }

      const prevOff = slot.prevCluster ? previousLayout?.offsets.get(slot.prevCluster.id) : undefined
      let prefX = slot.baseX
      let prefY = slot.baseY
      if (slot.prevCluster && prevOff) {
        if (sameScale) {
          prefX = (slot.prevCluster.x - spawn.x) * scale + prevOff[0]
          prefY = (slot.prevCluster.z - spawn.z) * scale + prevOff[1]
        } else {
          const [rx, ry] = clampToRadius(
            slot.baseX + prevOff[0],
            slot.baseY + prevOff[1],
            slot.baseX,
            slot.baseY,
            maxClusterShift,
          )
          prefX = rx
          prefY = ry
        }
      }

      const spot = findSpotBounded({
        baseX: slot.baseX,
        baseY: slot.baseY,
        prefX,
        prefY,
        preferWarmShortCircuit: sameScale,
        width: slot.w,
        height: slot.h,
        visWidth: slot.visW,
        visHeight: 28,
        obstacles,
        maxShift: maxClusterShift,
        insideBorder: slot.inside,
        borderBox,
        strictOnly: false,
        probeStats,
      })

      const px = spot ? spot.x : slot.baseX
      const py = spot ? spot.y : slot.baseY
      const obs = makeObstacle(px, py, slot.w, slot.h, slot.visW, 28, RANK_CLUSTER, 0, 0, 0, 0, slot.id)
      slot.placed = {
        id: slot.id,
        members: slot.members,
        worldX: slot.worldX,
        worldZ: slot.worldZ,
        baseX: slot.baseX,
        baseY: slot.baseY,
        x: px,
        y: py,
        rect: obs.hitRect,
        visRect: obs.visRect,
        tier: spot ? spot.tier : 3,
        worstOverlapId: spot?.worstOverlapId,
        worstCoveredFrac: spot?.worstCoveredFrac,
        centerBlocked: spot?.centerBlocked,
      }
      slot.obstacle = obs
      slot.dirty = false
    }
  }

  const neighborRadius = maxClusterShift * 2 + 96

  // Converges because every merge strictly decreases slots.length + placedSolo.size.
  for (;;) {
    placeDirtySlots()

    const proposals: { visOverlap: boolean; dist: number; a: number; b: number }[] = []
    for (let i = 0; i < slots.length; i++) {
      const slot = slots[i]
      const placed = slot.placed
      if (!placed || slot.locked || placed.tier === 1) continue

      const mergeRadius = placed.tier === 3 ? maxClusterShift * 2.5 : maxClusterShift * 1.5
      let bestIdx = -1
      let bestDist = Infinity
      let bestVisOverlap = false

      for (let j = 0; j < slots.length; j++) {
        if (i === j) continue
        const other = slots[j]
        const d = Math.hypot(slot.baseX - other.baseX, slot.baseY - other.baseY)
        const visOver = other.placed !== null && rectsOverlap(placed.visRect, other.placed.visRect)
        if (!visOver && d > mergeRadius) continue
        if (visOver && !bestVisOverlap) {
          bestVisOverlap = true
          bestDist = d
          bestIdx = j
        } else if (visOver === bestVisOverlap && d < bestDist) {
          bestDist = d
          bestIdx = j
        }
      }

      if (bestIdx >= 0) {
        proposals.push({ visOverlap: bestVisOverlap, dist: bestDist, a: Math.min(i, bestIdx), b: Math.max(i, bestIdx) })
      }
    }

    proposals.sort((p1, p2) => {
      if (p1.visOverlap !== p2.visOverlap) return p1.visOverlap ? -1 : 1
      if (Math.abs(p1.dist - p2.dist) > 1e-4) return p1.dist - p2.dist
      if (p1.a !== p2.a) return p1.a - p2.a
      return p1.b - p2.b
    })

    const usedInRound = new Set<number>()
    const dropped = new Set<number>()
    const dirtyRegions: { x: number; y: number }[] = []
    let mergedAny = false

    for (const prop of proposals) {
      if (usedInRound.has(prop.a) || usedInRound.has(prop.b)) continue
      usedInRound.add(prop.a)
      usedInRound.add(prop.b)
      dropped.add(prop.b)

      const keepSlot = slots[prop.a]
      const dropSlot = slots[prop.b]
      dirtyRegions.push({ x: keepSlot.baseX, y: keepSlot.baseY }, { x: dropSlot.baseX, y: dropSlot.baseY })
      slots[prop.a] = makeSlot(
        {
          members: [...keepSlot.members, ...dropSlot.members],
          prevCluster: keepSlot.prevCluster ?? dropSlot.prevCluster,
          locked: false,
        },
        spawn,
        scale,
        coarse,
        borderBox,
      )
      mergedAny = true
    }

    for (let i = 0; i < slots.length; i++) {
      if (usedInRound.has(i) || dropped.has(i)) continue
      const slot = slots[i]
      const placed = slot.placed
      if (!placed || slot.locked || placed.tier !== 3) continue

      let nearestSoloKey: string | null = null
      let nearestSoloDist = Infinity
      for (const [soloKey, entry] of placedSolo.entries()) {
        const d = Math.hypot(entry.x - slot.baseX, entry.y - slot.baseY)
        const visuallyOverlaps = rectsOverlap(placed.visRect, entry.visRect)
        const limit = placed.worstOverlapId === soloKey ? maxClusterShift * 1.8 : maxClusterShift * 1.2
        if ((visuallyOverlaps || d <= limit) && d < nearestSoloDist) {
          nearestSoloDist = d
          nearestSoloKey = soloKey
        }
      }
      if (nearestSoloKey !== null) {
        const absorbed = placedSolo.get(nearestSoloKey)!
        placedSolo.delete(nearestSoloKey)
        dirtyRegions.push({ x: slot.baseX, y: slot.baseY }, { x: absorbed.x, y: absorbed.y })
        slots[i] = makeSlot(
          { members: [...slot.members, absorbed.spec], prevCluster: slot.prevCluster, locked: false },
          spawn,
          scale,
          coarse,
          borderBox,
        )
        mergedAny = true
      }
    }

    if (!mergedAny) {
      if (nudgeNpcForCluster) {
        let nudged = false
        for (let i = 0; i < slots.length; i++) {
          const placed = slots[i].placed
          if (!placed || slots[i].locked || placed.tier !== 3) continue
          const dynamicObs: PlacedObstacle[] = []
          for (const entry of placedSolo.values()) dynamicObs.push(entry.obstacle)
          for (let j = 0; j < slots.length; j++) {
            const obs = slots[j].obstacle
            if (obs) dynamicObs.push(obs)
          }
          const nudgedId = nudgeNpcForCluster(placed, dynamicObs)
          if (nudgedId) {
            slots[i].dirty = true
            slots[i].obstacle = null
            nudged = true
            break
          }
        }
        if (nudged) continue
      }
      break
    }

    slots = slots.filter((_, idx) => !dropped.has(idx))
    for (const slot of slots) {
      if (slot.dirty) continue
      const nearAffected = dirtyRegions.some((r) => Math.hypot(slot.baseX - r.x, slot.baseY - r.y) <= neighborRadius)
      if (!nearAffected) continue
      if (slot.locked) {
        const directlyHit = dirtyRegions.some(
          (r) => Math.hypot(slot.baseX - r.x, slot.baseY - r.y) <= maxClusterShift * 1.5,
        )
        if (!directlyHit) continue
        slot.locked = false
      }
      slot.dirty = true
      slot.obstacle = null
    }

    slots.sort((a, b) => {
      if (a.locked !== b.locked) return a.locked ? -1 : 1
      const idA = makeFallbackClusterId(a.members)
      const idB = makeFallbackClusterId(b.members)
      return idA < idB ? -1 : idA > idB ? 1 : 0
    })
    assignSlotIds(slots, previousLayout)
  }

  return slots.map((slot) => slot.placed!)
}
