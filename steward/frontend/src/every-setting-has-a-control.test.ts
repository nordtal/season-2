import { readFileSync } from "node:fs"
import { dirname, join } from "node:path"
import { fileURLToPath } from "node:url"
import { describe, expect, it } from "vitest"

import { fieldPaths, GROUP_IDS, settingGroup } from "@/lib/setting-groups"
import { TOPICS } from "@/lib/settings-registry"

const SRC = dirname(fileURLToPath(import.meta.url))

function escaped(text: string): string {
  return text.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")
}

/**
 * Whether a topic's source names a control for `field`:
 * - a non-list path must appear verbatim in quotes (or split by a loop prefix like `path` + `.axis` / `tier` + `hours.${tier}`),
 * - a list-record path must name every enclosing list segment and its leaf key in a control or path reference.
 */
function names(source: string, field: string): boolean {
  if (!field.includes("*")) {
    return new RegExp(`["']${escaped(field)}["']`).test(source)
  }
  const segments = field.split(".*.")
  const leaf = segments.at(-1) ?? field
  const parents = segments.slice(0, -1)
  const hasParent = (segment: string) => {
    const quoted = escaped(segment)
    return new RegExp(`["'\`.]${quoted}["'\`.]|\\.${quoted}\\b`).test(source)
  }
  const key = escaped(leaf)
  // Require the leaf to appear in a path string or control binding (e.g. `at("key")`, `.key`, `"key"`), not just a type/comment.
  const hasLeaf = new RegExp(`["'\`.]${key}["'\`]|\\$\\{[^}]+\\}\\.${key}\\b|["']${key}["']`).test(source)
  return parents.every(hasParent) && hasLeaf
}

describe("every setting has a control", () => {
  const registered = new Map(TOPICS.flatMap((topic) => Object.keys(topic.fields).map((group) => [group, topic])))

  it("puts every setting group in exactly one hand-crafted topic with no generated-form fallback", () => {
    const homeless = GROUP_IDS.filter((group) => !registered.has(group))
    expect(homeless).toEqual([])
    const claimed = TOPICS.flatMap((topic) => Object.keys(topic.fields))
    expect(claimed).toEqual([...new Set(claimed)])
  })

  it("registers every field of a topic's groups, and no field the spec lacks", () => {
    for (const topic of TOPICS) {
      for (const group of GROUP_IDS) {
        const fields = topic.fields[group]
        if (fields === undefined) continue
        expect([...fields].toSorted(), `${topic.id} ${group}`).toEqual(
          fieldPaths(settingGroup(group).schema).toSorted(),
        )
      }
    }
  })

  it("finds a control for every registered field in its topic's source", () => {
    for (const topic of TOPICS) {
      const source = readFileSync(join(SRC, topic.source), "utf8")
      const missing = Object.values(topic.fields)
        .flatMap((fields) => fields ?? [])
        .filter((field) => !names(source, field))
      expect({ source: topic.source, missing }).toEqual({ source: topic.source, missing: [] })
    }
  })

  it("rejects a missing nested non-list path even when a list record reuses the same leaf name", () => {
    const borderSource = readFileSync(join(SRC, "components/steward/settings-topics/border.tsx"), "utf8")
    const withoutCentreX = borderSource.replaceAll("border-centre.x", "removed")
    expect(names(withoutCentreX, "border-centre.x")).toBe(false)
    expect(names(withoutCentreX, "worlds.*.polygons.*.corners.*.x")).toBe(true)
  })
})
