import { useCallback, useEffect, useRef } from "react"
import { useQueryClient } from "@tanstack/react-query"

import { api, type PackStatus } from "@/lib/api"
import { onLiveReconnect, onLiveTopic } from "@/lib/live"
import {
  closePackApplyDialog,
  dismissPackToast,
  getPackWatchSnapshot,
  markWatchStale,
  openPackApplyDialog,
  pruneExpired,
  reconcilePackStatus,
  resetPackWatchStore,
  RETRY_BACKOFF_MS,
  usePackWatchSnapshot,
  WATCH_TTL_MS,
} from "@/lib/pack-watch"
import { keys } from "@/lib/query-keys"
import { useShortcut } from "@/lib/shortcuts"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { useTier } from "@/lib/viewport"
import { PackApplyDialog } from "@/components/steward/pack-apply-dialog"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import { XIcon } from "@/components/ui/icons"

/**
 * Shell-mounted resource pack save watcher, single post-save action toast, and shared apply dialog.
 * Never steals focus from active editors; provides a registered shortcut to focus the notification region.
 */
export function PackSaveWatcher() {
  const client = useQueryClient()
  const state = usePackWatchSnapshot()
  const isMobile = useTier() === "phone"
  const regionRef = useRef<HTMLDivElement>(null)
  const applyButtonRef = useRef<HTMLButtonElement>(null)
  const backoffIndex = useRef(0)
  const retryTimer = useRef<number | null>(null)
  const inFlight = useRef(false)
  const pendingRecheck = useRef(false)
  const checkRef = useRef<() => Promise<void>>(async () => {})

  const clearRetryTimer = useCallback(() => {
    if (retryTimer.current !== null) {
      window.clearTimeout(retryTimer.current)
      retryTimer.current = null
    }
  }, [])

  const checkWatches = useCallback(async () => {
    pruneExpired()
    if (inFlight.current) {
      pendingRecheck.current = true
      return
    }
    const latest = getPackWatchSnapshot()
    const currentWatches = latest.watches
    const hasToast = latest.toast !== null
    if (currentWatches.length === 0 && !hasToast) return

    inFlight.current = true
    clearRetryTimer()
    try {
      if (currentWatches.length > 0) {
        for (const watch of currentWatches) {
          const query = new URLSearchParams({ watchXid: watch.saveXid })
          if (watch.observedSha1) query.set("observedSha1", watch.observedSha1)
          const status = await api<PackStatus>(`/api/pack?${query}`)
          client.setQueryData(keys.pack, status)
          reconcilePackStatus(status, watch.saveXid, t("steward.game.pack-published"))
        }
      } else if (hasToast) {
        const status = await api<PackStatus>("/api/pack")
        client.setQueryData(keys.pack, status)
        reconcilePackStatus(status)
      }
      backoffIndex.current = 0
    } catch {
      markWatchStale()
      const delay = RETRY_BACKOFF_MS[Math.min(backoffIndex.current, RETRY_BACKOFF_MS.length - 1)]
      backoffIndex.current += 1
      retryTimer.current = window.setTimeout(() => {
        void checkRef.current()
      }, delay)
    } finally {
      inFlight.current = false
      if (pendingRecheck.current) {
        pendingRecheck.current = false
        void checkRef.current()
      }
    }
  }, [client, clearRetryTimer])

  useEffect(() => {
    checkRef.current = checkWatches
  }, [checkWatches])

  const latestWatchXid = state.watches[state.watches.length - 1]?.saveXid ?? null

  // Check immediately whenever a newer watch is registered.
  useEffect(() => {
    if (!latestWatchXid) return
    void checkRef.current()
  }, [latestWatchXid])

  // Re-check on PACK live topic updates and live stream reconnects.
  useEffect(() => {
    const offTopic = onLiveTopic("PACK", () => void checkRef.current())
    const offReconnect = onLiveReconnect(() => void checkRef.current())
    return () => {
      offTopic()
      offReconnect()
    }
  }, [])

  // One-shot expiration timer for the earliest pending watch or 5-minute action toast.
  useEffect(() => {
    const deadlines: number[] = []
    if (state.toast !== null) deadlines.push(state.toast.expiresAt)
    for (const watch of state.watches) deadlines.push(watch.registeredAt + WATCH_TTL_MS)
    if (deadlines.length === 0) return undefined
    const delay = Math.max(50, Math.min(...deadlines) - Date.now())
    const timer = window.setTimeout(() => pruneExpired(), delay)
    return () => window.clearTimeout(timer)
  }, [state.toast, state.watches])

  // Clear watches and timers on sign-out / shell unmount.
  useEffect(() => {
    return () => {
      clearRetryTimer()
      resetPackWatchStore()
    }
  }, [clearRetryTimer])

  useShortcut({
    id: "global.focus-notifications",
    keys: "Alt+N",
    label: t("steward.game.pack-shortcut"),
    scope: "Global",
    allowInInput: true,
    run: () => {
      if (applyButtonRef.current) {
        applyButtonRef.current.focus({ preventScroll: true })
        return
      }
      const toaster = document.querySelector<HTMLElement>("[data-sonner-toaster] [tabindex], [data-sonner-toaster]")
      if (toaster) {
        if (!toaster.hasAttribute("tabindex")) toaster.setAttribute("tabindex", "-1")
        toaster.focus({ preventScroll: true })
        return
      }
      regionRef.current?.focus({ preventScroll: true })
    },
  })

  return (
    <>
      <div role="status" aria-live="polite" aria-atomic="true" className="sr-only" data-pack-announcer="">
        {state.announcement}
      </div>

      {state.toast ? (
        <div
          ref={regionRef}
          role="region"
          tabIndex={-1}
          aria-label={t("steward.game.pack-shortcut")}
          data-pack-notification-region=""
          className={cn(
            "fixed bottom-16 z-50 flex max-w-sm items-center gap-3 rounded-lg border border-border bg-popover px-3 py-2.5 text-popover-foreground shadow-md outline-none focus-visible:ring-2 focus-visible:ring-ring",
            isMobile ? "inset-x-4 mx-auto" : "right-4",
          )}
        >
          <TERM_ICON.pack aria-hidden className="size-4 shrink-0 text-muted-foreground" />
          <div className="flex min-w-0 flex-1 flex-col gap-0.5">
            <span className="text-label font-medium text-foreground">{t("steward.game.pack-published")}</span>
            <code className="font-mono text-caption text-muted-foreground">{state.toast.sha1.slice(0, 8)}</code>
          </div>
          <Button
            ref={applyButtonRef}
            type="button"
            variant="default"
            size="xs"
            onClick={() => openPackApplyDialog(applyButtonRef.current)}
          >
            {t("steward.game.pack-swap")}
          </Button>
          <Button
            type="button"
            variant="ghost"
            size="icon-xs"
            aria-label={t("steward.form.cancel")}
            onClick={() => dismissPackToast()}
          >
            <XIcon aria-hidden className="size-3.5" />
          </Button>
        </div>
      ) : null}

      <PackApplyDialog
        open={state.dialogOpen}
        onOpenChange={(next) => {
          if (!next) closePackApplyDialog()
        }}
        returnFocusTo={state.dialogTrigger?.returnFocusTo ?? null}
      />
    </>
  )
}
