import type { UseNavigateResult } from "@tanstack/react-router"
import { useEffect, useId, useRef, useSyncExternalStore } from "react"

import { lastEdit } from "@/lib/drafts"
import { MODAL_SELECTOR, hasOpenModal, useShortcut } from "@/lib/shortcuts"

import { isGroupId } from "@/lib/setting-groups"
import { NETWORK, NETWORK_PAGE, openSettingHome, settingHome, type SettingTarget } from "@/lib/setting-home"
import { topicOfField, type SettingsTopic } from "@/lib/settings-registry"
import { t } from "@/lib/texts"

/**
 * One open editor with a draft: what it edits, where it lives, how many changes and errors it holds, and how it saves
 * and discards. Every editor registers one through its `SaveBar`, so the shell's one `Ctrl+S` saves the active one.
 */
export type DraftScope = {
  /** The draft store files the scope edits, such as its setting groups or `texts`. */
  files: readonly string[]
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

/** The attribute that marks an editor's save bar with its scope, so `Ctrl+S` inside a dialog saves that dialog's draft. */
export const DRAFT_SCOPE_ATTRIBUTE = "data-draft-scope"

/**
 * Registers the calling editor's scope while it holds a change or an error, and keeps its callbacks current. Returns
 * the scope's id for `DRAFT_SCOPE_ATTRIBUTE` on an element inside the editor.
 */
export function useDraftScope(scope: DraftScope): string {
  const id = useId()
  const latest = useRef(scope)
  useEffect(() => {
    latest.current = scope
  })
  const active = scope.changes > 0 || scope.errors.length > 0
  const { label, changes } = scope
  const files = scope.files.join("\n")
  const errors = scope.errors.join("\n")
  useEffect(() => {
    if (!active) return undefined
    scopes.delete(id)
    scopes.set(id, {
      files: files.split("\n"),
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
  }, [id, active, files, label, changes, errors])
  return id
}

/** The open editors that hold a draft, the most recently registered last. */
export function useDraftScopes(): readonly DraftScope[] {
  return useSyncExternalStore(subscribe, () => snapshot)
}

/**
 * The active page scope, ignoring any open modal. Used when a dialog applies its form and triggers the host page's save
 * while the dialog is closing.
 */
export function pageDraftScope(): DraftScope | undefined {
  let active: DraftScope | undefined
  let latest = -1
  for (const scope of snapshot) {
    const edited = Math.max(0, ...scope.files.map(lastEdit))
    if (edited >= latest) {
      active = scope
      latest = edited
    }
  }
  return active
}

/**
 * The scope that `Ctrl+S` saves. Inside an open dialog it is the scope whose save bar the focused dialog holds.
 * Otherwise it is the editor whose files were edited last, and the one registered last when no edit tells them apart.
 */
export function activeDraftScope(): DraftScope | undefined {
  if (hasOpenModal()) return modalDraftScope()
  return pageDraftScope()
}

function modalDraftScope(): DraftScope | undefined {
  const focused = document.activeElement
  const dialog = focused instanceof Element ? focused.closest(MODAL_SELECTOR) : null
  const bar = dialog?.querySelector(`[${DRAFT_SCOPE_ATTRIBUTE}]`)
  const id = bar?.getAttribute(DRAFT_SCOPE_ATTRIBUTE)
  return id ? scopes.get(id) : undefined
}

/** The shell's one Ctrl/Cmd+S: saves the active scope, or jumps to its first error. */
export function useSaveShortcut() {
  useShortcut({
    id: "shell.save",
    keys: "Mod+S",
    label: t("steward.form.save"),
    scope: "Editor",
    allowInInput: true,
    allowInModal: true,
    when: () => activeDraftScope() !== undefined,
    run: () => activeDraftScope()?.save(),
  })
}

/** The typed route that opens an unsaved draft with its tab, file and field intact. */
export type DraftTarget =
  | SettingTarget
  | { to: "/translations" | "/announcements" }
  | { to: "/npcs/$id"; params: { id: string } }
  | { to: "/network"; search: { tab: "settings"; file: string } }
  | { to: "/system"; search: { tab: "settings"; file: string } }
  | { to: "/services/$name"; params: { name: string }; search: { tab: "settings"; file: string } }

/** An unsaved draft in the store, wherever its editor is: what it is, the page that edits it, and its change count. */
export type DraftPlace = {
  file: string
  label: string
  href: string
  target: DraftTarget
  changes: number
  /** Changed field paths for setting group drafts, used for field previews and per-topic discard. */
  paths?: readonly string[]
  /** Service associated with a setting group or plugin file draft. */
  service?: string
}

/** Navigates directly to the editor that owns `place`, preserving tab, file and field parameters. */
export function openDraftPlace(navigate: UseNavigateResult<string>, place: Pick<DraftPlace, "target">): void {
  const { target } = place
  if ("label" in target) {
    openSettingHome(navigate, target)
    return
  }
  switch (target.to) {
    case "/translations":
    case "/announcements":
      void navigate({ to: target.to })
      return
    case "/npcs/$id":
      void navigate({ to: target.to, params: target.params })
      return
    case "/network":
    case "/system":
      void navigate({ to: target.to, search: target.search })
      return
    case "/services/$name":
      void navigate({ to: target.to, params: target.params, search: target.search })
  }
}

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
      const to = page === "translations" ? "/translations" : "/announcements"
      places.push({ file, label: t("steward.shell.page", { page }), href: to, target: { to }, changes })
      continue
    }
    if (file.startsWith("npc:")) {
      const id = file.slice("npc:".length)
      const target: DraftTarget = { to: "/npcs/$id", params: { id } }
      places.push({
        file,
        label: npcName(entries) ?? t("steward.npcs.unnamed"),
        href: targetHref(target),
        target,
        changes: 1,
      })
      continue
    }
    if (file.startsWith("plugin:")) {
      const [service = "", path = ""] = file.slice("plugin:".length).split(/:(.*)/s)
      const target = pluginDraftTarget(service, file)
      places.push({
        file,
        label: path,
        href: targetHref(target),
        target,
        changes: 1,
        service: service || undefined,
      })
      continue
    }
    if (isGroupId(file)) places.push(...groupPlaces(file, entries))
  }
  return places
}

