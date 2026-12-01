import { useSyncExternalStore } from "react"
import { shapedAs } from "@/lib/api"

/**
 * Unsaved edits of the settings and texts, one record per file, and which tree branches are open. They live at module level, so a draft survives a tab switch and not a reload.
 */
const drafts = new Map<string, Record<string, unknown>>()
const opened = new Map<string, Record<string, boolean>>()
const listeners = new Set<() => void>()
let dirty: string[] = []

const NOTHING: Record<string, never> = Object.freeze({})

function changed() {
  dirty = [...drafts.keys()]
  listeners.forEach((listener) => listener())
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

export function setDraftValue(file: string, key: string, value: unknown) {
  const next = { ...drafts.get(file) }
  if (value === undefined) delete next[key]
  else next[key] = value
  if (Object.keys(next).length === 0) drafts.delete(file)
  else drafts.set(file, next)
  changed()
}

export function clearDraft(file: string, keys?: ReadonlySet<string>) {
  if (keys === undefined) {
    if (!drafts.delete(file)) return
    changed()
    return
  }
  const current = drafts.get(file)
  if (current === undefined) return
  let removed = false
  const next = { ...current }
  for (const key of keys) {
    if (Object.hasOwn(next, key)) {
      delete next[key]
      removed = true
    }
  }
  if (!removed) return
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

/** Drops each entry of `saved` from `file`'s draft that still holds the saved value, keeping edits typed during a save. */
export function clearSavedDraft(file: string, saved: Record<string, unknown>) {
  const current = drafts.get(file)
  if (current === undefined) return
  let removed = false
  const next = { ...current }
  for (const [key, value] of Object.entries(saved)) {
    if (Object.hasOwn(next, key) && sameDraftValue(next[key], value)) {
      delete next[key]
      removed = true
    }
  }
  if (!removed) return
  if (Object.keys(next).length === 0) drafts.delete(file)
  else drafts.set(file, next)
  changed()
}

/** Drops each entry of `file`'s draft whose current value matches `valueOf(key)`, optionally limited to `keys`. */
export function pruneDraftMatches(file: string, valueOf: (key: string) => unknown, keys?: ReadonlySet<string>) {
  const current = drafts.get(file)
  if (current === undefined) return
  let removed = false
  const next = { ...current }
  for (const [key, value] of Object.entries(current)) {
    if (keys !== undefined && !keys.has(key)) continue
    if (sameDraftValue(value, valueOf(key))) {
      delete next[key]
      removed = true
    }
  }
  if (!removed) return
  if (Object.keys(next).length === 0) drafts.delete(file)
  else drafts.set(file, next)
  changed()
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

export function setOpened(file: string, branch: string, open: boolean) {
  opened.set(file, { ...opened.get(file), [branch]: open })
  changed()
}

export function useOpened(file: string): Record<string, boolean> {
  return useSyncExternalStore(subscribe, () => opened.get(file) ?? NOTHING)
}

export function resetDrafts() {
  drafts.clear()
  opened.clear()
  changed()
}

if (typeof window !== "undefined") {
  window.addEventListener("beforeunload", (event) => {
    if (drafts.size === 0) return
    event.preventDefault()
    event.returnValue = ""
  })
}
