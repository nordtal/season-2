import type { RefObject } from "react"
import { useState } from "react"
import type { Rect } from "@/lib/place-tooltip"
import type { SeparationRect } from "@/lib/separate"
import type { BorderInfo, LivePlayer, NpcMarker, PlayerCluster, Point2, StationMarker, Viewport } from "@/lib/types"
import { SYMBOL_INDEX, symbolStyle } from "@/lib/types"
import { polygonBounds, worldToScreen } from "@/lib/viewport"
import { PlayerHead } from "./player-head"

export type MarkerKind = "spawn" | "npc" | "station" | "player" | "cluster"

export interface MarkerEventPayload {
  kind: MarkerKind
  id?: string
  memberIds?: string[]
  triggerId: string
  worldX: number
  worldZ: number
  screenX: number
  screenY: number
}

export interface MapMarkersProps {
  pinsRef: RefObject<HTMLDivElement | null>
  viewport: Viewport
  coarse: boolean
  spawn: Point2
  border: BorderInfo | null
  nextBorder: BorderInfo | null
  npcs: NpcMarker[]
  stations: StationMarker[]
  players: LivePlayer[]
  clusters: PlayerCluster[]
  clusteredPlayerIds: Set<string>
  offsets: Map<string, [number, number]>
  compactPlayers: Set<string>
  compactNpcs?: Set<string>
  markerRects: Map<string, SeparationRect>
  markerVisualRects?: Map<string, SeparationRect>
  activeTooltipId: string | null
  tooltipRect: Rect | null
  onMarkerEnter: (payload: MarkerEventPayload) => void
  onMarkerFocus: (payload: MarkerEventPayload) => void
  onMarkerLeave: (triggerId: string) => void
  onMarkerBlur: (triggerId: string) => void
  onMarkerPointerDown?: (payload: MarkerEventPayload) => void
  onMarkerClick: (payload: MarkerEventPayload) => void
  onBorderTagEnter: () => void
  onBorderTagFocus: (pos: [number, number]) => void
  onBorderTagLeave: () => void
  onBorderTagBlur: () => void
  onBorderTagClick: () => void
}

function searchAvoidRect(viewport: Viewport): Rect {
  if (viewport.width < 768) {
    return { left: 0, top: viewport.height - 72, right: viewport.width, bottom: viewport.height }
  }
  return { left: 8, top: 8, right: 332, bottom: 68 }
}

function boxHitsRect(cx: number, cy: number, halfW: number, halfH: number, rect: Rect): boolean {
  return cx + halfW > rect.left && cx - halfW < rect.right && cy + halfH > rect.top && cy - halfH < rect.bottom
}

function boxOverlapArea(cx: number, cy: number, halfW: number, halfH: number, rect: Rect): number {
  const ow = Math.max(0, Math.min(cx + halfW, rect.right) - Math.max(cx - halfW, rect.left))
  const oh = Math.max(0, Math.min(cy + halfH, rect.bottom) - Math.max(cy - halfH, rect.top))
  return ow * oh
}

function freeBoxFraction(cx: number, cy: number, halfW: number, halfH: number, obstacles: readonly Rect[]): number {
  if (obstacles.length === 0) return 1
  const cols = 7
  const rows = 3
  let free = 0
  const total = cols * rows
  for (let ix = 0; ix < cols; ix++) {
    const px = cx - halfW + ((ix + 0.5) / cols) * (halfW * 2)
    for (let iy = 0; iy < rows; iy++) {
      const py = cy - halfH + ((iy + 0.5) / rows) * (halfH * 2)
      let covered = false
      for (let k = 0; k < obstacles.length; k++) {
        const obs = obstacles[k]
        if (px >= obs.left && px <= obs.right && py >= obs.top && py <= obs.bottom) {
          covered = true
          break
        }
      }
      if (!covered) free += 1
    }
  }
  return free / total
}

