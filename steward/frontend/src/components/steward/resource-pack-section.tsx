import { useId, useRef, useState } from "react"
import { Link } from "@tanstack/react-router"
import { toast } from "sonner"

import { alertsForService, currentAlerts } from "@/lib/alerts"
import type { PackStatus, Run } from "@/lib/api"
import { bytes, dateTime, parseInstant, time } from "@/lib/format"
import { notify } from "@/lib/notify"
import { useActiveRun, useAlerts, useBuildPackAgain, usePackStatus } from "@/lib/queries"
import { runPath } from "@/lib/run-path"
import { span, t } from "@/lib/texts"
import { useNow } from "@/lib/use-now"
import { PackApplyDialog, packBlockReasonText } from "@/components/steward/pack-apply-dialog"
import { QueryState } from "@/components/steward/query-state"
import { AlertCue, Status } from "@/components/steward/status"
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
  const now = useNow()
  const reasonsId = useId()
  const applyButtonRef = useRef<HTMLButtonElement>(null)
  const [applyOpen, setApplyOpen] = useState(false)

  const attempt = status.currentAttempt
  const building = attempt?.state === "BUILDING" || attempt?.state === "QUEUED"
  const failedAttempt =
    attempt?.state === "FAILED"
      ? attempt
      : status.latest?.state === "FAILED"
        ? { id: status.retry.failedAttemptId ?? status.latest.id, error: status.latest.error }
        : null
  const canApply = status.apply.eligible && status.main !== undefined
  const blockedReasons = canApply ? [] : status.apply.reasons

  const metadataText = provenMetadata(status.main?.sizeBytes, status.main?.builtAt)

  return (
    <div className="flex flex-col gap-2">
      <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
        <div className="flex min-w-0 flex-wrap items-baseline gap-x-3 gap-y-1">
          <h2 className="inline-flex items-center gap-1.5 font-heading text-label font-medium text-foreground">
            <TERM_ICON.pack aria-hidden className="size-4 shrink-0 text-muted-foreground" />
            {t("steward.game.pack")}
          </h2>

          {status.main ? (
            <code className="font-mono text-caption text-foreground">{status.main.sha1.slice(0, 8)}</code>
          ) : (
            <span className="text-label text-muted-foreground">{t("steward.game.pack-none")}</span>
          )}

          {metadataText ? <span className="text-caption text-muted-foreground tnum">{metadataText}</span> : null}

          {status.map ? (
            <span className="inline-flex items-baseline gap-1.5 text-caption text-muted-foreground">
              <span>{t("steward.game.pack-map")}</span>
              <code className="font-mono text-foreground">{status.map.sha1.slice(0, 8)}</code>
            </span>
          ) : null}

          {building && attempt ? (
            <span className="inline-flex items-center gap-1.5 text-caption text-muted-foreground tnum">
              <SpinnerIcon aria-hidden className="size-3.5 animate-spin" />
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
              onClick={() =>
                retry.mutate(status.retry.failedAttemptId, {
                  onSuccess: () => toast.success(t("steward.game.pack-again-sent")),
                  onError: (error) => notify.failed(error, t("steward.game.pack-again-failed")),
                })
              }
            >
              <TERM_ICON.retry aria-hidden className="size-3.5" />
              {t("steward.game.pack-again")}
            </Button>
          ) : null}

          <Button
            ref={applyButtonRef}
            type="button"
            variant="outline"
            size="xs"
            disabled={!canApply}
            aria-describedby={blockedReasons.length > 0 ? reasonsId : undefined}
            onClick={() => setApplyOpen(true)}
          >
            <TERM_ICON.pack aria-hidden className="size-3.5" />
            {t("steward.game.pack-swap")}
          </Button>
          <PackApplyDialog open={applyOpen} onOpenChange={setApplyOpen} returnFocusRef={applyButtonRef} />
        </div>
      </div>

      {blockedReasons.length > 0 ? (
        <ul id={reasonsId} className="flex flex-col gap-0.5 text-caption text-muted-foreground">
          {blockedReasons.map((reason) => (
            <li key={reason}>{packBlockReasonText(reason)}</li>
          ))}
        </ul>
      ) : null}

      {failedAttempt ? (
        <p className="flex items-start gap-1.5 text-caption wrap-anywhere text-destructive">
          <TERM_ICON.warning aria-hidden className="mt-0.5 size-3.5 shrink-0" />
          <span>{t("steward.game.pack-failed", { reason: failedAttempt.error ?? "" })}</span>
        </p>
      ) : null}

      {status.inputError ? (
        <p className="flex items-start gap-1.5 text-caption wrap-anywhere text-warning">
          <TERM_ICON.warning aria-hidden className="mt-0.5 size-3.5 shrink-0" />
          <span>{t("steward.game.pack-input-error", { reason: status.inputError.message })}</span>
        </p>
      ) : null}

      {liveSwapRun ? <ActiveLiveSwapLine run={liveSwapRun} now={now} /> : null}

      {status.unresolvedOffers.length > 0 ? (
        <div className="flex flex-col gap-1 text-caption text-warning">
          <span className="font-medium">{t("steward.game.pack-offer-unresolved")}</span>
          {status.unresolvedOffers.map((offer) => (
            <div key={offer.offerId} className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
              <span>
                {offer.audienceUnknown
                  ? t("steward.game.pack-offer-audience-unknown")
                  : t("steward.game.pack-offer-paused-players", { count: offer.affectedPlayers.length })}
              </span>
              <code className="font-mono text-foreground">{offer.mainSha1.slice(0, 8)}</code>
              {offer.mapSha1 ? <code className="font-mono text-foreground">{offer.mapSha1.slice(0, 8)}</code> : null}
              {offer.runId !== undefined ? (
                <Link
                  {...runPath({ id: offer.runId, kind: "LIVE_SWAP" })}
                  className="text-primary-text underline-offset-4 hover:underline"
                >
                  {t("steward.overview.open-run")}
                </Link>
              ) : null}
            </div>
          ))}
        </div>
      ) : null}
    </div>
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
