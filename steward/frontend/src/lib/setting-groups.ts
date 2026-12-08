/**
 * Every setting group as its spec declares it: the schema, the defaults and the values a group's document holds, read
 * from `settings.gen.json`. A renamed field changes `SettingValues`, so a UI that still names it stops compiling.
 */
import type { ConfigDocument, ConfigReference, Shape } from "@/lib/api"
import packaged from "@/lib/settings.gen.json"
import type { SettingValues } from "@/lib/settings.gen"
import type { Json, JsonObject, Labelled } from "@/lib/setting-rules"

export type GroupId = keyof SettingValues

export type SettingChoices = { values: string[]; strict: boolean; names?: string; icons?: string[] }

/** One node of a group's schema: a value, a list or a nested group, with its label and rules. */
export type SettingNode = Labelled & {
  explanation: string
  /** Optional guidance behind the field's help button. Absent from a schema written before help existed. */
  help?: string
  secret: boolean
  type?: "STRING" | "INTEGER" | "DECIMAL" | "BOOLEAN" | null
  choices?: SettingChoices | null
  refers?: ConfigReference
  position?: Shape
  /** The values a new entry of a list of records starts from. */
  defaults?: JsonObject
  children?: Record<string, SettingNode>
}

export type SettingGroup = { service: string; name: string; live: boolean; schema: SettingNode; defaults: JsonObject }

function isGroups(value: unknown): value is Record<GroupId, SettingGroup> {
  return typeof value === "object" && value !== null
}

const GROUPS: Record<GroupId, SettingGroup> = (() => {
  const read: unknown = packaged
  if (!isGroups(read)) throw new Error("settings.gen.json holds no groups")
  return read
})()

export function isGroupId(id: string): id is GroupId {
  return Object.hasOwn(GROUPS, id)
}

export const GROUP_IDS: GroupId[] = Object.keys(GROUPS).filter(isGroupId)

export function settingGroup(id: GroupId): SettingGroup {
  return GROUPS[id]
}

type LeafOf<T> = {
  [K in keyof T & string]: T[K] extends readonly unknown[] ? K : T[K] extends object ? `${K}.${LeafOf<T[K]>}` : K
}[keyof T & string]

/** The dotted path of a value of a group. A list is one value, and a nested group is walked. */
export type SettingPath<G extends GroupId> = LeafOf<SettingValues[G]>

type At<T, P extends string> = P extends `${infer K}.${infer R}`
  ? K extends keyof T
    ? At<T[K], R>
    : never
  : P extends keyof T
    ? T[P]
    : never

export type SettingValue<G extends GroupId, P extends SettingPath<G>> = At<SettingValues[G], P>

/** The paths of a group whose value is a `V`, so a number field cannot name a text. */
export type PathsOf<G extends GroupId, V> = {
  [P in SettingPath<G>]: SettingValue<G, P> extends V ? P : never
}[SettingPath<G>]

/** The schema node at a control's path, where a number or `*` is a list's entry and names no node. */
export function nodeAt(schema: SettingNode, path: string): SettingNode | undefined {
  let node: SettingNode | undefined = schema
  for (const segment of path.split(".")) {
    if (/^(\d+|\*)$/.test(segment)) continue
    node = node?.children?.[segment]
  }
  return node
}

/** The value at a control's path of `values`, where a number indexes a list. */
export function valueAt(values: Json, path: string): Json | undefined {
  let value: Json | undefined = values
  for (const segment of path.split(".")) {
    if (Array.isArray(value)) value = value[Number(segment)]
    else if (typeof value === "object" && value !== null) value = value[segment]
    else return undefined
  }
  return value
}

/** Every value's dotted path of a schema, in order. A secret is left out, because Steward never reads one. */
export function leafPaths(schema: SettingNode, prefix = ""): string[] {
  const paths: string[] = []
  for (const key of schema.order ?? []) {
    const child = schema.children?.[key]
    if (child === undefined || child.secret) continue
    const path = prefix === "" ? key : `${prefix}.${key}`
    if (child.kind === "MAP") paths.push(...leafPaths(child, path))
    else paths.push(path)
  }
  return paths
}

/** Every field of a group as a control addresses it: a value, and each field of a list's record under `list.*`. */
export function fieldPaths(schema: SettingNode, prefix = ""): string[] {
  const paths: string[] = []
  for (const key of schema.order ?? []) {
    const child = schema.children?.[key]
    if (child === undefined || child.secret) continue
    const path = prefix === "" ? key : `${prefix}.${key}`
    if (child.kind === "MAP") paths.push(...fieldPaths(child, path))
    else if (child.kind === "LIST" && child.order !== undefined) paths.push(...fieldPaths(child, `${path}.*`))
    else paths.push(path)
  }
  return paths
}

