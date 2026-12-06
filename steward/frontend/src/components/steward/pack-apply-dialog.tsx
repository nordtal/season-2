import { useCallback, useEffect, useRef, useState, type RefObject } from "react"
import { useQueryClient } from "@tanstack/react-query"
import { toast } from "sonner"

import { api, ApiError, type PackBlockReason, type PackPublication, type PackStatus } from "@/lib/api"
import { dismissPackToast } from "@/lib/pack-watch"
import { useAskForRun, usePackStatus } from "@/lib/queries"
import { keys } from "@/lib/query-keys"
import { choice, span, t } from "@/lib/texts"
import { Failure } from "@/components/steward/query-state"
import { runKind } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { SpinnerIcon } from "@/components/ui/icons"
import {
  ResponsiveAlertDialog,
  ResponsiveAlertDialogCancel,
  ResponsiveAlertDialogContent,
  ResponsiveAlertDialogDescription,
  ResponsiveAlertDialogFooter,
  ResponsiveAlertDialogHeader,
  ResponsiveAlertDialogTitle,
} from "@/components/ui/responsive-dialog"

/** Formats a server-derived block reason enum into localized plain text. */
export function packBlockReasonText(reason: PackBlockReason): string {
  return t("steward.game.pack-block-reason", { reason: choice(reason) })
}

function restorePageFocus(target: HTMLElement | null): void {
  if (target && target.isConnected) {
    target.focus({ preventScroll: true })
    return
  }
  const heading = document.querySelector<HTMLElement>("main h1, h1")
  if (heading) {
    if (!heading.hasAttribute("tabindex")) heading.setAttribute("tabindex", "-1")
    heading.focus({ preventScroll: true })
  }
}

/**
 * Shared confirmation dialog for applying the exact published resource pack to SMP.
 * Invoked from both the SMP Resource pack section and the post-save action toast.
 */
export function PackApplyDialog({
  open,
  onOpenChange,
  returnFocusTo = null,
  returnFocusRef,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  returnFocusTo?: HTMLElement | null
  returnFocusRef?: RefObject<HTMLElement | null>
}) {
  if (!open) return null
  return (
    <PackApplyDialogOpen onOpenChange={onOpenChange} returnFocusTo={returnFocusTo} returnFocusRef={returnFocusRef} />
  )
}

