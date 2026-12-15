import { ArrowSquareOutIcon, MinusIcon, PlusIcon, SquareIcon } from "@/components/ui/icons"
import { useEffect, useRef, type KeyboardEvent, type ReactNode, type RefObject } from "react"

import { Hint } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Toolbar, ToolbarButton } from "@/components/steward/toolbar"
import { Button } from "@/components/ui/button"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import type { WorldTerrain } from "@/lib/api"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

export type PlanPoint = { x: number; z: number }

export type PlanCircle = { id: string; label: string; centre: PlanPoint; diameter: number }

export type PlanSquare = { id: string; label: string; centre: PlanPoint; diameter: number; hint?: string }

export type PlanPolygon = {
  id: string
  label: string
  corners: PlanPoint[]
  disabled?: boolean
  /** Optional vertical bounds shown on 3D polygons during live preview. */
  heights?: { bottom: number; top: number }
  /** Marks a polygon with a blocking geometry error (e.g. self-intersection) in red. */
  invalid?: boolean
  /** Marks a polygon with a non-blocking warning (e.g. close to the overworld edge) in amber. */
  warning?: boolean
  /** Marks a polygon sourced from an active in-game draft. */
  live?: boolean
}

export type PlanMarker = { id: string; label: string; at: PlanPoint }

export type PlanExceptionMarker = {
  id: string
  label: string
  x: number
  y: number
  z: number
  kind: "DOOR" | "TRAPDOOR"
  selected?: boolean
}

/** The selected polygon and, where one is picked, its corner. */
export type PlanSelection = { polygon: string; corner?: number } | null

export type PlanViewState = { x: number; z: number; scale: number }

export type PlanSize = { width: number; height: number }

export const PADDING = 48
/** The width in pixels a shape needs on the plan before its name is drawn, so names of small shapes do not pile up. */
export const LABEL_ROOM = 64
const STEPS = [1, 2, 5]
export const MIN_SCALE = 0.005
export const MAX_SCALE = 64

/** The view that shows every shape with room around it. With no shape it shows the blocks around the origin. */
export function fitView(points: PlanPoint[], size: PlanSize): PlanViewState {
  if (points.length === 0) return { x: 0, z: 0, scale: 1 }
  const xs = points.map((point) => point.x)
  const zs = points.map((point) => point.z)
  const [minX, maxX, minZ, maxZ] = [Math.min(...xs), Math.max(...xs), Math.min(...zs), Math.max(...zs)]
  const scale = Math.min(
    Math.max(size.width - 2 * PADDING, 1) / Math.max(maxX - minX, 16),
    Math.max(size.height - 2 * PADDING, 1) / Math.max(maxZ - minZ, 16),
  )
  return { x: (minX + maxX) / 2, z: (minZ + maxZ) / 2, scale }
}

/** The distance between grid lines in blocks: the smallest of 1, 2 and 5 times a power of ten that keeps them apart. */
export function gridStep(scale: number, apart = 64): number {
  const wanted = apart / scale
  const power = 10 ** Math.floor(Math.log10(wanted))
  return (STEPS.find((step) => step * power >= wanted) ?? 10) * power
}

export function widthOf(points: { x: number }[]): number {
  const xs = points.map((point) => point.x)
  return xs.length === 0 ? 0 : Math.max(...xs) - Math.min(...xs)
}

/** Unsigned planar area of a polygon in square blocks, used to paint larger shapes underneath smaller ones. */
export function polygonArea(corners: readonly PlanPoint[]): number {
  if (corners.length < 3) return 0
  let sum = 0
  for (let i = 0; i < corners.length; i++) {
    const a = corners[i]
    const b = corners[(i + 1) % corners.length]
    sum += a.x * b.z - b.x * a.z
  }
  return Math.abs(sum) / 2
}