function stepOffsets(minVal: number, maxVal: number, step: number): number[] {
  const mid = (minVal + maxVal) / 2
  const out = [mid]
  const maxSpan = Math.max(mid - minVal, maxVal - mid)
  for (let d = step; d <= maxSpan + step; d += step) {
    if (mid + d <= maxVal) out.push(mid + d)
    if (mid - d >= minVal) out.push(mid - d)
  }
  if (out[out.length - 1] !== minVal) out.push(minVal)
  if (out[out.length - 1] !== maxVal) out.push(maxVal)
  return out
}

/**
 * Places the active border tag on a visible border line, avoiding the search bar and markers at every height.
 * Returns null when no border edge has enough visible span on screen to hold the tag.
 */
export function computeActiveTagPosition(
  border: BorderInfo | null,
  viewport: Viewport,
  spawn: Point2,
  markerRects: Map<string, SeparationRect>,
  coarse = false,
  markerVisualRects?: Map<string, SeparationRect>,
): [number, number] | null {
  if (!border) return null
  const box = polygonBounds(border.points)
  if (!box) return null
  const [x0, y0] = worldToScreen(box.minX, box.minZ, viewport)
  const [x1, y1] = worldToScreen(box.maxX, box.maxZ, viewport)
  const [spawnSx, spawnSy] = worldToScreen(spawn.x, spawn.z, viewport)

  const halfW = Math.max(36, Math.ceil(border.name.length * 4.2) + 12)
  const halfH = 14
  const pillHalfH = 12
  const hitHalfW = coarse ? Math.max(halfW, 20) + 2 : halfW + 4
  const hitHalfH = coarse ? Math.max(halfH, 20) + 2 : halfH + 4
  const search = searchAvoidRect(viewport)
  const topLimit = 20
  const bottomLimit = viewport.width < 768 ? search.top - halfH : viewport.height - halfH - 8
  const leftLimit = halfW + 8
  const rightLimit = viewport.width - halfW - 8

  const toScreenRects = (source?: Map<string, SeparationRect>): Rect[] => {
    if (!source) return []
    const out: Rect[] = []
    for (const relRect of source.values()) {
      out.push({
        left: spawnSx + relRect.left,
        top: spawnSy + relRect.top,
        right: spawnSx + relRect.right,
        bottom: spawnSy + relRect.bottom,
      })
    }
    return out
  }

  const screenMarkers = toScreenRects(markerRects)
  const screenVisualMarkers = markerVisualRects ? toScreenRects(markerVisualRects) : screenMarkers

  const hitsSearch = (cx: number, cy: number) => boxHitsRect(cx, cy, halfW, halfH, search)
  const markerPenalty = (cx: number, cy: number) => {
    let total = 0
    for (let i = 0; i < screenMarkers.length; i++) {
      total += boxOverlapArea(cx, cy, hitHalfW, hitHalfH, screenMarkers[i])
    }
    return total
  }
  const touchesVisualMarker = (cx: number, cy: number) => {
    for (let i = 0; i < screenVisualMarkers.length; i++) {
      if (boxHitsRect(cx, cy, halfW, pillHalfH, screenVisualMarkers[i])) {
        return true
      }
    }
    return false
  }

  const borderW = x1 - x0
  const borderH = y1 - y0
  const farBox = borderH < 120
  const candidates: [number, number][] = []

  const addHorizontalEdge = (edgeY: number) => {
    if (edgeY < topLimit || edgeY > bottomLimit) return
    if (borderW < halfW * 2) {
      const cx = (x0 + x1) / 2
      if (cx >= leftLimit && cx <= rightLimit) {
        candidates.push([cx, edgeY])
        const slideMin = Math.max(leftLimit, x0)
        const slideMax = Math.min(rightLimit, x1)
        if (slideMin < slideMax) {
          for (const x of stepOffsets(slideMin, slideMax, 16)) {
            candidates.push([x, edgeY])
          }
        }
      }
      return
    }
    const minX = Math.max(x0 + halfW, leftLimit)
    const maxX = Math.min(x1 - halfW, rightLimit)
    if (minX > maxX) return
    for (const x of stepOffsets(minX, maxX, 16)) {
      candidates.push([x, edgeY])
    }
  }

  const addVerticalEdge = (edgeX: number) => {
    if (edgeX < leftLimit || edgeX > rightLimit) return
    if (borderH < halfH * 2) {
      const cy = (y0 + y1) / 2
      if (cy >= topLimit && cy <= bottomLimit) {
        candidates.push([edgeX, cy])
      }
      return
    }
    const minY = Math.max(y0 + halfH, topLimit)
    const maxY = Math.min(y1 - halfH, bottomLimit)
    if (minY > maxY) return
    for (const y of stepOffsets(minY, maxY, 16)) {
      candidates.push([edgeX, y])
    }
  }

  addHorizontalEdge(farBox ? y0 - 18 : y0)
  addHorizontalEdge(farBox ? y1 + 18 : y1)
  if (!farBox) {
    addVerticalEdge(x1)
    addVerticalEdge(x0)
  }

  let fallback: [number, number] | null = null
  let fallbackPenalty = Infinity

  for (const [cx, cy] of candidates) {
    if (hitsSearch(cx, cy)) continue
    if (touchesVisualMarker(cx, cy)) continue
    const penalty = markerPenalty(cx, cy)
    if (penalty <= 1e-4) {
      return [cx, cy]
    }
    if (penalty < fallbackPenalty) {
      fallbackPenalty = penalty
      fallback = [cx, cy]
    }
  }

  if (!fallback) return null
  if (coarse && freeBoxFraction(fallback[0], fallback[1], hitHalfW, hitHalfH, screenMarkers) < 0.5) {
    return null
  }
  return fallback
}