function PackApplyDialogOpen({
  onOpenChange,
  returnFocusTo,
  returnFocusRef,
}: {
  onOpenChange: (open: boolean) => void
  returnFocusTo: HTMLElement | null
  returnFocusRef?: RefObject<HTMLElement | null>
}) {
  const client = useQueryClient()
  const pack = usePackStatus(true)
  const ask = useAskForRun()
  const status = pack.data

  const [approved, setApproved] = useState<Pick<PackPublication, "publicationId" | "sha1"> | null>(null)
  const [replacedCount, setReplacedCount] = useState(0)
  const [failure, setFailure] = useState<unknown>(null)
  const [pending, setPending] = useState(false)
  const noticeRef = useRef<HTMLParagraphElement>(null)
  const closeLostHandled = useRef(false)

  const resolveReturnFocus = useCallback(
    () => returnFocusRef?.current ?? returnFocusTo,
    [returnFocusRef, returnFocusTo],
  )

  const closeWithReason = useCallback(
    (reasons: readonly PackBlockReason[]) => {
      if (closeLostHandled.current) return
      closeLostHandled.current = true
      const detail =
        reasons.length > 0 ? packBlockReasonText(reasons[0]) : t("steward.game.pack-block-reason", { reason: "other" })
      toast.warning(t("steward.game.pack-swap-lost", { reason: detail }))
      onOpenChange(false)
      queueMicrotask(() => restorePageFocus(resolveReturnFocus()))
    },
    [onOpenChange, resolveReturnFocus],
  )

  // Track exact main publication without triggering cascading effect renders.
  const currentMain = status?.apply.eligible ? status.main : undefined
  if (currentMain && approved === null) {
    setApproved({ publicationId: currentMain.publicationId, sha1: currentMain.sha1 })
  } else if (
    currentMain &&
    approved !== null &&
    (approved.publicationId !== currentMain.publicationId || approved.sha1 !== currentMain.sha1)
  ) {
    setApproved({ publicationId: currentMain.publicationId, sha1: currentMain.sha1 })
    setReplacedCount((count) => count + 1)
    setFailure(null)
  }

  useEffect(() => {
    if (replacedCount > 0) {
      noticeRef.current?.focus({ preventScroll: true })
    }
  }, [replacedCount])

  useEffect(() => {
    if (!status) return
    if (!status.apply.eligible || !status.main) {
      closeWithReason(status.apply.reasons)
    }
  }, [status, closeWithReason])

  const submit = async () => {
    if (!approved || pending) return
    setFailure(null)
    setPending(true)
    try {
      const run = await ask.mutateAsync({
        kind: "LIVE_SWAP",
        packPublicationId: approved.publicationId,
        packSha1: approved.sha1,
      })
      setPending(false)
      dismissPackToast()
      onOpenChange(false)
      toast.success(t("steward.operations.entered", { kind: runKind("LIVE_SWAP"), run: run.id }))
    } catch (error) {
      setPending(false)
      if (error instanceof ApiError && error.status === 409 && error.code === "PACK_CHANGED") {
        setReplacedCount((count) => count + 1)
        await client.invalidateQueries({ queryKey: keys.pack })
        queueMicrotask(() => noticeRef.current?.focus({ preventScroll: true }))
        return
      }
      if (error instanceof ApiError && error.status === 409 && error.code === "PACK_INELIGIBLE") {
        let freshReasons = status?.apply.reasons ?? []
        try {
          const fresh = await client.fetchQuery({
            queryKey: keys.pack,
            queryFn: () => api<PackStatus>("/api/pack"),
            staleTime: 0,
          })
          freshReasons = fresh.apply.reasons
        } catch {
          // Fall back to the last known reasons if refetch fails.
        }
        closeWithReason(freshReasons)
        return
      }
      setFailure(error)
    }
  }

  const countdown = status ? span(status.countdownSeconds) : ""

  return (
    <ResponsiveAlertDialog
      open
      onOpenChange={(next) => {
        if (!next && pending) return
        onOpenChange(next)
      }}
    >
      <ResponsiveAlertDialogContent
        onCloseAutoFocus={(event) => {
          const target = resolveReturnFocus()
          if (!target || !target.isConnected) {
            event.preventDefault()
            restorePageFocus(null)
          }
        }}
      >
        <ResponsiveAlertDialogHeader>
          <ResponsiveAlertDialogTitle>{t("steward.game.pack-swap-ask")}</ResponsiveAlertDialogTitle>
          <ResponsiveAlertDialogDescription>
            {status ? t("steward.game.pack-swap-countdown", { duration: countdown }) : t("steward.game.pack-swap-note")}
          </ResponsiveAlertDialogDescription>
        </ResponsiveAlertDialogHeader>

        <div className="flex flex-col gap-2 text-body">
          {replacedCount > 0 ? (
            <p
              ref={noticeRef}
              role="status"
              aria-live="polite"
              tabIndex={-1}
              className="rounded-md border border-border bg-control px-3 py-2 text-label text-warning outline-none focus-visible:ring-2 focus-visible:ring-ring"
            >
              {t("steward.game.pack-swap-changed")}
            </p>
          ) : null}

          {approved ? (
            <div className="flex flex-col gap-1">
              <span className="text-caption text-muted-foreground">{t("steward.game.pack")}</span>
              <code className="break-all font-mono text-caption text-foreground">{approved.sha1}</code>
            </div>
          ) : null}

          {status?.map ? (
            <div className="flex flex-col gap-0.5 text-label text-muted-foreground">
              <p>{t("steward.game.pack-swap-map")}</p>
              <span className="inline-flex items-baseline gap-1.5 text-caption">
                <span>{t("steward.game.pack-map")}</span>
                <code className="font-mono text-foreground">{status.map.sha1.slice(0, 8)}</code>
              </span>
            </div>
          ) : null}

          <p className="text-label text-muted-foreground">{t("steward.game.pack-swap-hold")}</p>
        </div>

        {failure ? <Failure error={failure} write /> : null}

        <ResponsiveAlertDialogFooter>
          <ResponsiveAlertDialogCancel disabled={pending}>{t("steward.form.cancel")}</ResponsiveAlertDialogCancel>
          <Button type="button" disabled={pending || approved === null} onClick={() => void submit()}>
            {pending ? <SpinnerIcon aria-hidden className="animate-spin" /> : null}
            {t("steward.game.pack-swap")}
          </Button>
        </ResponsiveAlertDialogFooter>
      </ResponsiveAlertDialogContent>
    </ResponsiveAlertDialog>
  )
}
