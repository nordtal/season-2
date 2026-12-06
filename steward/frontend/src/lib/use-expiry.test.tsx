import { act, cleanup, renderHook } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { useDeadlineClock } from "@/lib/use-expiry"

afterEach(() => {
  cleanup()
  vi.useRealTimers()
})

describe("useDeadlineClock", () => {
  it("continues scheduling timers for later deadlines after an earlier deadline passes", () => {
    vi.useFakeTimers()
    const base = Date.parse("2026-12-06T12:00:00Z")
    vi.setSystemTime(base)
    const first = new Date(base + 5_000).toISOString()
    const second = new Date(base + 15_000).toISOString()

    const { result } = renderHook(() => useDeadlineClock([first, second]))
    expect(result.current).toBe(base)

    act(() => {
      vi.advanceTimersByTime(5_010)
    })
    expect(result.current).toBeGreaterThanOrEqual(base + 5_000)
    expect(result.current).toBeLessThan(base + 15_000)

    act(() => {
      vi.advanceTimersByTime(10_010)
    })
    expect(result.current).toBeGreaterThanOrEqual(base + 15_000)
  })

  it("ignores already-past deadlines and still fires for a future deadline", () => {
    vi.useFakeTimers()
    const base = Date.parse("2026-12-06T12:00:00Z")
    vi.setSystemTime(base)
    const past = new Date(base - 10_000).toISOString()
    const future = new Date(base + 8_000).toISOString()

    const { result } = renderHook(() => useDeadlineClock([past, future]))
    act(() => {
      vi.advanceTimersByTime(8_010)
    })
    expect(result.current).toBeGreaterThanOrEqual(base + 8_000)
  })
})