/** Places the next border tag on a visible top/bottom edge, falling back to a visible left/right edge. */
export function computeNextTagPosition(
  nextBorder: BorderInfo | null,
  viewport: Viewport,
  tooltipRect: Rect | null,
): [number, number] | null {
  if (!nextBorder) return null
  const box = polygonBounds(nextBorder.points)
  if (!box) return null
  const [x0, topY] = worldToScreen(box.minX, box.minZ, viewport)
  const [x1, bottomY] = worldToScreen(box.maxX, box.maxZ, viewport)
  const halfW = Math.max(36, Math.ceil(nextBorder.name.length * 4.2) + 12)
  const halfH = 14
  const search = searchAvoidRect(viewport)
  const topLimit = 20
  const bottomLimit = viewport.width < 768 ? search.top - halfH : viewport.height - halfH - 8
  const leftLimit = halfW + 8
  const rightLimit = viewport.width - halfW - 8

  const tryHorizontalEdge = (edgeY: number): [number, number] | null => {
    if (edgeY < topLimit || edgeY > bottomLimit) return null
    const minX = x1 - x0 < halfW * 2 ? (x0 + x1) / 2 : Math.max(x0 + halfW, leftLimit)
    const maxX = x1 - x0 < halfW * 2 ? (x0 + x1) / 2 : Math.min(x1 - halfW, rightLimit)
    if (minX > maxX || minX < leftLimit || maxX > rightLimit) return null
    for (const x of stepOffsets(minX, maxX, 24)) {
      if (boxHitsRect(x, edgeY, halfW, halfH, search)) continue
      if (tooltipRect && boxHitsRect(x, edgeY, halfW, halfH, tooltipRect)) continue
      return [x, edgeY]
    }
    return null
  }

  const tryVerticalEdge = (edgeX: number): [number, number] | null => {
    if (edgeX < leftLimit || edgeX > rightLimit) return null
    const minY = bottomY - topY < halfH * 2 ? (topY + bottomY) / 2 : Math.max(topY + halfH, topLimit)
    const maxY = bottomY - topY < halfH * 2 ? (topY + bottomY) / 2 : Math.min(bottomY - halfH, bottomLimit)
    if (minY > maxY || minY < topLimit || maxY > bottomLimit) return null
    for (const y of stepOffsets(minY, maxY, 24)) {
      if (boxHitsRect(edgeX, y, halfW, halfH, search)) continue
      if (tooltipRect && boxHitsRect(edgeX, y, halfW, halfH, tooltipRect)) continue
      return [edgeX, y]
    }
    return null
  }

  return tryHorizontalEdge(topY) ?? tryHorizontalEdge(bottomY) ?? tryVerticalEdge(x1) ?? tryVerticalEdge(x0)
}

