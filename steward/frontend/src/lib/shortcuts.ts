import { useEffect, useRef, useSyncExternalStore } from "react"

export type ShortcutScope = "Global" | "Navigation" | "List" | "Editor"

export type ShortcutSpec = {
  /** Stable identifier for the shortcut entry. */
  id: string
  /** Key combo (e.g. "Mod+K", "?", "g o", "Escape", "Mod+Shift+Z"). */
  keys: string
  /** Label shown in the shortcut sheet and tooltips. */
  label: string
  scope: ShortcutScope
  /** Runs when the shortcut matches. Omit for documentation-only entries handled by a sub-widget. */
  run?: (event: KeyboardEvent) => void
  /** Allow firing while focus is inside an input, textarea, select or contenteditable element. */
  allowInInput?: boolean
  /** Allow firing while a modal dialog, sheet, drawer or command palette is open. */
  allowInModal?: boolean
  /** Optional predicate to enable or disable the shortcut dynamically. */
  when?: (event: KeyboardEvent) => boolean
  /** Prevent default browser behaviour when the shortcut runs (default true). */
  preventDefault?: boolean
}

export type ShortcutInfo = Pick<ShortcutSpec, "id" | "keys" | "label" | "scope">

type RawListener = {
  id: string
  capture: boolean
  allowInModal: boolean
  handler: (event: KeyboardEvent) => void
  shortcuts: readonly ShortcutInfo[]
}

const CHORD_TIMEOUT_MS = 1000

/** The elements that count as an open modal dialog, sheet, drawer or command palette. */
export const MODAL_SELECTOR =
  '[role="dialog"], [role="alertdialog"], [aria-modal="true"], [data-slot="dialog-content"], [data-slot="sheet-content"], [data-slot="drawer-content"], [cmdk-dialog]'

const registry = new Map<string, ShortcutSpec>()
const rawListeners = new Map<string, RawListener>()
const subscribers = new Set<() => void>()
let cachedSnapshot: ShortcutInfo[] = []
let attached = false
let pendingPrefix: { key: string; at: number } | null = null

/**
 * Returns whether a modal dialog, sheet, drawer or command palette is open. One that `Escape` just closed stays in the
 * page while it animates out, marked `data-state="closed"`, and counts as shut.
 */
export function hasOpenModal(): boolean {
  if (typeof document === "undefined") return false
  return [...document.querySelectorAll(MODAL_SELECTOR)].some(
    (element) => element.closest('[data-state="closed"]') === null,
  )
}

function notify() {
  const seen = new Set<string>()
  const next: ShortcutInfo[] = []
  for (const spec of registry.values()) {
    if (seen.has(spec.id)) continue
    seen.add(spec.id)
    next.push({ id: spec.id, keys: spec.keys, label: spec.label, scope: spec.scope })
  }
  for (const raw of rawListeners.values()) {
    for (const info of raw.shortcuts) {
      if (seen.has(info.id)) continue
      seen.add(info.id)
      next.push(info)
    }
  }
  cachedSnapshot = next
  for (const listener of subscribers) listener()
}

function isEditable(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false
  if (target.isContentEditable) return true
  return target.tagName === "INPUT" || target.tagName === "TEXTAREA" || target.tagName === "SELECT"
}

function parseSingleKey(spec: string): { mod: boolean; shift: boolean; alt: boolean; key: string } {
  const parts = spec.split("+")
  let mod = false
  let shift = false
  let alt = false
  let key = ""
  for (const raw of parts) {
    const lower = raw.toLowerCase()
    if (lower === "mod" || lower === "ctrl" || lower === "cmd") mod = true
    else if (lower === "shift") shift = true
    else if (lower === "alt") alt = true
    else key = lower
  }
  return { mod, shift, alt, key }
}

function matchesSingle(event: KeyboardEvent, spec: string): boolean {
  const parsed = parseSingleKey(spec)
  const eventMod = event.metaKey || event.ctrlKey
  if (parsed.mod !== eventMod) return false
  if (parsed.alt !== event.altKey) return false
  if (parsed.key === "?") {
    return event.key === "?" && !eventMod && !event.altKey
  }
  if (parsed.shift !== event.shiftKey) return false
  return event.key.toLowerCase() === parsed.key
}

function handleCaptureKeyDown(event: KeyboardEvent) {
  for (const raw of rawListeners.values()) {
    if (raw.capture) raw.handler(event)
  }
}