/** Every point a set of shapes reaches, for fitting the view. */
export function extentOf(
  circles: PlanCircle[],
  polygons: PlanPolygon[],
  markers: PlanMarker[],
  squares: PlanSquare[] = [],
): PlanPoint[] {
  return [
    ...circles.flatMap(({ centre, diameter }) => [
      { x: centre.x - diameter / 2, z: centre.z - diameter / 2 },
      { x: centre.x + diameter / 2, z: centre.z + diameter / 2 },
    ]),
    ...squares.flatMap(({ centre, diameter }) => [
      { x: centre.x - diameter / 2, z: centre.z - diameter / 2 },
      { x: centre.x + diameter / 2, z: centre.z + diameter / 2 },
    ]),
    ...polygons.flatMap((polygon) => polygon.corners),
    ...markers.map((marker) => marker.at),
  ]
}

function formatTerrainDate(iso: string): string {
  try {
    return new Intl.DateTimeFormat("en-GB", {
      day: "numeric",
      month: "short",
      hour: "2-digit",
      minute: "2-digit",
      hour12: false,
      timeZone: "Europe/Berlin",
    }).format(new Date(iso))
  } catch {
    return iso
  }
}

/** Returns whether `terrain` has a newer failed attempt after its active `renderedAt`. */
export function hasNewerFailedTerrainAttempt(terrain: WorldTerrain | null | undefined): boolean {
  if (!terrain?.lastAttempt || terrain.lastAttempt.ok || !terrain.lastAttempt.endedAt) return false
  if (!terrain.renderedAt) return true
  return Date.parse(terrain.lastAttempt.endedAt) > Date.parse(terrain.renderedAt)
}

/** Displays terrain freshness, pending state, stale failure warning, or retryable error. */
export function TerrainStatusBar({
  terrain,
  loading = false,
  error = false,
  onRetry,
}: {
  terrain: WorldTerrain | null | undefined
  loading?: boolean
  error?: boolean
  onRetry?: () => void
}): ReactNode {
  if (error) {
    return (
      <div className="flex items-center gap-2 text-caption text-warning">
        <TERM_ICON.warning aria-hidden className="size-3 shrink-0" />
        <span>{t("steward.settings-kit.plan-terrain-unavailable")}</span>
        {onRetry ? (
          <Button type="button" variant="ghost" className="h-6 px-2 text-caption" onClick={onRetry}>
            {t("steward.settings-kit.plan-terrain-retry")}
          </Button>
        ) : null}
      </div>
    )
  }
  if (loading && !terrain) return null
  if (!terrain || terrain.state === "unsupported" || terrain.state === "ready") return null
  if (terrain.state === "pending") {
    return <span className="text-caption text-muted-foreground">{t("steward.settings-kit.plan-terrain-pending")}</span>
  }
  const timestamp = terrain.sourceAt ?? terrain.renderedAt
  const dateText = timestamp ? formatTerrainDate(timestamp) : ""
  if (hasNewerFailedTerrainAttempt(terrain)) {
    return (
      <div className="flex flex-wrap items-center gap-2 text-caption text-warning">
        <TERM_ICON.warning aria-hidden className="size-3 shrink-0" />
        <span>{t("steward.settings-kit.plan-terrain-from", { date: dateText })}</span>
        <span>{t("steward.settings-kit.plan-terrain-failed")}</span>
      </div>
    )
  }
  return (
    <span className="text-caption text-muted-foreground">
      {t("steward.settings-kit.plan-terrain-from", { date: dateText })}
    </span>
  )
}

export type PlacedBox = { left: number; right: number; top: number; bottom: number }

export const PLAN_SAFE_LEFT = 48
export const PLAN_SAFE_TOP = 22
export const PLAN_SAFE_MARGIN = 8