/** Answers whether `value` is a JSON object, not an array or null. */
export function isJsonObject(value: unknown): value is JsonObject {
  return typeof value === "object" && value !== null && !Array.isArray(value)
}

/** A reset records the default the user saw so the server can refuse if that default changes. */
export function isSettingReset(edit: Json): edit is { reset: Json } {
  return isJsonObject(edit) && Object.hasOwn(edit, "reset") && Object.keys(edit).length === 1
}

export function settingEditValue(edit: Json): Json {
  return isSettingReset(edit) ? edit.reset : edit
}

/** Drops fields removed from `node`'s schema from stored or drafted records so saves never carry obsolete keys. */
export function pruneUnknownFields(node: SettingNode | undefined, value: Json): Json {
  if (node?.children === undefined || Object.keys(node.children).length === 0) return value
  if (Array.isArray(value)) {
    return value.map((entry) => pruneUnknownFields(node, entry))
  }
  if (!isJsonObject(value)) return value
  const cleaned: JsonObject = {}
  for (const [key, childValue] of Object.entries(value)) {
    if (!Object.hasOwn(node.children, key)) continue
    cleaned[key] = pruneUnknownFields(node.children[key], childValue)
  }
  return cleaned
}

/** Cleans each leaf entry in a changes map against `schema` without touching reset markers. */
export function pruneChanges(schema: SettingNode, changes: Record<string, unknown>): Record<string, Json> {
  const cleaned: Record<string, Json> = {}
  for (const [path, edit] of Object.entries(changes)) {
    if (!isJson(edit)) continue
    cleaned[path] = isSettingReset(edit) ? edit : pruneUnknownFields(nodeAt(schema, path), edit)
  }
  return cleaned
}

/** The values a group's document holds, typed as its schema names them. A value the document lacks is its default. */
export function valuesOf(group: SettingGroup, document: ConfigDocument): JsonObject {
  const values: JsonObject = structuredClone(group.defaults)
  const raw = document.values
  if (!isJsonObject(raw)) return values
  for (const path of leafPaths(group.schema)) {
    const held = valueAt(raw, path)
    if (held !== undefined) put(values, path, pruneUnknownFields(nodeAt(group.schema, path), structuredClone(held)))
  }
  return values
}

/** Returns `values` with `value` at the dotted path of a leaf. */
export function put(values: JsonObject, path: string, value: Json): JsonObject {
  const segments = path.split(".")
  if (segments.some((segment) => segment === "__proto__" || segment === "constructor" || segment === "prototype")) {
    return values
  }
  let object = values
  for (const segment of segments.slice(0, -1)) {
    const nested = Object.hasOwn(object, segment) ? object[segment] : undefined
    if (isJsonObject(nested)) object = nested
    else {
      const made: JsonObject = {}
      Object.defineProperty(object, segment, { value: made, writable: true, enumerable: true, configurable: true })
      object = made
    }
  }
  Object.defineProperty(object, segments.at(-1) ?? path, {
    value,
    writable: true,
    enumerable: true,
    configurable: true,
  })
  return values
}

/** Whether `values` holds every value the schema of `id` names, which makes it the group's typed values. */
export function holdsGroup<G extends GroupId>(id: G, values: JsonObject): values is SettingValues[G] & JsonObject {
  return leafPaths(settingGroup(id).schema).every((path) => valueAt(values, path) !== undefined)
}

/** Whether a read value is there. Its shape is the one `settings.gen.ts` names, which the generator's test holds. */
export function isHeld<G extends GroupId, P extends SettingPath<G>>(
  value: Json | undefined,
): value is SettingValue<G, P> & Json {
  return value !== undefined
}

export function isJson(value: unknown): value is Json {
  return value !== undefined && typeof value !== "function" && typeof value !== "symbol"
}

export function sameJson(a: Json | undefined, b: Json | undefined): boolean {
  return JSON.stringify(a) === JSON.stringify(b)
}

/** The leaf a control's path belongs to: the path up to the first list on the way. */
export function leafOf(schema: SettingNode, path: string): string {
  const taken: string[] = []
  let node: SettingNode | undefined = schema
  for (const segment of path.split(".")) {
    node = node?.children?.[segment]
    taken.push(segment)
    if (node === undefined || node.kind !== "MAP") break
  }
  return taken.join(".")
}

/** The DOM id of the control that edits `path` of a group, which a deep link and a refused save focus. */
export function fieldId(group: string, path: string): string {
  return `${group}:${path}`
}

/** The draft store file that keeps list entries typed but not yet added in a group, keyed by the list's path. */
export function entryFile(group: string): string {
  return `entry:${group}`
}

/** The draft store file that keeps unfinished numeric text and its error across selection switches and remounts. */
export function unreadFile(group: string): string {
  return `unread:${group}`
}
