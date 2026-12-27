import type { RefObject } from "react"
import { useLayoutEffect, useRef, useState } from "react"
import type { Rect } from "@/lib/place-tooltip"
import { placeTooltip } from "@/lib/place-tooltip"
import type { BorderInfo, GameIcons, Point2, ProgressInfo, TooltipTarget, Viewport } from "@/lib/types"
import { SYMBOL_INDEX, symbolStyle } from "@/lib/types"
import { BorderProgress } from "./border-progress"
import { PlayerHead } from "./player-head"

export interface MapTooltipProps {
  target: TooltipTarget | null
  viewport: Viewport
  spawn: Point2
  border: BorderInfo | null
  nextBorder: BorderInfo | null
  progress: ProgressInfo | null
  icons?: GameIcons | null
  pinsRef: RefObject<HTMLDivElement | null>
  onPlacedRect: (rect: Rect | null) => void
}

function CoordsLine({ x, z }: { x: number; z: number }) {
  return (
    <p className="map-tooltip-meta tnum">
      <span>X {Math.floor(x)}</span>
      <span>Z {Math.floor(z)}</span>
    </p>
  )
}

/** Single shared map tooltip placed on the side covering the fewest markers and controls. */
export function MapTooltip({
  target,
  viewport,
  spawn,
  border,
  nextBorder,
  progress,
  icons = null,
  pinsRef,
  onPlacedRect,
}: MapTooltipProps) {
  const tipRef = useRef<HTMLDivElement | null>(null)
  const lastRectRef = useRef<Rect | null>(null)
  const [pos, setPos] = useState<{ left: number; top: number }>({ left: 0, top: 0 })

  useLayoutEffect(() => {
    const el = tipRef.current
    if (!target || !el) {
      if (lastRectRef.current !== null) {
        lastRectRef.current = null
        onPlacedRect(null)
      }
      return
    }
    const width = el.offsetWidth
    const height = el.offsetHeight
    const obstacles: Rect[] = []
    let anchorRect: Rect | undefined
    if (pinsRef.current) {
      const nodes = pinsRef.current.querySelectorAll<HTMLElement>(".map-pin, .map-tag:not(.map-tag-next)")
      for (const node of nodes) {
        const targetNode = node.firstElementChild ?? node
        const rect = targetNode.getBoundingClientRect()
        if (rect.width <= 0 || rect.height <= 0) continue
        const box: Rect = { left: rect.left, top: rect.top, right: rect.right, bottom: rect.bottom }
        if (node.dataset.id === target.triggerId) {
          anchorRect = box
          continue
        }
        obstacles.push(box)
      }
      const stage = pinsRef.current.parentElement
      if (stage) {
        for (const chrome of stage.querySelectorAll<HTMLElement>(".map-search-bar, .map-zoom")) {
          const rect = chrome.getBoundingClientRect()
          if (rect.width > 0 && rect.height > 0) {
            obstacles.push({ left: rect.left, top: rect.top, right: rect.right, bottom: rect.bottom })
          }
        }
      }
    }
    const placed = placeTooltip({
      anchorX: target.anchorX,
      anchorY: target.anchorY,
      anchorRect,
      gap: anchorRect ? 8 : target.kind === "border" ? target.gap : 20,
      width,
      height,
      viewportWidth: viewport.width,
      viewportHeight: viewport.height,
      sides: target.kind === "border" ? target.sides : undefined,
      obstacles,
      margin: 12,
    })
    setPos((prev) =>
      prev.left === placed.left && prev.top === placed.top ? prev : { left: placed.left, top: placed.top },
    )
    const nextRect: Rect = {
      left: placed.left,
      top: placed.top,
      right: placed.left + width,
      bottom: placed.top + height,
    }
    const prevRect = lastRectRef.current
    if (
      !prevRect ||
      prevRect.left !== nextRect.left ||
      prevRect.top !== nextRect.top ||
      prevRect.right !== nextRect.right ||
      prevRect.bottom !== nextRect.bottom
    ) {
      lastRectRef.current = nextRect
      onPlacedRect(nextRect)
    }
  }, [target, viewport.width, viewport.height, pinsRef, onPlacedRect])

  const isBorder = target?.kind === "border"
  const className = `map-tooltip${isBorder ? " map-progress" : ""}${target ? " show" : ""}`

  return (
    <div
      ref={tipRef}
      id="map-tooltip"
      role="tooltip"
      aria-hidden={target === null}
      className={className}
      style={{ transform: `translate(${pos.left}px, ${pos.top}px)` }}
    >
      {target?.kind === "spawn" ? (
        <>
          <h2 className="map-tooltip-title">Spawn</h2>
          <CoordsLine x={spawn.x} z={spawn.z} />
        </>
      ) : null}

      {target?.kind === "npc" ? (
        <>
          <h2 className="map-tooltip-title">
            <span className="map-plate" style={{ "--tone": target.npc.colour }}>
              {target.npc.symbol && target.npc.symbol in SYMBOL_INDEX ? (
                <i className="map-sym" style={symbolStyle(SYMBOL_INDEX[target.npc.symbol], 1)} />
              ) : null}
              {target.npc.name}
            </span>
          </h2>
          <CoordsLine x={target.npc.x} z={target.npc.z} />
        </>
      ) : null}

      {target?.kind === "station" ? (
        <>
          <h2 className="map-tooltip-title">{target.station.name}</h2>
          <CoordsLine x={target.station.x} z={target.station.z} />
        </>
      ) : null}

      {target?.kind === "player" ? (
        <>
          <h2 className="map-tooltip-title">
            <span>{target.player.name}</span>
            {target.player.flag ? (
              <img className="map-flag" src={`/flags/${target.player.flag}.png`} alt="" width={15} height={9} />
            ) : null}
          </h2>
          {target.player.country ? <p className="map-tooltip-meta">{target.player.country}</p> : null}
          <CoordsLine x={target.player.x} z={target.player.z} />
        </>
      ) : null}

      {target?.kind === "cluster"
        ? (() => {
            const allPlayers = target.cluster.players
            const highlightedId = target.highlightPlayerId
            const orderedPlayers =
              highlightedId && allPlayers.some((p) => p.id === highlightedId)
                ? [
                    ...allPlayers.filter((p) => p.id === highlightedId),
                    ...allPlayers.filter((p) => p.id !== highlightedId),
                  ]
                : allPlayers
            const visibleCount = orderedPlayers.length <= 9 ? orderedPlayers.length : 8
            const remainingCount = orderedPlayers.length - visibleCount
            return (
              <div className="map-tooltip-cluster">
                <ul className="map-tooltip-cluster-list">
                  {orderedPlayers.slice(0, visibleCount).map((member) => {
                    const highlighted = member.id === highlightedId
                    return (
                      <li
                        key={member.id}
                        className={highlighted ? "map-tooltip-cluster-row is-highlighted" : "map-tooltip-cluster-row"}
                        data-highlighted={highlighted ? "true" : undefined}
                      >
                        <PlayerHead player={member} size={16} />
                        <span className="map-tooltip-cluster-name">{member.name}</span>
                        {member.flag ? (
                          <img
                            className="map-flag ml-auto"
                            src={`/flags/${member.flag}.png`}
                            alt=""
                            width={15}
                            height={9}
                          />
                        ) : null}
                      </li>
                    )
                  })}
                </ul>
                {remainingCount > 0 ? <p className="map-tooltip-meta">und {remainingCount} weitere</p> : null}
              </div>
            )
          })()
        : null}

      {target?.kind === "border" && border ? (
        <BorderProgress border={border} nextBorder={nextBorder} progress={progress} icons={icons} />
      ) : null}
    </div>
  )
}