/** Screen-space boxes occupied by axis strips, coordinate readout, zoom toolbar and optional border badge. */
export function chromeObstacles(size: PlanSize, hasSquares = false): PlacedBox[] {
  if (!Number.isFinite(size.width) || !Number.isFinite(size.height)) return []
  const boxes: PlacedBox[] = [
    { left: 0, right: size.width, top: 0, bottom: PLAN_SAFE_TOP },
    { left: 0, right: PLAN_SAFE_LEFT, top: 0, bottom: size.height },
    { left: 0, right: Math.min(size.width, 152), top: Math.max(0, size.height - 34), bottom: size.height },
    { left: Math.max(0, size.width - 172), right: size.width, top: Math.max(0, size.height - 48), bottom: size.height },
  ]
  if (hasSquares) {
    boxes.push({ left: Math.max(0, size.width - 236), right: size.width, top: 0, bottom: 48 })
  }
  return boxes
}

export function boxesOverlap(a: PlacedBox, b: PlacedBox): boolean {
  return a.left < b.right + 4 && a.right + 4 > b.left && a.top < b.bottom + 2 && a.bottom + 2 > b.top
}

export function withinSafeBounds(box: PlacedBox, size: PlanSize): boolean {
  if (!Number.isFinite(size.width) || !Number.isFinite(size.height)) {
    return box.top >= PLAN_SAFE_TOP && box.bottom <= size.height - PLAN_SAFE_MARGIN
  }
  return (
    box.left >= PLAN_SAFE_LEFT &&
    box.right <= size.width - PLAN_SAFE_MARGIN &&
    box.top >= PLAN_SAFE_TOP &&
    box.bottom <= size.height - PLAN_SAFE_MARGIN
  )
}

