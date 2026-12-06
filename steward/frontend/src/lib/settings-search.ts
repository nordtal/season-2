import type { ConfigLocation } from "@/lib/api"
import type { Language } from "@/lib/message-text"
import {
  fieldPaths,
  isGroupId,
  isJsonObject,
  leafPaths,
  nodeAt,
  settingGroup,
  valueAt,
  type SettingNode,
} from "@/lib/setting-groups"
import { fieldOwner, ownerLabel, topicOfField, type SettingOwner } from "@/lib/settings-registry"
import { t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"

/**
 * Settings search for the command palette over `settings.gen.json` and the changed values of the group list. Secrets
 * are excluded by `leafPaths`, and Steward never sends one.
 */

export type SearchableSetting = {
  path: string
  label: string
  explanation: string
  /** The field's optional guidance, searched like its explanation. */
  help?: string
  valueText: string
  environmentOverridden?: boolean
  envVariable?: string
  changed?: boolean
  /** The labels of the nested groups above the setting, outermost first. */
  trail: string[]
  /** The localized title of the settings topic that edits this group, if any. */
  topicTitle?: string
  /** Canonical owner of the setting when not Steward. */
  owner?: SettingOwner
}

/** Count of admin-changed values in a group, excluding paths pinned by environment variables. */
export function effectiveChangedCount(location: ConfigLocation): number {
  const pinned = new Set(location.environment)
  return Object.keys(location.overrides).filter((path) => !pinned.has(path)).length
}

function flattenValue(value: unknown): string {
  if (value === undefined || value === null) return ""
  if (typeof value === "string") return value
  if (typeof value === "number" || typeof value === "boolean") return String(value)
  if (Array.isArray(value)) return value.map(flattenValue).filter(Boolean).join(" ")
  if (typeof value === "object") return Object.values(value).map(flattenValue).filter(Boolean).join(" ")
  return ""
}

export function entryHaystack(entry: SearchableSetting): string {
  const parts = [entry.label, entry.path, ...entry.trail]
  if (entry.topicTitle) parts.push(entry.topicTitle)
  if (entry.explanation) parts.push(entry.explanation)
  if (entry.help) parts.push(entry.help)
  if (entry.envVariable) parts.push(entry.envVariable)
  if (entry.valueText) parts.push(entry.valueText)
  if (entry.owner && entry.owner !== "steward") {
    const label = ownerLabel(entry.owner)
    if (label) parts.push(label)
    parts.push(entry.owner)
  }
  return parts.join("\n").toLowerCase()
}

export function matchesQuery(entry: SearchableSetting, query: string): boolean {
  const needle = query.trim().toLowerCase()
  if (!needle) return false
  return entryHaystack(entry).includes(needle)
}

export type ConfigSettingsHit = {
  kind: "config"
  location: ConfigLocation
  entry: SearchableSetting
}

/** Lists individual non-secret settings across `locations`, optionally filtered by query, changed state and env lock. */
export function indexSettings(
  locations: readonly ConfigLocation[],
  options: { query?: string; changedOnly?: boolean; envOnly?: boolean } = {},
): ConfigSettingsHit[] {
  const query = options.query?.trim() ?? ""
  const changedOnly = options.changedOnly === true
  const envOnly = options.envOnly === true
  const hits: ConfigSettingsHit[] = []
  for (const location of locations) {
    if (!isGroupId(location.path)) continue
    const group = settingGroup(location.path)
    const matchesService = rankValue(searchValue(location.service, serviceTitle(location.service)), query) > 0
    const pinned = new Set(location.environment)
    const envOverrides = location.environmentOverrides ?? {}
    for (const leaf of leafPaths(group.schema)) {
      const environmentOverridden = pinned.has(leaf)
      const changed = !environmentOverridden && Object.hasOwn(location.overrides, leaf)
      if (changedOnly && !changed) continue
      if (envOnly && !environmentOverridden) continue
      const envInfo = environmentOverridden ? envOverrides[leaf] : undefined
      const held = environmentOverridden
        ? envInfo?.value
        : changed
          ? location.overrides[leaf]
          : valueAt(group.defaults, leaf)
      const paths = changedOnly || envOnly ? [leaf] : [leaf, ...recordFieldPaths(group.schema, leaf)]
      for (const path of paths) {
        const node = nodeAt(group.schema, path)
        if (!node || node.secret) continue
        const record = path !== leaf
        const owner = fieldOwner(location.path, path)
        const entry: SearchableSetting = {
          path,
          label: node.label,
          explanation: node.explanation,
          help: node.help || undefined,
          valueText: flattenValue(record ? recordValues(held, path.slice(leaf.length + 1).split(".")) : held),
          environmentOverridden,
          envVariable: envInfo?.variable || undefined,
          changed,
          trail: trailOf(group.schema, path),
          topicTitle: topicTitleOf(location.path, path),
          owner: owner === "steward" ? undefined : owner,
        }
        if (!query || matchesService || matchesQuery(entry, query)) hits.push({ kind: "config", location, entry })
      }
    }
  }
  return hits
}

/** The paths of the fields of the records the list at `leaf` holds, each as `list.*.field`. */
function recordFieldPaths(schema: SettingNode, leaf: string): string[] {
  const node = nodeAt(schema, leaf)
  return node?.kind === "LIST" && node.order !== undefined ? fieldPaths(node, `${leaf}.*`) : []
}

/** The values a record field holds across the records of `value`, where each `*` of `segments` walks a list. */
function recordValues(value: unknown, segments: readonly string[]): unknown[] {
  const [head, ...rest] = segments
  if (head === undefined) return [value]
  if (head === "*") return Array.isArray(value) ? value.flatMap((entry) => recordValues(entry, rest)) : []
  return isJsonObject(value) ? recordValues(value[head], rest) : []
}

/** Returns the path of a field of the first record of each list above it, as `list.0.field`. */
export function recordPath(path: string): string {
  return path.replaceAll(".*", ".0")
}

/** The palette's settings filters: a token typed before the query narrows the hits to changed or pinned settings. */
export const SETTINGS_FILTERS = [
  { token: "is:changed", label: "steward.shell.changed-settings" },
  { token: "is:env", label: "steward.shell.environment-settings" },
] as const

/** Splits what was typed into the palette into its settings filters and the text that remains. */
export function parseSettingsQuery(query: string): { text: string; changedOnly: boolean; envOnly: boolean } {
  const words = query.trim().split(/\s+/)
  const changedOnly = words.includes("is:changed")
  const envOnly = words.includes("is:env")
  const text = words.filter((word) => word !== "is:changed" && word !== "is:env").join(" ")
  return { text, changedOnly, envOnly }
}

/** Finds the settings of the listed groups. A setting's value is its group's change, else its default. */
export function searchAcross(locations: readonly ConfigLocation[], query: string): ConfigSettingsHit[] {
  if (!query.trim()) return []
  return indexSettings(locations, { query })
}

function topicTitleOf(group: string, path: string): string | undefined {
  const topic = topicOfField(group, path)
  return topic ? t(topic.title) : undefined
}

function trailOf(schema: SettingNode, path: string): string[] {
  const trail: string[] = []
  let node: SettingNode | undefined = schema
  for (const segment of path.split(".").slice(0, -1)) {
    if (segment === "*") continue
    node = node?.children?.[segment]
    trail.push(node?.label || segment)
  }
  return trail
}

/** Returns the places above a setting, leaving out a place that only repeats the one before it. */
export function placesOf(parts: ReadonlyArray<string | undefined>): string[] {
  return parts
    .filter((part): part is string => Boolean(part))
    .filter((part, index, all) => index === 0 || part !== all[index - 1])
}

/**
 * Returns a row written down as its name on the first line and its context after it. {@link rankValue} ranks a match in the name above every match in the context.
 */
export function searchValue(name: string, ...context: Array<string | undefined | null>): string {
  return [name, ...context.filter((part): part is string => Boolean(part))].join("\n")
}

/** Flattens runs of whitespace, hyphens and underscores to one space. Dots are kept. */
function normalise(text: string): string {
  return text
    .toLowerCase()
    .replace(/[\s\-_]+/g, " ")
    .trim()
}

function atWordStart(haystack: string, at: number): boolean {
  return at === 0 || /[ ./:#]/.test(haystack[at - 1] ?? "")
}

/**
 * Returns what one row scores against what was typed. 0 hides the row. It is a substring match, because cmdk cannot reorder its groups by score.
 */
export function rankValue(value: string, query: string): number {
  const needle = normalise(query)
  if (!needle) return 0
  const [first = "", ...rest] = value.split("\n")
  const name = normalise(first)
  const inName = name.indexOf(needle)
  if (inName >= 0) {
    if (name === needle) return 1
    if (inName === 0) return 0.9
    return atWordStart(name, inName) ? 0.8 : 0.7
  }
  const context = normalise(rest.join(" "))
  const inContext = context.indexOf(needle)
  if (inContext < 0) return 0
  return atWordStart(context, inContext) ? 0.4 : 0.3
}

export function rankHits(hits: ConfigSettingsHit[], query: string): ConfigSettingsHit[] {
  return [...hits].toSorted(
    (a, b) => rankValue(entryHaystack(b.entry), query) - rankValue(entryHaystack(a.entry), query),
  )
}

export type PendingTextJump = { id: string; language: Language }

/** One slot, because there is one Translations page. */
let pendingTextJump: PendingTextJump | undefined

/** Subscribers, because the Translations page may already be open. */
const textJumpSubscribers = new Set<() => void>()

export function setPendingTextJump(jump: PendingTextJump): void {
  pendingTextJump = jump
  textJumpSubscribers.forEach((subscriber) => subscriber())
}

export function takePendingTextJump(): PendingTextJump | undefined {
  const jump = pendingTextJump
  pendingTextJump = undefined
  return jump
}

/** Notifies `listener` on every text jump. */
export function onPendingTextJump(listener: () => void): () => void {
  textJumpSubscribers.add(listener)
  return () => textJumpSubscribers.delete(listener)
}
