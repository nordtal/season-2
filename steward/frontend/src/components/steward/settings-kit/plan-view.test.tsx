import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { createRasterTileBackdrop, visibleTileRange } from "@/components/steward/settings-kit/map-backdrop"
import {
  fitView,
  gridStep,
  PlanView,
  polygonArea,
  TerrainStatusBar,
  type PlanPolygon,
} from "@/components/steward/settings-kit/plan-view"
import { TooltipProvider } from "@/components/ui/tooltip"
import type { WorldTerrain } from "@/lib/api"
import { clearWorldMapGoneTracking, refreshWorldMapOnGone, resetWorldMapRefreshState } from "@/lib/queries-world-map"
import { keys } from "@/lib/query-keys"

afterEach(() => {
  cleanup()
  resetWorldMapRefreshState()
})

const SQUARE: PlanPolygon = {
  id: "0",
  label: "Spawn",
  corners: [
    { x: 0, z: 0 },
    { x: 100, z: 0 },
    { x: 100, z: 100 },
    { x: 0, z: 100 },
  ],
}

describe("the plan's view", () => {
  it("centres on the shapes and scales the wider side into the frame less its padding", () => {
    const view = fitView(
      [
        { x: -100, z: 0 },
        { x: 300, z: 100 },
      ],
      { width: 896, height: 496 },
    )
    expect(view).toEqual({ x: 100, z: 50, scale: 2 })
    expect(fitView([], { width: 896, height: 496 })).toEqual({ x: 0, z: 0, scale: 1 })
  })

  it("spaces grid lines by 1, 2 or 5 times a power of ten, at least 64 pixels apart", () => {
    expect(gridStep(1)).toBe(100)
    expect(gridStep(2)).toBe(50)
    expect(gridStep(4)).toBe(20)
    expect(gridStep(0.05)).toBe(2000)
  })

  it("clamps visible terrain tile ranges to declared bounds including partial end tiles", () => {
    const range = visibleTileRange(
      { x: 9600, z: 9600, scale: 1, width: 800, height: 800 },
      { minX: 0, maxX: 9983, minZ: 0, maxZ: 9983 },
      500,
    )
    expect(range).toEqual({ minTx: 18, maxTx: 19, minTz: 18, maxTz: 19 })
  })

  it("coalesces concurrent 410 gone triggers into one manifest refresh per world and generation and flags failed or repeated 410", async () => {
    const client = new QueryClient()
    client.setQueryData(keys.worldMap, {
      worlds: [
        { world: "nordtal", state: "ready", generation: "20261205T044500Z-bbbb2222", tileSize: 500, blocksPerPixel: 1 },
      ],
    })
    const refetch = vi.spyOn(client, "refetchQueries").mockResolvedValue(undefined)
    const outcomes = await Promise.all([
      refreshWorldMapOnGone(client, "nordtal", "20261205T044500Z-aaaa1111"),
      refreshWorldMapOnGone(client, "nordtal", "20261205T044500Z-aaaa1111"),
    ])
    expect(refetch).toHaveBeenCalledTimes(1)
    expect(outcomes).toEqual(["updated", "updated"])

    // Repeated 410 on the refreshed generation immediately reports failed instead of looping.
    const repeated = await refreshWorldMapOnGone(client, "nordtal", "20261205T044500Z-bbbb2222")
    expect(repeated).toBe("failed")
    clearWorldMapGoneTracking("nordtal")
  })

  it("clips raster tiles to bounds, forwards 401/403 auth, and enters error on failed 410 refresh", async () => {
    const calls: string[] = []
    const clip = vi.fn<() => void>()
    const rect = vi.fn<(x: number, y: number, w: number, h: number) => void>()
    const ctx = {
      save: vi.fn<() => void>(),
      restore: vi.fn<() => void>(),
      setTransform: vi.fn<() => void>(),
      clearRect: vi.fn<() => void>(),
      beginPath: vi.fn<() => void>(),
      rect,
      clip,
      drawImage: vi.fn<() => void>(),
      imageSmoothingEnabled: false,
      globalAlpha: 1,
    }

    const onUnauthorized = vi.fn<() => void>()
    const onStepUp = vi.fn<() => Promise<void>>().mockResolvedValue(undefined)
    let tileResponses: Response[] = [
      new Response(JSON.stringify({ code: "SECOND_FACTOR_REQUIRED" }), { status: 403 }),
      new Response(null, { status: 401 }),
    ]
    const backdrop = createRasterTileBackdrop({
      world: "nordtal",
      generation: "20261205T044500Z-aaaa1111",
      bounds: { minX: 0, maxX: 9983, minZ: 0, maxZ: 9983 },
      tileSize: 500,
      onGenerationGone: () => Promise.resolve("failed"),
      onUnauthorized,
      onStepUp,
      fetcher: async (input) => {
        calls.push(typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url)
        return tileResponses.shift() ?? new Response(null, { status: 404 })
      },
    })

    backdrop.draw(ctx, { x: 9700, z: 9700, scale: 1, width: 400, height: 400 }, 1)
    expect(rect).toHaveBeenCalledWith(-9500, -9500, 9984, 9984)
    expect(clip).toHaveBeenCalledTimes(1)
    await waitFor(() => expect(onStepUp).toHaveBeenCalledTimes(1))
    await waitFor(() => expect(onUnauthorized).toHaveBeenCalledTimes(1))
    backdrop.dispose()

    // Failed 410 refresh transitions backdrop status to error so Terrain unavailable + Retry shows.
    const goneBackdrop = createRasterTileBackdrop({
      world: "nordtal",
      generation: "20261205T044500Z-aaaa1111",
      bounds: { minX: 0, maxX: 9983, minZ: 0, maxZ: 9983 },
      tileSize: 500,
      onGenerationGone: () => Promise.resolve("failed"),
      fetcher: async () => new Response(JSON.stringify({ reason: "generation" }), { status: 410 }),
    })
    goneBackdrop.draw(ctx, { x: 100, z: 100, scale: 1, width: 200, height: 200 }, 1)
    await waitFor(() => expect(goneBackdrop.status()).toBe("error"))
    goneBackdrop.dispose()
  })
})