/** Renders active markers with collision-free label placement, optional live player marker and selectable exception markers. */
export function PlanOverlayMarkers({
  markers,
  playerMarker = null,
  exceptionStacks,
  polygonBoxes,
  size,
  toScreen,
  onSelectException,
  onOpenStack,
}: {
  markers: PlanMarker[]
  playerMarker?: PlanMarker | null
  exceptionStacks: { key: string; x: number; z: number; items: PlanExceptionMarker[] }[]
  polygonBoxes: PlacedBox[]
  size: PlanSize
  toScreen: (point: PlanPoint) => { x: number; y: number }
  onSelectException?: (id: string) => void
  onOpenStack: (key: string) => void
}) {
  const placed: PlacedBox[] = [...chromeObstacles(size), ...polygonBoxes]
  const labelHeight = 16
  const markerPoints = markers.map((marker) => ({ marker, at: toScreen(marker.at) }))
  const playerScreen = playerMarker ? toScreen(playerMarker.at) : null
  for (const { at } of markerPoints) {
    placed.push({ left: at.x - 5, right: at.x + 5, top: at.y - 5, bottom: at.y + 5 })
  }
  if (playerScreen) {
    placed.push({
      left: playerScreen.x - 9,
      right: playerScreen.x + 9,
      top: playerScreen.y - 9,
      bottom: playerScreen.y + 9,
    })
  }
  const overlaps = (candidate: PlacedBox) => placed.some((box) => boxesOverlap(candidate, box))
  const inBounds = (candidate: PlacedBox) => withinSafeBounds(candidate, size)
  const boxFor = (lx: number, ly: number, anchor: "start" | "end" | "middle", estWidth: number) => {
    const left = anchor === "start" ? lx : anchor === "end" ? lx - estWidth : lx - estWidth / 2
    return { left, right: left + estWidth, top: ly - labelHeight, bottom: ly }
  }

  const placeLabel = (at: { x: number; y: number }, text: string, gap = 8) => {
    const estWidth = Math.max(text.length * 7.6 + 8, 48)
    const clampMidX = Math.min(
      Math.max(at.x, PLAN_SAFE_LEFT + estWidth / 2),
      size.width - estWidth / 2 - PLAN_SAFE_MARGIN,
    )
    const clampY = (y: number) => Math.min(Math.max(y, labelHeight + PLAN_SAFE_TOP), size.height - PLAN_SAFE_MARGIN)
    const candidates: { lx: number; ly: number; anchor: "start" | "end" | "middle" }[] = [
      { lx: at.x + gap, ly: clampY(at.y + 4), anchor: "start" },
      { lx: at.x - gap, ly: clampY(at.y + 4), anchor: "end" },
      { lx: clampMidX, ly: clampY(at.y - 10), anchor: "middle" },
      { lx: clampMidX, ly: clampY(at.y + 18), anchor: "middle" },
    ]
    for (let k = 1; k <= 8; k++) {
      const offset = k * (labelHeight + 3)
      candidates.push({ lx: clampMidX, ly: clampY(at.y - 10 - offset), anchor: "middle" })
      candidates.push({ lx: clampMidX, ly: clampY(at.y + 18 + offset), anchor: "middle" })
      candidates.push({ lx: at.x + gap, ly: clampY(at.y + 4 + offset), anchor: "start" })
      candidates.push({ lx: at.x - gap, ly: clampY(at.y + 4 - offset), anchor: "end" })
    }
    const chosen =
      candidates.find((cand) => {
        const b = boxFor(cand.lx, cand.ly, cand.anchor, estWidth)
        return inBounds(b) && !overlaps(b)
      }) ??
      candidates.find((cand) => !overlaps(boxFor(cand.lx, cand.ly, cand.anchor, estWidth))) ??
      candidates[0]
    placed.push(boxFor(chosen.lx, chosen.ly, chosen.anchor, estWidth))
    return chosen
  }

  const placedMarkers = markerPoints.map(({ marker, at }) => ({
    marker,
    at,
    placement: placeLabel(at, marker.label, 8),
  }))
  const playerPlacement = playerMarker && playerScreen ? placeLabel(playerScreen, playerMarker.label, 12) : null

  return (
    <>
      {placedMarkers.map(({ marker, at, placement }) => (
        <g key={marker.id} aria-label={marker.label} className="pointer-events-none">
          <rect x={at.x - 4} y={at.y - 4} width={8} height={8} className="fill-foreground" />
          <text
            x={placement.lx}
            y={placement.ly}
            textAnchor={placement.anchor}
            strokeWidth={3}
            style={{ paintOrder: "stroke" }}
            className="fill-foreground stroke-card text-caption"
          >
            {marker.label}
          </text>
        </g>
      ))}

      {playerMarker && playerScreen && playerPlacement ? (
        <g data-player-marker="true" aria-label={playerMarker.label} className="pointer-events-none">
          <circle
            cx={playerScreen.x}
            cy={playerScreen.y}
            r={9}
            className="fill-primary/20 stroke-primary"
            strokeWidth={1.5}
          />
          <circle
            cx={playerScreen.x}
            cy={playerScreen.y}
            r={4}
            className="fill-primary stroke-foreground"
            strokeWidth={1.5}
          />
          <text
            x={playerPlacement.lx}
            y={playerPlacement.ly}
            textAnchor={playerPlacement.anchor}
            strokeWidth={3}
            style={{ paintOrder: "stroke" }}
            className="fill-primary-text stroke-card text-caption font-medium"
          >
            {playerMarker.label}
          </text>
        </g>
      ) : null}

      {exceptionStacks.map((stack) => {
        const at = toScreen({ x: stack.x, z: stack.z })
        const single = stack.items.length === 1 ? stack.items[0] : null
        const anySelected = stack.items.some((item) => item.selected)
        if (single !== null) {
          return (
            <g
              key={stack.key}
              role="button"
              tabIndex={0}
              data-exception-marker={single.id}
              aria-label={t("steward.settings-kit.plan-exception-at", { label: single.label, y: single.y })}
              className="group cursor-pointer outline-none"
              onPointerDown={(event) => {
                event.stopPropagation()
              }}
              onClick={(event) => {
                event.stopPropagation()
                onSelectException?.(single.id)
              }}
              onKeyDown={(event) => {
                if (event.key === "Enter" || event.key === " ") {
                  event.preventDefault()
                  onSelectException?.(single.id)
                }
              }}
            >
              <circle cx={at.x} cy={at.y} r={12} className="fill-transparent" />
              <circle
                cx={at.x}
                cy={at.y}
                r={8}
                className="fill-none stroke-transparent group-focus-visible:stroke-ring"
                strokeWidth={2}
              />
              <rect
                x={at.x - 4}
                y={at.y - 4}
                width={8}
                height={8}
                className={anySelected ? "fill-primary stroke-foreground" : "fill-control stroke-foreground"}
                strokeWidth={1.5}
              />
            </g>
          )
        }
        return (
          <g
            key={stack.key}
            role="button"
            tabIndex={0}
            data-exception-stack={stack.key}
            aria-label={t("steward.settings-kit.plan-exception-stack", {
              count: stack.items.length,
              x: stack.x,
              z: stack.z,
            })}
            className="group cursor-pointer outline-none"
            onPointerDown={(event) => {
              event.stopPropagation()
            }}
            onClick={(event) => {
              event.stopPropagation()
              onOpenStack(stack.key)
            }}
            onKeyDown={(event) => {
              if (event.key === "Enter" || event.key === " ") {
                event.preventDefault()
                onOpenStack(stack.key)
              }
            }}
          >
            <circle cx={at.x} cy={at.y} r={14} className="fill-transparent" />
            <circle
              cx={at.x}
              cy={at.y}
              r={12}
              className="fill-none stroke-transparent group-focus-visible:stroke-ring"
              strokeWidth={2}
            />
            <circle
              cx={at.x}
              cy={at.y}
              r={9}
              className={anySelected ? "fill-primary stroke-foreground" : "fill-control stroke-foreground"}
              strokeWidth={1.5}
            />
            <text
              x={at.x}
              y={at.y + 4}
              textAnchor="middle"
              className="pointer-events-none fill-foreground text-badge font-medium tnum"
            >
              {stack.items.length}
            </text>
          </g>
        )
      })}
    </>
  )
}

