import { describe, expect, it } from "vitest"

import type { JsonObject } from "@/lib/setting-rules"
import { documentOf } from "@/lib/setting-fixtures"
import { fieldId, fieldPaths, leafOf, leafPaths, nodeAt, put, settingGroup, valuesOf } from "@/lib/setting-groups"

describe("a setting group's values", () => {
  it("reads numbers, switches and nested lists of records from a document as their types", () => {
    const group = settingGroup("smp/custom-border")
    const worlds = [
      {
        world: "nordtal",
        enabled: true,
        polygons: [
          {
            name: "Spawn",
            corners: [
              { x: 500, z: 500 },
              { x: 900, z: -20 },
            ],
          },
        ],
      },
    ]
    expect(valuesOf(group, documentOf("smp/custom-border", { worlds }))).toEqual({ worlds })
  })

  it("reads a nested group by the dotted path of each value and keeps the default of a value the document lacks", () => {
    const group = settingGroup("smp/border")
    const document = documentOf("smp/border", { "border-centre": { x: 12, z: -7 } })
    const { "end-border-diameter": _omitted, ...rest } = document.values
    const lacking = { ...document, values: rest }
    const values = valuesOf(group, lacking)
    expect(values["border-centre"]).toEqual({ x: 12, z: -7 })
    expect(values["end-border-diameter"]).toBe(group.defaults["end-border-diameter"])
  })
})

describe("a setting group's paths", () => {
  it("names a list as one value to save and each field of its records as a control", () => {
    const schema = settingGroup("smp/boards").schema
    expect(leafPaths(schema)).toEqual(["boards"])
    expect(fieldPaths(schema)).toEqual([
      "boards.*.kind",
      "boards.*.world",
      "boards.*.x",
      "boards.*.y",
      "boards.*.z",
      "boards.*.yaw",
    ])
  })

  it("finds a record field's node past the entry's index, and the value its change saves", () => {
    const schema = settingGroup("smp/custom-border").schema
    expect(nodeAt(schema, "worlds.0.polygons.2.corners.1.x")?.type).toBe("INTEGER")
    expect(leafOf(schema, "worlds.0.polygons.2.corners.1.x")).toBe("worlds")
    expect(leafOf(settingGroup("smp/border").schema, "border-centre.x")).toBe("border-centre.x")
    expect(fieldId("smp/border", "border-centre.x")).toBe("smp/border:border-centre.x")
  })
})

describe("writing a dotted setting path", () => {
  it.each(["__proto__.guard", "constructor.prototype.guard", "nested.prototype", "nested.__proto__"])(
    "leaves the settings object and its prototype untouched for %s",
    (path) => {
      const values = { nested: {} }
      expect(put(values, path, true)).toEqual({ nested: {} })
      expect(Object.hasOwn(Object.prototype, "guard")).toBe(false)
    },
  )

  it("creates an own branch instead of editing an inherited object", () => {
    const inherited = { shared: { keep: true } }
    const values: JsonObject = {}
    Object.setPrototypeOf(values, inherited)
    put(values, "shared.value", 42)
    expect(Object.hasOwn(values, "shared")).toBe(true)
    expect(values.shared).toEqual({ value: 42 })
    expect(inherited.shared).toEqual({ keep: true })
  })
})
