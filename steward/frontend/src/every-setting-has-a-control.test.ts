import { readFileSync } from "node:fs"
import { dirname, join } from "node:path"
import { fileURLToPath } from "node:url"
import { describe, expect, it } from "vitest"

import { fieldPaths, GROUP_IDS, settingGroup } from "@/lib/setting-groups"
import { GENERATED_FORM_GROUPS, TOPICS } from "@/lib/settings-registry"

const SRC = dirname(fileURLToPath(import.meta.url))

/** The most groups the generated form may still draw. Lower it with every group a topic takes, never raise it. */
const GENERATED_FORM_LIMIT = 31

// shortcut: hunger-games pending removal, delete exemption when hunger-games is removed
const EXEMPT = (group: string) => group.startsWith("hunger-games/")

function escaped(text: string): string {
  return text.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")
}

/** Whether a topic's source names a field: as a quoted path or key, as a property read or as a property written. */
function names(source: string, field: string): boolean {
  const key = escaped(field.split(".").at(-1) ?? field)
  return new RegExp(`["'\`.]${key}["'\`]|\\.${key}\\b|\\b${key}:|["']${escaped(field)}["']`).test(source)
}

describe("every setting has a control", () => {
  const registered = new Map(TOPICS.flatMap((topic) => Object.keys(topic.fields).map((group) => [group, topic])))

  it("puts every group in one topic, on the shrinking generated-form list or under the Hunger Games exemption", () => {
    const homeless = GROUP_IDS.filter(
      (group) => !registered.has(group) && !GENERATED_FORM_GROUPS.includes(group) && !EXEMPT(group),
    )
    expect(homeless).toEqual([])
    const twice = GENERATED_FORM_GROUPS.filter((group) => registered.has(group) || EXEMPT(group))
    expect(twice).toEqual([])
    const claimed = TOPICS.flatMap((topic) => Object.keys(topic.fields))
    expect(claimed).toEqual([...new Set(claimed)])
  })

  it("lets the generated-form list only shrink", () => {
    expect(new Set(GENERATED_FORM_GROUPS).size).toBe(GENERATED_FORM_GROUPS.length)
    expect(GENERATED_FORM_GROUPS.length).toBeLessThanOrEqual(GENERATED_FORM_LIMIT)
    expect(GENERATED_FORM_GROUPS.filter((group) => !GROUP_IDS.includes(group))).toEqual([])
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
})
