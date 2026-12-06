import { useSyncExternalStore } from "react"
import { shapedAs } from "@/lib/api"

/**
 * Unsaved edits of settings, texts, documents, building blocks, announcements and NPCs, persisted in `sessionStorage`
 * so drafts survive route switches and reloads, plus which tree branches are open.
 */
/** The file of the store that holds every document draft, keyed by document id. */
export const DOCUMENTS_FILE = "documents"

const STORAGE_KEY = "steward.drafts.v1"
let account: string | undefined

const drafts = new Map<string, Record<string, unknown>>()
const draftMeta = new Map<string, Record<string, unknown>>()
const revisions = new Map<string, string>()
const opened = new Map<string, Record<string, boolean>>()
/** Files whose draft nobody edited yet, such as a fresh NPC copy, so closing the tab loses no work. */
const untouched = new Set<string>()
const listeners = new Set<() => void>()
let dirty: string[] = []
/** The order of the latest edit to each file in this tab, so `Ctrl+S` saves the editor edited last. */
const edits = new Map<string, number>()
let editCount = 0

const NOTHING: Record<string, never> = Object.freeze({})

function isPlainRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value)
}

function restoreDrafts() {
  if (typeof window === "undefined" || account === undefined) return
  try {
    const raw = window.sessionStorage.getItem(STORAGE_KEY)
    if (!raw) return
    const parsed: unknown = JSON.parse(raw)
    if (!isPlainRecord(parsed) || parsed.account !== account || !isPlainRecord(parsed.drafts)) return
    const storedRevisions = isPlainRecord(parsed.revisions) ? parsed.revisions : NOTHING
    const storedUntouched = Array.isArray(parsed.untouched) ? parsed.untouched : []
    const storedMeta = isPlainRecord(parsed.meta) ? parsed.meta : NOTHING
    for (const [file, entries] of Object.entries(parsed.drafts)) {
      if (isPlainRecord(entries) && Object.keys(entries).length > 0) {
        drafts.set(file, entries)
        const revision = storedRevisions[file]
        if (typeof revision === "string") revisions.set(file, revision)
        if (storedUntouched.includes(file)) untouched.add(file)
      }
    }
    for (const [file, entries] of Object.entries(storedMeta)) {
      if (isPlainRecord(entries) && Object.keys(entries).length > 0) {
        draftMeta.set(file, entries)
      }
    }
  } catch {
    // Corrupted or unavailable storage falls back to an empty draft store.
  }
}

function writeStorage() {
  if (typeof window === "undefined") return
  try {
    if (account === undefined || (drafts.size === 0 && draftMeta.size === 0)) {
      window.sessionStorage.removeItem(STORAGE_KEY)
    } else {
      window.sessionStorage.setItem(
        STORAGE_KEY,
        JSON.stringify({
          account,
          drafts: Object.fromEntries(drafts),
          revisions: Object.fromEntries(revisions),
          untouched: [...untouched],
          meta: Object.fromEntries(draftMeta),
        }),
      )
    }
  } catch {
    // Ignore storage quota or privacy-mode failures; in-memory drafts still hold for the session.
  }
}

function notify() {
  dirty = [...drafts.keys()]
  allDraftsSnapshot = new Map(drafts)
  listeners.forEach((listener) => listener())
}

