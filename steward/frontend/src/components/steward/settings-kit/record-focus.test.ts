import { describe, expect, it } from "vitest"

import { recordIndexAt } from "@/components/steward/settings-kit/record-focus"

describe("recordIndexAt", () => {
  it("reads the record of the list a focused control belongs to", () => {
    expect(recordIndexAt("smp/wheel:wheel-prizes.12.weight", "smp/wheel", "wheel-prizes")).toBe(12)
    expect(recordIndexAt("smp/milestones:milestones.3.objectives.1.key", "smp/milestones", "milestones")).toBe(3)
  })

  it("names no record for another list, another group, a list's own control or no focus", () => {
    expect(recordIndexAt("smp/wheel:wheel-blocks.0.x", "smp/wheel", "wheel-prizes")).toBeUndefined()
    expect(recordIndexAt("smp/duels:wheel-prizes.0.weight", "smp/wheel", "wheel-prizes")).toBeUndefined()
    expect(recordIndexAt("smp/wheel:wheel-prizes", "smp/wheel", "wheel-prizes")).toBeUndefined()
    expect(recordIndexAt(undefined, "smp/wheel", "wheel-prizes")).toBeUndefined()
  })
})
