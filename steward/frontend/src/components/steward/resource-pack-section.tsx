import { useId, useRef, useState } from "react"
import { Link } from "@tanstack/react-router"
import { toast } from "sonner"

import { alertsForService, currentAlerts } from "@/lib/alerts"
import type { PackBlockReason, PackStatus, Run } from "@/lib/api"
import { bytes, dateTime, parseInstant, time } from "@/lib/format"
import { notify } from "@/lib/notify"
import { useActiveRun, useAlerts, useBuildPackAgain, usePackStatus, useResolvePackOffer } from "@/lib/queries"
import { runPath } from "@/lib/run-path"
import { span, t } from "@/lib/texts"
import { useNow } from "@/lib/use-now"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { copyToClipboard } from "@/components/steward/identity"
import { PackApplyDialog, packBlockReasonText } from "@/components/steward/pack-apply-dialog"
import { QueryState } from "@/components/steward/query-state"
import { AlertCue, Hint, Status } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { CancelButton, cancellable } from "@/pages/operations"
import { Button } from "@/components/ui/button"
import { SpinnerIcon } from "@/components/ui/icons"

/**
 * Flat resource pack workspace section placed directly above the SMP console.
 * Shows published pack identity, proven metadata, active builds, failures, live swap progress, and recovery guards.
 */
export function ResourcePackSection() {
  const status = usePackStatus()
  const activeRun = useActiveRun()
  const alerts = useAlerts()
  const packAlerts = alertsForService("smp", currentAlerts(alerts)).filter((alert) => alert.type === "pack")

  return (
    <section aria-label={t("steward.game.pack")} data-resource-pack-section="" className="border-b border-border pb-3">
      <QueryState query={status} rows={1}>
        {(data) => (
          <ResourcePackContent
            status={data}
            liveSwapRun={activeRun.data?.run?.kind === "LIVE_SWAP" ? activeRun.data.run : null}
            packAlerts={packAlerts}
          />
        )}
      </QueryState>
    </section>
  )
}