/**
 * The places of one setting group's draft, one for each topic that owns a changed field, so a group that several pages
 * share marks only the page whose field changed.
 */
function groupPlaces(file: string, entries: Record<string, unknown>): DraftPlace[] {
  const [service = "", name = ""] = file.split("/")
  const location = {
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
  }
  const byTopic = new Map<string, { topic: SettingsTopic | undefined; paths: string[] }>()
  for (const path of Object.keys(entries)) {
    const topic = topicOfField(file, path)
    const key = topic?.id ?? ""
    const known = byTopic.get(key)
    if (known) known.paths.push(path)
    else byTopic.set(key, { topic, paths: [path] })
  }
  return [...byTopic.values()].map(({ topic, paths }) => {
    const home = settingHome(location, topic ? paths[0] : undefined)
    return {
      file,
      label: topic ? t(topic.title) : name,
      href: targetHref(home),
      target: home,
      changes: paths.length,
      paths,
      service: service || undefined,
    }
  })
}

/** Returns the typed settings-tab target that opens a service's raw plugin file `file`. */
export function pluginDraftTarget(service: string, file: string): DraftTarget {
  const search = { tab: "settings" as const, file }
  if (service === NETWORK || service === NETWORK_PAGE) return { to: "/network", search }
  if (service === "steward" || service === "steward-agent") return { to: "/system", search }
  return { to: "/services/$name", params: { name: service }, search }
}

function targetHref(target: DraftTarget): string {
  if (target.to === "/services/$name") return `/services/${target.params.name}`
  if (target.to === "/npcs/$id") return `/npcs/${target.params.id}`
  return target.to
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
