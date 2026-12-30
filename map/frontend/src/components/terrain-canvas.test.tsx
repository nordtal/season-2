import { act, render } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import type { FadeContext, FadeGradient } from "@/lib/border-fade"
import {
  FADE_WORLD_BLOCKS,
  easeFogAlpha,
  extractAxisAlignedRect,
  paintBorderFade,
  parseRgbColor,
  polygonRingSteps,
} from "@/lib/border-fade"
import type { BorderInfo, TerrainInfo, Viewport } from "@/lib/types"
import { MapLines, isBorderLineVisible } from "./map-lines"
import { TerrainCanvas } from "./terrain-canvas"

const BASE_TERRAIN: TerrainInfo = {
  generation: "gen-1",
  tileSize: 500,
  levels: [1, 2, 4, 8],
  bounds: { minX: 0, minZ: 0, maxX: 9984, maxZ: 9984 },
}

const DEFAULT_VIEW: Viewport = {
  x: 3979,
  z: 2188,
  scale: 1,
  width: 800,
  height: 600,
}

const ORIGINAL_GET_CONTEXT = Object.getOwnPropertyDescriptor(HTMLCanvasElement.prototype, "getContext")

function mockCanvasContext(): void {
  Object.defineProperty(HTMLCanvasElement.prototype, "getContext", {
    configurable: true,
    value: () => ({
      fillStyle: "",
      imageSmoothingEnabled: false,
      imageSmoothingQuality: "high",
      fillRect: vi.fn<() => void>(),
      drawImage: vi.fn<() => void>(),
    }),
  })
}

