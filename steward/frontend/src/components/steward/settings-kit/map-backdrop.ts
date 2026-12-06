import type { GoneRefreshOutcome } from "@/lib/queries-world-map"

export type MapViewport = {
  x: number
  z: number
  scale: number
  width: number
  height: number
}

export type TerrainBounds = {
  minX: number
  maxX: number
  minZ: number
  maxZ: number
}

export type BackdropStatus = "idle" | "ready" | "error"

/** Minimal 2D canvas drawing surface required by a terrain backdrop source. */
export type MapBackdropCanvasContext = Pick<
  CanvasRenderingContext2D,
  | "save"
  | "restore"
  | "setTransform"
  | "clearRect"
  | "beginPath"
  | "rect"
  | "clip"
  | "drawImage"
  | "imageSmoothingEnabled"
  | "globalAlpha"
>

/**
 * Seam between the unified map canvas and its terrain renderer.
 * Phase 1 uses raster tiles from Steward; future phases can swap in vector or chunk-level tiles behind this contract.
 */
export interface MapBackdropSource {
  readonly id: string
  readonly world: string
  readonly generation: string
  readonly bounds: TerrainBounds
  readonly tileSize: number
  draw(ctx: MapBackdropCanvasContext, viewport: MapViewport, dpr: number): void
  subscribe(listener: () => void): () => void
  status(): BackdropStatus
  retry(): void
  dispose(): void
}

export type TileRange = {
  minTx: number
  maxTx: number
  minTz: number
  maxTz: number
}

/** Computes the inclusive tile coordinate range intersecting both the visible viewport and the world bounds. */
export function visibleTileRange(viewport: MapViewport, bounds: TerrainBounds, tileSize: number): TileRange | null {
  if (viewport.width <= 0 || viewport.height <= 0 || viewport.scale <= 0 || tileSize <= 0) return null
  const halfW = viewport.width / 2 / viewport.scale
  const halfH = viewport.height / 2 / viewport.scale
  const left = Math.max(bounds.minX, Math.floor(viewport.x - halfW))
  const right = Math.min(bounds.maxX, Math.ceil(viewport.x + halfW))
  const top = Math.max(bounds.minZ, Math.floor(viewport.z - halfH))
  const bottom = Math.min(bounds.maxZ, Math.ceil(viewport.z + halfH))
  if (left > right || top > bottom) return null
  return {
    minTx: Math.floor(left / tileSize),
    maxTx: Math.floor(right / tileSize),
    minTz: Math.floor(top / tileSize),
    maxTz: Math.floor(bottom / tileSize),
  }
}

type TileEntry =
  | { state: "loading" }
  | { state: "ready"; image: CanvasImageSource; close?: () => void }
  | { state: "missing" }
  | { state: "gone" }
  | { state: "error" }

type FetchLike = typeof fetch

async function errorCodeOf(response: Response): Promise<string> {
  try {
    const body: unknown = await response.json()
    if (typeof body === "object" && body !== null && "code" in body && typeof body.code === "string") {
      return body.code
    }
  } catch {
    // Ignore non-JSON error bodies.
  }
  return ""
}

