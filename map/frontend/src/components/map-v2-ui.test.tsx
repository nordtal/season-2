import { readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"
import { act, render } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"
import type { BorderInfo, Viewport, WorldDocument } from "@/lib/types"
import { computeActiveTagPosition, computeNextTagPosition } from "./map-markers"
import { MapSearch } from "./map-search"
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
    name: "400 \u00d7 400",
    points: [
      [3779, 1988],
      [4179, 1988],
      [4179, 2388],
      [3779, 2388],
    ],
  },
  nextBorder: null,
  progress: null,
  icons: null,
  npcs: [],
  stations: [],
  rails: [],
}

describe("v2 search logo, mobile bottom bar and border tags", () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it("renders a 22x22 logo inside the aligned icon slot and docks mobile search upward at the bottom", () => {
    const inputRef = { current: null }
    const { container } = render(
      <MapSearch
        inputRef={inputRef}
        spawn={{ x: 3979, z: 2188 }}
        npcs={[]}
        stations={[]}
        players={[]}
        onSelect={vi.fn<() => void>()}
      />,
    )

    const logoSlot = container.querySelector(".map-search-logo-slot")
    expect(logoSlot).not.toBeNull()
    const logo = logoSlot?.querySelector<HTMLImageElement>("img.map-search-logo")
    expect(logo?.getAttribute("width")).toBe("22")
    expect(logo?.getAttribute("height")).toBe("22")

    const css = readFileSync(path.join(srcDir, "index.css"), "utf8")
    const html = readFileSync(path.join(srcDir, "..", "index.html"), "utf8")
    expect(html).toContain("viewport-fit=cover")
    expect(css).toMatch(/\.map-search-logo\s*\{[^}]*width:\s*22px;[^}]*height:\s*22px;[^}]*border-radius:\s*5px;/)
    expect(css).toMatch(
      /@media\s*\(max-width:\s*767px\)[\s\S]*\.map-search-bar\s*\{[^}]*flex-direction:\s*column-reverse;[^}]*bottom:\s*max\(calc\(12px \+ var\(--map-kb-inset, 0px\)\),\s*env\(safe-area-inset-bottom\)\);/,
    )
    expect(css).toMatch(
      /@media\s*\(max-width:\s*767px\)[\s\S]*\.map-search-logo\s*\{[^}]*width:\s*24px;[^}]*height:\s*24px;[^}]*border-radius:\s*6px;/,
    )
    const mobileBlock = css.slice(css.indexOf("@media (max-width: 767px)"))
    const mobileListMatch = /\.map-search-list\s*\{([^}]*)\}/.exec(mobileBlock)
    expect(mobileListMatch).not.toBeNull()
    expect(mobileListMatch![1]).toContain("margin-bottom: 8px;")
    expect(mobileListMatch![1]).not.toContain("border-bottom")
    expect(mobileBlock).toMatch(
      /\.map-stage:has\(\.map-search-input\[aria-expanded="true"\]\)\s*\.map-zoom\s*\{[^}]*visibility:\s*hidden;/,
    )
    expect(css).toMatch(
      /@media\s*\(max-width:\s*767px\)[\s\S]*\.map-zoom\s*\{[^}]*bottom:\s*calc\(max\(calc\(12px \+ var\(--map-kb-inset, 0px\)\),\s*env\(safe-area-inset-bottom\)\)\s*\+\s*60px\);/,
    )
  })

  it("places the next border tag on a visible left or right edge when top and bottom edges are offscreen", () => {
    const foothold: BorderInfo = {
      name: "100 \u00d7 100",
      points: [
        [3929, 2138],
        [4029, 2138],
        [4029, 2238],
        [3929, 2238],
      ],
    }
    // Default departure view on 1440x900 places foothold vertical edges at X 270 and 1170 while top and bottom are offscreen.
    const departureView: Viewport = { x: 3979, z: 2188, scale: 9, width: 1440, height: 900 }
    const pos = computeNextTagPosition(foothold, departureView, null)
    expect(pos).not.toBeNull()
    expect(pos![0] === 1170 || pos![0] === 270).toBe(true)
    expect(pos![1]).toBeGreaterThanOrEqual(20)
    expect(pos![1]).toBeLessThanOrEqual(878)
  })

  it("updates --map-kb-inset from visualViewport resize events for mobile virtual keyboards", async () => {
    const listeners = new Map<string, Set<() => void>>()
    const fakeVisualViewport = {
      height: window.innerHeight,
      offsetTop: 0,
      scale: 1,
      addEventListener: (type: string, cb: () => void) => {
        const set = listeners.get(type) ?? new Set<() => void>()
        set.add(cb)
        listeners.set(type, set)
      },
      removeEventListener: (type: string, cb: () => void) => {
        listeners.get(type)?.delete(cb)
      },
    }
    const originalVv = Object.getOwnPropertyDescriptor(window, "visualViewport")
    Object.defineProperty(window, "visualViewport", { configurable: true, value: fakeVisualViewport })
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify(SAMPLE_WORLD), { status: 200, headers: { "Content-Type": "application/json" } }),
    )

    try {
      const { unmount } = render(<MapView />)
      expect(document.documentElement.style.getPropertyValue("--map-kb-inset")).toBe("0px")

      act(() => {
        fakeVisualViewport.height = window.innerHeight - 300
        for (const cb of listeners.get("resize") ?? []) cb()
      })
      expect(document.documentElement.style.getPropertyValue("--map-kb-inset")).toBe("300px")

      unmount()
      expect(document.documentElement.style.getPropertyValue("--map-kb-inset")).toBe("")
    } finally {
      if (originalVv) {
        Object.defineProperty(window, "visualViewport", originalVv)
      } else {
        Reflect.deleteProperty(window, "visualViewport")
      }
    }
  })

  it("avoids the bottom search bar on mobile and the top-left search bar on desktop for border tags", () => {
    const border: BorderInfo = {
      name: "400 \u00d7 400",
      points: [
        [3779, 1988],
        [4179, 1988],
        [4179, 2388],
        [3779, 2388],
      ],
    }
    const spawn = { x: 3979, z: 2188 }

    // On mobile (width 390, height 844), north border edge at y=40 is clear (search bar is at the bottom).
    const mobileNearTop: Viewport = { x: 3979, z: 2370, scale: 1, width: 390, height: 844 }
    const topPos = computeActiveTagPosition(border, mobileNearTop, spawn, new Map(), true)
    expect(topPos).not.toBeNull()
    expect(topPos![1]).toBeCloseTo(40, 1)

    // On mobile, when north is offscreen and south sits inside the bottom 72px bar, the tag uses a side edge above the bar.
    const mobileNearBottom: Viewport = { x: 3979, z: 2010, scale: 1, width: 390, height: 844 }
    const mobileBottomBlocked: Viewport = { x: 3979, z: 2010, scale: 2, width: 390, height: 844 }
    const avoidBottomPos = computeActiveTagPosition(border, mobileBottomBlocked, spawn, new Map(), true)
    expect(avoidBottomPos).not.toBeNull()
    expect(avoidBottomPos![1]).toBeLessThan(844 - 72)
    expect(computeActiveTagPosition(border, mobileNearBottom, spawn, new Map(), true)).not.toBeNull()

    // On desktop, north edge at y=38 runs straight through the top-left search bar (x<=332, y<=68).
    const desktopNearTopLeft: Viewport = { x: 4520, z: 2400, scale: 1, width: 1440, height: 900 }
    const desktopPos = computeActiveTagPosition(border, desktopNearTopLeft, spawn, new Map(), false)
    expect(desktopPos).not.toBeNull()
    const hitsTopLeft = desktopPos![0] < 332 + 40 && desktopPos![1] < 68 + 14
    expect(hitsTopLeft).toBe(false)
  })
})
