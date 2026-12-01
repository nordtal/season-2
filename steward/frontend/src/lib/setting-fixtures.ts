import type { ConfigDocument, ConfigEntry } from "@/lib/api"
import { settingGroup, valueAt, type GroupId, type SettingNode } from "@/lib/setting-groups"
import type { Json, JsonObject } from "@/lib/setting-rules"

function textOf(value: Json | undefined): string {
  return typeof value === "string" ? value : value === undefined ? "" : JSON.stringify(value)
}

function entryOf(node: SettingNode, key: string, path: string, value: Json | undefined): ConfigEntry {
  const base: ConfigEntry = {
    path,
    key,
    label: node.label,
    explanation: node.explanation,
    noExplanationNeeded: true,
    kind: node.kind === "LIST" ? (node.order === undefined ? "LIST" : "SECTIONS") : "SCALAR",
    type: node.type ?? "STRING",
    editable: true,
    secret: node.secret,
    environmentOverridden: false,
    filled: true,
  }
  if (base.kind === "SCALAR") return { ...base, value: textOf(value) }
  if (base.kind === "LIST") return { ...base, items: (Array.isArray(value) ? value : []).map(textOf) }
  const records = Array.isArray(value) ? value : []
  return {
    ...base,
    sections: records.map((record) =>
      (node.order ?? []).flatMap((field) => {
        const child = node.children?.[field]
        return child === undefined ? [] : [entryOf(child, field, field, valueAt(record, field))]
      }),
    ),
  }
}

function entriesOf(node: SettingNode, values: Json, prefix: string): ConfigEntry[] {
  return (node.order ?? []).flatMap((key) => {
    const child = node.children?.[key]
    if (child === undefined || child.secret) return []
    const path = prefix === "" ? key : `${prefix}.${key}`
    const value = valueAt(values, key)
    return child.kind === "MAP" ? entriesOf(child, value ?? {}, path) : [entryOf(child, key, path, value)]
  })
}

/** A group's document as Steward answers it, holding the group's defaults with `values` over them. */
export function documentOf(id: GroupId, values: JsonObject = {}, revision = "r1"): ConfigDocument {
  const group = settingGroup(id)
  return {
    service: group.service,
    name: group.name,
    path: id,
    label: group.name,
    live: group.live,
    readable: true,
    writable: true,
    revision,
    entries: entriesOf(group.schema, { ...group.defaults, ...values }, ""),
  }
}