async function decodeTile(blob: Blob): Promise<{ image: CanvasImageSource; close?: () => void }> {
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

/**
 * Phase 1 raster backdrop adapter reading `GET /api/smp/world-map/{world}/{generation}/{tx}/{tz}.png`.
 */
export function createRasterTileBackdrop({
  world,
  generation,
  bounds,
  tileSize,
  onGenerationGone,
  onUnauthorized,
  onStepUp,
  onTileReady,
  fetcher = fetch,
}: {
  world: string
  generation: string
  bounds: TerrainBounds
  tileSize: number
  onGenerationGone: (staleGeneration: string) => Promise<GoneRefreshOutcome> | void
  onUnauthorized?: () => void
  onStepUp?: () => Promise<void>
  onTileReady?: () => void
  fetcher?: FetchLike
}): MapBackdropSource {
  const cache = new Map<string, TileEntry>()
  const listeners = new Set<() => void>()
  let disposed = false
  let goneReported = false
  let goneFailed = false
  let unauthorizedReported = false
  let inFlightStepUp: Promise<void> | null = null

  const emit = () => {
    if (disposed) return
    for (const listener of listeners) listener()
  }

  const runStepUpOnce = (): Promise<void> => {
    if (!onStepUp) return Promise.reject(new Error("no step-up handler"))
    if (inFlightStepUp === null) {
      inFlightStepUp = onStepUp().finally(() => {
        inFlightStepUp = null
      })
    }
    return inFlightStepUp
  }

  const requestTile = (tx: number, tz: number, key: string, retriedStepUp = false) => {
    cache.set(key, { state: "loading" })
    const url = `/api/smp/world-map/${encodeURIComponent(world)}/${encodeURIComponent(generation)}/${tx}/${tz}.png`
    void fetcher(url, { credentials: "same-origin" })
      .then(async (response) => {
        if (disposed) return
        if (response.status === 401) {
          cache.set(key, { state: "error" })
          if (!unauthorizedReported) {
            unauthorizedReported = true
            onUnauthorized?.()
          }
          emit()
          return
        }
        if (response.status === 403) {
          const code = await errorCodeOf(response)
          if (disposed) return
          if (code === "SECOND_FACTOR_REQUIRED" && !retriedStepUp && onStepUp) {
            try {
              await runStepUpOnce()
              if (!disposed) requestTile(tx, tz, key, true)
            } catch {
              if (!disposed) {
                cache.set(key, { state: "error" })
                emit()
              }
            }
            return
          }
          if (code === "SECOND_FACTOR_MISSING" && !unauthorizedReported) {
            unauthorizedReported = true
            onUnauthorized?.()
          }
          cache.set(key, { state: "error" })
          emit()
          return
        }
        if (response.status === 410) {
          cache.set(key, { state: "gone" })
          if (!goneReported) {
            goneReported = true
            void Promise.resolve(onGenerationGone(generation)).then(
              (outcome) => {
                if (disposed) return
                if (outcome === "failed" || outcome === "unchanged") {
                  goneFailed = true
                  emit()
                }
              },
              () => {
                if (disposed) return
                goneFailed = true
                emit()
              },
            )
          }
          emit()
          return
        }
        if (response.status === 404) {
          cache.set(key, { state: "missing" })
          emit()
          return
        }
        if (!response.ok) {
          cache.set(key, { state: "error" })
          emit()
          return
        }
        const blob = await response.blob()
        if (disposed) return
        const decoded = await decodeTile(blob)
        if (disposed) {
          decoded.close?.()
          return
        }
        cache.set(key, { state: "ready", ...decoded })
        onTileReady?.()
        emit()
      })
      .catch(() => {
        if (disposed) return
        cache.set(key, { state: "error" })
        emit()
      })
  }

  return {
    id: `${world}:${generation}`,
    world,
    generation,
    bounds,
    tileSize,
    draw(ctx, viewport, dpr) {
      if (disposed) return
      ctx.save()
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
      ctx.clearRect(0, 0, viewport.width, viewport.height)
      const range = visibleTileRange(viewport, bounds, tileSize)
      if (range === null) {
        ctx.restore()
        return
      }
      const clipLeft = (bounds.minX - viewport.x) * viewport.scale + viewport.width / 2
      const clipTop = (bounds.minZ - viewport.z) * viewport.scale + viewport.height / 2
      const clipWidth = (bounds.maxX + 1 - bounds.minX) * viewport.scale
      const clipHeight = (bounds.maxZ + 1 - bounds.minZ) * viewport.scale
      ctx.beginPath()
      ctx.rect(clipLeft, clipTop, clipWidth, clipHeight)
      ctx.clip()
      ctx.imageSmoothingEnabled = viewport.scale < 1
      ctx.globalAlpha = 0.75
      for (let tz = range.minTz; tz <= range.maxTz; tz++) {
        for (let tx = range.minTx; tx <= range.maxTx; tx++) {
          const key = `${tx},${tz}`
          const entry = cache.get(key)
          if (entry === undefined) {
            requestTile(tx, tz, key)
            continue
          }
          if (entry.state !== "ready") continue
          const sx = (tx * tileSize - viewport.x) * viewport.scale + viewport.width / 2
          const sy = (tz * tileSize - viewport.z) * viewport.scale + viewport.height / 2
          const sizePx = tileSize * viewport.scale
          ctx.drawImage(entry.image, sx, sy, sizePx, sizePx)
        }
      }
      ctx.restore()
    },
    subscribe(listener) {
      listeners.add(listener)
      return () => {
        listeners.delete(listener)
      }
    },
    status() {
      if (goneFailed) return "error"
      let hasReady = false
      let hasError = false
      for (const entry of cache.values()) {
        if (entry.state === "ready") hasReady = true
        else if (entry.state === "error") hasError = true
      }
      if (hasError && !hasReady) return "error"
      return hasReady ? "ready" : "idle"
    },
    retry() {
      if (disposed) return
      let cleared = goneFailed
      goneReported = false
      goneFailed = false
      unauthorizedReported = false
      for (const [key, entry] of cache) {
        if (entry.state === "error" || entry.state === "gone") {
          cache.delete(key)
          cleared = true
        }
      }
      if (cleared) emit()
    },
    dispose() {
      disposed = true
      for (const entry of cache.values()) {
        if (entry.state === "ready") entry.close?.()
      }
      cache.clear()
      listeners.clear()
    },
  }
}
