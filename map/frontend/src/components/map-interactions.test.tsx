import { readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"
import { act, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"
import { App } from "@/App"
import type { SeparationRect } from "@/lib/separate"
import type { BorderInfo, LivePlayer, Viewport, WorldDocument } from "@/lib/types"
import { MapLines } from "./map-lines"
import { computeActiveTagPosition, MapMarkers } from "./map-markers"
import { MapSearch } from "./map-search"
import { MapTooltip } from "./map-tooltip"
import MapView from "./map-view"

const srcDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..")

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
  }
}

describe("map UI interactions and style invariants", () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it("scrolls the active search row into view on ArrowDown and closes tooltips on open", () => {
    const onOpen = vi.fn<() => void>()
    const scrollIntoView = vi.fn<() => void>()
    HTMLElement.prototype.scrollIntoView = scrollIntoView

    const inputRef = { current: null }
    const players = Array.from({ length: 12 }, (_, idx) => ({
      id: `p-${idx}`,
      name: `Spieler ${idx}`,
      x: 3980 + idx,
      z: 2190,
      flag: "germany",
      country: "Deutschland",
    }))

    render(
      <MapSearch
        inputRef={inputRef}
        spawn={{ x: 3979, z: 2188 }}
        npcs={[]}
        stations={[]}
        players={players}
        onOpen={onOpen}
        onSelect={vi.fn<() => void>()}
      />,
    )

    const input = screen.getByRole("combobox", { name: "Suchen" })
    fireEvent.focus(input)
    expect(onOpen).toHaveBeenCalledTimes(1)

    fireEvent.keyDown(input, { key: "ArrowDown" })
    expect(scrollIntoView).toHaveBeenCalledWith({ block: "nearest" })
  })

  it("falls back to symbols or initial badges when NPC or player heads fail to load", () => {
    const pinsRef = { current: null }
    const noop = vi.fn<() => void>()
    const { container } = render(
      <MapMarkers
        pinsRef={pinsRef}
        viewport={{ x: 3979, z: 2188, scale: 1, width: 1440, height: 900 }}
        coarse={false}
        spawn={{ x: 3979, z: 2188 }}
        border={null}
        nextBorder={null}
        npcs={[
          {
            id: "finn",
            name: "Finn",
            x: 3980,
            z: 2194,
            colour: "#4a63d8",
            symbol: "STAR",
            head: "/api/map/npc-head/missing.png",
          },
        ]}
        stations={[]}
        players={[
          { id: "p-pill", name: "Notch", x: 4200, z: 2188, flag: "germany", country: "Deutschland" },
          { id: "p-compact", name: "Alex", x: 3985, z: 2190, flag: null, country: null },
        ]}
        clusters={[
          {
            id: "cluster:c1",
            x: 3950,
            z: 2188,
            players: [
              { id: "c1", name: "Bruno", x: 3950, z: 2188, flag: null, country: null },
              { id: "c2", name: "Clara", x: 3951, z: 2188, flag: null, country: null },
            ],
          },
        ]}
        clusteredPlayerIds={new Set(["c1", "c2"])}
        offsets={new Map()}
        compactPlayers={new Set(["p-compact"])}
        markerRects={new Map()}
        activeTooltipId="npc:finn"
        tooltipRect={null}
        onMarkerEnter={noop}
        onMarkerFocus={noop}
        onMarkerLeave={noop}
        onMarkerBlur={noop}
        onMarkerClick={noop}
        onBorderTagEnter={noop}
        onBorderTagFocus={noop}
        onBorderTagLeave={noop}
        onBorderTagBlur={noop}
        onBorderTagClick={noop}
      />,
    )

    const npcButton = container.querySelector<HTMLButtonElement>("[data-id='npc:finn']")!
    expect(npcButton.classList.contains("is-elevated")).toBe(true)
    fireEvent.error(npcButton.querySelector("img.map-head")!)
    expect(npcButton.querySelector("img.map-head")).toBeNull()
    expect(npcButton.querySelector("i.map-sym")).not.toBeNull()

    const pillBtn = container.querySelector<HTMLButtonElement>("[data-id='player:p-pill']")!
    fireEvent.error(pillBtn.querySelector("img.map-head")!)
    expect(pillBtn.querySelector("img.map-head")).toBeNull()
    expect(pillBtn.querySelector(".map-head-fallback")?.textContent).toBe("N")

    const compactBtn = container.querySelector<HTMLButtonElement>("[data-id='player:p-compact']")!
    fireEvent.error(compactBtn.querySelector("img.map-head")!)
    expect(compactBtn.querySelector("img.map-head")).toBeNull()
    expect(compactBtn.querySelector(".map-head-fallback")?.textContent).toBe("A")

    const clusterBtn = container.querySelector<HTMLButtonElement>("[data-id='cluster:c1']")!
    const clusterImgs = clusterBtn.querySelectorAll("img.map-head")
    expect(clusterImgs.length).toBe(2)
    fireEvent.error(clusterImgs[0])
    expect(clusterBtn.querySelector(".map-head-fallback")?.textContent).toBe("B")
  })

  it("never pans on pointer focus near the viewport edge and pans on keyboard focus", async () => {
    mockMatchMedia(false)
    Object.defineProperty(window, "innerWidth", { writable: true, configurable: true, value: 1440 })
    Object.defineProperty(window, "innerHeight", { writable: true, configurable: true, value: 900 })
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify(SAMPLE_WORLD), { status: 200, headers: { "Content-Type": "application/json" } }),
    )

    const { container } = render(<MapView />)
    const finnBtn = await waitFor(() => {
      const btn = container.querySelector<HTMLButtonElement>("[data-id='npc:finn']")
      expect(btn).not.toBeNull()
      return btn!
    })
    const spawnBtn = container.querySelector<HTMLButtonElement>("[data-id='spawn']")!
    const initialSpawnTransform = spawnBtn.style.transform

    // NPC Finn at x=3250 is near/past the left viewport edge; pointer down + focus must not pan the map.
    fireEvent.pointerDown(finnBtn, { pointerId: 1, pointerType: "mouse", button: 0, clientX: 30, clientY: 450 })
    fireEvent.focus(finnBtn)
    expect(spawnBtn.style.transform).toBe(initialSpawnTransform)

    // Keyboard focus (Tab) on the same edge marker must pan to bring it into view.
    fireEvent.keyDown(window, { key: "Tab" })
    fireEvent.focus(finnBtn)
    await waitFor(() => {
      expect(spawnBtn.style.transform).not.toBe(initialSpawnTransform)
    })
  })

  it("restores the focused marker tooltip when the pointer leaves another marker", async () => {
    mockMatchMedia(false)
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify(SAMPLE_WORLD), { status: 200, headers: { "Content-Type": "application/json" } }),
    )

    const { container } = render(<MapView />)
    const finnBtn = await waitFor(() => {
      const btn = container.querySelector<HTMLButtonElement>("[data-id='npc:finn']")
      expect(btn).not.toBeNull()
      return btn!
    })
    const spawnBtn = container.querySelector<HTMLButtonElement>("[data-id='spawn']")!

    fireEvent.keyDown(window, { key: "Tab" })
    fireEvent.focus(finnBtn)
    expect(screen.getByRole("tooltip").textContent).toContain("Monsieur_Finn")

    fireEvent.mouseEnter(spawnBtn)
    expect(screen.getByRole("tooltip").textContent).toContain("Spawn")

    fireEvent.mouseLeave(spawnBtn)
    expect(screen.getByRole("tooltip").textContent).toContain("Monsieur_Finn")
  })

  it("moves the border tag away from markers at any border height and hides it when no edge fits", () => {
    const border: BorderInfo = {
      name: "Siedlung",
      points: [
        [3779, 1988],
        [4179, 1988],
        [4179, 2388],
        [3779, 2388],
      ],
    }
    const spawn = { x: 3979, z: 2188 }
    const mobileViewport: Viewport = { x: 3979, z: 2188, scale: 0.41, width: 390, height: 844 }
    // Station sits centred right on the northern border line (z=1988 -> dy = -200 * 0.41 = -82 px).
    const stationRect: SeparationRect = { left: -21, top: -103, right: 21, bottom: -61 }
    const rects = new Map<string, SeparationRect>([["station:nordtor", stationRect]])

    const pos = computeActiveTagPosition(border, mobileViewport, spawn, rects, true)
    expect(pos).not.toBeNull()
    const [tx, ty] = pos!
    const stationScreenX = 390 / 2
    const stationScreenY = 844 / 2 - 82
    const overlapsStation = Math.abs(tx - stationScreenX) < 48 + 21 && Math.abs(ty - stationScreenY) < 22 + 21
    expect(overlapsStation).toBe(false)

    // When only a 10 px strip of the border is visible on screen (x1 = 10), hide the tag instead of floating off.
    const narrowStripView: Viewport = { x: 4669, z: 2188, scale: 1, width: 1000, height: 800 }
    expect(computeActiveTagPosition(border, narrowStripView, spawn, new Map(), false)).toBeNull()
  })

  it("re-checks /api/map/me and switches to the access gate after a 401 response", async () => {
    mockMatchMedia(false)
    let granted = true
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url
      if (url.includes("/api/map/me")) {
        return new Response(JSON.stringify({ granted, denied: !granted, canSignIn: true, demoControls: false }), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        })
      }
      if (url.includes("/api/map/world")) {
        if (!granted) {
          return new Response("", { status: 401 })
        }
        return new Response(JSON.stringify(SAMPLE_WORLD), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        })
      }
      return new Response("", { status: 401 })
    })

    render(<App />)
    // First /api/map/world returns 200, then tile fetch returns 401 after access ends.
    granted = false
    await waitFor(() => {
      expect(screen.getByText("Du hast keinen Zugriff auf diese Ressource.")).toBeTruthy()
    })
  })

  it("renders a retry error state when /api/map/me fails instead of a disabled sign-in link", async () => {
    vi.spyOn(globalThis, "fetch").mockRejectedValue(new Error("network down"))
    render(<App />)

    await waitFor(() => {
      expect(screen.getByRole("button", { name: "Erneut versuchen" })).toBeTruthy()
    })
    expect(screen.queryByText("Mit Discord anmelden")).toBeNull()
  })

  it("uses overflow clip, places tags below pins, keeps brand hex isolated and uses 16px mobile search input", () => {
    const css = readFileSync(path.join(srcDir, "index.css"), "utf8")
    expect(css).toContain('@import "./brand.gen.css";')
    expect(css).not.toContain("#4a63d8")
    expect(css).toMatch(/\.map-stage\s*\{[^}]*overflow:\s*clip;/)
    expect(css).toMatch(/html,\s*body,\s*#root\s*\{[^}]*overflow:\s*clip;/)
    expect(css).toMatch(/\.map-pin\s*\{[^}]*z-index:\s*2;/)
    expect(css).toMatch(/\.map-tag\s*\{[^}]*z-index:\s*1;/)
    expect(css).toMatch(/@media\s*\(max-width:\s*767px\)[\s\S]*\.map-search-input\s*\{[^}]*font-size:\s*16px;/)
  })

  it("opens the cluster list on first touch tap in full tap order, zooms on second tap, and keeps list open at max scale", async () => {
    const restoreSse = installFakeEventSource()
    try {
      mockMatchMedia(true)
      Object.defineProperty(window, "innerWidth", { writable: true, configurable: true, value: 390 })
      Object.defineProperty(window, "innerHeight", { writable: true, configurable: true, value: 844 })
      Object.defineProperty(window, "devicePixelRatio", { writable: true, configurable: true, value: 3 })
      vi.spyOn(globalThis, "fetch").mockResolvedValue(
        new Response(JSON.stringify(SAMPLE_WORLD), { status: 200, headers: { "Content-Type": "application/json" } }),
      )

      const stackedPlayers: LivePlayer[] = Array.from({ length: 9 }, (_, i) => ({
        id: `p-${String(i).padStart(2, "0")}`,
        name: `Spieler_${i}`,
        x: 3979,
        z: 2188,
        flag: null,
        country: null,
      }))

      const { container } = render(<MapView />)
      await waitFor(() => {
        expect(FakeEventSource.instances.length).toBeGreaterThan(0)
      })
      act(() => {
        FakeEventSource.instances[0].emit("players", stackedPlayers)
      })

      const clusterBtn = await waitFor(() => {
        const btn = container.querySelector<HTMLButtonElement>("[data-kind='cluster']")
        expect(btn).not.toBeNull()
        return btn!
      })
      const finnBtn = container.querySelector<HTMLButtonElement>("[data-id='npc:finn']")!
      const transformBeforeTap = finnBtn.style.transform

      // First touch tap delivers pointerdown -> pointerup -> mouseenter -> focus -> click.
      fireEvent.pointerDown(clusterBtn, { pointerId: 1, pointerType: "touch", button: 0 })
      fireEvent.pointerUp(clusterBtn, { pointerId: 1, pointerType: "touch", button: 0 })
      fireEvent.mouseEnter(clusterBtn)
      fireEvent.focus(clusterBtn)
      fireEvent.click(clusterBtn)

      // First tap opens the cluster tooltip without zooming.
      expect(finnBtn.style.transform).toBe(transformBeforeTap)
      const tip = screen.getByRole("tooltip")
      expect(tip.classList.contains("show")).toBe(true)
      expect(tip.querySelectorAll(".map-tooltip-cluster-row")).toHaveLength(9)
      expect(tip.textContent).not.toContain("und 1 weitere")

      // Second tap on the already-open cluster zooms in.
      fireEvent.pointerDown(clusterBtn, { pointerId: 2, pointerType: "touch", button: 0 })
      fireEvent.pointerUp(clusterBtn, { pointerId: 2, pointerType: "touch", button: 0 })
      fireEvent.mouseEnter(clusterBtn)
      fireEvent.focus(clusterBtn)
      fireEvent.click(clusterBtn)
      await waitFor(() => {
        expect(finnBtn.style.transform).not.toBe(transformBeforeTap)
      })

      // Zoom to max scale, then click the cluster: tooltip must stay open instead of closing.
      const zoomInBtn = screen.getByRole("button", { name: "Vergrößern" })
      for (let i = 0; i < 16 && !zoomInBtn.hasAttribute("disabled"); i++) {
        fireEvent.click(zoomInBtn)
      }
      expect(zoomInBtn.hasAttribute("disabled")).toBe(true)

      const maxCluster = container.querySelector<HTMLButtonElement>("[data-kind='cluster']")!
      fireEvent.pointerDown(maxCluster, { pointerId: 3, pointerType: "touch", button: 0 })
      fireEvent.pointerUp(maxCluster, { pointerId: 3, pointerType: "touch", button: 0 })
      fireEvent.mouseEnter(maxCluster)
      fireEvent.focus(maxCluster)
      fireEvent.click(maxCluster)
      expect(screen.getByRole("tooltip").classList.contains("show")).toBe(true)

      fireEvent.pointerDown(maxCluster, { pointerId: 4, pointerType: "touch", button: 0 })
      fireEvent.pointerUp(maxCluster, { pointerId: 4, pointerType: "touch", button: 0 })
      fireEvent.click(maxCluster)
      expect(screen.getByRole("tooltip").classList.contains("show")).toBe(true)
    } finally {
      Object.defineProperty(window, "devicePixelRatio", { writable: true, configurable: true, value: 1 })
      restoreSse()
    }
  })

  it("keeps cluster button, focus and tooltip intact when the lowest-ID member leaves via live update", async () => {
    const restoreSse = installFakeEventSource()
    try {
      mockMatchMedia(false)
      Object.defineProperty(window, "innerWidth", { writable: true, configurable: true, value: 1440 })
      Object.defineProperty(window, "innerHeight", { writable: true, configurable: true, value: 900 })
      vi.spyOn(globalThis, "fetch").mockResolvedValue(
        new Response(JSON.stringify(SAMPLE_WORLD), { status: 200, headers: { "Content-Type": "application/json" } }),
      )

      const sixPlayers: LivePlayer[] = Array.from({ length: 6 }, (_, i) => ({
        id: `p-${String(i).padStart(2, "0")}`,
        name: `Spieler_${i}`,
        x: 3979,
        z: 2188,
        flag: null,
        country: null,
      }))

      const { container } = render(<MapView />)
      await waitFor(() => {
        expect(FakeEventSource.instances.length).toBeGreaterThan(0)
      })
      act(() => {
        FakeEventSource.instances[0].emit("players", sixPlayers)
      })

      const clusterBtn = await waitFor(() => {
        const btn = container.querySelector<HTMLButtonElement>("[data-kind='cluster']")
        expect(btn).not.toBeNull()
        return btn!
      })
      fireEvent.keyDown(window, { key: "Tab" })
      act(() => {
        clusterBtn.focus()
      })
      expect(document.activeElement).toBe(clusterBtn)
      expect(screen.getByRole("tooltip").classList.contains("show")).toBe(true)

      // Remove lowest-ID member (p-00): DOM button and focus must stay identical.
      act(() => {
        FakeEventSource.instances[0].emit("players", sixPlayers.slice(1))
      })
      const clusterAfter = container.querySelector<HTMLButtonElement>("[data-kind='cluster']")!
      expect(clusterAfter).toBe(clusterBtn)
      expect(document.activeElement).toBe(clusterBtn)
      expect(screen.getByRole("tooltip").classList.contains("show")).toBe(true)

      // Remove remaining members so cluster dissolves: tooltip must close.
      act(() => {
        FakeEventSource.instances[0].emit("players", [])
      })
      await waitFor(() => {
        expect(screen.getByRole("tooltip", { hidden: true }).classList.contains("show")).toBe(false)
      })
    } finally {
      restoreSse()
    }
  })

  it("keeps keyboard focus on the first member after pressing Enter on a cluster that splits", async () => {
    const restoreSse = installFakeEventSource()
    try {
      mockMatchMedia(false)
      Object.defineProperty(window, "innerWidth", { writable: true, configurable: true, value: 1440 })
      Object.defineProperty(window, "innerHeight", { writable: true, configurable: true, value: 900 })
      vi.spyOn(globalThis, "fetch").mockResolvedValue(
        new Response(JSON.stringify(SAMPLE_WORLD), { status: 200, headers: { "Content-Type": "application/json" } }),
      )

      const spreadCrowd: LivePlayer[] = Array.from({ length: 6 }, (_, i) => ({
        id: `p-${String(i).padStart(2, "0")}`,
        name: `Spieler_${i}`,
        x: 3979 + i * 8,
        z: 2188 + (i % 2) * 8,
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

      const clusterBtn = await waitFor(() => {
        const btn = container.querySelector<HTMLButtonElement>("[data-kind='cluster']")
        expect(btn).not.toBeNull()
        return btn!
      })
      fireEvent.keyDown(window, { key: "Tab" })
      act(() => {
        clusterBtn.focus()
      })

      for (let step = 0; step < 6; step++) {
        const current = container.querySelector<HTMLButtonElement>("[data-kind='cluster']")
        if (!current) break
        fireEvent.click(current)
      }

      await waitFor(() => {
        expect(container.querySelector("[data-kind='cluster']")).toBeNull()
        expect(document.activeElement).not.toBe(document.body)
        expect(document.activeElement?.getAttribute("data-kind")).toBe("player")
        expect(document.activeElement?.classList.contains("map-pin")).toBe(true)
      })
    } finally {
      restoreSse()
    }
  })

  it("pins and highlights a searched player first in a 20-player cluster at a readable middle scale", async () => {
    const restoreSse = installFakeEventSource()
    try {
      mockMatchMedia(false)
      Object.defineProperty(window, "innerWidth", { writable: true, configurable: true, value: 1440 })
      Object.defineProperty(window, "innerHeight", { writable: true, configurable: true, value: 900 })
      vi.spyOn(globalThis, "fetch").mockResolvedValue(
        new Response(JSON.stringify(SAMPLE_WORLD), { status: 200, headers: { "Content-Type": "application/json" } }),
      )

      const twentyStacked: LivePlayer[] = Array.from({ length: 20 }, (_, i) => ({
        id: `p-${String(i).padStart(2, "0")}`,
        name: `Spieler_${String(i).padStart(2, "0")}`,
        x: 3979,
        z: 2188,
        flag: null,
        country: null,
      }))

      render(<MapView />)
      await waitFor(() => {
        expect(FakeEventSource.instances.length).toBeGreaterThan(0)
      })
      act(() => {
        FakeEventSource.instances[0].emit("players", twentyStacked)
      })

      const searchInput = screen.getByRole("combobox", { name: "Suchen" })
      fireEvent.focus(searchInput)
      fireEvent.change(searchInput, { target: { value: "Spieler_19" } })
      fireEvent.keyDown(searchInput, { key: "Enter" })

      await waitFor(() => {
        const tip = screen.getByRole("tooltip")
        expect(tip.classList.contains("show")).toBe(true)
        const rows = tip.querySelectorAll(".map-tooltip-cluster-row")
        expect(rows).toHaveLength(8)
        expect(rows[0].textContent).toContain("Spieler_19")
        expect(rows[0].getAttribute("data-highlighted")).toBe("true")
        expect(tip.textContent).toContain("und 12 weitere")
      })

      // Settled at middle scale (not max scale), so zoom-in button stays enabled.
      expect(screen.getByRole("button", { name: "Vergrößern" }).hasAttribute("disabled")).toBe(false)
    } finally {
      restoreSse()
    }
  })

  it("shows 9 cluster rows directly without 'und 1 weitere' and hides border tag when over half covered", () => {
    const ninePlayers: LivePlayer[] = Array.from({ length: 9 }, (_, i) => ({
      id: `p-${i}`,
      name: `Spieler_${i}`,
      x: 3979,
      z: 2188,
      flag: null,
      country: null,
    }))
    const pinsRef = { current: null }
    const { rerender } = render(
      <MapTooltip
        target={{
          kind: "cluster",
          cluster: { id: "cluster:p-0", x: 3979, z: 2188, players: ninePlayers },
          anchorX: 500,
          anchorY: 400,
          triggerId: "cluster:p-0",
        }}
        viewport={{ x: 3979, z: 2188, scale: 1, width: 1000, height: 800 }}
        spawn={{ x: 3979, z: 2188 }}
        border={null}
        nextBorder={null}
        progress={null}
        pinsRef={pinsRef}
        onPlacedRect={vi.fn<() => void>()}
      />,
    )
    const tip = screen.getByRole("tooltip")
    expect(tip.querySelectorAll(".map-tooltip-cluster-row")).toHaveLength(9)
    expect(tip.textContent).not.toContain("weitere")

    const tenPlayers: LivePlayer[] = [
      ...ninePlayers,
      { id: "p-9", name: "Spieler_9", x: 3979, z: 2188, flag: null, country: null },
    ]
    rerender(
      <MapTooltip
        target={{
          kind: "cluster",
          cluster: { id: "cluster:p-0", x: 3979, z: 2188, players: tenPlayers },
          anchorX: 500,
          anchorY: 400,
          triggerId: "cluster:p-0",
          highlightPlayerId: "p-9",
        }}
        viewport={{ x: 3979, z: 2188, scale: 1, width: 1000, height: 800 }}
        spawn={{ x: 3979, z: 2188 }}
        border={null}
        nextBorder={null}
        progress={null}
        pinsRef={pinsRef}
        onPlacedRect={vi.fn<() => void>()}
      />,
    )
    const rows = tip.querySelectorAll(".map-tooltip-cluster-row")
    expect(rows).toHaveLength(8)
    expect(rows[0].textContent).toContain("Spieler_9")
    expect(rows[0].getAttribute("data-highlighted")).toBe("true")
    expect(tip.textContent).toContain("und 2 weitere")

    // Border tag hides at far zoom when surrounding markers cover more than half of it.
    const border: BorderInfo = {
      name: "Siedlung",
      points: [
        [3779, 1988],
        [4179, 1988],
        [4179, 2388],
        [3779, 2388],
      ],
    }
    const farMobile: Viewport = { x: 3979, z: 2188, scale: 0.093, width: 390, height: 844 }
    const heavyBlockers = new Map<string, SeparationRect>([
      ["spawn", { left: -21, top: -21, right: 21, bottom: 21 }],
      ["north-block", { left: -60, top: -60, right: 60, bottom: -10 }],
      ["south-block", { left: -60, top: 10, right: 60, bottom: 60 }],
    ])
    expect(computeActiveTagPosition(border, farMobile, { x: 3979, z: 2188 }, heavyBlockers, true)).toBeNull()
  })

  it("keeps rail vertices attached to stations when separation shifts a station visually", () => {
    const viewport: Viewport = { x: 3979, z: 2188, scale: 0.4095, width: 390, height: 844 }
    const stations = [{ id: "station-markt", name: "Marktplatz", x: 4012, z: 2202 }]
    const rails: [number, number][][] = [
      [
        [3979, 2030],
        [4012, 2202],
        [4135, 2340],
      ],
    ]
    const offsets = new Map<string, [number, number]>([["station:station-markt", [12.5, 9]]])
    const { container } = render(
      <MapLines
        viewport={viewport}
        border={null}
        nextBorder={null}
        rails={rails}
        stations={stations}
        offsets={offsets}
        onBorderHover={vi.fn<() => void>()}
        onBorderLeave={vi.fn<() => void>()}
      />,
    )
    const railPaths = [...container.querySelectorAll("path")].filter(
      (p) => p.getAttribute("stroke") === "var(--primary-text)",
    )
    expect(railPaths.length).toBeGreaterThan(0)
    const expectedX = (viewport.width / 2 + (4012 - viewport.x) * viewport.scale + 12.5).toFixed(1)
    const expectedY = (viewport.height / 2 + (2202 - viewport.z) * viewport.scale + 9).toFixed(1)
    expect(railPaths[0].getAttribute("d")).toContain(`L${expectedX} ${expectedY}`)
  })
})
