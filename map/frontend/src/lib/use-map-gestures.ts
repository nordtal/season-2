import type { PointerEvent as ReactPointerEvent, RefObject } from "react"
import { useEffect, useRef, useState } from "react"
import type { WheelAccumulator } from "./resolve-tooltip"
import { consumeWheelStep } from "./resolve-tooltip"
import type { TerrainBounds, Viewport } from "./types"
import { clampViewport, nearestScaleStep, stepScale, zoomAtPoint } from "./viewport"

const DRAG_THRESHOLD_PX = 6

export interface UseMapGesturesOptions {
  stageRef: RefObject<HTMLDivElement | null>
  searchInputRef: RefObject<HTMLInputElement | null>
  viewportRef: RefObject<Viewport>
  animTargetRef: RefObject<Viewport | null>
  suppressClickRef: RefObject<boolean>
  bounds: TerrainBounds
  dpr: number
  cancelAnimation: (options?: { settle?: boolean }) => void
  animateTo: (target: Viewport, onDone?: () => void) => void
  onPinchStart: () => void
  onPinchEnd: (target: Viewport) => void
  setViewport: (next: Viewport) => void
  closeTooltip: () => void
  restoreHoverAtPoint: (clientX: number, clientY: number) => void
}

export interface MapGesturesResult {
  dragging: boolean
  pointerScreen: { x: number; y: number } | null
  clearPointerScreen: () => void
  handlePointerDown: (event: ReactPointerEvent<HTMLDivElement>) => void
  handlePointerMove: (event: ReactPointerEvent<HTMLDivElement>) => void
  handlePointerEnd: (event: ReactPointerEvent<HTMLDivElement>) => void
}

