import { renderHook } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { atMost, useTier } from "@/lib/viewport"

afterEach(() => {
  window.innerWidth = 1920
})

describe("useTier", () => {
  it.each([
    [390, "phone"],
    [767, "phone"],
    [768, "tablet"],
    [1023, "tablet"],
    [1024, "laptop"],
    [1279, "laptop"],
    [1280, "desktop"],
    [1599, "desktop"],
    [1600, "wide"],
  ])("puts a %i px window in the %s tier", (width, tier) => {
    window.innerWidth = width
    expect(renderHook(() => useTier()).result.current).toBe(tier)
  })

  it("orders the tiers from the narrowest", () => {
    expect(atMost("phone", "tablet")).toBe(true)
    expect(atMost("tablet", "tablet")).toBe(true)
    expect(atMost("laptop", "tablet")).toBe(false)
  })
})
