import type { ConfigLocation } from "@/lib/api"
import type { Language } from "@/lib/message-text"
import { isGroupId, leafPaths, nodeAt, settingGroup, valueAt, type SettingNode } from "@/lib/setting-groups"
import { topicOfGroup } from "@/lib/settings-registry"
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
  valueText: string
  environmentOverridden?: boolean
  envVariable?: string
  changed?: boolean
  /** The labels of the nested groups above the setting, outermost first. */
  trail: string[]
  /** The localized title of the settings topic that edits this group, if any. */
  topicTitle?: string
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
  if (entry.envVariable) parts.push(entry.envVariable)
  if (entry.valueText) parts.push(entry.valueText)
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
    const topic = topicOfGroup(location.path)
    const topicTitle = topic ? t(topic.title) : undefined
    const matchesService = rankValue(searchValue(location.service, serviceTitle(location.service)), query) > 0
    const pinned = new Set(location.environment)
    const envOverrides = location.environmentOverrides ?? {}
    for (const path of leafPaths(group.schema)) {
      const node = nodeAt(group.schema, path)
      if (!node || node.secret) continue
      const environmentOverridden = pinned.has(path)
      const changed = !environmentOverridden && Object.hasOwn(location.overrides, path)
      if (changedOnly && !changed) continue
      if (envOnly && !environmentOverridden) continue
      const envInfo = environmentOverridden ? envOverrides[path] : undefined
      const held = environmentOverridden
        ? envInfo?.value
        : changed
          ? location.overrides[path]
          : valueAt(group.defaults, path)
      const entry: SearchableSetting = {
        path,
        label: node.label,
        explanation: node.explanation,
        valueText: flattenValue(held),
        environmentOverridden,
        envVariable: envInfo?.variable || undefined,
        changed,
        trail: trailOf(group.schema, path),
        topicTitle,
      }
      if (!query || matchesService || matchesQuery(entry, query)) hits.push({ kind: "config", location, entry })
    }
  }
  return hits
}

/** Finds the settings of the listed groups. A setting's value is its group's change, else its default. */
export function searchAcross(locations: readonly ConfigLocation[], query: string): ConfigSettingsHit[] {
  if (!query.trim()) return []
  return indexSettings(locations, { query })
}

function trailOf(schema: SettingNode, path: string): string[] {
  const trail: string[] = []
  let node: SettingNode | undefined = schema
  for (const segment of path.split(".").slice(0, -1)) {
    node = node?.children?.[segment]
    trail.push(node?.label || segment)
  }
  return trail
}

/** Joins the places above a setting with `›`, leaving out a place that only repeats the one before it. */
export function breadcrumb(parts: ReadonlyArray<string | undefined>): string {
  return parts
    .filter((part): part is string => Boolean(part))
    .filter((part, index, all) => index === 0 || part !== all[index - 1])
    .join(" › ")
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

export type PendingJump = { file: string; path: string }

/**
 * A module-level map, because the palette and the service page that it opens are never mounted together.
 */
const pendingJumps = new Map<string, PendingJump>()

/** Subscribers, because a jump to an open page remounts nothing. */
const jumpSubscribers = new Set<() => void>()

export function setPendingJump(service: string, jump: PendingJump): void {
  pendingJumps.set(service, jump)
  jumpSubscribers.forEach((subscriber) => subscriber())
}

/** Notifies `listener` on every config jump. The caller filters by service. */
export function onPendingJump(listener: () => void): () => void {
  jumpSubscribers.add(listener)
  return () => jumpSubscribers.delete(listener)
}

export function takePendingJump(service: string): PendingJump | undefined {
  const jump = pendingJumps.get(service)
  pendingJumps.delete(service)
  return jump
}

export type PendingTextJump = { id: string; language: Language }

/** One slot, because there is one Translations page. It is kept apart from {@link PendingJump}. */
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
