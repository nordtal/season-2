import { useEffect, useRef } from "react"
import { FADE_WORLD_BLOCKS, paintBorderFade } from "@/lib/border-fade"
import type { BorderInfo, TerrainInfo, Viewport } from "@/lib/types"
import { chooseLevel, fadeTileBounds, tileScreenRect, visibleTileRange } from "@/lib/viewport"

export interface TerrainCanvasProps {
  terrain: TerrainInfo
  border?: BorderInfo | null
  viewport: Viewport
  dpr: number
  onGenerationGone: (staleGeneration: string) => void
  onUnauthorized?: () => void
}

type TileEntry =
  | { state: "loading" }
  | { state: "ready"; image: CanvasImageSource; close?: () => void }
  | { state: "missing" }
  | { state: "gone" }
  | { state: "error"; attempts: number; retryAt: number }

const MAX_READY_TILES = 256
const RETRY_BASE_MS = 1000
const RETRY_MAX_MS = 30_000
const GONE_RETRY_BASE_MS = 500
const GONE_RETRY_MAX_MS = 10_000
const COARSEST_PRELOAD_MAX_TILES = 9

async function decodeBlob(blob: Blob): Promise<{ image: CanvasImageSource; close?: () => void }> {
  if (typeof createImageBitmap === "function") {
    const bitmap = await createImageBitmap(blob)
    return { image: bitmap, close: () => bitmap.close() }
  }
  const url = URL.createObjectURL(blob)
  return new Promise((resolve, reject) => {
    const img = new Image()
    img.addEventListener(
      "load",
      () => {
        URL.revokeObjectURL(url)
        resolve({ image: img })
      },
      { once: true },
    )
    img.addEventListener(
      "error",
      (err) => {
        URL.revokeObjectURL(url)
        reject(err)
      },
      { once: true },
    )
    img.src = url
  })
}

function touchEntry(cache: Map<string, TileEntry>, key: string, entry: TileEntry): void {
  cache.delete(key)
  cache.set(key, entry)
}

function evictExcessTiles(cache: Map<string, TileEntry>, protectedKeys: Set<string>, previousGen: string | null): void {
  let readyCount = 0
  for (const entry of cache.values()) {
    if (entry.state === "ready") readyCount += 1
  }
  if (readyCount <= MAX_READY_TILES) return
  for (const [key, entry] of cache) {
    if (readyCount <= MAX_READY_TILES) break
    if (entry.state !== "ready") continue
    if (protectedKeys.has(key)) continue
    if (previousGen !== null && key.startsWith(`${previousGen}/`) && readyCount <= MAX_READY_TILES * 1.5) continue
    entry.close?.()
    cache.delete(key)
    readyCount -= 1
  }
}

