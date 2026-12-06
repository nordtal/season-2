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
/** The fields a location summary row edits, bound by `settingLocation(group, "base", shape)`. */
const LOCATION_KEYS = new Set(["world", "x", "y", "z", "yaw", "pitch"])

/** Whether `source` binds the location record at `base`, a quoted path or one of a list by its index. */
function boundLocation(source: string, base: string, leaf: string): boolean {
  if (!LOCATION_KEYS.has(leaf)) return false
  return new RegExp(`settingLocation\\(\\s*\\w+,\\s*["'\`]${base}["'\`]`).test(source)
}

function names(source: string, field: string): boolean {
  if ((field === "view-distance" || field === "simulation-distance") && /<DistancesSection\b/.test(source)) {
    return true
  }
  if (!field.includes("*")) {
    const dot = field.lastIndexOf(".")
    if (dot > 0 && boundLocation(source, escaped(field.slice(0, dot)), field.slice(dot + 1))) return true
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
  // Require the leaf to appear in an actual control binding or path builder, never a bare property read or object literal.
  const boundCall = new RegExp(`\\b(?:at|field|amount|axis|coord|pathOf|sub|entryPath)\\(\\s*["']${key}["']`)
  const boundTemplate = new RegExp(`(?:\\$\\{[^}]+\\}|\\.\\d+)\\.${key}\\b`)
  const boundPathProp = new RegExp(`\\bpath\\s*=\\s*["'][^"']*\\.${key}["']`)
  const boundFieldId = new RegExp(`\\bfieldId\\([^\\n)]*\\.${key}["'\`]`)
  const boundWrite = new RegExp(`\\.write\\([^\\n)]*\\.${key}["'\`]`)
  const boundPlanCorner =
    parents.at(-1) === "corners" && (leaf === "x" || leaf === "z") && /(?:<PlanView|<AreaPlanEditor)\b/.test(source)
  const boundAddPicker =
    /<AddPicker\b/.test(source) &&
    new RegExp(
      `\\.node\\(\\s*["'\`]${escaped(parents.at(-1) ?? "")}\\.${key}["'\`]|\\.node\\(\`\\$\\{[^}]+\\}\\.${key}\`\\)|onPick=\\{\\s*\\(?\\s*${key}\\b`,
    ).test(source)
  const loopVar = new RegExp(`\\[[^\\]]*["']${key}["'][^\\]]*\\][^\\n]*\\.map\\(\\s*\\(?\\s*([a-zA-Z_]\\w*)\\b`).exec(
    source,
  )?.[1]
  const boundLoop =
    loopVar !== undefined &&
    new RegExp(`(?:\\.write|fieldId|path\\s*=)[^\\n]*\\$\\{${escaped(loopVar)}\\}`).test(source)
  const hasLeaf =
    boundCall.test(source) ||
    boundTemplate.test(source) ||
    boundPathProp.test(source) ||
    boundFieldId.test(source) ||
    boundWrite.test(source) ||
    boundPlanCorner ||
    boundAddPicker ||
    boundLocation(
      source,
      `${parents.map(escaped).join("\\.(?:\\d+|\\$\\{[^}]+\\})\\.")}\\.(?:\\d+|\\$\\{[^}]+\\})`,
      leaf,
    ) ||
    boundLoop
  return parents.every(hasParent) && hasLeaf
}

describe("every setting has a control", () => {
  it("gives each field of a setting group to exactly one topic in settings-registry.ts", () => {
    const owners = new Map<string, string[]>()
    for (const topic of TOPICS) {
      for (const [group, fields] of Object.entries(topic.fields)) {
        for (const field of fields ?? []) {
          const key = `${group}:${field}`
          owners.set(key, [...(owners.get(key) ?? []), topic.id])
        }
      }
    }
    expect([...owners.entries()].filter(([, list]) => list.length > 1)).toEqual([])
  })

  it("registers every field of every setting group, and no field the spec lacks", () => {
    for (const group of GROUP_IDS) {
      const claimed = TOPICS.flatMap((topic) => topic.fields[group] ?? [])
      expect({ group, claimed: claimed.toSorted() }).toEqual({
        group,
        claimed: fieldPaths(settingGroup(group).schema).toSorted(),
      })
    }
  })

  it("finds a control for every registered field in its topic's source", () => {
    for (const topic of TOPICS) {
      const files = [topic.source, ...(topic.extraSources ?? [])]
      const source = files.map((file) => readFileSync(join(SRC, file), "utf8")).join("\n")
      const auto = new Set(Object.values(topic.autoManaged ?? {}).flatMap((fields) => fields ?? []))
      const missing = Object.values(topic.fields)
        .flatMap((fields) => fields ?? [])
        .filter((field) => !auto.has(field) && !names(source, field))
      expect({ source: topic.source, missing }).toEqual({ source: topic.source, missing: [] })
    }
  })

  it("rejects a missing nested non-list path even when a list record reuses the same leaf name", () => {
    const borderSource = readFileSync(join(SRC, "components/steward/settings-topics/border.tsx"), "utf8")
    const withoutCentreX = borderSource.replaceAll("border-centre.x", "removed")
    expect(names(withoutCentreX, "border-centre.x")).toBe(false)
    expect(names(withoutCentreX, "worlds.*.polygons.*.corners.*.x")).toBe(true)
  })

  it("rejects a list-record field whose control is removed even when reads or defaults still name the property", () => {
    const onboarding = readFileSync(join(SRC, "components/steward/settings-topics/discord-onboarding.tsx"), "utf8")
    const withoutKeyControl = onboarding.replace('path={at("key")}', 'path={at("other")}')
    expect(names(withoutKeyControl, "countries.*.key")).toBe(false)
    expect(names(onboarding, "countries.*.key")).toBe(true)
  })
})