function ResourcePackContent({
  status,
  liveSwapRun,
  packAlerts,
}: {
  status: PackStatus
  liveSwapRun: Run | null
  packAlerts: ReturnType<typeof alertsForService>
}) {
  const retry = useBuildPackAgain()
  const resolveOffer = useResolvePackOffer()
  const now = useNow()
  const reasonsId = useId()
  const applyButtonRef = useRef<HTMLButtonElement>(null)
  const [applyOpen, setApplyOpen] = useState(false)

  const attempt = status.currentAttempt
  const building = attempt?.state === "BUILDING" || attempt?.state === "QUEUED"
  const failedAttempt =
    attempt !== undefined
      ? attempt.state === "FAILED"
        ? attempt
        : attempt.state === "QUEUED" && status.retry.failedAttemptId !== undefined
          ? { id: status.retry.failedAttemptId, error: status.latest?.error }
          : null
      : status.latest?.state === "FAILED"
        ? { id: status.retry.failedAttemptId ?? status.latest.id, error: status.latest.error }
        : null
  const canApply = status.apply.eligible && status.main !== undefined
  const applyReasons = canApply ? [] : status.apply.reasons
  const retryReasons = failedAttempt !== null && !status.retry.eligible ? status.retry.reasons : []
  const allReasons = Array.from(new Set<PackBlockReason>([...applyReasons, ...retryReasons])).filter(
    (reason) => !(status.main === undefined && reason === "NO_PUBLISHED_PACK"),
  )
  const describeIds = (reasons: readonly PackBlockReason[]) =>
    reasons.length > 0 ? reasons.map((reason) => `${reasonsId}-${reason}`).join(" ") : undefined

  const metadataText = provenMetadata(status.main?.sizeBytes, status.main?.builtAt)

  return (
    <div className="flex flex-col gap-2">
      <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
        <div className="flex min-w-0 flex-wrap items-baseline gap-x-3 gap-y-1">
          <h2 className="inline-flex items-center gap-1.5 text-heading text-foreground">
            <TERM_ICON.pack aria-hidden className="size-3 shrink-0 text-muted-foreground" />
            {t("steward.game.pack")}
          </h2>

          {status.main ? (
            <ShaCode sha1={status.main.sha1} />
          ) : (
            <span id={`${reasonsId}-NO_PUBLISHED_PACK`} className="text-body text-muted-foreground">
              {t("steward.game.pack-none")}
            </span>
          )}

          {metadataText ? <span className="text-caption text-muted-foreground tnum">{metadataText}</span> : null}

          {status.map ? (
            <span className="inline-flex items-baseline gap-1.5 text-caption text-muted-foreground">
              <span>{t("steward.game.pack-map")}</span>
              <ShaCode sha1={status.map.sha1} />
            </span>
          ) : null}

          {building && attempt ? (
            <span className="inline-flex items-center gap-1.5 text-caption text-muted-foreground tnum">
              <SpinnerIcon aria-hidden className="size-3 animate-spin" />
              {t("steward.game.pack-building", { at: time(attempt.startedAt) })}
            </span>
          ) : null}

          {packAlerts.length > 0 ? <AlertCue alerts={packAlerts} /> : null}
        </div>

        <div className="flex flex-wrap items-center gap-2">
          {failedAttempt ? (
            <Button
              type="button"
              variant="outline"
              size="xs"
              disabled={!status.retry.eligible || retry.isPending}
              aria-describedby={describeIds(retryReasons)}
              onClick={() =>
                retry.mutate(status.retry.failedAttemptId, {
                  onSuccess: () => toast.success(t("steward.game.pack-again-sent")),
                  onError: (error) => notify.failed(error, t("steward.game.pack-again-failed")),
                })
              }
            >
              <TERM_ICON.retry aria-hidden className="size-3" />
              {t("steward.game.pack-again")}
            </Button>
          ) : null}

          <Button
            ref={applyButtonRef}
            type="button"
            variant="outline"
            size="xs"
            disabled={!canApply}
            aria-describedby={describeIds(applyReasons)}
            onClick={() => setApplyOpen(true)}
          >
            <TERM_ICON.pack aria-hidden className="size-3" />
            {t("steward.game.pack-swap")}
          </Button>
          <PackApplyDialog open={applyOpen} onOpenChange={setApplyOpen} returnFocusRef={applyButtonRef} />
        </div>
      </div>

      {allReasons.length > 0 ? (
        <ul className="flex flex-col gap-0.5 text-caption text-muted-foreground">
          {allReasons.map((reason) => (
            <li key={reason} id={`${reasonsId}-${reason}`}>
              {packBlockReasonText(reason)}
            </li>
          ))}
        </ul>
      ) : null}

      {failedAttempt ? (
        <p className="flex items-start gap-1.5 text-caption wrap-anywhere text-destructive-text">
          <TERM_ICON.warning aria-hidden className="mt-0.5 size-3 shrink-0" />
          <span>{t("steward.game.pack-failed", { reason: failedAttempt.error ?? "" })}</span>
        </p>
      ) : null}

      {status.inputError ? (
        <p className="flex items-start gap-1.5 text-caption wrap-anywhere text-warning">
          <TERM_ICON.warning aria-hidden className="mt-0.5 size-3 shrink-0" />
          <span>{t("steward.game.pack-input-error", { reason: status.inputError.message })}</span>
        </p>
      ) : null}

      {liveSwapRun ? <ActiveLiveSwapLine run={liveSwapRun} now={now} /> : null}

      {status.unresolvedOffers.length > 0 ? (
        <div className="flex flex-col gap-1 text-caption text-warning">
          <span className="font-medium">{t("steward.game.pack-offer-unresolved")}</span>
          {status.unresolvedOffers.map((offer) => (
            <div key={offer.offerId} className="flex flex-wrap items-center gap-x-3 gap-y-1">
              <span>
                {offer.audienceUnknown
                  ? t("steward.game.pack-offer-audience-unknown")
                  : t("steward.game.pack-offer-paused-players", { count: offer.affectedPlayers.length })}
              </span>
              <ShaCode sha1={offer.mainSha1} />
              {offer.mapSha1 ? <ShaCode sha1={offer.mapSha1} /> : null}
              {offer.runId !== undefined ? (
                <Link
                  {...runPath({ id: offer.runId, kind: "LIVE_SWAP" })}
                  className="text-primary-text underline-offset-4 hover:underline"
                >
                  {t("steward.overview.open-run")}
                </Link>
              ) : null}
              <AskThenAct
                trigger={
                  <Button type="button" variant="outline" size="xs">
                    {t("steward.game.pack-offer-resolve")}
                  </Button>
                }
                title={t("steward.game.pack-offer-resolve-ask")}
                description={t("steward.game.pack-offer-resolve-note")}
                action={t("steward.game.pack-offer-resolve")}
                act={async () => {
                  try {
                    await resolveOffer.mutateAsync(offer.offerId)
                    toast.success(t("steward.game.pack-offer-resolved"))
                  } catch (error) {
                    notify.failed(error, t("steward.game.pack-offer-resolve-failed"))
                    throw error
                  }
                }}
              />
            </div>
          ))}
        </div>
      ) : null}
    </div>
  )
}

function ShaCode({ sha1 }: { sha1: string }) {
  return (
    <Hint tip={<code className="break-all font-mono">{sha1}</code>}>
      <button
        type="button"
        aria-label={sha1}
        onClick={() => {
          void copyToClipboard(sha1).then((ok) => {
            if (ok) toast.success(t("steward.backups.copied"))
          })
        }}
        className="rounded-sm font-mono text-caption text-foreground underline decoration-dotted decoration-muted-foreground/60 underline-offset-2 tap-target focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
      >
        {sha1.slice(0, 8)}
      </button>
    </Hint>
  )
}

function ActiveLiveSwapLine({ run, now }: { run: Run; now: number }) {
  const end = parseInstant(run.countdownEnd)
  const remaining = end ? Math.max(0, Math.ceil((end.getTime() - now) / 1000)) : null
  return (
    <div className="flex flex-wrap items-center gap-2 text-caption text-muted-foreground">
      <Status domain="run" value={run.status} />
      {run.stage ? <Status domain="stage" value={run.stage} /> : null}
      {remaining !== null && remaining > 0 ? <span className="tnum">{span(remaining)}</span> : null}
      <Link {...runPath(run)} className="text-primary-text underline-offset-4 hover:underline">
        {t("steward.operations.run", { id: String(run.id) })}
      </Link>
      {cancellable(run, new Date(now)) ? <CancelButton run={run} size="xs" /> : null}
    </div>
  )
}

function provenMetadata(sizeBytes: number | undefined, builtAt: string | undefined): string | null {
  if (sizeBytes !== undefined && builtAt !== undefined) {
    return t("steward.game.pack-active", { size: bytes(sizeBytes), at: dateTime(builtAt) })
  }
  if (builtAt !== undefined) {
    return t("steward.game.pack-built-at", { at: dateTime(builtAt) })
  }
  if (sizeBytes !== undefined) {
    return bytes(sizeBytes)
  }
  return null
}