/** Draws multi-level shaded terrain tiles and the outside-border fade onto one 2D canvas without seams. */
export function TerrainCanvas({
  terrain,
  border = null,
  viewport,
  dpr,
  onGenerationGone,
  onUnauthorized,
}: TerrainCanvasProps) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null)
  const offscreenRef = useRef<HTMLCanvasElement | null>(null)
  const fogCanvasRef = useRef<HTMLCanvasElement | null>(null)
  const cacheRef = useRef<Map<string, TileEntry>>(new Map())
  const inFlightRef = useRef<Map<string, AbortController>>(new Map())
  const retryTimersRef = useRef<Map<string, number>>(new Map())
  const goneRetryRef = useRef<{ generation: string; attempts: number; timer: number | null } | null>(null)
  const unauthorizedNotifiedRef = useRef(false)
  const activeGenRef = useRef<string | null>(terrain.generation)
  const previousGenRef = useRef<string | null>(null)
  const visibleKeysRef = useRef<Set<string>>(new Set())
  const drawRef = useRef<() => void>(() => {})
  const rafRef = useRef<number | null>(null)

  useEffect(() => {
    const prev = activeGenRef.current
    activeGenRef.current = terrain.generation
    unauthorizedNotifiedRef.current = false
    if (prev && prev !== terrain.generation) {
      previousGenRef.current = prev
    }
    if (goneRetryRef.current && goneRetryRef.current.generation !== terrain.generation) {
      if (goneRetryRef.current.timer !== null) {
        window.clearTimeout(goneRetryRef.current.timer)
      }
      goneRetryRef.current = null
    }
  }, [terrain.generation])

  useEffect(() => {
    const cache = cacheRef.current
    const inFlight = inFlightRef.current
    const retryTimers = retryTimersRef.current
    return () => {
      if (rafRef.current !== null) {
        window.cancelAnimationFrame(rafRef.current)
        rafRef.current = null
      }
      if (goneRetryRef.current?.timer !== null && goneRetryRef.current?.timer !== undefined) {
        window.clearTimeout(goneRetryRef.current.timer)
      }
      goneRetryRef.current = null
      for (const controller of inFlight.values()) {
        controller.abort()
      }
      inFlight.clear()
      for (const timer of retryTimers.values()) {
        window.clearTimeout(timer)
      }
      retryTimers.clear()
      for (const entry of cache.values()) {
        if (entry.state === "ready") {
          entry.close?.()
        }
      }
      cache.clear()
    }
  }, [])

  useEffect(() => {
    const canvas = canvasRef.current
    if (!canvas) return
    const ctx = canvas.getContext("2d")
    if (!ctx) return

    const safeDpr = Math.max(dpr, 1)
    const levels = terrain.levels.length > 0 ? terrain.levels : [1, 2, 4, 8]
    const tileBounds = fadeTileBounds(terrain.bounds, border, FADE_WORLD_BLOCKS)
    const cache = cacheRef.current
    const inFlight = inFlightRef.current
    const retryTimers = retryTimersRef.current
    const bgColor = getComputedStyle(document.documentElement).getPropertyValue("--background").trim() || "Canvas"

    const scheduleDraw = () => {
      if (rafRef.current !== null) return
      rafRef.current = window.requestAnimationFrame(() => {
        rafRef.current = null
        drawRef.current()
      })
    }

    const scheduleRetry = (key: string, attempts: number) => {
      const delay = Math.min(RETRY_BASE_MS * 2 ** (attempts - 1), RETRY_MAX_MS)
      const retryAt = Date.now() + delay
      cache.set(key, { state: "error", attempts, retryAt })
      const existingTimer = retryTimers.get(key)
      if (existingTimer !== undefined) {
        window.clearTimeout(existingTimer)
      }
      const timer = window.setTimeout(() => {
        retryTimers.delete(key)
        scheduleDraw()
      }, delay)
      retryTimers.set(key, timer)
    }

    const scheduleGoneReport = (generation: string) => {
      if (activeGenRef.current !== generation) return
      const existing = goneRetryRef.current
      if (existing && existing.generation === generation) {
        return
      }
      if (existing?.timer !== null && existing?.timer !== undefined) {
        window.clearTimeout(existing.timer)
      }
      const state = { generation, attempts: 1, timer: null as number | null }
      goneRetryRef.current = state
      onGenerationGone(generation)

      const scheduleFollowUp = () => {
        const delay = Math.min(GONE_RETRY_BASE_MS * 2 ** (state.attempts - 1), GONE_RETRY_MAX_MS)
        state.timer = window.setTimeout(() => {
          state.timer = null
          if (goneRetryRef.current !== state || activeGenRef.current !== generation) {
            return
          }
          state.attempts += 1
          onGenerationGone(generation)
          scheduleFollowUp()
        }, delay)
      }
      scheduleFollowUp()
    }

    const requestTile = (
      generation: string,
      level: number,
      tx: number,
      tz: number,
      key: string,
      previousAttempts = 0,
    ) => {
      if (inFlight.has(key)) return
      const controller = new AbortController()
      inFlight.set(key, controller)
      cache.set(key, { state: "loading" })
      const url = `/api/map/terrain/${encodeURIComponent(generation)}/${level}/${tx}/${tz}.png`
      void fetch(url, { credentials: "same-origin", signal: controller.signal })
        .then(async (response) => {
          if (controller.signal.aborted) {
            return
          }
          if (response.status === 401 || response.status === 403) {
            cache.delete(key)
            if (!unauthorizedNotifiedRef.current) {
              unauthorizedNotifiedRef.current = true
              onUnauthorized?.()
            }
            return
          }
          if (response.status === 410) {
            cache.set(key, { state: "gone" })
            scheduleGoneReport(generation)
            return
          }
          if (response.status === 404) {
            cache.set(key, { state: "missing" })
            scheduleDraw()
            return
          }
          if (!response.ok) {
            scheduleRetry(key, previousAttempts + 1)
            return
          }
          const blob = await response.blob()
          if (controller.signal.aborted || activeGenRef.current !== generation) {
            return
          }
          const decoded = await decodeBlob(blob)
          if (controller.signal.aborted || activeGenRef.current !== generation) {
            decoded.close?.()
            return
          }
          touchEntry(cache, key, { state: "ready", ...decoded })
          evictExcessTiles(cache, visibleKeysRef.current, previousGenRef.current)
          scheduleDraw()
        })
        .catch(() => {
          if (controller.signal.aborted) {
            if (cache.get(key)?.state === "loading") {
              cache.delete(key)
            }
            return
          }
          scheduleRetry(key, previousAttempts + 1)
        })
        .finally(() => {
          if (inFlight.get(key) === controller) {
            inFlight.delete(key)
          }
        })
    }

    const paintCachedLayer = (
      g: CanvasRenderingContext2D,
      generation: string,
      level: number,
      drawViewport: Viewport,
      deviceScale: number,
      ox: number,
      oz: number,
    ) => {
      const range = visibleTileRange(drawViewport, tileBounds, terrain.tileSize, level)
      if (!range) return
      const span = terrain.tileSize * level
      g.imageSmoothingEnabled = deviceScale * level < 1
      g.imageSmoothingQuality = "high"
      for (let tz = range.minTz; tz <= range.maxTz; tz++) {
        for (let tx = range.minTx; tx <= range.maxTx; tx++) {
          const key = `${generation}/${level}/${tx}/${tz}`
          const entry = cache.get(key)
          if (!entry || entry.state !== "ready") continue
          touchEntry(cache, key, entry)
          const rect = tileScreenRect(tx, tz, span, deviceScale, ox, oz)
          g.drawImage(entry.image, rect.x0, rect.z0, rect.x1 - rect.x0, rect.z1 - rect.z0)
        }
      }
    }

    const paintTiles = (
      g: CanvasRenderingContext2D,
      pixelW: number,
      pixelH: number,
      deviceScale: number,
      targetLevel: number,
    ) => {
      const generation = terrain.generation
      const ox = Math.round(pixelW / 2 - viewport.x * deviceScale)
      const oz = Math.round(pixelH / 2 - viewport.z * deviceScale)
      g.fillStyle = bgColor
      g.fillRect(0, 0, pixelW, pixelH)
      if (!generation) return

      const drawViewport: Viewport = {
        x: viewport.x,
        z: viewport.z,
        scale: deviceScale,
        width: pixelW,
        height: pixelH,
      }

      const prevGen = previousGenRef.current
      if (prevGen && prevGen !== generation) {
        for (const fallback of levels.toSorted((a, b) => b - a)) {
          paintCachedLayer(g, prevGen, fallback, drawViewport, deviceScale, ox, oz)
        }
        paintCachedLayer(g, prevGen, targetLevel, drawViewport, deviceScale, ox, oz)
      }

      const fallbackLevels = levels.filter((l) => l !== targetLevel).toSorted((a, b) => b - a)
      for (const fallback of fallbackLevels) {
        paintCachedLayer(g, generation, fallback, drawViewport, deviceScale, ox, oz)
      }

      const range = visibleTileRange(drawViewport, tileBounds, terrain.tileSize, targetLevel)
      const neededKeys = new Set<string>()
      let allVisibleSettled = true
      const now = Date.now()

      // Preload coarsest overview tiles early so zooming out paints terrain underneath before finer tiles arrive.
      const coarsestLevel = Math.max(...levels)
      if (coarsestLevel !== targetLevel) {
        const expandedViewport: Viewport = {
          x: viewport.x,
          z: viewport.z,
          scale: Math.max(deviceScale / 4, 0.05),
          width: pixelW,
          height: pixelH,
        }
        const coarseRange = visibleTileRange(expandedViewport, tileBounds, terrain.tileSize, coarsestLevel)
        if (coarseRange) {
          let preloaded = 0
          for (let tz = coarseRange.minTz; tz <= coarseRange.maxTz && preloaded < COARSEST_PRELOAD_MAX_TILES; tz++) {
            for (let tx = coarseRange.minTx; tx <= coarseRange.maxTx && preloaded < COARSEST_PRELOAD_MAX_TILES; tx++) {
              const key = `${generation}/${coarsestLevel}/${tx}/${tz}`
              neededKeys.add(key)
              preloaded += 1
              const entry = cache.get(key)
              if (!entry) {
                requestTile(generation, coarsestLevel, tx, tz, key)
              } else if (entry.state === "error" && now >= entry.retryAt) {
                requestTile(generation, coarsestLevel, tx, tz, key, entry.attempts)
              }
            }
          }
        }
      }

      if (range) {
        const span = terrain.tileSize * targetLevel
        g.imageSmoothingEnabled = deviceScale * targetLevel < 1
        g.imageSmoothingQuality = "high"
        for (let tz = range.minTz; tz <= range.maxTz; tz++) {
          for (let tx = range.minTx; tx <= range.maxTx; tx++) {
            const key = `${generation}/${targetLevel}/${tx}/${tz}`
            neededKeys.add(key)
            const entry = cache.get(key)
            if (!entry) {
              allVisibleSettled = false
              requestTile(generation, targetLevel, tx, tz, key)
              continue
            }
            if (entry.state === "error") {
              allVisibleSettled = false
              if (now >= entry.retryAt) {
                requestTile(generation, targetLevel, tx, tz, key, entry.attempts)
              }
              continue
            }
            if (entry.state === "loading" || entry.state === "gone") {
              allVisibleSettled = false
              continue
            }
            if (entry.state === "ready") {
              touchEntry(cache, key, entry)
              const rect = tileScreenRect(tx, tz, span, deviceScale, ox, oz)
              g.drawImage(entry.image, rect.x0, rect.z0, rect.x1 - rect.x0, rect.z1 - rect.z0)
            }
          }
        }
      }

      visibleKeysRef.current = neededKeys

      for (const [key, controller] of inFlight) {
        if (!neededKeys.has(key)) {
          controller.abort()
          inFlight.delete(key)
          if (cache.get(key)?.state === "loading") {
            cache.delete(key)
          }
        }
      }

      if (prevGen && prevGen !== generation && neededKeys.size > 0 && allVisibleSettled) {
        for (const [entryKey, entry] of cache) {
          if (entryKey.startsWith(`${prevGen}/`)) {
            if (entry.state === "ready") entry.close?.()
            cache.delete(entryKey)
          }
        }
        previousGenRef.current = null
      }
    }

    const draw = () => {
      const pixelW = Math.max(1, Math.round(viewport.width * safeDpr))
      const pixelH = Math.max(1, Math.round(viewport.height * safeDpr))
      const deviceScale = viewport.scale * safeDpr
      if (canvas.width !== pixelW || canvas.height !== pixelH) {
        canvas.width = pixelW
        canvas.height = pixelH
      }
      const targetLevel = chooseLevel(deviceScale, levels)
      const isFractionalZoom =
        deviceScale > 1 && deviceScale < 4 && Math.abs(deviceScale - Math.round(deviceScale)) > 1e-4
      if (isFractionalZoom) {
        const k = Math.ceil(deviceScale)
        const ratio = k / deviceScale
        const off = offscreenRef.current ?? document.createElement("canvas")
        offscreenRef.current = off
        const offW = Math.max(1, Math.ceil(pixelW * ratio))
        const offH = Math.max(1, Math.ceil(pixelH * ratio))
        if (off.width !== offW || off.height !== offH) {
          off.width = offW
          off.height = offH
        }
        const offCtx = off.getContext("2d")
        if (offCtx) {
          paintTiles(offCtx, offW, offH, k, 1)
          ctx.imageSmoothingEnabled = true
          ctx.imageSmoothingQuality = "high"
          ctx.drawImage(off, 0, 0, offW, offH, 0, 0, pixelW, pixelH)
          if (border) {
            const fog = fogCanvasRef.current ?? document.createElement("canvas")
            fogCanvasRef.current = fog
            paintBorderFade(ctx, pixelW, pixelH, border, viewport, safeDpr, bgColor, fog)
          }
          return
        }
      }
      paintTiles(ctx, pixelW, pixelH, deviceScale, targetLevel)
      if (border) {
        const fog = fogCanvasRef.current ?? document.createElement("canvas")
        fogCanvasRef.current = fog
        paintBorderFade(ctx, pixelW, pixelH, border, viewport, safeDpr, bgColor, fog)
      }
    }

    drawRef.current = draw
    draw()
  }, [terrain, border, viewport, dpr, onGenerationGone, onUnauthorized])

  return <canvas ref={canvasRef} className="map-layer" />
}