/** Renders keyed map markers, player clusters, elevated active states, head fallbacks and border tags. */
export function MapMarkers({
  pinsRef,
  viewport,
  coarse,
  spawn,
  border,
  nextBorder,
  npcs,
  stations,
  players,
  clusters,
  clusteredPlayerIds,
  offsets,
  compactPlayers,
  compactNpcs,
  markerRects,
  markerVisualRects,
  activeTooltipId,
  tooltipRect,
  onMarkerEnter,
  onMarkerFocus,
  onMarkerLeave,
  onMarkerBlur,
  onMarkerPointerDown,
  onMarkerClick,
  onBorderTagEnter,
  onBorderTagFocus,
  onBorderTagLeave,
  onBorderTagBlur,
  onBorderTagClick,
}: MapMarkersProps) {
  const [failedNpcHeads, setFailedNpcHeads] = useState<Set<string>>(() => new Set())
  const far = viewport.scale < 0.35

  const markNpcHeadFailed = (url: string) => {
    setFailedNpcHeads((prev) => {
      if (prev.has(url)) return prev
      const next = new Set(prev)
      next.add(url)
      return next
    })
  }

  const screenPos = (wx: number, wz: number, offsetKey: string): [number, number] => {
    const [sx, sy] = worldToScreen(wx, wz, viewport)
    const delta = offsets.get(offsetKey)
    return delta ? [sx + delta[0], sy + delta[1]] : [sx, sy]
  }

  const spawnPos = screenPos(spawn.x, spawn.z, "spawn")
  const spawnPayload: MarkerEventPayload = {
    kind: "spawn",
    triggerId: "spawn",
    worldX: spawn.x,
    worldZ: spawn.z,
    screenX: spawnPos[0],
    screenY: spawnPos[1],
  }
  const activeTagPos = computeActiveTagPosition(border, viewport, spawn, markerRects, coarse, markerVisualRects)
  const nextTagPos = computeNextTagPosition(nextBorder, viewport, tooltipRect)

  return (
    <div ref={pinsRef} className={far ? "map-pins map-far" : "map-pins"}>
      <button
        key="spawn"
        type="button"
        className={activeTooltipId === "spawn" ? "map-pin is-elevated" : "map-pin"}
        data-id="spawn"
        data-kind="spawn"
        aria-label="Spawn"
        aria-describedby={activeTooltipId === "spawn" ? "map-tooltip" : undefined}
        style={{
          transform: `translate(${spawnPos[0].toFixed(1)}px, ${spawnPos[1].toFixed(1)}px) translate(-50%, -50%)`,
        }}
        onMouseEnter={() => onMarkerEnter(spawnPayload)}
        onFocus={() => onMarkerFocus(spawnPayload)}
        onMouseLeave={() => onMarkerLeave("spawn")}
        onBlur={() => onMarkerBlur("spawn")}
        onClick={(event) => {
          event.stopPropagation()
          onMarkerClick(spawnPayload)
        }}
      >
        <span className="map-tile" style={{ "--tone": "var(--brand)" }}>
          <i className="map-sym" style={symbolStyle(SYMBOL_INDEX.PIN, 2)} />
        </span>
      </button>

      {npcs.map((npc) => {
        const triggerId = `npc:${npc.id}`
        const [sx, sy] = screenPos(npc.x, npc.z, triggerId)
        const payload: MarkerEventPayload = {
          kind: "npc",
          id: npc.id,
          triggerId,
          worldX: npc.x,
          worldZ: npc.z,
          screenX: sx,
          screenY: sy,
        }
        const symIdx = npc.symbol && npc.symbol in SYMBOL_INDEX ? SYMBOL_INDEX[npc.symbol] : null
        const showHead = npc.head !== null && !failedNpcHeads.has(npc.head)
        const elevated = activeTooltipId === triggerId
        return (
          <button
            key={npc.id}
            type="button"
            className={elevated ? "map-pin is-elevated" : "map-pin"}
            data-id={triggerId}
            data-kind="npc"
            aria-label={npc.name}
            aria-describedby={elevated ? "map-tooltip" : undefined}
            style={{ transform: `translate(${sx.toFixed(1)}px, ${sy.toFixed(1)}px) translate(-50%, -50%)` }}
            onMouseEnter={() => onMarkerEnter(payload)}
            onFocus={() => onMarkerFocus(payload)}
            onMouseLeave={() => onMarkerLeave(triggerId)}
            onBlur={() => onMarkerBlur(triggerId)}
            onClick={(event) => {
              event.stopPropagation()
              onMarkerClick(payload)
            }}
          >
            <span
              className={compactNpcs?.has(npc.id) ? "map-tile map-tile-compact" : "map-tile"}
              style={{ "--tone": npc.colour }}
            >
              {showHead && npc.head ? (
                <>
                  <img
                    className="map-head"
                    src={npc.head}
                    alt=""
                    width={24}
                    height={24}
                    onError={() => markNpcHeadFailed(npc.head!)}
                  />
                  {symIdx !== null ? (
                    <span className="map-badge">
                      <i className="map-sym" style={symbolStyle(symIdx, 1)} />
                    </span>
                  ) : null}
                </>
              ) : (
                <i className="map-sym" style={symbolStyle(symIdx ?? SYMBOL_INDEX.STAR, 2)} />
              )}
            </span>
          </button>
        )
      })}

      {players.map((player) => {
        if (clusteredPlayerIds.has(player.id)) return null
        const triggerId = `player:${player.id}`
        if (offsets.size > 0 && !offsets.has(triggerId)) return null
        const [sx, sy] = screenPos(player.x, player.z, triggerId)
        const payload: MarkerEventPayload = {
          kind: "player",
          id: player.id,
          triggerId,
          worldX: player.x,
          worldZ: player.z,
          screenX: sx,
          screenY: sy,
        }
        const compact = compactPlayers.has(player.id)
        const elevated = activeTooltipId === triggerId
        const pinClass = compact
          ? elevated
            ? "map-pin is-elevated"
            : "map-pin"
          : elevated
            ? "map-pin map-pin-pill is-elevated"
            : "map-pin map-pin-pill"
        const transform = compact
          ? `translate(${sx.toFixed(1)}px, ${sy.toFixed(1)}px) translate(-50%, -50%)`
          : `translate(${sx.toFixed(1)}px, ${sy.toFixed(1)}px) translate(-14px, -50%)`
        return (
          <button
            key={player.id}
            type="button"
            className={pinClass}
            data-id={triggerId}
            data-kind="player"
            data-compact={compact ? "true" : "false"}
            aria-label={player.name}
            aria-describedby={elevated ? "map-tooltip" : undefined}
            style={{ transform }}
            onMouseEnter={() => onMarkerEnter(payload)}
            onFocus={() => onMarkerFocus(payload)}
            onMouseLeave={() => onMarkerLeave(triggerId)}
            onBlur={() => onMarkerBlur(triggerId)}
            onClick={(event) => {
              event.stopPropagation()
              onMarkerClick(payload)
            }}
          >
            {compact ? (
              <span className="map-player-compact">
                <PlayerHead player={player} size={16} />
                {player.flag ? (
                  <span className="map-flag-badge">
                    <img className="map-flag" src={`/flags/${player.flag}.png`} alt="" width={15} height={9} />
                  </span>
                ) : null}
              </span>
            ) : (
              <span className="map-player">
                <PlayerHead player={player} size={24} />
                <span className="map-player-name">{player.name}</span>
                {player.flag ? (
                  <img className="map-flag" src={`/flags/${player.flag}.png`} alt="" width={15} height={9} />
                ) : null}
              </span>
            )}
          </button>
        )
      })}

      {clusters.map((cluster) => {
        const triggerId = cluster.id
        const [sx, sy] = screenPos(cluster.x, cluster.z, triggerId)
        const payload: MarkerEventPayload = {
          kind: "cluster",
          id: cluster.id,
          memberIds: cluster.players.map((p) => p.id),
          triggerId,
          worldX: cluster.x,
          worldZ: cluster.z,
          screenX: sx,
          screenY: sy,
        }
        const elevated = activeTooltipId === triggerId
        const previewPlayers = cluster.players.slice(0, 2)
        return (
          <button
            key={cluster.id}
            type="button"
            className={elevated ? "map-pin is-elevated" : "map-pin"}
            data-id={triggerId}
            data-kind="cluster"
            data-count={String(cluster.players.length)}
            aria-label={`${cluster.players.length} Spieler`}
            aria-describedby={elevated ? "map-tooltip" : undefined}
            style={{ transform: `translate(${sx.toFixed(1)}px, ${sy.toFixed(1)}px) translate(-50%, -50%)` }}
            onPointerDown={() => onMarkerPointerDown?.(payload)}
            onMouseEnter={() => onMarkerEnter(payload)}
            onFocus={() => onMarkerFocus(payload)}
            onMouseLeave={() => onMarkerLeave(triggerId)}
            onBlur={() => onMarkerBlur(triggerId)}
            onClick={(event) => {
              event.stopPropagation()
              onMarkerClick(payload)
            }}
          >
            <span className="map-cluster">
              <span className="map-cluster-heads">
                {previewPlayers.map((member) => (
                  <PlayerHead key={member.id} player={member} size={16} className="map-cluster-head" />
                ))}
              </span>
              <span className="map-cluster-count tnum">{cluster.players.length}</span>
            </span>
          </button>
        )
      })}

      {stations.map((station) => {
        const triggerId = `station:${station.id}`
        const [sx, sy] = screenPos(station.x, station.z, triggerId)
        const payload: MarkerEventPayload = {
          kind: "station",
          id: station.id,
          triggerId,
          worldX: station.x,
          worldZ: station.z,
          screenX: sx,
          screenY: sy,
        }
        const elevated = activeTooltipId === triggerId
        return (
          <button
            key={station.id}
            type="button"
            className={elevated ? "map-pin is-elevated" : "map-pin"}
            data-id={triggerId}
            data-kind="station"
            aria-label={station.name}
            aria-describedby={elevated ? "map-tooltip" : undefined}
            style={{ transform: `translate(${sx.toFixed(1)}px, ${sy.toFixed(1)}px) translate(-50%, -50%)` }}
            onMouseEnter={() => onMarkerEnter(payload)}
            onFocus={() => onMarkerFocus(payload)}
            onMouseLeave={() => onMarkerLeave(triggerId)}
            onBlur={() => onMarkerBlur(triggerId)}
            onClick={(event) => {
              event.stopPropagation()
              onMarkerClick(payload)
            }}
          >
            <span className="map-tile map-station">
              <i className="map-sym" style={symbolStyle(SYMBOL_INDEX.RAIL, 2)} />
            </span>
          </button>
        )
      })}

      {border && activeTagPos ? (
        <button
          type="button"
          className={activeTooltipId === "border-tag" ? "map-tag is-elevated" : "map-tag"}
          data-id="border-tag"
          aria-describedby={activeTooltipId === "border-tag" ? "map-tooltip" : undefined}
          style={{ left: `${activeTagPos[0].toFixed(1)}px`, top: `${activeTagPos[1].toFixed(1)}px` }}
          onMouseEnter={onBorderTagEnter}
          onFocus={() => onBorderTagFocus(activeTagPos)}
          onMouseLeave={onBorderTagLeave}
          onBlur={onBorderTagBlur}
          onClick={(event) => {
            event.stopPropagation()
            onBorderTagClick()
          }}
        >
          <span className="map-tag-pill">{border.name}</span>
        </button>
      ) : null}

      {nextBorder && nextTagPos ? (
        <span
          className="map-tag map-tag-next"
          data-id="next-border-tag"
          aria-hidden="true"
          style={{ left: `${nextTagPos[0].toFixed(1)}px`, top: `${nextTagPos[1].toFixed(1)}px` }}
        >
          <span className="map-tag-pill">{nextBorder.name}</span>
        </span>
      ) : null}
    </div>
  )
}
