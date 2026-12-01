import { describe, expect, it } from "vitest"
import { hasRecognizedWeekday, recognizedWeekdays } from "@/lib/weekdays"

describe("weekdays", () => {
  it("strips Java whitespace characters and preserves non-breaking spaces and NUL", () => {
    expect(recognizedWeekdays(["\t mon \u001f", "\u2003Friday\u3000", "\u2028sun\u2029"])).toEqual([
      "MONDAY",
      "FRIDAY",
      "SUNDAY",
    ])
    expect(recognizedWeekdays(["\u00a0mon", "\u2007tue", "\u202fwed", "\u0000thu", "\u0085fri", "\ufeffsat"])).toEqual(
      [],
    )
    expect(hasRecognizedWeekday(["\u00a0mon", "\u0000tue"])).toBe(false)
    expect(hasRecognizedWeekday(["\u3000wed\u001c"])).toBe(true)
  })
})
