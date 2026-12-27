import type { MutableRefObject } from "react"
import { useCallback, useEffect, useRef, useState } from "react"
import type { MarkerLayout } from "./separate"
import type { TerrainBounds, Viewport } from "./types"
import { clampViewport } from "./viewport"

export interface ZoomTransitionState {
  startScale: number
  targetScale: number
  startLayout: MarkerLayout
  progress: number
}

export interface PinchFreezeState {
  startScale: number
  startLayout: MarkerLayout
}

function prefersReducedMotion(): boolean {
  return typeof window !== "undefined" && window.matchMedia("(prefers-reduced-motion: reduce)").matches
}

/**
 * Manages animated viewport pan/zoom transitions, active target tracking, and pinch topology freezing.
 */
export function useViewportAnimation(params: {
  viewportRef: MutableRefObject<Viewport>
  markerLayoutRef: MutableRefObject<MarkerLayout>
  bounds: TerrainBounds
  dpr: number
  setViewport: (next: Viewport) => void
}) {
  const { viewportRef, markerLayoutRef, bounds, dpr, setViewport } = params
  const [zoomTransition, setZoomTransition] = useState<ZoomTransitionState | null>(null)
  const [pinchFreeze, setPinchFreeze] = useState<PinchFreezeState | null>(null)
  const animFrameRef = useRef<number | null>(null)
  const animTargetRef = useRef<Viewport | null>(null)

  const cancelAnimation = useCallback(
    (options?: { settle?: boolean }) => {
      if (animFrameRef.current !== null) {
        window.cancelAnimationFrame(animFrameRef.current)
        animFrameRef.current = null
      }
      const pending = animTargetRef.current
      animTargetRef.current = null
      setZoomTransition(null)
      setPinchFreeze(null)
      if (options?.settle && pending) {
        setViewport(pending)
      }
    },
    [setViewport],
  )

  const animateTo = useCallback(
    (target: Viewport, onDone?: () => void, options?: { startLayout?: MarkerLayout }) => {
      cancelAnimation()
      const clamped = clampViewport(target, bounds, dpr)
      if (prefersReducedMotion()) {
        setViewport(clamped)
        onDone?.()
        return
      }
      const start = viewportRef.current
      const startTime = performance.now()
      const duration = 200
      const zooms = Math.abs(clamped.scale - start.scale) > 1e-6 || Boolean(options?.startLayout)
      const startLayout = options?.startLayout ?? (zooms ? markerLayoutRef.current : null)
      animTargetRef.current = clamped
      if (zooms && startLayout) {
        setZoomTransition({
          startScale: start.scale,
          targetScale: clamped.scale,
          startLayout,
          progress: 0,
        })
      }
      const step = (now: number) => {
        const t = Math.min(1, (now - startTime) / duration)
        const ease = 1 - (1 - t) * (1 - t) * (1 - t)
        const next: Viewport = {
          width: clamped.width,
          height: clamped.height,
          x: start.x + (clamped.x - start.x) * ease,
          z: start.z + (clamped.z - start.z) * ease,
          scale: start.scale + (clamped.scale - start.scale) * ease,
        }
        setViewport(next)
        if (t < 1) {
          if (zooms && startLayout) {
            setZoomTransition({
              startScale: start.scale,
              targetScale: clamped.scale,
              startLayout,
              progress: ease,
            })
          }
          animFrameRef.current = window.requestAnimationFrame(step)
        } else {
          animFrameRef.current = null
          animTargetRef.current = null
          if (zooms) {
            setZoomTransition(null)
          }
          onDone?.()
        }
      }
      animFrameRef.current = window.requestAnimationFrame(step)
    },
    [bounds, dpr, cancelAnimation, setViewport, viewportRef, markerLayoutRef],
  )

  const handlePinchStart = useCallback(() => {
    setPinchFreeze({ startScale: viewportRef.current.scale, startLayout: markerLayoutRef.current })
  }, [viewportRef, markerLayoutRef])

  const handlePinchEnd = useCallback(
    (target: Viewport) => {
      const frozenLayout = markerLayoutRef.current
      setPinchFreeze(null)
      animateTo(target, undefined, { startLayout: frozenLayout })
    },
    [animateTo, markerLayoutRef],
  )

  useEffect(() => {
    return () => {
      cancelAnimation()
    }
  }, [cancelAnimation])

  return {
    zoomTransition,
    pinchFreeze,
    animTargetRef,
    cancelAnimation,
    animateTo,
    handlePinchStart,
    handlePinchEnd,
  }
}
