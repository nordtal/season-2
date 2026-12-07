import { describe, expect, it } from "vitest"

import { computeRowLayout, indexAtOffset, ROW_GAP, SECTION_GAP } from "@/components/steward/translations-list-parts"

describe("translations-list-parts layout helpers", () => {
  it("computes empty layout as zero height", () => {
    expect(computeRowLayout([], 32)).toEqual({ rowTops: [], totalHeight: 0 })
  })

  it("places section clearance around headers, row gap between items, and trailing clearance", () => {
    const rows = [
      { kind: "section" as const },
      { kind: "item" as const },
      { kind: "item" as const },
      { kind: "section" as const },
      { kind: "item" as const },
    ]
    const layout = computeRowLayout(rows, 32)
    expect(layout.rowTops).toEqual([
      0,
      32 + SECTION_GAP,
      32 + SECTION_GAP + 32 + ROW_GAP,
      32 + SECTION_GAP + 32 + ROW_GAP + 32 + SECTION_GAP,
      32 + SECTION_GAP + 32 + ROW_GAP + 32 + SECTION_GAP + 32 + SECTION_GAP,
    ])
    expect(layout.totalHeight).toBe(layout.rowTops[4] + 32 + SECTION_GAP)
  })

  it("finds the last row starting at or before a scroll offset via binary search", () => {
    expect(indexAtOffset([], 50)).toBe(0)
    const { rowTops } = computeRowLayout(
      [{ kind: "section" }, { kind: "item" }, { kind: "item" }, { kind: "section" }, { kind: "item" }],
      32,
    )
    // rowTops = [0, 36, 70, 106, 142]
    expect(indexAtOffset(rowTops, -10)).toBe(0)
    expect(indexAtOffset(rowTops, 0)).toBe(0)
    expect(indexAtOffset(rowTops, 35)).toBe(0)
    expect(indexAtOffset(rowTops, 36)).toBe(1)
    expect(indexAtOffset(rowTops, 69)).toBe(1)
    expect(indexAtOffset(rowTops, 70)).toBe(2)
    expect(indexAtOffset(rowTops, 141)).toBe(3)
    expect(indexAtOffset(rowTops, 142)).toBe(4)
    expect(indexAtOffset(rowTops, 999)).toBe(4)
  })
})
