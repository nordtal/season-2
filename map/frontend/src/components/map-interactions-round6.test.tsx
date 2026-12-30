import { act, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"
import type { SeparationRect } from "@/lib/separate"
import type { BorderInfo, LivePlayer, Viewport, WorldDocument } from "@/lib/types"
import { computeActiveTagPosition } from "./map-markers"
import MapView from "./map-view"

const SAMPLE_WORLD: WorldDocument = {
  terrain: {
    generation: "gen-1",
    tileSize: 500,
    levels: [1, 2, 4, 8],
    bounds: { minX: 0, minZ: 0, maxX: 9984, maxZ: 9984 },
  },
  spawn: { x: 3979, z: 2188 },
  border: {
    name: "Siedlung",
    points: [
      [3779, 1988],
      [4179, 1988],
      [4179, 2388],
      [3779, 2388],
    ],
  },
  nextBorder: null,
  progress: null,
  npcs: [{ id: "finn", name: "Monsieur_Finn", x: 3250, z: 2188, colour: "#4a63d8", symbol: "STAR", head: null }],
  stations: [],
  rails: [],
}

function mockMatchMedia(coarse = false, reducedMotion = true): void {
  Object.defineProperty(window, "matchMedia", {
    writable: true,
    configurable: true,
    value: vi.fn<(query: string) => MediaQueryList>((query) => ({
      matches: query.includes("pointer: coarse")
        ? coarse
        : query.includes("prefers-reduced-motion")
          ? reducedMotion
          : false,
      media: query,
      onchange: null,
      addListener: vi.fn<() => void>(),
      removeListener: vi.fn<() => void>(),
      addEventListener: vi.fn<() => void>(),
      removeEventListener: vi.fn<() => void>(),
      dispatchEvent: vi.fn<() => boolean>(() => false),
    })),
  })
}

class FakeEventSource {
  static CLOSED = 2
  static instances: FakeEventSource[] = []
  readyState = 1
  private listeners = new Map<string, Set<EventListener>>()

  constructor(_url: string) {
    FakeEventSource.instances.push(this)
  }

  addEventListener(type: string, listener: EventListener): void {
    let set = this.listeners.get(type)
    if (!set) {
      set = new Set()
      this.listeners.set(type, set)
    }
    set.add(listener)
  }

  removeEventListener(type: string, listener: EventListener): void {
    this.listeners.get(type)?.delete(listener)
  }

  emit(type: string, data: unknown): void {
    const event = new MessageEvent(type, { data: JSON.stringify(data) })
    for (const listener of this.listeners.get(type) ?? []) {
      listener(event)
    }
  }

  close(): void {
    this.readyState = FakeEventSource.CLOSED
  }
}

function installFakeEventSource(): () => void {
  FakeEventSource.instances = []
  const original = globalThis.EventSource
  Object.defineProperty(globalThis, "EventSource", {
    writable: true,
    configurable: true,
    value: FakeEventSource,
  })
  return () => {
    Object.defineProperty(globalThis, "EventSource", {
      writable: true,
      configurable: true,
      value: original,
    })
    FakeEventSource.instances = []
  }
}

function getPinX(el: HTMLButtonElement): number {
  const m = el.style.transform.match(/translate\(([-0-9.]+)px/)
  return m ? Number.parseFloat(m[1]) : Number.NaN
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe("map zoom, pinch, tooltip and border tag interactions", () => {
  it("opens a tooltip mid-zoom-animation without entering a render loop", async () => {
    mockMatchMedia(false, false)
    Object.defineProperty(window, "innerWidth", { writable: true, configurable: true, value: 1440 })
    Object.defineProperty(window, "innerHeight", { writable: true, configurable: true, value: 900 })
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify(SAMPLE_WORLD), { status: 200, headers: { "Content-Type": "application/json" } }),
    )

    let now = 1000
    vi.spyOn(performance, "now").mockImplementation(() => now)
    const frames = new Map<number, FrameRequestCallback>()
    let nextFrameId = 1
    vi.spyOn(window, "requestAnimationFrame").mockImplementation((cb) => {
      const id = nextFrameId++
      frames.set(id, cb)
      return id
    })
    vi.spyOn(window, "cancelAnimationFrame").mockImplementation((id) => {
      frames.delete(id)
    })

    const { container } = render(<MapView />)
    const spawnBtn = await waitFor(() => {
      const btn = container.querySelector<HTMLButtonElement>("[data-id='spawn']")
      expect(btn).not.toBeNull()
      return btn!
    })

    const zoomInBtn = screen.getByRole("button", { name: "Vergrößern" })
    fireEvent.click(zoomInBtn)
    expect(frames.size).toBeGreaterThan(0)

    now = 1080
    act(() => {
      const pending = [...frames.entries()]
      frames.clear()
      for (const [, cb] of pending) cb(now)
    })

    fireEvent.mouseEnter(spawnBtn)
    expect(screen.getByRole("tooltip").classList.contains("show")).toBe(true)
    expect(screen.getByRole("tooltip").textContent).toContain("Spawn")

    now = 1250
    act(() => {
      const pending = [...frames.entries()]
      frames.clear()
      for (const [, cb] of pending) cb(now)
    })
    expect(screen.getByRole("tooltip").textContent).toContain("Spawn")
  })

  it("hides the border tag whenever any marker visual rectangle overlaps the tag pill box", () => {
    const border: BorderInfo = {
      name: "Siedlung",
      points: [
        [3779, 1988],
        [4179, 1988],
        [4179, 2388],
        [3779, 2388],
      ],
    }
    const viewport: Viewport = { x: 3979, z: 2188, scale: 0.4, width: 1440, height: 900 }
    const spawn = { x: 3979, z: 2188 }
    const unblocked = computeActiveTagPosition(border, viewport, spawn, new Map(), false, new Map())
    expect(unblocked).not.toBeNull()

    const thinEdgeGrazes = new Map<string, SeparationRect>([
      ["top-graze", { left: -90, top: -90, right: 90, bottom: -88 }],
      ["bottom-graze", { left: -90, top: 88, right: 90, bottom: 90 }],
      ["left-graze", { left: -90, top: -90, right: -88, bottom: 90 }],
      ["right-graze", { left: 88, top: -90, right: 90, bottom: 90 }],
    ])
    expect(computeActiveTagPosition(border, viewport, spawn, thinEdgeGrazes, false, thinEdgeGrazes)).toBeNull()

    const threeGrazes = new Map(thinEdgeGrazes)
    threeGrazes.delete("bottom-graze")
    const moved = computeActiveTagPosition(border, viewport, spawn, threeGrazes, false, threeGrazes)
    expect(moved).not.toBeNull()
    expect(moved![1]).toBeGreaterThan(viewport.height / 2)
  })

  it("accumulates rapid zoom-button clicks from the active target and settles cleanly when interrupted", async () => {
    mockMatchMedia(false, false)
    Object.defineProperty(window, "innerWidth", { writable: true, configurable: true, value: 1440 })
    Object.defineProperty(window, "innerHeight", { writable: true, configurable: true, value: 900 })
    const worldWithStation: WorldDocument = {
      ...SAMPLE_WORLD,
      stations: [{ id: "st-east", name: "Ostbahnhof", x: 4079, z: 2188 }],
    }
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify(worldWithStation), { status: 200, headers: { "Content-Type": "application/json" } }),
    )

    let now = 2000
    vi.spyOn(performance, "now").mockImplementation(() => now)
    const frames = new Map<number, FrameRequestCallback>()
    let nextFrameId = 1
    vi.spyOn(window, "requestAnimationFrame").mockImplementation((cb) => {
      const id = nextFrameId++
      frames.set(id, cb)
      return id
    })
    vi.spyOn(window, "cancelAnimationFrame").mockImplementation((id) => {
      frames.delete(id)
    })
    const flushFrames = (time: number) => {
      now = time
      act(() => {
        const pending = [...frames.entries()]
        frames.clear()
        for (const [, cb] of pending) cb(now)
      })
    }

    const { container } = render(<MapView />)
    const getScaleFromStation = () => {
      const spawnEl = container.querySelector<HTMLButtonElement>("[data-id='spawn']")!
      const stEl = container.querySelector<HTMLButtonElement>("[data-id='station:st-east']")!
      return (getPinX(stEl) - getPinX(spawnEl)) / 100
    }
    await waitFor(() => {
      expect(container.querySelector("[data-id='station:st-east']")).not.toBeNull()
    })

    const zoomInBtn = screen.getByRole("button", { name: "Vergrößern" })
    fireEvent.click(zoomInBtn)
    flushFrames(2030)
    fireEvent.click(zoomInBtn)
    flushFrames(2060)
    fireEvent.click(zoomInBtn)
    flushFrames(2300)
    expect(getScaleFromStation()).toBeCloseTo(2, 2)

    fireEvent.click(zoomInBtn)
    flushFrames(2370)
    const midScale = getScaleFromStation()
    expect(midScale).toBeGreaterThan(2.05)
    expect(midScale).toBeLessThan(2.95)
    fireEvent.keyDown(window, { key: "ArrowRight" })
    expect(getScaleFromStation()).toBeCloseTo(3, 2)
  })

  it("freezes marker topology during an active pinch gesture and recomputes when the pinch settles", async () => {
    const restoreSse = installFakeEventSource()
    try {
      mockMatchMedia(true, false)
      Object.defineProperty(window, "innerWidth", { writable: true, configurable: true, value: 390 })
      Object.defineProperty(window, "innerHeight", { writable: true, configurable: true, value: 844 })
      Object.defineProperty(window, "devicePixelRatio", { writable: true, configurable: true, value: 3 })
      vi.spyOn(globalThis, "fetch").mockResolvedValue(
        new Response(JSON.stringify(SAMPLE_WORLD), { status: 200, headers: { "Content-Type": "application/json" } }),
      )

      const spreadCrowd: LivePlayer[] = Array.from({ length: 5 }, (_, i) => ({
        id: `p-${String(i).padStart(2, "0")}`,
        name: `Spieler_${i}`,
        x: 3979 + i * 18,
        z: 2188 + (i % 2) * 14,
        flag: null,
        country: null,
      }))

      const { container } = render(<MapView />)
      await waitFor(() => {
        expect(FakeEventSource.instances.length).toBeGreaterThan(0)
      })
      act(() => {
        FakeEventSource.instances[0].emit("players", spreadCrowd)
      })

      const stage = container.querySelector<HTMLDivElement>(".map-stage")!
      stage.setPointerCapture = vi.fn<() => void>()
      stage.hasPointerCapture = vi.fn<() => boolean>(() => false)
      stage.releasePointerCapture = vi.fn<() => void>()

      await waitFor(() => {
        expect(container.querySelectorAll("[data-kind='cluster']").length).toBe(1)
      })
      const initialClusterId = container.querySelector<HTMLButtonElement>("[data-kind='cluster']")!.dataset.id

      fireEvent.pointerDown(stage, { pointerId: 1, pointerType: "touch", clientX: 150, clientY: 400 })
      fireEvent.pointerDown(stage, { pointerId: 2, pointerType: "touch", clientX: 250, clientY: 400 })
      fireEvent.pointerMove(stage, { pointerId: 1, pointerType: "touch", clientX: 50, clientY: 400 })
      fireEvent.pointerMove(stage, { pointerId: 2, pointerType: "touch", clientX: 350, clientY: 400 })

      const duringPinchClusters = container.querySelectorAll<HTMLButtonElement>("[data-kind='cluster']")
      expect(duringPinchClusters).toHaveLength(1)
      expect(duringPinchClusters[0].dataset.id).toBe(initialClusterId)

      fireEvent.pointerUp(stage, { pointerId: 2, pointerType: "touch", clientX: 350, clientY: 400 })
      fireEvent.pointerUp(stage, { pointerId: 1, pointerType: "touch", clientX: 50, clientY: 400 })

      await waitFor(() => {
        expect(container.querySelectorAll("[data-kind='player']").length).toBeGreaterThan(0)
      })
    } finally {
      Object.defineProperty(window, "devicePixelRatio", { writable: true, configurable: true, value: 1 })
      restoreSse()
    }
  })
})
