import { describe, expect, it } from "vitest"

import { recordIndexAt, recordIndicesAt } from "@/components/steward/settings-kit/record-focus"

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

describe("recordIndicesAt", () => {
  it("extracts indices along nested lists and stops where the path ends", () => {
    expect(
      recordIndicesAt("smp/custom-border:worlds.1.polygons.2.corners.3.x", "smp/custom-border", [
        "worlds",
        "polygons",
        "corners",
      ]),
    ).toEqual([1, 2, 3])
    expect(
      recordIndicesAt("smp/custom-border:worlds.1.polygons.2.name", "smp/custom-border", [
        "worlds",
        "polygons",
        "corners",
      ]),
    ).toEqual([1, 2])
    expect(
      recordIndicesAt("smp/custom-border:worlds.0.enabled", "smp/custom-border", ["worlds", "polygons", "corners"]),
    ).toEqual([0])
    expect(
      recordIndicesAt("smp/spawn:protected-areas.2.corners.0.z", "smp/spawn", ["protected-areas", "corners"]),
    ).toEqual([2, 0])
  })

  it("returns undefined when focus does not enter the outermost list", () => {
    expect(recordIndicesAt("smp/border:start-border-diameter", "smp/custom-border", ["worlds"])).toBeUndefined()
    expect(recordIndicesAt("smp/spawn:nordtal-spawn.x", "smp/spawn", ["protected-areas", "corners"])).toBeUndefined()
    expect(recordIndicesAt(undefined, "smp/spawn", ["protected-areas"])).toBeUndefined()
  })
})