function changed() {
  for (const file of revisions.keys()) {
    if (!drafts.has(file)) revisions.delete(file)
  }
  for (const file of untouched) {
    if (!drafts.has(file)) untouched.delete(file)
  }
  writeStorage()
  notify()
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

export function setDraftValue(file: string, key: string, value: unknown, revision?: string) {
  edits.set(file, ++editCount)
  untouched.delete(file)
  const next = { ...drafts.get(file) }
  if (value === undefined) delete next[key]
  else {
    if (!drafts.has(file) && revision !== undefined) revisions.set(file, revision)
    next[key] = value
  }
  if (Object.keys(next).length === 0) drafts.delete(file)
  else drafts.set(file, next)
  changed()
}

function clearMeta(file: string, keys?: ReadonlySet<string>): boolean {
  if (keys === undefined) return draftMeta.delete(file)
  const current = draftMeta.get(file)
  if (current === undefined) return false
  let removed = false
  const next = { ...current }
  for (const key of keys) {
    if (Object.hasOwn(next, key)) {
      delete next[key]
      removed = true
    }
  }
  if (!removed) return false
  if (Object.keys(next).length === 0) draftMeta.delete(file)
  else draftMeta.set(file, next)
  return true
}

export function clearDraft(file: string, keys?: ReadonlySet<string>) {
  const metaRemoved = clearMeta(file, keys)
  if (keys === undefined) {
    const draftRemoved = drafts.delete(file)
    if (!draftRemoved && !metaRemoved) return
    changed()
    return
  }
  const current = drafts.get(file)
  if (current === undefined) {
    if (metaRemoved) changed()
    return
  }
  let removed = false
  const next = { ...current }
  for (const key of keys) {
    if (Object.hasOwn(next, key)) {
      delete next[key]
      removed = true
    }
  }
  if (!removed && !metaRemoved) return
  if (Object.keys(next).length === 0) drafts.delete(file)
  else drafts.set(file, next)
  changed()
}

function sameDraftValue(a: unknown, b: unknown): boolean {
  if (Object.is(a, b)) return true
  if (typeof a !== "object" || typeof b !== "object" || a === null || b === null) return false
  if (Array.isArray(a) || Array.isArray(b)) {
    return (
      Array.isArray(a) &&
      Array.isArray(b) &&
      a.length === b.length &&
      a.every((item, index) => sameDraftValue(item, b[index]))
    )
  }
  const entriesA = Object.entries(a)
  const entriesB = new Map(Object.entries(b))
  return (
    entriesA.length === entriesB.size &&
    entriesA.every(([key, value]) => entriesB.has(key) && sameDraftValue(value, entriesB.get(key)))
  )
}

/** Marks the draft of `file` as not yet edited, until the next `setDraftValue` for it. */
export function markDraftUntouched(file: string) {
  if (!drafts.has(file) || untouched.has(file)) return
  untouched.add(file)
  writeStorage()
}

/** When this tab last edited `file`, as an order that grows with every edit, or `0` before its first edit. */
export function lastEdit(file: string): number {
  return edits.get(file) ?? 0
}

/** The document revision the group held when its first unsaved edit was made. */
export function draftRevision(file: string): string | undefined {
  return revisions.get(file)
}

/**
 * Gives a draft that holds no revision, such as one restored from storage written before revisions were kept, the
 * revision read first. A save by someone else after it then conflicts instead of being sent on the fresh revision.
 */
export function adoptDraftRevision(file: string, revision: string) {
  if (!drafts.has(file) || revisions.has(file)) return
  revisions.set(file, revision)
  writeStorage()
}

/** Moves `file`'s draft onto `revision`, once its author decided every entry against that revision. */
export function rebaseDraft(file: string, revision: string) {
  if (!drafts.has(file) || revisions.get(file) === revision) return
  revisions.set(file, revision)
  changed()
}

/** Drops each entry of `saved` from `file`'s draft that still holds the saved value, keeping edits typed during a save. */
export function clearSavedDraft(
  file: string,
  saved: Record<string, unknown>,
  revision?: { base: string; saved: string },
) {
  const current = drafts.get(file)
  if (current === undefined) return
  let removed = false
  const next = { ...current }
  const clearedKeys = new Set<string>()
  for (const [key, value] of Object.entries(saved)) {
    if (Object.hasOwn(next, key) && sameDraftValue(next[key], value)) {
      delete next[key]
      clearedKeys.add(key)
      removed = true
    }
  }
  if (clearedKeys.size > 0) clearMeta(file, clearedKeys)
  const sameBase = revision !== undefined && revisions.get(file) === revision.base
  if (!removed && !sameBase) return
  if (Object.keys(next).length === 0) drafts.delete(file)
  else {
    drafts.set(file, next)
    if (sameBase) revisions.set(file, revision.saved)
  }
  changed()
}

/** Drops each entry of `file`'s draft whose current value matches `valueOf(key)`, optionally limited to `keys`. */
export function pruneDraftMatches(file: string, valueOf: (key: string) => unknown, keys?: ReadonlySet<string>) {
  const current = drafts.get(file)
  if (current === undefined) return
  let removed = false
  const next = { ...current }
  const clearedKeys = new Set<string>()
  for (const [key, value] of Object.entries(current)) {
    if (keys !== undefined && !keys.has(key)) continue
    if (sameDraftValue(value, valueOf(key))) {
      delete next[key]
      clearedKeys.add(key)
      removed = true
    }
  }
  if (!removed) return
  clearMeta(file, clearedKeys)
  if (Object.keys(next).length === 0) drafts.delete(file)
  else drafts.set(file, next)
  changed()
}

/** Persists session UI metadata associated with a draft file without marking the file dirty. */
export function setDraftMeta(file: string, key: string, value: unknown) {
  const next = { ...draftMeta.get(file) }
  if (value === undefined) delete next[key]
  else next[key] = value
  if (Object.keys(next).length === 0) draftMeta.delete(file)
  else draftMeta.set(file, next)
  writeStorage()
  notify()
}

/** Reads the current session metadata for `file` and `key`. */
export function draftMetaValue(file: string, key: string): unknown {
  return draftMeta.get(file)?.[key]
}

/** Subscribes to session metadata for `file` and `key`, cleared alongside `file`'s draft. */
export function useDraftMeta(file: string, key: string): unknown {
  return useSyncExternalStore(subscribe, () => draftMeta.get(file)?.[key])
}

export function useDraft<T>(file: string, isValue: (value: unknown) => value is Record<string, T>): Record<string, T> {
  return useSyncExternalStore(subscribe, () => shapedAs(drafts.get(file) ?? NOTHING, isValue, file))
}

/** The value a draft holds now, for a change that follows an answer and must not start from an old render. */
export function draftValue(file: string, key: string): unknown {
  return drafts.get(file)?.[key]
}

export function useDirtyFiles(): string[] {
  return useSyncExternalStore(subscribe, () => dirty)
}

/** Snapshot of all current drafts by file id, for cross-topic change counts and batch saves. */
export function useAllDrafts(): ReadonlyMap<string, Record<string, unknown>> {
  return useSyncExternalStore(subscribe, () => allDraftsSnapshot)
}

let allDraftsSnapshot: ReadonlyMap<string, Record<string, unknown>> = new Map()

export function setOpened(file: string, branch: string, open: boolean) {
  opened.set(file, { ...opened.get(file), [branch]: open })
  notify()
}

export function useOpened(file: string): Record<string, boolean> {
  return useSyncExternalStore(subscribe, () => opened.get(file) ?? NOTHING)
}

/** Reloads the in-memory draft map from `sessionStorage`, for tests simulating a browser reload. */
export function hydrateDraftsFromStorage() {
  drafts.clear()
  draftMeta.clear()
  revisions.clear()
  untouched.clear()
  restoreDrafts()
  notify()
}

/** Restores this account's drafts after sign-in and clears the store on sign-out or account changes. */
export function setDraftAccount(next: string | undefined) {
  if (next === undefined) {
    account = undefined
    resetDrafts()
  } else if (account !== next) {
    account = next
    opened.clear()
    hydrateDraftsFromStorage()
    writeStorage()
  }
}

export function resetDrafts() {
  drafts.clear()
  draftMeta.clear()
  opened.clear()
  changed()
}

/**
 * Whether leaving the page can lose an edit. `sessionStorage` keeps drafts over a reload but not after the tab closes,
 * so every draft asks first except one nobody edited yet.
 */
export function leavingLosesDrafts(): boolean {
  for (const file of drafts.keys()) {
    if (!untouched.has(file)) return true
  }
  return false
}

if (typeof window !== "undefined") {
  window.addEventListener("beforeunload", (event) => {
    if (!leavingLosesDrafts()) return
    event.preventDefault()
    event.returnValue = ""
  })
}
