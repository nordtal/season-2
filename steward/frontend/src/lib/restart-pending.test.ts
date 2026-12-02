import { describe, expect, it } from "vitest"

import { restartPending, START_UNKNOWN } from "@/lib/restart-pending"

describe("restartPending", () => {
  const started = "2026-12-02T10:00:00Z"

  it("holds while the container still runs on the start it saw at the save", () => {
    expect(restartPending(started, started)).toBe(true)
    expect(restartPending(started, undefined)).toBe(true)
  })

  it("ends once the container started again, whatever the browser clock says", () => {
    expect(restartPending(started, "2026-12-02T10:05:00Z")).toBe(false)
    expect(restartPending(started, "2026-12-02T09:55:00Z")).toBe(false)
  })

  it("holds while the start at the save is not read yet", () => {
    expect(restartPending(START_UNKNOWN, started)).toBe(true)
  })

  it("ends at the first start after a save while the container did not run", () => {
    expect(restartPending("", undefined)).toBe(true)
    expect(restartPending("", started)).toBe(false)
  })

  it("is off without a save that waits", () => {
    expect(restartPending(undefined, undefined)).toBe(false)
  })
})