/** Handles wheel zoom, keyboard pan/zoom shortcuts, pointer drag and two-finger pinch on the map stage. */
export function useMapGestures({
  stageRef,
  searchInputRef,
  viewportRef,
  animTargetRef,
  suppressClickRef,
  bounds,
  dpr,
  cancelAnimation,
  animateTo,
  onPinchStart,
  onPinchEnd,
  setViewport,
  closeTooltip,
  restoreHoverAtPoint,
}: UseMapGesturesOptions): MapGesturesResult {
  const [dragging, setDragging] = useState(false)
  const [pointerScreen, setPointerScreen] = useState<{ x: number; y: number } | null>(null)
  const wheelHoverRafRef = useRef<number | null>(null)
  const wheelStateRef = useRef<WheelAccumulator>({ accum: 0, lastTime: 0 })
  const pointersRef = useRef<Map<number, { x: number; y: number }>>(new Map())
  const dragStartRef = useRef<{
    x: number
    y: number
    vx: number
    vz: number
    moved: boolean
    startedOnMarker: boolean
  } | null>(null)
  const pinchRef = useRef<{ dist: number; scale: number; midX: number; midY: number } | null>(null)

  useEffect(() => {
    return () => {
      if (wheelHoverRafRef.current !== null) {
        window.cancelAnimationFrame(wheelHoverRafRef.current)
        wheelHoverRafRef.current = null
      }
    }
  }, [])

  useEffect(() => {
    const stage = stageRef.current
    if (!stage) return undefined
    const onWheel = (event: WheelEvent) => {
      const targetEl = event.target instanceof Element ? event.target : null
      if (targetEl?.closest(".map-search-bar")) return
      event.preventDefault()
      const direction = consumeWheelStep(wheelStateRef.current, event.deltaY, event.deltaMode, performance.now())
      if (direction === 0) return

      cancelAnimation({ settle: true })
      closeTooltip()
      const current = viewportRef.current
      const nextScale = stepScale(current.scale, direction, dpr)
      setViewport(zoomAtPoint(current, nextScale, event.clientX, event.clientY, bounds, dpr))

      const clientX = event.clientX
      const clientY = event.clientY
      if (wheelHoverRafRef.current !== null) {
        window.cancelAnimationFrame(wheelHoverRafRef.current)
      }
      wheelHoverRafRef.current = window.requestAnimationFrame(() => {
        wheelHoverRafRef.current = null
        restoreHoverAtPoint(clientX, clientY)
      })
    }
    stage.addEventListener("wheel", onWheel, { passive: false })
    return () => stage.removeEventListener("wheel", onWheel)
  }, [stageRef, viewportRef, bounds, dpr, cancelAnimation, closeTooltip, setViewport, restoreHoverAtPoint])

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.ctrlKey || event.metaKey || event.altKey) return
      const targetEl = event.target instanceof Element ? event.target : null
      const inInput = targetEl !== null && (targetEl.tagName === "INPUT" || targetEl.tagName === "TEXTAREA")
      if (event.key === "/" && !inInput) {
        event.preventDefault()
        searchInputRef.current?.focus()
        return
      }
      if (event.key === "Escape") {
        closeTooltip()
        return
      }
      if (inInput) return
      if (
        event.key === "ArrowLeft" ||
        event.key === "ArrowRight" ||
        event.key === "ArrowUp" ||
        event.key === "ArrowDown"
      ) {
        event.preventDefault()
        cancelAnimation({ settle: true })
        const current = viewportRef.current
        const deltaBlocks = 64 / current.scale
        const dx = event.key === "ArrowLeft" ? -deltaBlocks : event.key === "ArrowRight" ? deltaBlocks : 0
        const dz = event.key === "ArrowUp" ? -deltaBlocks : event.key === "ArrowDown" ? deltaBlocks : 0
        setViewport(clampViewport({ ...current, x: current.x + dx, z: current.z + dz }, bounds, dpr))
        return
      }
      if (event.key === "+" || event.key === "=") {
        event.preventDefault()
        closeTooltip()
        const base = animTargetRef.current ?? viewportRef.current
        const nextScale = stepScale(base.scale, 1, dpr)
        animateTo(zoomAtPoint(base, nextScale, base.width / 2, base.height / 2, bounds, dpr))
        return
      }
      if (event.key === "-" || event.key === "_") {
        event.preventDefault()
        closeTooltip()
        const base = animTargetRef.current ?? viewportRef.current
        const nextScale = stepScale(base.scale, -1, dpr)
        animateTo(zoomAtPoint(base, nextScale, base.width / 2, base.height / 2, bounds, dpr))
      }
    }
    window.addEventListener("keydown", onKeyDown)
    return () => window.removeEventListener("keydown", onKeyDown)
  }, [searchInputRef, viewportRef, animTargetRef, bounds, dpr, cancelAnimation, closeTooltip, animateTo, setViewport])

  const handlePointerDown = (event: ReactPointerEvent<HTMLDivElement>) => {
    const targetEl = event.target instanceof Element ? event.target : null
    if (targetEl?.closest(".map-search-bar, .map-zoom")) return
    if (event.pointerType === "mouse" && event.button !== 0) return
    const startedOnMarker = Boolean(targetEl?.closest(".map-pin, .map-tag"))
    if (!startedOnMarker) closeTooltip()
    if (pointersRef.current.size === 0) {
      cancelAnimation({ settle: true })
    }
    pointersRef.current.set(event.pointerId, { x: event.clientX, y: event.clientY })
    if (pointersRef.current.size === 1) {
      const current = viewportRef.current
      dragStartRef.current = {
        x: event.clientX,
        y: event.clientY,
        vx: current.x,
        vz: current.z,
        moved: false,
        startedOnMarker,
      }
      pinchRef.current = null
      if (!startedOnMarker) {
        event.currentTarget.setPointerCapture(event.pointerId)
        setDragging(true)
      }
    } else if (pointersRef.current.size === 2) {
      closeTooltip()
      cancelAnimation({ settle: true })
      suppressClickRef.current = true
      if (!event.currentTarget.hasPointerCapture(event.pointerId)) {
        event.currentTarget.setPointerCapture(event.pointerId)
      }
      const pts = [...pointersRef.current.values()]
      const dist = Math.hypot(pts[1].x - pts[0].x, pts[1].y - pts[0].y)
      const midX = (pts[0].x + pts[1].x) / 2
      const midY = (pts[0].y + pts[1].y) / 2
      dragStartRef.current = null
      pinchRef.current = { dist: Math.max(dist, 1), scale: viewportRef.current.scale, midX, midY }
      onPinchStart()
      setDragging(true)
    }
  }

  const handlePointerMove = (event: ReactPointerEvent<HTMLDivElement>) => {
    if (event.pointerType === "mouse" || event.pointerType === "pen") {
      const targetEl = event.target instanceof Element ? event.target : null
      if (targetEl?.closest(".map-search-bar, .map-zoom")) {
        setPointerScreen(null)
      } else {
        setPointerScreen({ x: event.clientX, y: event.clientY })
      }
    }
    if (!pointersRef.current.has(event.pointerId)) return
    pointersRef.current.set(event.pointerId, { x: event.clientX, y: event.clientY })
    if (pointersRef.current.size === 2 && pinchRef.current) {
      const pts = [...pointersRef.current.values()]
      const dist = Math.max(Math.hypot(pts[1].x - pts[0].x, pts[1].y - pts[0].y), 1)
      const midX = (pts[0].x + pts[1].x) / 2
      const midY = (pts[0].y + pts[1].y) / 2
      const current = viewportRef.current
      const shifted = clampViewport(
        {
          ...current,
          x: current.x - (midX - pinchRef.current.midX) / current.scale,
          z: current.z - (midY - pinchRef.current.midY) / current.scale,
        },
        bounds,
        dpr,
      )
      const nextScale = pinchRef.current.scale * (dist / pinchRef.current.dist)
      pinchRef.current.midX = midX
      pinchRef.current.midY = midY
      setViewport(zoomAtPoint(shifted, nextScale, midX, midY, bounds, dpr))
      return
    }
    if (dragStartRef.current) {
      const drag = dragStartRef.current
      if (!drag.moved) {
        const dist = Math.hypot(event.clientX - drag.x, event.clientY - drag.y)
        if (drag.startedOnMarker && dist < DRAG_THRESHOLD_PX) return
        drag.moved = true
        if (drag.startedOnMarker) {
          suppressClickRef.current = true
          closeTooltip()
          if (!event.currentTarget.hasPointerCapture(event.pointerId)) {
            event.currentTarget.setPointerCapture(event.pointerId)
          }
          setDragging(true)
        }
      }
      if (animTargetRef.current !== null) {
        cancelAnimation({ settle: true })
        const settled = viewportRef.current
        drag.x = event.clientX
        drag.y = event.clientY
        drag.vx = settled.x
        drag.vz = settled.z
      }
      const current = viewportRef.current
      const dx = (event.clientX - drag.x) / current.scale
      const dz = (event.clientY - drag.y) / current.scale
      setViewport(clampViewport({ ...current, x: drag.vx - dx, z: drag.vz - dz }, bounds, dpr))
    }
  }

  const handlePointerEnd = (event: ReactPointerEvent<HTMLDivElement>) => {
    const activePinch = pinchRef.current
    const activeDrag = dragStartRef.current
    pointersRef.current.delete(event.pointerId)
    if (pointersRef.current.size < 2 && activePinch !== null) {
      pinchRef.current = null
      const current = viewportRef.current
      const snapped = nearestScaleStep(current.scale, dpr)
      onPinchEnd(zoomAtPoint(current, snapped, activePinch.midX, activePinch.midY, bounds, dpr))
    }
    if (pointersRef.current.size === 0) {
      if (activeDrag?.moved || activePinch !== null) {
        window.setTimeout(() => {
          suppressClickRef.current = false
        }, 0)
      }
      dragStartRef.current = null
      setDragging(false)
    } else if (pointersRef.current.size === 1) {
      const remaining = [...pointersRef.current.values()][0]
      const current = viewportRef.current
      dragStartRef.current = {
        x: remaining.x,
        y: remaining.y,
        vx: current.x,
        vz: current.z,
        moved: true,
        startedOnMarker: false,
      }
    }
  }

  return {
    dragging,
    pointerScreen,
    clearPointerScreen: () => setPointerScreen(null),
    handlePointerDown,
    handlePointerMove,
    handlePointerEnd,
  }
}