function handleBubbleKeyDown(event: KeyboardEvent) {
  const inModal = hasOpenModal()
  const wasPrevented = event.defaultPrevented
  for (const raw of rawListeners.values()) {
    if (!raw.capture && (!inModal || raw.allowInModal)) raw.handler(event)
  }
  if (!wasPrevented && event.defaultPrevented) return

  const editable = isEditable(event.target)
  const now = Date.now()

  if (inModal) {
    pendingPrefix = null
  } else if (
    pendingPrefix &&
    now - pendingPrefix.at <= CHORD_TIMEOUT_MS &&
    !editable &&
    !event.metaKey &&
    !event.ctrlKey &&
    !event.altKey
  ) {
    const chord = `${pendingPrefix.key} ${event.key.toLowerCase()}`
    pendingPrefix = null
    for (const spec of registry.values()) {
      if (!spec.run || spec.keys.toLowerCase() !== chord) continue
      if (spec.when && !spec.when(event)) continue
      if (spec.preventDefault !== false) event.preventDefault()
      spec.run(event)
      return
    }
  } else {
    pendingPrefix = null
  }

  // Arm a chord prefix when a registered two-key shortcut starts with this key.
  if (
    !inModal &&
    !editable &&
    !event.metaKey &&
    !event.ctrlKey &&
    !event.altKey &&
    !event.shiftKey &&
    event.key.length === 1
  ) {
    const lower = event.key.toLowerCase()
    const hasChord = [...registry.values()].some(
      (spec) => spec.run && spec.keys.includes(" ") && spec.keys.toLowerCase().startsWith(`${lower} `),
    )
    if (hasChord) {
      pendingPrefix = { key: lower, at: now }
      return
    }
  }

  for (const spec of registry.values()) {
    if (!spec.run || spec.keys.includes(" ")) continue
    if (inModal && !spec.allowInModal) continue
    if (!spec.allowInInput && editable) continue
    if (!matchesSingle(event, spec.keys)) continue
    if (spec.when && !spec.when(event)) continue
    if (spec.preventDefault !== false) event.preventDefault()
    spec.run(event)
    return
  }
}

function ensureAttached() {
  if (attached || typeof window === "undefined") return
  attached = true
  window.addEventListener("keydown", handleCaptureKeyDown, true)
  window.addEventListener("keydown", handleBubbleKeyDown)
}

/** Registers a single shortcut in the global registry and returns an unregister function. */
export function registerShortcut(spec: ShortcutSpec): () => void {
  ensureAttached()
  registry.set(spec.id, spec)
  notify()
  return () => {
    if (registry.get(spec.id) === spec) {
      registry.delete(spec.id)
      notify()
    }
  }
}

/**
 * Registers a scoped keyboard handler alongside its documented shortcuts in the central registry.
 * Used by complex editors (such as the NPC graph) that inspect custom event targets.
 */
export function registerKeyListener(
  id: string,
  handler: (event: KeyboardEvent) => void,
  shortcuts: readonly ShortcutInfo[],
  options: { capture?: boolean; allowInModal?: boolean } = {},
): () => void {
  ensureAttached()
  const entry: RawListener = {
    id,
    capture: options.capture ?? false,
    allowInModal: options.allowInModal ?? false,
    handler,
    shortcuts,
  }
  rawListeners.set(id, entry)
  notify()
  return () => {
    if (rawListeners.get(id) === entry) {
      rawListeners.delete(id)
      notify()
    }
  }
}

/** Registers a shortcut for the lifetime of the calling component. */
export function useShortcut(spec: ShortcutSpec, enabled = true) {
  const latest = useRef(spec)

  useEffect(() => {
    latest.current = spec
  })

  useEffect(() => {
    if (!enabled) return undefined
    return registerShortcut({
      id: spec.id,
      keys: spec.keys,
      label: spec.label,
      scope: spec.scope,
      allowInInput: spec.allowInInput,
      allowInModal: spec.allowInModal,
      preventDefault: spec.preventDefault,
      when: (event) => (latest.current.when ? latest.current.when(event) : true),
      run: latest.current.run ? (event) => latest.current.run?.(event) : undefined,
    })
  }, [enabled, spec.id, spec.keys, spec.label, spec.scope, spec.allowInInput, spec.allowInModal, spec.preventDefault])
}

/** Returns the live list of currently registered shortcuts for the ? sheet. */
export function useRegisteredShortcuts(): readonly ShortcutInfo[] {
  return useSyncExternalStore(
    (listener) => {
      subscribers.add(listener)
      return () => subscribers.delete(listener)
    },
    () => cachedSnapshot,
    () => cachedSnapshot,
  )
}

/** Splits a shortcut string into display keycaps ("Mod+Shift+Z" -> ["Ctrl", "Shift", "Z"]). */
export function shortcutTokens(keys: string): string[] {
  const mac = typeof navigator !== "undefined" && /Mac|iPhone|iPad/i.test(navigator.platform ?? "")
  return keys.split(/\s+/).flatMap((chordPart, chordIndex) => {
    const tokens = chordPart.split("+").map((token) => {
      if (token.toLowerCase() === "mod") return mac ? "⌘" : "Ctrl"
      if (token.toLowerCase() === "escape") return "Esc"
      if (token.length === 1) return token.toUpperCase()
      return token
    })
    return chordIndex > 0 ? ["then", ...tokens] : tokens
  })
}
