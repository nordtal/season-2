import { CursorClickIcon, SpinnerIcon, XIcon } from "@/components/ui/icons"
import { useQuery, type UseQueryResult } from "@tanstack/react-query"
import { createContext, use, type ReactNode } from "react"

import { api, type CaptureReadiness } from "@/lib/api"
import { RECONCILE } from "@/lib/live"
import { keys } from "@/lib/query-keys"
import { t } from "@/lib/texts"
import { Button } from "@/components/ui/button"

/** Shared readiness query across all four Steward-to-SMP in-game capture modes. */
export function useCaptureReadiness(): UseQueryResult<CaptureReadiness> {
  return useQuery({
    queryKey: keys.captureReadiness,
    queryFn: () => api<CaptureReadiness>("/api/smp/capture"),
    // No topic tells when a player joins or leaves, so it is read again whenever the admin returns from the game.
    refetchInterval: RECONCILE,
    refetchOnMount: "always",
    refetchOnWindowFocus: "always",
  })
}

/** Why the admin's player cannot run an in-game capture now, or null when ready or still loading. */
export function captureBlockedBy(readiness: CaptureReadiness | undefined): string | null {
  if (readiness === undefined || readiness.taker === "READY") return null
  return readiness.taker === "UNLINKED" ? t("steward.answer.preview-unlinked") : t("steward.answer.take-in-offline")
}

/** Shared start button for any in-game capture mode. */
export function CaptureStartButton({
  ref,
  label,
  ariaLabel,
  disabled,
  busy = false,
  icon,
  onStart,
}: {
  ref?: React.Ref<HTMLButtonElement>
  label: string
  ariaLabel?: string
  disabled: boolean
  busy?: boolean
  icon?: ReactNode
  onStart: () => void
}) {
  return (
    <Button
      ref={ref}
      type="button"
      variant="outline"
      aria-label={ariaLabel}
      disabled={disabled}
      aria-busy={busy || undefined}
      className="max-sm:w-full"
      onClick={onStart}
    >
      {busy ? <SpinnerIcon className="animate-spin" aria-hidden /> : (icon ?? <CursorClickIcon aria-hidden />)}
      {label}
    </Button>
  )
}

/** Shared waiting / cancel / done controls while an in-game capture session is active. */
export function CaptureSessionControls({
  notice = t("steward.game.capture-waiting"),
  disabled,
  busyAction = null,
  cancelLabel,
  doneLabel,
  onCancel,
  onDone,
}: {
  notice?: string
  disabled?: boolean
  busyAction?: "cancel" | "done" | null
  cancelLabel: string
  doneLabel?: string
  onCancel: () => void
  onDone?: () => void
}) {
  return (
    <div className="flex flex-wrap items-center gap-2">
      <div className="flex flex-wrap items-center gap-2 max-sm:w-full">
        <Button
          type="button"
          variant={onDone ? "secondary" : "destructive"}
          className={onDone ? "max-sm:flex-1" : "max-sm:w-full"}
          disabled={disabled}
          aria-busy={busyAction === "cancel" || undefined}
          onClick={onCancel}
        >
          {busyAction === "cancel" ? (
            <SpinnerIcon className="animate-spin" aria-hidden />
          ) : onDone ? null : (
            <XIcon aria-hidden />
          )}
          {cancelLabel}
        </Button>
        {onDone && doneLabel ? (
          <Button
            type="button"
            className="max-sm:flex-1"
            disabled={disabled}
            aria-busy={busyAction === "done" || undefined}
            onClick={onDone}
          >
            {busyAction === "done" ? <SpinnerIcon className="animate-spin" aria-hidden /> : null}
            {doneLabel}
          </Button>
        ) : null}
      </div>
      <p className="text-caption text-muted-foreground">{notice}</p>
    </div>
  )
}

/** True inside a workspace that already surfaces the capture readiness notice once at the top. */
export const CaptureNoticeHoistedContext = createContext(false)

/** Renders the in-game capture readiness notice once per workspace and suppresses duplicate per-button notes inside. */
export function CaptureNoticeScope({ children }: { children: ReactNode }) {
  const readiness = useCaptureReadiness()
  const blocked = captureBlockedBy(readiness.data)
  return (
    <CaptureNoticeHoistedContext value={true}>
      {blocked !== null ? (
        <div
          role="status"
          className="rounded-md border border-border bg-card px-3 py-2 text-caption text-muted-foreground"
        >
          {blocked}
        </div>
      ) : null}
      {children}
    </CaptureNoticeHoistedContext>
  )
}

/** Shows why the admin's player cannot capture right now, omitted when ready, disabled, or hoisted to the workspace. */
export function CaptureBlockedNote({ blocked, disabled }: { blocked: string | null; disabled: boolean }) {
  const hoisted = use(CaptureNoticeHoistedContext)
  if (hoisted) return null
  return blocked !== null && !disabled ? <p className="text-caption text-muted-foreground">{blocked}</p> : null
}