function draw(handlers: Partial<Parameters<typeof PlanView>[0]> = {}) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const props = {
    onSelect: vi.fn<Parameters<typeof PlanView>[0]["onSelect"]>(),
    onMoveCorner: vi.fn<Parameters<typeof PlanView>[0]["onMoveCorner"]>(),
    onInsertCorner: vi.fn<Parameters<typeof PlanView>[0]["onInsertCorner"]>(),
    onRemoveCorner: vi.fn<Parameters<typeof PlanView>[0]["onRemoveCorner"]>(),
  }
  render(
    <QueryClientProvider client={client}>
      <TooltipProvider>
        <PlanView
          label="Plan of nordtal"
          circles={[]}
          polygons={[SQUARE]}
          selection={{ polygon: "0" }}
          {...props}
          {...handlers}
        />
      </TooltipProvider>
    </QueryClientProvider>,
  )
  return props
}

describe("the plan's corners and unified map", () => {
  it("move by one block with an arrow key and by ten with Shift", () => {
    const { onMoveCorner } = draw()
    const corner = screen.getByRole("button", { name: /Corner 2 of Spawn/ })
    fireEvent.keyDown(corner, { key: "ArrowRight" })
    fireEvent.keyDown(corner, { key: "ArrowUp", shiftKey: true })
    expect(onMoveCorner.mock.calls).toEqual([
      ["0", 1, { x: 101, z: 0 }],
      ["0", 1, { x: 100, z: -10 }],
    ])
  })

  it("add one halfway to the next corner with Insert and remove one with Delete", () => {
    const { onInsertCorner, onRemoveCorner } = draw()
    const corner = screen.getByRole("button", { name: /Corner 4 of Spawn/ })
    fireEvent.keyDown(corner, { key: "Insert" })
    fireEvent.keyDown(corner, { key: "Delete" })
    expect(onInsertCorner.mock.calls).toEqual([["0", 3, { x: 0, z: 50 }]])
    expect(onRemoveCorner.mock.calls).toEqual([["0", 3]])
  })

  it("enters handle group with Enter on canvas and returns with Escape", () => {
    draw()
    const frame = document.querySelector<HTMLElement>('[data-slot="plan-view"]')
    if (!frame) throw new Error("plan-view frame missing")
    frame.focus()
    fireEvent.keyDown(frame, { key: "Enter" })
    const corner1 = screen.getByRole("button", { name: /Corner 1 of Spawn/ })
    expect(document.activeElement).toBe(corner1)
    fireEvent.keyDown(corner1, { key: "Escape" })
    expect(document.activeElement).toBe(frame)
  })

  it("stay where they are while the plan is read-only", () => {
    const { onMoveCorner } = draw({ disabled: true })
    fireEvent.keyDown(screen.getByRole("button", { name: /Corner 1 of Spawn/ }), { key: "ArrowRight" })
    expect(onMoveCorner).not.toHaveBeenCalled()
  })

  it("paints smaller polygons above a larger selected polygon and its corner hit targets", () => {
    const inner: PlanPolygon = {
      id: "inner",
      label: "Departure",
      corners: [
        { x: 20, z: 20 },
        { x: 40, z: 20 },
        { x: 40, z: 40 },
        { x: 20, z: 40 },
      ],
    }
    const outer: PlanPolygon = {
      id: "outer",
      label: "Expanse",
      corners: [
        { x: 0, z: 0 },
        { x: 200, z: 0 },
        { x: 200, z: 200 },
        { x: 0, z: 200 },
      ],
    }
    expect(polygonArea(outer.corners)).toBe(40000)
    expect(polygonArea(inner.corners)).toBe(400)
    const { onSelect } = draw({ polygons: [inner, outer], selection: { polygon: "outer" } })

    const layers = [...document.querySelectorAll("[data-polygon], [data-corners-for]")]
    expect(layers.map((el) => el.getAttribute("data-polygon") ?? el.getAttribute("data-corners-for"))).toEqual([
      "outer",
      "outer",
      "inner",
    ])
    const innerShape = document.querySelector('[data-polygon="inner"] polygon')
    if (!innerShape) throw new Error("Missing inner polygon")
    fireEvent.pointerDown(innerShape)
    expect(onSelect).toHaveBeenCalledWith({ polygon: "inner" })
  })

  it("ignores plain wheel scroll and zooms only on Ctrl+Wheel with preventDefault", () => {
    draw()
    const frame = document.querySelector('[data-slot="plan-view"]')
    if (!(frame instanceof HTMLElement)) throw new Error("plan-view frame missing")

    const plain = new WheelEvent("wheel", { deltaY: -100, cancelable: true })
    frame.dispatchEvent(plain)
    expect(plain.defaultPrevented).toBe(false)

    const zoom = new WheelEvent("wheel", { deltaY: -100, ctrlKey: true, cancelable: true })
    frame.dispatchEvent(zoom)
    expect(zoom.defaultPrevented).toBe(true)
  })

  it("separates close marker labels so Duels spawn markers do not collide", () => {
    draw({
      polygons: [],
      selection: null,
      markers: [
        { id: "a", label: "Fighter start (first)", at: { x: 0, z: 0 } },
        { id: "b", label: "Fighter start (second)", at: { x: 2, z: 0 } },
        { id: "c", label: "Exit", at: { x: 1, z: 2 } },
      ],
    })
    const texts = [...document.querySelectorAll("g[aria-label] > text")].map((el) => ({
      text: el.textContent,
      x: Number(el.getAttribute("x")),
      y: Number(el.getAttribute("y")),
    }))
    expect(texts).toHaveLength(3)
    const ys = texts.map((entry) => entry.y)
    expect(new Set(ys).size).toBeGreaterThan(1)
  })

  it("renders square Start border, read-only dashed context polygons, and dirty corner outer rings", () => {
    draw({
      squares: [{ id: "start", label: "Start border", centre: { x: 50, z: 50 }, diameter: 200, hint: "200 x 200" }],
      contextPolygons: [
        {
          id: "ctx-1",
          label: "Saved Plaza",
          corners: [
            { x: 10, z: 10 },
            { x: 30, z: 10 },
            { x: 30, z: 30 },
          ],
        },
      ],
      dirtyCorners: new Set([1]),
    })

    expect(document.querySelector('[data-square-border="start"] rect')).not.toBeNull()
    const context = document.querySelector('[data-context-polygon="ctx-1"]')
    expect(context?.getAttribute("class")).toContain("pointer-events-none")
    const dirtyRing = document.querySelector('[data-corner="1"] circle.stroke-primary')
    expect(dirtyRing).not.toBeNull()
  })

  it("stacks exceptions sharing X and Z with a count, fires click once, and supports Y chooser keyboard navigation", async () => {
    const onSelectException = vi.fn<(id: string) => void>()
    draw({
      polygons: [],
      selection: null,
      onSelectException,
      exceptionMarkers: [
        { id: "0", label: "Lower door", x: 10, y: 64, z: 20, kind: "DOOR" },
        { id: "1", label: "Upper door", x: 10, y: 70, z: 20, kind: "DOOR" },
        { id: "2", label: "Single door", x: 40, y: 64, z: 40, kind: "DOOR" },
      ],
    })

    // Single exception fires exactly once per pointerDown + click sequence.
    const single = screen.getByRole("button", { name: /Single door at Y 64/ })
    fireEvent.pointerDown(single)
    fireEvent.click(single)
    expect(onSelectException).toHaveBeenCalledTimes(1)
    expect(onSelectException).toHaveBeenCalledWith("2")

    const stackMarker = screen.getByRole("button", { name: /2 exceptions at X 10, Z 20/ })
    expect(stackMarker.textContent).toContain("2")
    fireEvent.click(stackMarker)

    const lower = await screen.findByRole("menuitem", { name: /Lower door/ })
    const upper = await screen.findByRole("menuitem", { name: /Upper door/ })
    await waitFor(() => expect(document.activeElement).toBe(lower))

    // ArrowDown moves focus to the next Y option and Escape returns focus to the canvas.
    fireEvent.keyDown(lower, { key: "ArrowDown" })
    expect(document.activeElement).toBe(upper)
    fireEvent.keyDown(upper, { key: "Escape" })
    const canvas = document.querySelector<HTMLElement>('[data-slot="plan-view"]')
    await waitFor(() => expect(document.activeElement).toBe(canvas))

    fireEvent.click(stackMarker)
    fireEvent.click(await screen.findByRole("menuitem", { name: /Upper door/ }))
    expect(onSelectException).toHaveBeenCalledWith("1")
  })

  it("commits corner drag only on pointerup, cancels on Escape/pointercancel, and blocks embedded touch drag", () => {
    const { onMoveCorner, onSelect } = draw()
    const svg = document.querySelector("svg")!
    const handle = screen.getByRole("button", { name: /Corner 2 of Spawn/ })

    // Embedded touch selects on tap without starting a drag.
    fireEvent.pointerDown(handle, { pointerId: 1, pointerType: "touch", clientX: 320, clientY: 240 })
    fireEvent.pointerMove(svg, { pointerId: 1, pointerType: "touch", clientX: 400, clientY: 240 })
    fireEvent.pointerUp(svg, { pointerId: 1, pointerType: "touch", clientX: 400, clientY: 240 })
    expect(onSelect).toHaveBeenCalledWith({ polygon: "0", corner: 1 })
    expect(onMoveCorner).not.toHaveBeenCalled()

    // Mouse drag does not commit during move, and pointercancel restores original coordinates without committing.
    fireEvent.pointerDown(handle, { pointerId: 2, pointerType: "mouse", clientX: 320, clientY: 240 })
    fireEvent.pointerMove(svg, { pointerId: 2, pointerType: "mouse", clientX: 400, clientY: 240 })
    expect(onMoveCorner).not.toHaveBeenCalled()
    fireEvent.pointerCancel(svg, { pointerId: 2, pointerType: "mouse" })
    expect(onMoveCorner).not.toHaveBeenCalled()

    // Mouse drag commits once on pointerup.
    fireEvent.pointerDown(handle, { pointerId: 3, pointerType: "mouse", clientX: 320, clientY: 240 })
    fireEvent.pointerMove(svg, { pointerId: 3, pointerType: "mouse", clientX: 400, clientY: 240 })
    expect(onMoveCorner).not.toHaveBeenCalled()
    fireEvent.pointerUp(svg, { pointerId: 3, pointerType: "mouse", clientX: 400, clientY: 240 })
    expect(onMoveCorner).toHaveBeenCalledTimes(1)
  })

  it("reads out the selected corner handle when not hovering and preserves camera across Expand and Collapse", async () => {
    draw({ selection: { polygon: "0", corner: 1 }, expandHeader: <span>Expanded controls</span> })
    const readout = document.querySelector('[data-slot="map-coordinates"]')
    expect(readout?.textContent).toContain("X 100")
    expect(readout?.textContent).toContain("Z 0")

    // Pan embedded camera with ArrowRight, then expand and verify the expanded view keeps the panned camera.
    const embeddedCanvas = document.querySelector<HTMLElement>('[data-slot="plan-view"]')!
    embeddedCanvas.focus()
    fireEvent.keyDown(embeddedCanvas, { key: "ArrowRight", shiftKey: true })
    const beforeGrid = embeddedCanvas.querySelector("svg text")?.textContent

    fireEvent.click(screen.getByRole("button", { name: "Expand map" }))
    expect(await screen.findByText("Expanded controls")).toBeTruthy()
    const expandedCanvas = [...document.querySelectorAll<HTMLElement>('[data-slot="plan-view"]')].at(-1)!
    await waitFor(() => expect(document.activeElement).toBe(expandedCanvas))
    expect(expandedCanvas.querySelector("svg text")?.textContent).toBe(beforeGrid)

    fireEvent.click(screen.getByRole("button", { name: "Close map" }))
    await waitFor(() => expect(screen.queryByText("Expanded controls")).toBeNull())
  })

  it("renders live 2D SVG preview cues: invalid red outline, heights label and live player marker", () => {
    draw({
      polygons: [
        {
          id: "live-0",
          label: "Arena",
          corners: [
            { x: 0, z: 0 },
            { x: 200, z: 200 },
            { x: 200, z: 0 },
            { x: 0, z: 200 },
          ],
          heights: { bottom: 60, top: 140 },
          invalid: true,
          live: true,
        },
      ],
      playerMarker: { id: "live-player", label: "Player", at: { x: 100, z: 100 } },
    })

    const poly = document.querySelector('[data-polygon="live-0"]')
    expect(poly?.getAttribute("data-invalid-polygon")).toBe("true")
    expect(poly?.getAttribute("data-live-polygon")).toBe("true")
    expect(poly?.textContent).toContain("Arena")
    expect(poly?.textContent).toContain("Y 60 to 140")
    expect(document.querySelector('[data-player-marker="true"]')?.textContent).toContain("Player")
  })
})

