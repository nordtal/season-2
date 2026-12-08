import { afterEach, describe, expect, it, vi } from "vitest"

import { prefersReducedMotion, scrollBehavior } from "@/lib/motion"

function mockReducedMotion(matches: boolean) {
  vi.stubGlobal(
    "matchMedia",
    vi.fn((query: string) => ({
      matches: query === "(prefers-reduced-motion: reduce)" ? matches : false,
      media: query,
      onchange: null,
      addListener: vi.fn<() => void>(),
      removeListener: vi.fn<() => void>(),
      addEventListener: vi.fn<() => void>(),
      removeEventListener: vi.fn<() => void>(),
      dispatchEvent: vi.fn<() => boolean>(() => false),
    })),
  )
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe("motion helpers", () => {
  it("returns smooth scrolling when reduced motion is off", () => {
    mockReducedMotion(false)
    expect(prefersReducedMotion()).toBe(false)
    expect(scrollBehavior()).toBe("smooth")
  })

  it("returns auto scrolling when reduced motion is on", () => {
    mockReducedMotion(true)
    expect(prefersReducedMotion()).toBe(true)
    expect(scrollBehavior()).toBe("auto")
  })
})
