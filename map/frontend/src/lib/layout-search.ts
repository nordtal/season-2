import type { BorderScreenBox, PlacedObstacle, SeparationRect } from "./layout-geometry"
import {
  clampToBounds,
  clampToRadius,
  isWithinBounds,
  markerRect,
  pointInsideRect,
  rectClampBounds,
  rectOverlapArea,
  rectUnionArea,
  selectActiveBorderBounds,
} from "./layout-geometry"

export interface BoundedSpotResult {
  x: number
  y: number
  tier: 1 | 2 | 3
  probes: number
  worstOverlapId?: string
  worstHitId?: string
  worstCoveredFrac?: number
  centerBlocked?: boolean
  hitCenterBlocked?: boolean
  heavyTouchCover?: boolean
}

export const MAX_CANDIDATE_PROBES = 64

const RING_SPECS: readonly { fraction: number; angles: number }[] = [
  { fraction: 0.3, angles: 8 },
  { fraction: 0.56, angles: 10 },
  { fraction: 0.8, angles: 12 },
  { fraction: 1, angles: 20 },
]

/**
 * Searches at most 64 deterministic candidates within {@code maxShift} and active border bounds.
 * Prefers zero hit overlap, then zero visual overlap, then lowest covered fraction with free centres.
 */
export function findSpotBounded(params: {
  baseX: number
  baseY: number
  prefX: number
  prefY: number
  preferWarmShortCircuit: boolean
  width: number
  height: number
  visWidth: number
  visHeight: number
  offsetX?: number
  offsetY?: number
  centerOffsetX?: number
  centerOffsetY?: number
  obstacles: readonly PlacedObstacle[]
  maxShift: number
  insideBorder: boolean
  borderBox: BorderScreenBox | null
  strictOnly: boolean
  probeStats?: { total: number; max: number }
}): BoundedSpotResult | null {
  const {
    baseX,
    baseY,
    prefX,
    prefY,
    preferWarmShortCircuit,
    width,
    height,
    visWidth,
    visHeight,
    obstacles,
    maxShift,
    insideBorder,
    borderBox,
    strictOnly,
    probeStats,
  } = params
  const offsetX = params.offsetX ?? 0
  const offsetY = params.offsetY ?? 0
  const centerOffsetX = params.centerOffsetX ?? offsetX
  const centerOffsetY = params.centerOffsetY ?? offsetY

  const fullClamp =
    insideBorder && borderBox?.clampActive ? rectClampBounds(borderBox, width / 2, height / 2, offsetX, offsetY) : null
  const activeBounds = selectActiveBorderBounds(
    baseX,
    baseY,
    visWidth,
    visHeight,
    offsetX,
    offsetY,
    maxShift,
    insideBorder,
    borderBox,
    strictOnly,
  )

  const searchLeft = baseX + offsetX - maxShift - width / 2 - 2
  const searchRight = baseX + offsetX + maxShift + width / 2 + 2
  const searchTop = baseY + offsetY - maxShift - height / 2 - 2
  const searchBottom = baseY + offsetY + maxShift + height / 2 + 2
  const nearby: PlacedObstacle[] = []
  for (let i = 0; i < obstacles.length; i++) {
    const obs = obstacles[i]
    if (
      obs.hitRect.right >= searchLeft &&
      obs.hitRect.left <= searchRight &&
      obs.hitRect.bottom >= searchTop &&
      obs.hitRect.top <= searchBottom
    ) {
      nearby.push(obs)
    }
  }

  const candArea = Math.max(1, visWidth * visHeight)
  const candTileW = Math.max(1, visWidth - 2 * Math.abs(offsetX - centerOffsetX))
  const candTileH = Math.max(1, visHeight - 2 * Math.abs(offsetY - centerOffsetY))
  const candTileArea = Math.max(1, candTileW * candTileH)
  const isCoarseHit = width - visWidth > 4 || height - visHeight > 4
  const domHitW = isCoarseHit ? Math.max(visWidth, width - 2) : visWidth
  const domHitH = isCoarseHit ? Math.max(visHeight, height - 2) : visHeight
  let probes = 0
  const best: {
    rankTier: 1 | 2 | 3 | 4 | 5 | 6
    tier: 1 | 2 | 3 | 4
    score: number
    x: number
    y: number
    worstObstacle: PlacedObstacle | null
    worstHitObstacle: PlacedObstacle | null
    worstCoveredFrac: number
    centerBlocked: boolean
    hitCenterBlocked: boolean
  } = {
    rankTier: 6,
    tier: 4,
    score: Infinity,
    x: baseX,
    y: baseY,
    worstObstacle: null,
    worstHitObstacle: null,
    worstCoveredFrac: 0,
    centerBlocked: false,
    hitCenterBlocked: false,
  }

  const evaluate = (tx: number, ty: number, tiePenalty: number): 1 | 2 | 3 | 0 => {
    if (probes >= MAX_CANDIDATE_PROBES) {
      return 0
    }
    const [cx, cy] = clampToBounds(tx, ty, activeBounds)
    const baseDist = Math.hypot(cx - baseX, cy - baseY)
    if (baseDist > maxShift + 1e-5) {
      return 0
    }
    probes += 1
    const hitRect: SeparationRect = markerRect(cx, cy, width, height, offsetX, offsetY)
    const domHitRect: SeparationRect = isCoarseHit
      ? markerRect(cx, cy, domHitW, domHitH, centerOffsetX, centerOffsetY)
      : markerRect(cx, cy, visWidth, visHeight, offsetX, offsetY)
    const visRect: SeparationRect = markerRect(cx, cy, visWidth, visHeight, offsetX, offsetY)
    const candCenterX = cx + centerOffsetX
    const candCenterY = cy + centerOffsetY
    const candTileRect: SeparationRect =
      candTileW === visWidth && candTileH === visHeight
        ? visRect
        : markerRect(candCenterX, candCenterY, candTileW, candTileH)

    let hitOverlap = 0
    let hitCenterSoftPenalty = 0
    let touchCenterBlocked = false
    let heavyTouchCover = false
    const higherOnCandVisClips: SeparationRect[] = []
    let visOverlap = 0
    let fractionPenalty = 0
    let centerBlocked = false
    let centerPenalty = 0
    let heavyCoverPenalty = 0
    let highRankVisPenalty = 0
    let worstObs: PlacedObstacle | null = null
    let worstObsPenalty = -1
    let worstHitObs: PlacedObstacle | null = null
    let worstHitObsPenalty = -1
    let worstCoveredFrac = 0

    for (let i = 0; i < nearby.length; i++) {
      const obs = nearby[i]
      const ho = rectOverlapArea(hitRect, obs.hitRect)
      if (ho <= 0) continue
      hitOverlap += ho
      const obsVisW = obs.visRect.right - obs.visRect.left
      const obsVisH = obs.visRect.bottom - obs.visRect.top
      const obsArea = Math.max(1, obsVisW * obsVisH)
      const obsOffX = (obs.visRect.left + obs.visRect.right) * 0.5 - obs.centerX
      const obsOffY = (obs.visRect.top + obs.visRect.bottom) * 0.5 - obs.centerY
      const obsTileW = Math.max(1, obsVisW - 2 * Math.abs(obsOffX))
      const obsTileH = Math.max(1, obsVisH - 2 * Math.abs(obsOffY))
      const obsTileRect: SeparationRect =
        obsTileW === obsVisW && obsTileH === obsVisH
          ? obs.visRect
          : markerRect(obs.centerX, obs.centerY, obsTileW, obsTileH)
      const obsTileArea = Math.max(1, obsTileW * obsTileH)
      let obsHitPen = 0
      const obsHitW = obs.hitRect.right - obs.hitRect.left
      const obsHitH = obs.hitRect.bottom - obs.hitRect.top
      const obsIsCoarse = obsHitW - obsVisW > 4 || obsHitH - obsVisH > 4
      const obsDomHitW = obsIsCoarse ? Math.max(obsVisW, obsHitW - 2) : obsVisW
      const obsDomHitH = obsIsCoarse ? Math.max(obsVisH, obsHitH - 2) : obsVisH
      const obsDomHit: SeparationRect = obsIsCoarse
        ? markerRect(obs.centerX, obs.centerY, obsDomHitW, obsDomHitH)
        : obs.visRect
      const hitCoversObsVis = rectOverlapArea(domHitRect, obsTileRect) / obsTileArea
      if (hitCoversObsVis > 0 && (isCoarseHit || obsIsCoarse)) {
        let totalObsVisCovered = hitCoversObsVis
        if (obs.rank < 6) {
          const obsVisClips: SeparationRect[] = [
            {
              left: Math.max(domHitRect.left, obsTileRect.left),
              top: Math.max(domHitRect.top, obsTileRect.top),
              right: Math.min(domHitRect.right, obsTileRect.right),
              bottom: Math.min(domHitRect.bottom, obsTileRect.bottom),
            },
          ]
          for (let j = 0; j < nearby.length; j++) {
            if (j === i) continue
            const other = nearby[j]
            if (other.rank < 6 && j < i) continue
            const oVisW = other.visRect.right - other.visRect.left
            const oVisH = other.visRect.bottom - other.visRect.top
            const oHitW = other.hitRect.right - other.hitRect.left
            const oHitH = other.hitRect.bottom - other.hitRect.top
            const oCoarse = oHitW - oVisW > 4 || oHitH - oVisH > 4
            const oDomHit = oCoarse
              ? markerRect(other.centerX, other.centerY, Math.max(oVisW, oHitW - 2), Math.max(oVisH, oHitH - 2))
              : other.visRect
            if (rectOverlapArea(oDomHit, obsTileRect) > 0) {
              obsVisClips.push({
                left: Math.max(oDomHit.left, obsTileRect.left),
                top: Math.max(oDomHit.top, obsTileRect.top),
                right: Math.min(oDomHit.right, obsTileRect.right),
                bottom: Math.min(oDomHit.bottom, obsTileRect.bottom),
              })
            }
          }
          totalObsVisCovered = rectUnionArea(obsVisClips) / obsTileArea
        }
        if (totalObsVisCovered > 0.35) {
          const p = obs.rank * 4000 * (totalObsVisCovered - 0.3)
          hitCenterSoftPenalty += p
          obsHitPen += p
          if (totalObsVisCovered > 0.45) heavyTouchCover = true
        }
      }
      const obsHitCoversCandVis = rectOverlapArea(candTileRect, obsDomHit) / candTileArea
      if (obsHitCoversCandVis > 0 && (isCoarseHit || obsIsCoarse)) {
        higherOnCandVisClips.push({
          left: Math.max(candTileRect.left, obsDomHit.left),
          top: Math.max(candTileRect.top, obsDomHit.top),
          right: Math.min(candTileRect.right, obsDomHit.right),
          bottom: Math.min(candTileRect.bottom, obsDomHit.bottom),
        })
      }
      if (obsHitCoversCandVis > 0.2) {
        const p = obs.rank * 900 * obsHitCoversCandVis
        hitCenterSoftPenalty += p
        obsHitPen += p
        if (obsHitCoversCandVis > 0.45) heavyTouchCover = true
      }
      if (pointInsideRect(obs.centerX, obs.centerY, domHitRect)) {
        const p = obs.rank * 25000
        hitCenterSoftPenalty += p
        obsHitPen += p
        touchCenterBlocked = true
      } else if (pointInsideRect(candCenterX, candCenterY, obsDomHit)) {
        const p = obs.rank * 20000
        hitCenterSoftPenalty += p
        obsHitPen += p
        touchCenterBlocked = true
      }
      if (obsHitPen > worstHitObsPenalty) {
        worstHitObsPenalty = obsHitPen
        worstHitObs = obs
      }
      const vo = rectOverlapArea(visRect, obs.visRect)
      if (vo <= 0) continue

      visOverlap += vo
      const obsFrac = vo / obsArea
      const candFrac = vo / candArea
      const pairFrac = Math.max(obsFrac, candFrac)
      if (pairFrac > worstCoveredFrac) {
        worstCoveredFrac = pairFrac
      }

      let obsPenalty = obsFrac * obs.rank * 12000 + candFrac * 5000 + vo * 2
      if (obs.rank >= 100) {
        const p = 2000000 * (1 + obsFrac)
        highRankVisPenalty += p
        obsPenalty += p
      }
      const obsCenterHit = pointInsideRect(obs.centerX, obs.centerY, visRect)
      const candCenterHit = pointInsideRect(candCenterX, candCenterY, obs.visRect)
      if (obsCenterHit || candCenterHit) {
        centerBlocked = true
        const p = (obsCenterHit ? obs.rank : 3) * 300000
        centerPenalty += p
        obsPenalty += p
      }
      if (obsFrac > 0.45) {
        const p = obs.rank * 150000 * (1 + obsFrac - 0.45)
        heavyCoverPenalty += p
        obsPenalty += p
      }
      if (candFrac > 0.45) {
        const p = 120000 * (1 + candFrac - 0.45)
        heavyCoverPenalty += p
        obsPenalty += p
      }
      fractionPenalty += obsFrac * obs.rank * 12000 + candFrac * 5000 + vo * 2
      if (obsPenalty > worstObsPenalty) {
        worstObsPenalty = obsPenalty
        worstObs = obs
      }
    }

    if (higherOnCandVisClips.length > 0) {
      const candVisCoveredByHigher = rectUnionArea(higherOnCandVisClips) / candTileArea
      if (candVisCoveredByHigher > 0.35) {
        hitCenterSoftPenalty += 8000 * (candVisCoveredByHigher - 0.3)
        if (candVisCoveredByHigher > 0.45) heavyTouchCover = true
      }
    }

    const tier: 1 | 2 | 3 = hitOverlap <= 1e-4 ? 1 : visOverlap <= 1e-4 ? 2 : 3
    if (strictOnly && tier > 1) {
      return tier
    }
    const rankTier: 1 | 2 | 3 | 4 | 5 =
      tier === 1 ? 1 : tier === 2 ? (touchCenterBlocked ? 4 : heavyTouchCover ? 3 : 2) : 5

    const prefDist = Math.hypot(cx - prefX, cy - prefY)
    const outsideFullPenalty = fullClamp && !isWithinBounds(cx, cy, fullClamp) ? 1.5 : 0
    let score: number
    if (tier === 1) {
      const prefWeight = preferWarmShortCircuit ? 0.35 : 0.65
      score = baseDist + prefDist * prefWeight + outsideFullPenalty + tiePenalty
    } else if (tier === 2) {
      score = hitCenterSoftPenalty + hitOverlap * 0.04 + baseDist + prefDist * 0.5 + outsideFullPenalty + tiePenalty
    } else {
      score =
        highRankVisPenalty +
        centerPenalty +
        heavyCoverPenalty +
        fractionPenalty +
        hitCenterSoftPenalty * 0.5 +
        hitOverlap * 0.02 +
        baseDist +
        prefDist * 0.35 +
        tiePenalty
    }

    if (rankTier < best.rankTier || (rankTier === best.rankTier && score < best.score)) {
      best.rankTier = rankTier
      best.tier = tier
      best.score = score
      best.x = cx
      best.y = cy
      best.worstObstacle = worstObs
      best.worstHitObstacle = worstHitObs
      best.worstCoveredFrac = worstCoveredFrac
      best.centerBlocked = centerBlocked
      best.hitCenterBlocked = touchCenterBlocked
    }
    return tier
  }

  const finish = (result: BoundedSpotResult | null): BoundedSpotResult | null => {
    if (probeStats) {
      probeStats.total += probes
      if (probes > probeStats.max) {
        probeStats.max = probes
      }
    }
    return result
  }

  const buildBest = (): BoundedSpotResult => ({
    x: best.x,
    y: best.y,
    tier: best.tier === 4 ? 3 : best.tier,
    probes,
    worstOverlapId: best.worstObstacle?.id,
    worstHitId: best.worstHitObstacle?.id,
    worstCoveredFrac: best.worstCoveredFrac,
    centerBlocked: best.centerBlocked,
    hitCenterBlocked: best.hitCenterBlocked,
    heavyTouchCover: best.rankTier === 3 || best.rankTier === 4,
  })

  const [clampedPrefX, clampedPrefY] = clampToRadius(prefX, prefY, baseX, baseY, maxShift)
  const warmTier = evaluate(clampedPrefX, clampedPrefY, 0)
  const warmX = best.x
  const warmY = best.y
  const warmScore = best.score
  const warmWorstId = best.worstObstacle?.id
  const warmWorstFrac = best.worstCoveredFrac
  const warmCenterBlocked = best.centerBlocked
  if (
    preferWarmShortCircuit &&
    warmTier > 0 &&
    (best.rankTier === 1 || (!strictOnly && best.rankTier === 2)) &&
    (!fullClamp || isWithinBounds(best.x, best.y, fullClamp))
  ) {
    return finish(buildBest())
  }

  if (Math.hypot(clampedPrefX - baseX, clampedPrefY - baseY) > 1e-5) {
    const originTier = evaluate(baseX, baseY, 0)
    if (preferWarmShortCircuit && originTier === 1 && (!fullClamp || isWithinBounds(best.x, best.y, fullClamp))) {
      return finish(buildBest())
    }
  }

  if (maxShift > 1e-5) {
    for (let rIdx = 0; rIdx < RING_SPECS.length; rIdx++) {
      const ring = RING_SPECS[rIdx]
      const radius = maxShift * ring.fraction
      if (best.tier === 1 && radius >= best.score) {
        break
      }
      const stepAngle = (Math.PI * 2) / ring.angles
      for (let k = 0; k < ring.angles; k++) {
        const signed = k === 0 ? 0 : k % 2 === 1 ? Math.ceil(k / 2) : -Math.ceil(k / 2)
        const angle = signed * stepAngle
        evaluate(baseX + Math.cos(angle) * radius, baseY + Math.sin(angle) * radius, Math.abs(signed) * 0.02)
      }
    }

    // Spend remaining probe budget on exact edge snaps, boundary arcs and local fine probing when crowded.
    const needsRefine = () => best.rankTier >= 3
    if (!strictOnly && needsRefine() && probes < MAX_CANDIDATE_PROBES) {
      const evalClamped = (tx: number, ty: number) => {
        const [rx, ry] = clampToRadius(tx, ty, baseX, baseY, maxShift)
        evaluate(rx, ry, 0.01)
      }
      const blocker = best.worstObstacle
      const hitBlocker = best.worstHitObstacle
      const seedX = best.x
      const seedY = best.y
      if (best.tier === 3 && blocker) {
        const halfW = visWidth / 2 + 0.5
        const halfH = visHeight / 2 + 0.5
        evalClamped(blocker.visRect.right + halfW - offsetX, seedY)
        evalClamped(blocker.visRect.left - halfW - offsetX, seedY)
        evalClamped(seedX, blocker.visRect.bottom + halfH - offsetY)
        evalClamped(seedX, blocker.visRect.top - halfH - offsetY)
      } else if (best.tier === 2 && best.rankTier >= 3 && hitBlocker) {
        const halfHitW = best.rankTier === 3 ? domHitW / 2 + candTileW / 2 + 1 : domHitW / 2 + 1
        const halfHitH = best.rankTier === 3 ? domHitH / 2 + candTileH / 2 + 1 : domHitH / 2 + 1
        evalClamped(hitBlocker.centerX + halfHitW - centerOffsetX, seedY)
        evalClamped(hitBlocker.centerX - halfHitW - centerOffsetX, seedY)
        evalClamped(seedX, hitBlocker.centerY + halfHitH - centerOffsetY)
        evalClamped(seedX, hitBlocker.centerY - halfHitH - centerOffsetY)
      }
      if (needsRefine() && probes < MAX_CANDIDATE_PROBES) {
        const baseAngle = Math.atan2(best.y - baseY, best.x - baseX)
        const arcOffsets = [0.09, -0.09, 0.18, -0.18]
        for (let a = 0; a < arcOffsets.length; a++) {
          if (probes >= MAX_CANDIDATE_PROBES) break
          const ang = baseAngle + arcOffsets[a]
          evaluate(baseX + Math.cos(ang) * maxShift, baseY + Math.sin(ang) * maxShift, 0.01)
        }
      }
      if (needsRefine() && probes < MAX_CANDIDATE_PROBES) {
        const fineX = best.x
        const fineY = best.y
        const step = Math.min(6, Math.max(3, maxShift * 0.14))
        const dirs: readonly [number, number][] = [
          [step, 0],
          [-step, 0],
          [0, step],
          [0, -step],
          [step, step],
          [-step, step],
          [step, -step],
          [-step, -step],
        ]
        for (let d = 0; d < dirs.length; d++) {
          if (probes >= MAX_CANDIDATE_PROBES) break
          evalClamped(fineX + dirs[d][0], fineY + dirs[d][1])
        }
      }
      if (needsRefine() && probes < MAX_CANDIDATE_PROBES) {
        const microX = best.x
        const microY = best.y
        const microDirs: readonly [number, number][] = [
          [2.5, 0],
          [-2.5, 0],
          [0, 2.5],
          [0, -2.5],
        ]
        for (let d = 0; d < microDirs.length; d++) {
          if (probes >= MAX_CANDIDATE_PROBES) break
          evalClamped(microX + microDirs[d][0], microY + microDirs[d][1])
        }
      }
    }
  }

  if (
    preferWarmShortCircuit &&
    !strictOnly &&
    warmTier === 3 &&
    best.tier === 3 &&
    !warmCenterBlocked &&
    warmWorstFrac <= 0.45 &&
    best.score > warmScore - 500
  ) {
    return finish({
      x: warmX,
      y: warmY,
      tier: 3,
      probes,
      worstOverlapId: warmWorstId,
      worstCoveredFrac: warmWorstFrac,
      centerBlocked: warmCenterBlocked,
    })
  }

  if (best.tier === 4 || (strictOnly && best.tier !== 1)) {
    return finish(null)
  }
  return finish(buildBest())
}