/** Renders the selected polygon's draggable and keyboard-navigable corner handles. */
export function PolygonHandles({
  polygon,
  points,
  selection,
  disabled,
  isExpanded,
  dirtyCorners,
  onSelect,
  onCornerKey,
  onCornerPointerDown,
}: {
  polygon: PlanPolygon
  points: { x: number; y: number }[]
  selection: PlanSelection
  disabled: boolean
  isExpanded: boolean
  dirtyCorners: ReadonlySet<number> | undefined
  onSelect: (selection: PlanSelection) => void
  onCornerKey: (event: KeyboardEvent<SVGGElement>, polygon: PlanPolygon, index: number) => void
  onCornerPointerDown: (event: React.PointerEvent<SVGGElement>, polygon: PlanPolygon, index: number) => void
}) {
  const locked = disabled || polygon.disabled === true
  const activeCornerIndex = selection?.corner ?? 0
  const xs = points.map((point) => point.x)
  const ys = points.map((point) => point.y)
  const cx = points.length > 0 ? xs.reduce((sum, v) => sum + v, 0) / points.length : 0
  const cy = points.length > 0 ? ys.reduce((sum, v) => sum + v, 0) / points.length : 0
  return (
    <g data-corners-for={polygon.id}>
      {points.map((point, index) => {
        const corner = polygon.corners[index]
        const held = selection?.corner === index
        const dirty = dirtyCorners?.has(index) === true
        const dx = point.x - cx
        const dy = point.y - cy
        const dist = Math.hypot(dx, dy)
        const labelX = dist > 1 ? point.x + (dx / dist) * 14 : point.x + 8
        const labelY = dist > 1 ? point.y + (dy / dist) * 14 : point.y - 7
        return (
          <g
            key={index}
            role="button"
            tabIndex={locked ? -1 : index === activeCornerIndex ? 0 : -1}
            data-corner={index}
            data-dirty-corner={dirty ? "true" : undefined}
            aria-label={t("steward.settings-kit.plan-corner", {
              index: index + 1,
              area: polygon.label,
              x: corner?.x ?? 0,
              z: corner?.z ?? 0,
            })}
            aria-pressed={held}
            className={cn(
              "cursor-move outline-none focus-visible:[&>circle:last-of-type]:stroke-ring focus-visible:[&>circle:last-of-type]:stroke-2",
              isExpanded && "touch-none",
            )}
            onFocus={() => onSelect({ polygon: polygon.id, corner: index })}
            onKeyDown={(event) => onCornerKey(event, polygon, index)}
            onPointerDown={(event) => onCornerPointerDown(event, polygon, index)}
          >
            <circle cx={point.x} cy={point.y} r={14} className="fill-transparent" />
            {dirty ? (
              <circle cx={point.x} cy={point.y} r={8.5} className="fill-none stroke-primary" strokeWidth={1.5} />
            ) : null}
            <circle
              cx={point.x}
              cy={point.y}
              r={held ? 6 : 5}
              className={held ? "fill-primary stroke-foreground" : "fill-background stroke-primary"}
              strokeWidth={2}
            />
            <text
              x={labelX}
              y={labelY}
              textAnchor="middle"
              dominantBaseline="central"
              aria-hidden="true"
              data-corner-label={index + 1}
              strokeWidth={3}
              style={{ paintOrder: "stroke" }}
              className={cn(
                "pointer-events-none stroke-card text-badge font-medium tnum",
                held ? "fill-primary-text" : "fill-muted-foreground",
              )}
            >
              {index + 1}
            </text>
          </g>
        )
      })}
    </g>
  )
}

