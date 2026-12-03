import { describe, expect, it } from "vitest"
import { nextScheduledRun } from "@/lib/schedule-preview"

describe("next scheduled run", () => {
  const zone = "Europe/Berlin"

  it("uses the schedule's wall clock and advances when its selected time has arrived", () => {
    expect(nextScheduledRun("04:45", ["mon", "THURSDAY"], zone, Date.parse("2026-09-21T02:45Z"))?.toISOString()).toBe(
      "2026-09-24T02:45:00.000Z",
    )
  })

  it("advances a scheduled time through the spring clock change", () => {
    expect(nextScheduledRun("02:30", ["SUN"], zone, Date.parse("2026-03-28T18:00Z"))?.toISOString()).toBe(
      "2026-03-29T01:30:00.000Z",
    )
  })

  it("preserves the current offset during the autumn overlap", () => {
    expect(nextScheduledRun("02:30", ["SUN"], zone, Date.parse("2026-10-25T01:05Z"))?.toISOString()).toBe(
      "2026-10-25T01:30:00.000Z",
    )
  })

  it("omits a preview when the draft has no valid time or weekday", () => {
    const now = Date.parse("2026-09-21T02:45Z")
    expect(nextScheduledRun("", ["MON"], zone, now)).toBeNull()
    expect(nextScheduledRun("25:40", ["MON"], zone, now)).toBeNull()
    expect(nextScheduledRun("04:45", ["bad day"], zone, now)).toBeNull()
  })
})
