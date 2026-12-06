import { useSyncExternalStore } from "react"

import type { PackPublication, PackStatus, PackWatch } from "@/lib/api"

/** How long an unresolved save watch remains active before expiring silently. */
export const WATCH_TTL_MS = 15 * 60_000

/** How long a published resource pack action toast stays visible before expiring. */
export const TOAST_TTL_MS = 5 * 60_000

/** Backoff schedule in milliseconds when a watch GET request fails transiently. */
export const RETRY_BACKOFF_MS = [2_000, 5_000, 10_000, 30_000] as const

export type PendingPackWatch = {
  saveXid: string
  observedPublicationId?: number
  observedSha1?: string
  registeredAt: number
}

export type PackActionToast = {
  attemptId: number
  publicationId: number
  sha1: string
  shownAt: number
  expiresAt: number
}

export type PackApplyTrigger = {
  returnFocusTo: HTMLElement | null
}

export type PackWatchSnapshot = {
  watches: readonly PendingPackWatch[]
  toast: PackActionToast | null
  stale: boolean
  dialogOpen: boolean
  dialogTrigger: PackApplyTrigger | null
  announcement: string
}

const listeners = new Set<() => void>()
const notifiedAttempts = new Set<number>()

let watches: PendingPackWatch[] = []
let activeToast: PackActionToast | null = null
let stale = false
let dialogOpen = false
let dialogTrigger: PackApplyTrigger | null = null
let announcement = ""

let cached: PackWatchSnapshot = snapshot()

function snapshot(): PackWatchSnapshot {
  return {
    watches: [...watches],
    toast: activeToast,
    stale,
    dialogOpen,
    dialogTrigger,
    announcement,
  }
}

function emit() {
  cached = snapshot()
  for (const listener of listeners) listener()
}

/** Returns the latest synchronous snapshot of watches and toast state. */
export function getPackWatchSnapshot(): PackWatchSnapshot {
  return cached
}

/** Registers a newly committed pack-affecting save, replacing any older watch and withdrawing its outstanding toast. */
export function registerPackWatch(watch: PackWatch, now = Date.now()): void {
  if (!watch.saveXid) return
  pruneExpired(now)
  if (watches.some((item) => item.saveXid === watch.saveXid)) return
  watches = [
    {
      saveXid: watch.saveXid,
      observedPublicationId: watch.observedPublicationId,
      observedSha1: watch.observedSha1,
      registeredAt: now,
    },
  ]
  activeToast = null
  emit()
}

/** Opens the shared pack apply confirmation dialog from either the SMP strip or the post-save action toast. */
export function openPackApplyDialog(returnFocusTo: HTMLElement | null = null): void {
  dialogOpen = true
  dialogTrigger = { returnFocusTo }
  emit()
}

/** Closes the shared pack apply confirmation dialog. */
export function closePackApplyDialog(): void {
  if (!dialogOpen) return
  dialogOpen = false
  emit()
}

/** Dismisses the currently visible post-save action toast without affecting pending watches. */
export function dismissPackToast(): void {
  if (activeToast === null) return
  activeToast = null
  emit()
}

/** Removes expired watches and any expired action toast. */
export function pruneExpired(now = Date.now()): void {
  let changed = false
  const remaining = watches.filter((item) => now - item.registeredAt < WATCH_TTL_MS)
  if (remaining.length !== watches.length) {
    watches = remaining
    changed = true
  }
  if (activeToast !== null && now >= activeToast.expiresAt) {
    activeToast = null
    changed = true
  }
  if (changed) emit()
}

/** Marks watch resolution stale after a transient GET failure without clearing watches or proving anything. */
export function markWatchStale(): void {
  if (stale) return
  stale = true
  emit()
}

/**
 * Applies a fresh {@code GET /api/pack} response to one watched save and reconciles any active action toast.
 * Never infers coverage, supersession or eligibility unless {@code status} actually arrived from the server.
 */
export function reconcilePackStatus(
  status: PackStatus,
  watchedXid?: string,
  announcementText?: string,
  now = Date.now(),
): void {
  let changed = false
  if (stale) {
    stale = false
    changed = true
  }

  // Reconcile any existing action toast against supersession, newer attempts, or lost eligibility.
  if (activeToast !== null) {
    const main: PackPublication | undefined = status.main
    const superseded =
      main !== undefined && (main.publicationId !== activeToast.publicationId || main.sha1 !== activeToast.sha1)
    const newerAttempt = status.currentAttempt !== undefined && status.currentAttempt.id > activeToast.attemptId
    if (!status.apply.eligible || superseded || newerAttempt || now >= activeToast.expiresAt) {
      activeToast = null
      changed = true
    }
  }

  const resolved = status.watch
  if (watchedXid && resolved && resolved.saveXid === watchedXid) {
    if (resolved.state === "UNCHANGED" || resolved.state === "FAILED") {
      watches = watches.filter((item) => item.saveXid !== watchedXid)
      changed = true
    } else if (resolved.state === "PUBLISHED") {
      watches = watches.filter((item) => item.saveXid !== watchedXid)
      changed = true
      const attemptId = resolved.attemptId
      const main = status.main
      const matchesCurrent =
        main !== undefined && resolved.publicationId === main.publicationId && resolved.sha1 === main.sha1
      if (
        resolved.changed &&
        attemptId !== undefined &&
        !notifiedAttempts.has(attemptId) &&
        status.apply.eligible &&
        matchesCurrent &&
        main !== undefined
      ) {
        notifiedAttempts.add(attemptId)
        activeToast = {
          attemptId,
          publicationId: main.publicationId,
          sha1: main.sha1,
          shownAt: now,
          expiresAt: now + TOAST_TTL_MS,
        }
        if (announcementText) announcement = announcementText
      }
    }
  }

  pruneExpired(now)
  if (changed) emit()
}

/** Clears all session watches and toasts on sign-out or test teardown. */
export function resetPackWatchStore(): void {
  watches = []
  activeToast = null
  stale = false
  dialogOpen = false
  dialogTrigger = null
  announcement = ""
  notifiedAttempts.clear()
  emit()
}

/** Subscribes a React component to the central pack save-watch store. */
export function usePackWatchSnapshot(): PackWatchSnapshot {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    () => cached,
    () => cached,
  )
}
