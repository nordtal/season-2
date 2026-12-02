import { describe, expect, it } from "vitest"

import { restartPending } from "@/lib/restart-pending"

describe("restartPending", () => {
  const saved = "2026-12-02T10:00:00Z"

  it("holds from the save until the service starts again", () => {
    expect(restartPending(saved, "2026-12-01T08:00:00Z")).toBe(true)
    expect(restartPending(saved, undefined)).toBe(true)
    expect(restartPending(saved, "2026-12-02T10:05:00Z")).toBe(false)
  })

  it("is off without a save that waits", () => {
    expect(restartPending(undefined, undefined)).toBe(false)
  })
})