/** Renders the map's stacked exception Y chooser, Start border badge, terrain retry chip, coordinate readout, and toolbar. */
export function PlanChrome({
  openStack,
  toScreen,
  onCloseStack,
  onReturnFocusToCanvas,
  onSelectException,
  squares,
  backdropError,
  onRetryBackdrop,
  readout,
  onZoom,
  onFit,
  onRequestExpand,
  expandButtonRef,
}: {
  openStack: { key: string; x: number; z: number; items: PlanExceptionMarker[] } | undefined
  toScreen: (point: PlanPoint) => { x: number; y: number }
  onCloseStack: () => void
  onReturnFocusToCanvas: () => void
  onSelectException?: (id: string) => void
  squares: PlanSquare[]
  backdropError: boolean
  onRetryBackdrop: () => void
  readout: PlanPoint
  onZoom: (factor: number) => void
  onFit: () => void
  onRequestExpand?: () => void
  expandButtonRef?: RefObject<HTMLButtonElement | null>
}) {
  const stackAt = openStack ? toScreen({ x: openStack.x, z: openStack.z }) : null
  const menuRef = useRef<HTMLDivElement>(null)
  const stackKey = openStack?.key ?? null

  useEffect(() => {
    if (stackKey === null) return
    const first = menuRef.current?.querySelector<HTMLButtonElement>('[role="menuitem"]')
    first?.focus()
  }, [stackKey])

  const onStackMenuKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    const items = [...(menuRef.current?.querySelectorAll<HTMLButtonElement>('[role="menuitem"]') ?? [])]
    if (items.length === 0) return
    const currentIndex = items.findIndex((item) => item === document.activeElement)
    if (event.key === "ArrowDown") {
      event.preventDefault()
      items[(currentIndex + 1 + items.length) % items.length]?.focus()
    } else if (event.key === "ArrowUp") {
      event.preventDefault()
      items[(currentIndex - 1 + items.length) % items.length]?.focus()
    } else if (event.key === "Home") {
      event.preventDefault()
      items[0]?.focus()
    } else if (event.key === "End") {
      event.preventDefault()
      items[items.length - 1]?.focus()
    } else if (event.key === "Escape") {
      event.preventDefault()
      event.stopPropagation()
      onCloseStack()
      onReturnFocusToCanvas()
    }
  }

  return (
    <>
      {openStack && stackAt ? (
        <Popover open onOpenChange={(next) => (!next ? onCloseStack() : undefined)}>
          <PopoverTrigger asChild>
            <button
              type="button"
              aria-hidden
              tabIndex={-1}
              style={{ left: stackAt.x, top: stackAt.y }}
              className="pointer-events-none absolute size-1 opacity-0"
            />
          </PopoverTrigger>
          <PopoverContent
            align="start"
            className="w-56 p-1"
            onOpenAutoFocus={(event) => {
              event.preventDefault()
              menuRef.current?.querySelector<HTMLButtonElement>('[role="menuitem"]')?.focus()
            }}
            onCloseAutoFocus={(event) => {
              event.preventDefault()
              onReturnFocusToCanvas()
            }}
          >
            <div ref={menuRef} role="menu" className="flex flex-col" onKeyDown={onStackMenuKeyDown}>
              {openStack.items.map((item) => (
                <button
                  key={item.id}
                  type="button"
                  role="menuitem"
                  className={cn(
                    "flex min-h-row items-center justify-between gap-2 rounded-sm px-2 text-left text-body text-foreground outline-none hover:bg-control focus-visible:bg-control focus-visible:ring-2 focus-visible:ring-ring",
                    item.selected && "bg-control font-medium",
                  )}
                  onClick={() => {
                    onSelectException?.(item.id)
                    onCloseStack()
                  }}
                >
                  <span className="truncate">{item.label}</span>
                  <span className="shrink-0 text-caption text-muted-foreground tnum">Y {item.y}</span>
                </button>
              ))}
            </div>
          </PopoverContent>
        </Popover>
      ) : null}

      {squares[0]?.hint ? (
        <div className="pointer-events-auto absolute top-7 right-2">
          <Hint tip={squares[0].hint}>
            <span className="inline-flex items-center rounded-md border border-border bg-control px-2 py-0.5 text-caption text-muted-foreground">
              {squares[0].label}
            </span>
          </Hint>
        </div>
      ) : null}

      {backdropError ? (
        <div className="pointer-events-auto absolute top-7 left-2 flex items-center gap-2 rounded-md border border-border bg-popover px-2.5 py-1 text-caption text-warning shadow-sm">
          <TERM_ICON.warning aria-hidden className="size-3 shrink-0" />
          <span>{t("steward.settings-kit.plan-terrain-unavailable")}</span>
          <Button type="button" variant="ghost" className="h-6 px-2 text-caption" onClick={onRetryBackdrop}>
            {t("steward.settings-kit.plan-terrain-retry")}
          </Button>
        </div>
      ) : null}

      <div
        aria-live="off"
        data-slot="map-coordinates"
        className="pointer-events-none absolute bottom-2 left-2 flex items-center gap-2 rounded-md border border-border bg-control px-2 py-0.5 text-caption text-muted-foreground tnum"
      >
        <span>X {readout.x}</span>
        <span>Z {readout.z}</span>
      </div>

      <Toolbar
        data-canvas-toolbar=""
        aria-label={t("steward.settings-kit.plan-view")}
        className="absolute right-2 bottom-2 rounded-lg border border-border bg-popover p-1 shadow-sm"
      >
        <ToolbarButton
          label={t("steward.settings-kit.plan-zoom-out")}
          size="icon-xs"
          variant="ghost"
          className="tap-target"
          onClick={() => onZoom(1 / 1.5)}
        >
          <MinusIcon aria-hidden />
        </ToolbarButton>
        <ToolbarButton
          label={t("steward.settings-kit.plan-zoom-in")}
          size="icon-xs"
          variant="ghost"
          className="tap-target"
          onClick={() => onZoom(1.5)}
        >
          <PlusIcon aria-hidden />
        </ToolbarButton>
        <ToolbarButton
          label={t("steward.settings-kit.plan-fit")}
          size="icon-xs"
          variant="ghost"
          className="tap-target"
          onClick={onFit}
        >
          <SquareIcon aria-hidden />
        </ToolbarButton>
        {onRequestExpand ? (
          <ToolbarButton
            ref={expandButtonRef}
            label={t("steward.settings-kit.plan-expand")}
            size="icon-xs"
            variant="ghost"
            className="tap-target"
            onClick={onRequestExpand}
          >
            <ArrowSquareOutIcon aria-hidden />
          </ToolbarButton>
        ) : null}
      </Toolbar>
    </>
  )
}
