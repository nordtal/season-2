import type { ConfigDocument, ConfigLocation } from "@/lib/api"
import type { Language } from "@/lib/message-text"
import { isGroupId, leafPaths, nodeAt, settingGroup } from "@/lib/setting-groups"

/**
 * Settings search for the command palette. Secrets are excluded by `leafPaths` and by `document.values`.
 */

export type SearchableSetting = {
  path: string
  label: string
  explanation: string
  valueText: string
}

function flattenValue(value: unknown): string {
  if (value === undefined || value === null) return ""
  if (typeof value === "string") return value
  if (typeof value === "number" || typeof value === "boolean") return String(value)
  if (Array.isArray(value)) return value.map(flattenValue).filter(Boolean).join(" ")
  if (typeof value === "object") return Object.values(value).map(flattenValue).filter(Boolean).join(" ")
  return ""
}

function readPath(root: Record<string, unknown>, path: string): unknown {
  let current: unknown = root
  for (const part of path.split(".")) {
    if (current === null || current === undefined || typeof current !== "object" || Array.isArray(current))
      return undefined
    current = Reflect.get(current, part)
  }
  return current
}

export function entryHaystack(entry: SearchableSetting): string {
  const parts = [entry.label, entry.path]
  if (entry.explanation) parts.push(entry.explanation)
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

export function searchAcross(
  files: Array<{ location: ConfigLocation; document: ConfigDocument | undefined }>,
  query: string,
): ConfigSettingsHit[] {
  if (!query.trim()) return []
  const hits: ConfigSettingsHit[] = []
  for (const { location, document } of files) {
    if (!isGroupId(location.path)) continue
    const group = settingGroup(location.path)
    const values = document?.values
    for (const path of leafPaths(group.schema)) {
      const node = nodeAt(group.schema, path)
      if (!node || node.secret) continue
      const held =
        values !== undefined && typeof values === "object" && values !== null ? readPath(values, path) : undefined
      const entry: SearchableSetting = {
        path,
        label: node.label,
        explanation: node.explanation,
        valueText: flattenValue(held),
      }
      if (matchesQuery(entry, query)) hits.push({ kind: "config", location, entry })
    }
  }
  return hits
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
