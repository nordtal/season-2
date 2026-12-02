import { useEffect, useId, useRef, useSyncExternalStore } from "react"

import { useShortcut } from "@/lib/shortcuts"

import { NETWORK, NETWORK_PAGE } from "@/components/steward/settings"
import { isGroupId } from "@/lib/setting-groups"
import { settingHome } from "@/lib/setting-home"
import { topicOfGroup } from "@/lib/settings-registry"
import { t } from "@/lib/texts"

/**
 * One open editor with a draft: what it edits, where it lives, how many changes and errors it holds, and how it saves
 * and discards. Every editor registers one through its `SaveBar`, so the shell's one `Ctrl+S` saves the active one.
 */
export type DraftScope = {
  /** The draft store file the scope edits, such as a setting group or `texts`. */
  file: string
  label: string
  changes: number
  /** Errors that block a save. Saving then jumps to the first one. */
  errors: readonly string[]
  save: () => void
  discard: () => void
}

const scopes = new Map<string, DraftScope>()
const listeners = new Set<() => void>()
let snapshot: readonly DraftScope[] = []

function changed() {
  snapshot = [...scopes.values()]
  for (const listener of listeners) listener()
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

/** Registers the calling editor's scope while it holds a change or an error, and keeps its callbacks current. */
export function useDraftScope(scope: DraftScope) {
  const id = useId()
  const latest = useRef(scope)
  useEffect(() => {
    latest.current = scope
  })
  const active = scope.changes > 0 || scope.errors.length > 0
  const { file, label, changes } = scope
  const errors = scope.errors.join("\n")
  useEffect(() => {
    if (!active) return undefined
    scopes.delete(id)
    scopes.set(id, {
      file,
      label,
      changes,
      errors: errors === "" ? [] : errors.split("\n"),
      save: () => latest.current.save(),
      discard: () => latest.current.discard(),
    })
    changed()
    return () => {
      scopes.delete(id)
      changed()
    }
  }, [id, active, file, label, changes, errors])
}

/** The open editors that hold a draft, the most recently changed last. */
export function useDraftScopes(): readonly DraftScope[] {
  return useSyncExternalStore(subscribe, () => snapshot)
}

/** The scope that `Ctrl+S` saves: the editor changed last. */
export function activeDraftScope(): DraftScope | undefined {
  return snapshot.at(-1)
}

/** The shell's one Ctrl/Cmd+S: saves the active scope, or jumps to its first error. */
export function useSaveShortcut() {
  useShortcut({
    id: "shell.save",
    keys: "Mod+S",
    label: t("steward.form.save"),
    scope: "Editor",
    allowInInput: true,
    when: () => activeDraftScope() !== undefined,
    run: () => activeDraftScope()?.save(),
  })
}

/** An unsaved draft in the store, wherever its editor is: what it is, the page that edits it, and its change count. */
export type DraftPlace = { file: string; label: string; href: string; changes: number }

/** The files of the draft store that `draftPlaces` names by page, beside the setting groups and the NPCs. */
const PAGE_FILES: Readonly<Record<string, "translations" | "announcements">> = {
  texts: "translations",
  documents: "translations",
  "translation-blocks": "translations",
  announcements: "announcements",
}

/** Where each unsaved draft of the store is edited, for the sidebar's dots and the palette's Unsaved group. */
export function draftPlaces(drafts: ReadonlyMap<string, Record<string, unknown>>): DraftPlace[] {
  const places: DraftPlace[] = []
  for (const [file, entries] of drafts) {
    const changes = Object.keys(entries).length
    if (changes === 0) continue
    const page = PAGE_FILES[file]
    if (page !== undefined) {
      places.push({ file, label: t("steward.shell.page", { page }), href: `/${page}`, changes })
      continue
    }
    if (file.startsWith("npc:")) {
      const id = file.slice("npc:".length)
      places.push({ file, label: npcName(entries) ?? t("steward.npcs.unnamed"), href: `/npcs/${id}`, changes: 1 })
      continue
    }
    if (file.startsWith("plugin:")) {
      const [service = "", path = ""] = file.slice("plugin:".length).split(/:(.*)/s)
      places.push({ file, label: path, href: serviceHref(service), changes: 1 })
      continue
    }
    if (isGroupId(file)) {
      const [service = "", name = ""] = file.split("/")
      const home = settingHome({
        service,
        name,
        path: file,
        label: name,
        live: true,
        readable: true,
        writable: true,
        overrides: {},
        environment: [],
        environmentOverrides: {},
      })
      const topic = topicOfGroup(file)
      const href = home.to === "/services/$name" ? `/services/${home.params.name}` : home.to
      places.push({ file, label: topic ? t(topic.title) : name, href, changes })
    }
  }
  return places
}

function serviceHref(service: string): string {
  if (service === NETWORK || service === NETWORK_PAGE) return "/network"
  if (service === "steward" || service === "steward-agent") return "/system"
  return `/services/${service}`
}

function npcName(entries: Record<string, unknown>): string | undefined {
  const draft = entries.draft
  if (typeof draft !== "object" || draft === null || !("npc" in draft)) return undefined
  const npc = draft.npc
  if (typeof npc !== "object" || npc === null || !("name" in npc)) return undefined
  const name = npc.name
  if (typeof name !== "object" || name === null || !("en" in name) || typeof name.en !== "string") return undefined
  return name.en.trim() || undefined
}