describe("TerrainCanvas", () => {
  beforeEach(() => {
    vi.useFakeTimers()
    mockCanvasContext()
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
    if (ORIGINAL_GET_CONTEXT) {
      Object.defineProperty(HTMLCanvasElement.prototype, "getContext", ORIGINAL_GET_CONTEXT)
    }
  })

  it("retries reporting a 410 stale generation until the terrain generation updates", async () => {
    const onGenerationGone = vi.fn<(gen: string) => void>()
    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response("", { status: 410 }))

    const { rerender } = render(
      <TerrainCanvas terrain={BASE_TERRAIN} viewport={DEFAULT_VIEW} dpr={1} onGenerationGone={onGenerationGone} />,
    )

    await act(async () => {
      await Promise.resolve()
      await Promise.resolve()
    })
    expect(onGenerationGone).toHaveBeenCalledTimes(1)
    expect(onGenerationGone).toHaveBeenLastCalledWith("gen-1")

    // Generation stays stale: follow-up timer must re-report after delay.
    await act(async () => {
      vi.advanceTimersByTime(600)
      await Promise.resolve()
    })
    expect(onGenerationGone).toHaveBeenCalledTimes(2)

    await act(async () => {
      vi.advanceTimersByTime(1100)
      await Promise.resolve()
    })
    expect(onGenerationGone).toHaveBeenCalledTimes(3)

    // Once terrain generation updates, no further stale reports fire for gen-1.
    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response("", { status: 404 }))
    rerender(
      <TerrainCanvas
        terrain={{ ...BASE_TERRAIN, generation: "gen-2" }}
        viewport={DEFAULT_VIEW}
        dpr={1}
        onGenerationGone={onGenerationGone}
      />,
    )
    await act(async () => {
      vi.advanceTimersByTime(15_000)
      await Promise.resolve()
    })
    expect(onGenerationGone).toHaveBeenCalledTimes(3)
  })

  it("preloads coarsest overview tiles early alongside level 1 tiles", () => {
    const requestedUrls: string[] = []
    vi.spyOn(globalThis, "fetch").mockImplementation((input) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url
      requestedUrls.push(url)
      return new Promise<Response>(() => {})
    })

    render(
      <TerrainCanvas terrain={BASE_TERRAIN} viewport={DEFAULT_VIEW} dpr={1} onGenerationGone={vi.fn<() => void>()} />,
    )

    expect(requestedUrls.some((url) => url.includes("/gen-1/1/"))).toBe(true)
    expect(requestedUrls.some((url) => url.includes("/gen-1/8/"))).toBe(true)
  })

  it("reports 401 responses to onUnauthorized without scheduling tile retries", async () => {
    const onUnauthorized = vi.fn<() => void>()
    const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response("", { status: 401 }))

    render(
      <TerrainCanvas
        terrain={BASE_TERRAIN}
        viewport={DEFAULT_VIEW}
        dpr={1}
        onGenerationGone={vi.fn<() => void>()}
        onUnauthorized={onUnauthorized}
      />,
    )

    await act(async () => {
      await Promise.resolve()
      await Promise.resolve()
    })
    const initialCalls = fetchMock.mock.calls.length
    expect(onUnauthorized).toHaveBeenCalledTimes(1)

    await act(async () => {
      vi.advanceTimersByTime(10_000)
      await Promise.resolve()
    })
    expect(fetchMock.mock.calls.length).toBe(initialCalls)
  })

  it("paints a seamless 160-block rectangular Euclidean fog-of-war fade with 4 edge and 4 corner gradients", () => {
    const border: BorderInfo = {
      name: "400 \u00d7 400",
      points: [
        [3779, 1988],
        [4179, 1988],
        [4179, 2388],
        [3779, 2388],
      ],
    }
    expect(extractAxisAlignedRect(border.points)).toEqual({ minX: 3779, maxX: 4179, minZ: 1988, maxZ: 2388 })
    expect(parseRgbColor("#101010")).toEqual([16, 16, 16])
    expect(easeFogAlpha(0)).toBe(0)
    expect(easeFogAlpha(0.5)).toBeCloseTo(0.5, 6)
    expect(easeFogAlpha(1)).toBe(1)

    const linearCalls: number[][] = []
    const radialCalls: number[][] = []
    const stopLists: Array<Array<[number, string]>> = []
    const fillRectCalls: Array<[number, number, number, number]> = []

    const makeGradient = (): FadeGradient => {
      const stops: Array<[number, string]> = []
      stopLists.push(stops)
      return {
        addColorStop(offset: number, color: string) {
          stops.push([offset, color])
        },
      }
    }

    const fakeCtx: FadeContext = {
      fillStyle: "",
      createLinearGradient: vi.fn<(x0: number, y0: number, x1: number, y1: number) => FadeGradient>(
        (x0, y0, x1, y1) => {
          linearCalls.push([x0, y0, x1, y1])
          return makeGradient()
        },
      ),
      createRadialGradient: vi.fn<
        (x0: number, y0: number, r0: number, x1: number, y1: number, r1: number) => FadeGradient
      >((x0, y0, r0, x1, y1, r1) => {
        radialCalls.push([x0, y0, r0, x1, y1, r1])
        return makeGradient()
      }),
      fillRect: vi.fn<(x: number, y: number, w: number, h: number) => void>((x, y, w, h) => {
        fillRectCalls.push([x, y, w, h])
      }),
    }

    // Scale 0.5 at DPR 2 -> deviceScale 1 -> fadePx = 160 px, border box centred in 1600x1200 canvas.
    paintBorderFade(
      fakeCtx,
      1600,
      1200,
      border,
      { x: 3979, z: 2188, scale: 0.5, width: 800, height: 600 },
      2,
      "#101010",
    )

    expect(linearCalls).toHaveLength(4)
    expect(radialCalls).toHaveLength(4)
    // Every corner radial gradient runs from radius 0 to exact FADE_WORLD_BLOCKS * deviceScale.
    for (const call of radialCalls) {
      expect(call[2]).toBe(0)
      expect(call[5]).toBe(FADE_WORLD_BLOCKS)
    }
    // Every gradient runs from transparent (0) to opaque #101010 (1) with smoothstep stops.
    expect(stopLists).toHaveLength(8)
    for (const stops of stopLists) {
      expect(stops[0]).toEqual([0, "rgba(16, 16, 16, 0.0000)"])
      expect(stops[stops.length - 1]).toEqual([1, "rgba(16, 16, 16, 1.0000)"])
    }
    // All fillRect boundaries are exact integers so adjacent slices meet without anti-aliasing seams.
    expect(fillRectCalls.length).toBeGreaterThanOrEqual(12)
    for (const [x, y, w, h] of fillRectCalls) {
      expect(Number.isInteger(x)).toBe(true)
      expect(Number.isInteger(y)).toBe(true)
      expect(Number.isInteger(w)).toBe(true)
      expect(Number.isInteger(h)).toBe(true)
    }
  })

  it("uses the polygon fallback for non-rectangular borders", () => {
    const pentagon: BorderInfo = {
      name: "500 \u00d7 400",
      points: [
        [3979, 1988],
        [4229, 2138],
        [4129, 2388],
        [3829, 2388],
        [3729, 2138],
      ],
    }
    expect(extractAxisAlignedRect(pentagon.points)).toBeNull()

    const strokeSpy = vi.fn<() => void>()
    const fillSpy = vi.fn<() => void>()
    const drawImageSpy = vi.fn<(image: CanvasImageSource, dx: number, dy: number) => void>()
    const offCtx: FadeContext = {
      globalCompositeOperation: "source-over",
      fillStyle: "",
      strokeStyle: "",
      lineJoin: "miter",
      lineCap: "butt",
      lineWidth: 1,
      save: vi.fn<() => void>(),
      restore: vi.fn<() => void>(),
      fillRect: vi.fn<() => void>(),
      beginPath: vi.fn<() => void>(),
      moveTo: vi.fn<() => void>(),
      lineTo: vi.fn<() => void>(),
      closePath: vi.fn<() => void>(),
      stroke: strokeSpy,
      fill: fillSpy,
    }
    const offCanvas = document.createElement("canvas")
    Object.defineProperty(offCanvas, "getContext", {
      configurable: true,
      value: () => offCtx,
    })
    const targetCtx: FadeContext = {
      fillStyle: "",
      fillRect: vi.fn<() => void>(),
      drawImage: drawImageSpy,
    }

    paintBorderFade(targetCtx, 800, 600, pentagon, DEFAULT_VIEW, 1, "#101010", offCanvas)

    expect(polygonRingSteps(16)).toBe(16)
    expect(polygonRingSteps(160)).toBe(80)
    expect(polygonRingSteps(640)).toBe(160)
    expect(strokeSpy.mock.calls.length).toBeGreaterThan(30)
    expect(fillSpy).toHaveBeenCalledTimes(1)
    expect(drawImageSpy).toHaveBeenCalledWith(offCanvas, 0, 0)
  })

  it("skips tiles outside active border plus 160 blocks in fade mode and loads full bounds when border is null", () => {
    const settlement: BorderInfo = {
      name: "400 \u00d7 400",
      points: [
        [3779, 1988],
        [4179, 1988],
        [4179, 2388],
        [3779, 2388],
      ],
    }
    const wideView: Viewport = { x: 3979, z: 2188, scale: 0.56, width: 1440, height: 900 }
    const fadeUrls: string[] = []
    const unboundedUrls: string[] = []
    let target = fadeUrls
    vi.spyOn(globalThis, "fetch").mockImplementation((input) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url
      target.push(url)
      return new Promise<Response>(() => {})
    })

    const { unmount } = render(
      <TerrainCanvas
        terrain={BASE_TERRAIN}
        border={settlement}
        viewport={wideView}
        dpr={1}
        onGenerationGone={vi.fn<() => void>()}
      />,
    )
    const level1Fade = fadeUrls.filter((u) => u.includes("/gen-1/1/"))
    // Active bounds padded by 160 blocks cover level-1 tiles tx 7..8 and tz 3..5.
    expect(level1Fade).toHaveLength(6)
    for (const url of level1Fade) {
      const match = /\/gen-1\/1\/(\d+)\/(\d+)\.png$/.exec(url)
      expect(match).not.toBeNull()
      const tx = Number(match![1])
      const tz = Number(match![2])
      expect(tx).toBeGreaterThanOrEqual(7)
      expect(tx).toBeLessThanOrEqual(8)
      expect(tz).toBeGreaterThanOrEqual(3)
      expect(tz).toBeLessThanOrEqual(5)
    }
    unmount()

    target = unboundedUrls
    render(
      <TerrainCanvas
        terrain={BASE_TERRAIN}
        border={null}
        viewport={wideView}
        dpr={1}
        onGenerationGone={vi.fn<() => void>()}
      />,
    )
    const level1Unbounded = unboundedUrls.filter((u) => u.includes("/gen-1/1/"))
    expect(level1Unbounded.length).toBeGreaterThan(level1Fade.length)
  })

  it("omits the next-border fill when no part of the next border line intersects the viewport", () => {
    const expanse: BorderInfo = {
      name: "900 \u00d7 900",
      points: [
        [3529, 1738],
        [4429, 1738],
        [4429, 2638],
        [3529, 2638],
      ],
    }
    const frontier: BorderInfo = {
      name: "4000 \u00d7 4000",
      points: [
        [1979, 188],
        [5979, 188],
        [5979, 4188],
        [1979, 4188],
      ],
    }
    // Default view for 900x900 on 1440x900 places all frontier edges outside the viewport.
    const expanseView: Viewport = { x: 3979, z: 2188, scale: 0.42, width: 1440, height: 900 }
    expect(isBorderLineVisible(frontier.points, expanseView)).toBe(false)

    const { container, rerender } = render(
      <MapLines
        viewport={expanseView}
        border={expanse}
        nextBorder={frontier}
        rails={[]}
        onBorderHover={vi.fn<() => void>()}
        onBorderLeave={vi.fn<() => void>()}
      />,
    )
    expect(container.querySelector("path[fill='var(--map-next-fill)']")).toBeNull()

    // Zooming out brings frontier edges into view so the next-border fill renders.
    const zoomedOutView: Viewport = { x: 3979, z: 2188, scale: 0.28, width: 1440, height: 900 }
    expect(isBorderLineVisible(frontier.points, zoomedOutView)).toBe(true)
    rerender(
      <MapLines
        viewport={zoomedOutView}
        border={expanse}
        nextBorder={frontier}
        rails={[]}
        onBorderHover={vi.fn<() => void>()}
        onBorderLeave={vi.fn<() => void>()}
      />,
    )
    expect(container.querySelector("path[fill='var(--map-next-fill)']")).not.toBeNull()
  })
})
