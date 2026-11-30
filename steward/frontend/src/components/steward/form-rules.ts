import type { ConfigDocument, ConfigEntry } from "@/lib/api"
import { type Draft, draftSections, draftText } from "@/components/steward/configuration"
import type { SectionValues } from "@/components/steward/repeatable-cards"
import { problemOf } from "@/components/steward/config-controls"
import { type Breach, breaches, type Json, type JsonObject, type Labelled, unread } from "@/lib/setting-rules"

/** A group as the evaluator reads it: the schema the entries describe, the values the draft leaves, the skipped paths. */
export type RuleTree = { schema: Labelled; values: JsonObject; skipped: Set<string> }

/**
 * A typed text as the save converts it. A text the field's type cannot read is marked so no rule judges it: the
 * field already shows its type, and the save refuses it.
 */
function typed(text: string, entry: ConfigEntry): Json {
  if (problemOf(entry, text) !== null) return unread()
  const stripped = text.trim()
  if (entry.type === "INTEGER" || entry.type === "DECIMAL") {
    const number = Number(stripped)
    return stripped === "" || Number.isNaN(number) ? unread() : number
  }
  if (entry.type === "BOOLEAN") return stripped === "true"
  return text
}

function nodeOf(entry: ConfigEntry): Labelled {
  const node: Labelled = {
    kind: entry.kind === "SECTIONS" ? "LIST" : entry.kind,
    label: entry.label || entry.key,
    rules: entry.rules,
    appliesWhen: entry.appliesWhen,
  }
  if (entry.kind === "SECTIONS") {
    const template = entry.template ?? []
    node.children = Object.fromEntries(template.map((field) => [field.key, nodeOf(field)]))
    node.order = template.map((field) => field.key)
  }
  return node
}

function strings(value: SectionValues[string] | undefined): string[] {
  return Array.isArray(value) ? value.filter((item): item is string => typeof item === "string") : []
}

function sectionsIn(value: SectionValues[string] | undefined): SectionValues[] {
  return Array.isArray(value)
    ? value.filter((item): item is SectionValues => typeof item === "object" && item !== null)
    : []
}

function sectionJson(template: ConfigEntry[], section: SectionValues): JsonObject {
  const values: JsonObject = {}
  for (const field of template) {
    const held = section[field.key]
    if (field.kind === "SECTIONS") {
      values[field.key] = sectionsIn(held).map((nested) => sectionJson(field.template ?? [], nested))
    } else if (field.kind === "LIST") {
      values[field.key] = strings(held).map((item) => typed(item, field))
    } else if (field.kind === "SCALAR") {
      values[field.key] = typed(typeof held === "string" ? held : "", field)
    }
  }
  return values
}

function valueOf(entry: ConfigEntry, draft: Draft): Json {
  if (entry.kind === "SECTIONS") {
    return draftSections(draft, entry).map((section) => sectionJson(entry.template ?? [], section))
  }
  if (entry.kind === "LIST") {
    const raw = draft[entry.path]
    const items = Array.isArray(raw) && raw.every((item) => typeof item === "string") ? raw : (entry.items ?? [])
    return items.map((item) => typed(item, entry))
  }
  return typed(draftText(draft, entry), entry)
}

/**
 * Builds the group from its entries and the draft over them. A secret and a value the environment holds are
 * skipped, because the form does not know them.
 */
export function ruleTree(document: ConfigDocument, draft: Draft): RuleTree {
  const schema: Labelled = { kind: "MAP", label: "", children: {}, order: [] }
  const values: JsonObject = {}
  const nodes = new Map<string, { node: Labelled; values: JsonObject }>([["", { node: schema, values }]])
  const skipped = new Set<string>()
  for (const entry of document.entries) {
    const cut = entry.path.lastIndexOf(".")
    const parent = nodes.get(cut < 0 ? "" : entry.path.slice(0, cut))
    if (parent === undefined) continue
    const node = nodeOf(entry)
    parent.node.children = { ...parent.node.children, [entry.key]: node }
    parent.node.order = [...(parent.node.order ?? []), entry.key]
    if (entry.secret || entry.environmentOverridden) skipped.add(entry.path)
    if (entry.kind === "MAP") {
      const nested: JsonObject = {}
      node.children = {}
      node.order = []
      parent.values[entry.key] = nested
      nodes.set(entry.path, { node, values: nested })
    } else if (!entry.secret) {
      parent.values[entry.key] = valueOf(entry, draft)
    }
  }
  return { schema, values, skipped }
}

/** Every breach of the declared rules in the group the draft leaves. */
export function formBreaches(tree: RuleTree): Breach[] {
  return breaches(tree.schema, tree.values, tree.skipped)
}