describe("TerrainStatusBar", () => {
  const baseTerrain: WorldTerrain = {
    world: "nordtal",
    state: "ready",
    generation: "20261205T044500Z-aaaa1111",
    sourceAt: "2026-12-05T04:45:00Z",
    renderedAt: "2026-12-05T04:50:00Z",
    bounds: { minX: 0, maxX: 9983, minZ: 0, maxZ: 9983 },
    tileSize: 500,
    blocksPerPixel: 1,
  }

  it("shows no notice for ready and unsupported, muted notice for stale, and amber warning with Last update failed", () => {
    const { rerender, container } = render(<TerrainStatusBar terrain={baseTerrain} />)
    expect(container.textContent).toBe("")

    rerender(<TerrainStatusBar terrain={{ ...baseTerrain, state: "unsupported" }} />)
    expect(container.textContent).toBe("")

    rerender(<TerrainStatusBar terrain={{ ...baseTerrain, state: "pending" }} />)
    expect(screen.getByText("Terrain not rendered yet")).toBeTruthy()

    rerender(<TerrainStatusBar terrain={{ ...baseTerrain, state: "stale" }} />)
    expect(screen.getByText(/Terrain from/)).toBeTruthy()
    expect(screen.queryByText("Last update failed")).toBeNull()

    rerender(
      <TerrainStatusBar
        terrain={{
          ...baseTerrain,
          state: "stale",
          lastAttempt: {
            startedAt: "2026-12-06T04:45:00Z",
            endedAt: "2026-12-06T04:55:00Z",
            ok: false,
            reason: "timeout",
          },
        }}
      />,
    )
    expect(screen.getByText("Last update failed")).toBeTruthy()

    const retry = vi.fn<() => void>()
    rerender(<TerrainStatusBar terrain={null} error onRetry={retry} />)
    fireEvent.click(screen.getByRole("button", { name: "Retry" }))
    expect(retry).toHaveBeenCalledTimes(1)
  })
})
