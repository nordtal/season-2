import { cn } from "@/lib/utils"

import type { Alert, ImageState, LocalBuild, Service } from "@/lib/api"
import { alertAccessibleSummary, alertParts, worstAlertLevel } from "@/lib/alerts"
import { parseDeadline, useDeadlineClock } from "@/lib/use-expiry"
import { choice, t } from "@/lib/texts"
import { QuestionIcon } from "@/components/ui/icons"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Badge } from "@/components/ui/badge"
import { Skeleton } from "@/components/ui/skeleton"
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip"
import type { ComponentProps, ReactElement, ReactNode } from "react"

/** Every status cue shows a dot and a word, so colour is never the only signal. */

/** `healthy` is the one green mark: a running service whose current health check passes. */
export type Tone = "ok" | "healthy" | "warn" | "down" | "idle"

export const TONES: Record<Tone, string> = {
  ok: "text-foreground",
  healthy: "text-foreground",
  warn: "text-warning",
  down: "text-destructive-text",
  idle: "text-muted-foreground",
}

const STATUS_DOT: Record<Tone, string | null> = {
  ok: "bg-success",
  healthy: "bg-healthy",
  warn: "bg-warning",
  down: "bg-destructive-text",
  idle: null,
}

export function StatusBadge({
  tone,
  icon,
  children,
  tipContent,
  className,
}: {
  tone: Tone
  icon?: ReactNode
  children: ReactNode
  tipContent?: ReactNode
  className?: string
}) {
  const dot = STATUS_DOT[tone]
  const badge = (
    <span
      data-slot="status-badge"
      data-tone={tone}
      /**
       * `max-w-full` and the span around a plain text make a long badge in a table card end in an ellipsis and not
       * in a silent cut: an ellipsis needs a box of its own, which the flex box does not give its text.
       */
      className={cn(
        "inline-flex min-h-5 max-w-full shrink-0 items-center gap-1.5 text-caption font-medium whitespace-nowrap [&>svg]:size-3 [&>svg]:shrink-0",
        TONES[tone],
        className,
      )}
    >
      {icon ?? (dot ? <span aria-hidden className={cn("size-1.5 shrink-0 rounded-full", dot)} /> : null)}
      {typeof children === "string" ? (
        <span data-slot="status-label" className="min-w-0 overflow-hidden text-ellipsis">
          {children}
        </span>
      ) : (
        children
      )}
    </span>
  )
  if (!tipContent) return badge
  return (
    /** `max-w-full` is set here too, because this span is the grid item in a table card. */
    <Tip content={tipContent}>{badge}</Tip>
  )
}

/** Renders the tooltip body for one or more open alerts: each alert's headline with its cause below it. */
export function AlertTooltipContent({ alerts }: { alerts: readonly Alert[] }) {
  return (
    <ul className="flex flex-col gap-1.5">
      {alerts.map((alert) => {
        const { title, detail } = alertParts(alert)
        return (
          <li key={`${alert.type}:${alert.subject}:${alert.title.key}`} className="flex flex-col gap-0.5">
            <span className="text-caption font-medium text-popover-foreground">{title}</span>
            {detail ? <span className="text-caption text-muted-foreground">{detail}</span> : null}
          </li>
        )
      })}
    </ul>
  )
}

/**
 * Red or amber dot for open alerts, carrying the cause as its accessible name and optionally in a tooltip.
 */
export function AlertDot({
  alerts,
  className,
  tip = false,
}: {
  alerts: readonly Alert[]
  className?: string
  tip?: boolean
}) {
  const level = worstAlertLevel(alerts)
  if (!level) return null
  const label = alertAccessibleSummary(alerts)
  const dot = (
    <span
      role="img"
      aria-label={label}
      data-alert-dot={level}
      className={cn("size-2 shrink-0 rounded-full", level === "down" ? "bg-destructive-text" : "bg-warning", className)}
    />
  )
  return tip ? <Tip content={<AlertTooltipContent alerts={alerts} />}>{dot}</Tip> : dot
}

/**
 * Inline problem cue for an affected row, card or page head: shows the alert dot and plain headline,
 * with the cause once on hover and keyboard focus.
 */
export function AlertCue({ alerts, className }: { alerts: readonly Alert[]; className?: string }) {
  const level = worstAlertLevel(alerts)
  if (!level) return null
  const first = alertParts(alerts[0])
  const label = alertAccessibleSummary(alerts)
  const tipContent =
    alerts.length > 1 ? (
      <AlertTooltipContent alerts={alerts} />
    ) : first.detail ? (
      <span className="text-caption text-popover-foreground">{first.detail}</span>
    ) : null
  const cue = (
    <span
      data-alert-cue={level}
      className={cn(
        "inline-flex min-w-0 max-w-full items-center gap-1.5 text-caption font-medium",
        level === "down" ? "text-destructive-text" : "text-warning",
        className,
      )}
    >
      <span
        role="img"
        aria-label={label}
        className={cn("size-2 shrink-0 rounded-full", level === "down" ? "bg-destructive-text" : "bg-warning")}
      />
      <span className="min-w-0 truncate">{first.title}</span>
    </span>
  )
  return tipContent ? (
    <Tip content={tipContent} className="min-w-0">
      {cue}
    </Tip>
  ) : (
    cue
  )
}

/** Shows that alert readings could not be read, carrying the concrete cause in its tooltip. */
export function AlertsUnavailableBadge({ cause, className }: { cause: string; className?: string }) {
  return (
    <StatusBadge
      tone="warn"
      tipContent={t("steward.overview.alerts-unavailable-cause", { cause })}
      className={className}
    >
      {t("steward.overview.alerts-unavailable")}
    </StatusBadge>
  )
}

/** The trigger is a focusable span, so a mark that is not a control still answers the keyboard. */
export function Tip({ content, children, className }: { content: ReactNode; children: ReactNode; className?: string }) {
  return (
    <Tooltip>
      <TooltipTrigger asChild>
        <span
          tabIndex={0}
          data-tip-trigger=""
          className={cn(
            "-mx-1 inline-flex max-w-[calc(100%+(--spacing(2)))] rounded-sm px-1 outline-none focus-visible:ring-2 focus-visible:ring-ring",
            className,
          )}
        >
          {children}
        </span>
      </TooltipTrigger>
      <TooltipContent className="max-w-xs p-2">{content}</TooltipContent>
    </Tooltip>
  )
}

/**
 * The tooltip of an element that is the trigger itself: a control, or a mark that should not take the focus.
 *
 * The tree stays the same whether the tip is there or not and whether the control is disabled, so a field whose tip
 * comes with its first keystroke keeps its focus. A disabled control answers the pointer again, so its tip, mostly the
 * reason it is disabled, shows on hover; it takes no focus, as before.
 *
 * What an outer `asChild` trigger hands it goes on to the element, so a popover's trigger may wrap it.
 */
export function Hint({
  tip,
  side,
  children,
  style,
  ...props
}: {
  tip?: ReactNode
  side?: ComponentProps<typeof TooltipContent>["side"]
  children: ReactElement<{ disabled?: boolean }>
} & Omit<ComponentProps<typeof TooltipTrigger>, "asChild" | "children">) {
  const shown = Boolean(tip)
  return (
    <Tooltip>
      <TooltipTrigger
        asChild
        {...props}
        style={shown && children.props.disabled ? { ...style, pointerEvents: "auto" } : style}
      >
        {children}
      </TooltipTrigger>
      {shown ? (
        <TooltipContent side={side} className="max-w-xs">
          {tip}
        </TooltipContent>
      ) : null}
    </Tooltip>
  )
}

export type ServiceHealth = Pick<Service, "state" | "health" | "hold" | "alert"> &
  Partial<Pick<Service, "oneShot" | "lastRun" | "inactiveMode" | "healthProof">>

/** Returns whether the service is the inactive mode's server and stopped, held or not. */
export function restingMode(service: ServiceHealth): boolean {
  return service.inactiveMode === true && service.state !== "running"
}

/**
 * Red is the alert rule's word alone. A stop that the rule raises nothing about is intended, as for a standby or a hold, so it is `idle`. A one-shot that exited cleanly did its job, so it is `ok`.
 */
export function serviceTone(service: ServiceHealth): Tone {
  if (service.alert === "down") return "down"
  if (service.state !== "running") return completed(service) ? "ok" : "idle"
  if (service.health === "starting") return "warn"
  return "ok"
}

/** Returns whether fresh healthcheck proof confirms Healthy for the running container at `now`. */
export function verifiedHealthy(service: ServiceHealth, now = Date.now()): boolean {
  if (service.state !== "running" || service.alert === "down") return false
  const proof = service.healthProof
  if (!proof) return service.health === "healthy"
  if (!proof.verified || proof.retrying || proof.unreadableInspection) return false
  const healthExp = parseDeadline(proof.healthExpiresAt)
  if (healthExp === null || now >= healthExp) return false
  const observedExp = parseDeadline(proof.observedExpiresAt)
  if (observedExp !== null && now >= observedExp) return false
  return true
}

function runningTip(service: ServiceHealth, now: number): string {
  const proof = service.healthProof
  if (proof) {
    if (proof.retrying) return t("steward.service.health-retrying")
    if (proof.unreadableInspection) return t("steward.service.health-unreadable")
    const healthExp = parseDeadline(proof.healthExpiresAt)
    const observedExp = parseDeadline(proof.observedExpiresAt)
    if (
      proof.kind === "checked" &&
      ((healthExp !== null && now >= healthExp) || (observedExp !== null && now >= observedExp))
    ) {
      return t("steward.service.health-expired")
    }
    if (proof.kind === "absent") return t("steward.service.no-health")
  }
  return service.health ? t("steward.service.health", { health: service.health }) : t("steward.service.no-health")
}

export function completed(service: ServiceHealth): boolean {
  return service.oneShot === true && service.state !== "running" && service.lastRun?.exitCode === 0
}

/** A hold on a running container says nothing. */
export function held(service: ServiceHealth): boolean {
  return service.hold !== undefined && service.state !== "running"
}

export function ServiceState({ service, alerts }: { service: ServiceHealth; alerts?: readonly Alert[] }) {
  const { state, hold, lastRun, healthProof } = service
  const now = useDeadlineClock([healthProof?.healthExpiresAt, healthProof?.observedExpiresAt])
  const tone = serviceTone(service)
  const downTip = alerts && alerts.length > 0 ? <AlertTooltipContent alerts={alerts} /> : undefined
  if (state !== "running" && service.oneShot && lastRun) {
    return (
      <StatusBadge
        tone={tone}
        tipContent={
          tone === "down" && downTip
            ? downTip
            : t("steward.service.exited", { code: lastRun.exitCode, at: lastRun.finishedAt })
        }
      >
        {t("steward.service.state", { state: tone === "ok" ? "completed" : "failed" })}
      </StatusBadge>
    )
  }
  if (state !== "running") {
    if (tone === "down") {
      return (
        <StatusBadge tone="down" tipContent={downTip ?? t("steward.service.docker-state", { state })}>
          {t("steward.service.state", { state })}
        </StatusBadge>
      )
    }
    if (restingMode(service)) {
      return (
        <StatusBadge
          tone="idle"
          icon={<TERM_ICON.resting aria-hidden />}
          tipContent={t("steward.service.docker-state", { state })}
        >
          {t("steward.service.state", { state: "resting" })}
        </StatusBadge>
      )
    }
    /** One badge. Docker's own word moves to the title and does not become a second, red badge. */
    return (
      <StatusBadge
        tone="idle"
        tipContent={
          hold
            ? t("steward.service.held-since", { since: hold.since, state })
            : t("steward.service.docker-state", { state })
        }
      >
        {t("steward.service.state", { state: hold ? "held" : "standby" })}
      </StatusBadge>
    )
  }
  if (tone === "down") {
    return (
      <StatusBadge tone="down" tipContent={downTip ?? t("steward.service.unhealthy")}>
        {t("steward.service.state", { state: "unhealthy" })}
      </StatusBadge>
    )
  }
  if (tone === "warn") {
    return (
      <StatusBadge tone="warn" tipContent={t("steward.service.starting")}>
        {t("steward.service.state", { state: "starting" })}
      </StatusBadge>
    )
  }
  const runningBadge = verifiedHealthy(service, now) ? (
    <StatusBadge tone="healthy" tipContent={t("steward.service.healthy-tip")}>
      {t("steward.service.state", { state: "healthy" })}
    </StatusBadge>
  ) : (
    <StatusBadge tone="ok" tipContent={runningTip(service, now)}>
      {t("steward.service.state", { state: "running" })}
    </StatusBadge>
  )
  if (service.inactiveMode) {
    return (
      <span className="inline-flex flex-wrap items-center gap-2">
        {runningBadge}
        <StatusBadge tone="idle" icon={<TERM_ICON.byHand aria-hidden />} tipContent={t("steward.service.by-hand")}>
          {t("steward.service.state", { state: "by-hand" })}
        </StatusBadge>
      </span>
    )
  }
  return runningBadge
}

const DOT_TONE: Record<Tone, string> = {
  ok: "bg-muted-foreground/60",
  healthy: "bg-healthy",
  warn: "bg-warning",
  down: "bg-destructive-text",
  /**
   * An intended stop gets a bordered dot, which differs from the other three in shape and not only in colour.
   */
  idle: "border border-muted-foreground/60 bg-muted-foreground/30",
}

const DOT_STATE: Record<Tone, string> = {
  ok: "running",
  healthy: "healthy",
  warn: "starting",
  down: "unhealthy",
  idle: "held",
}

/**
 * `quiet` hides the fine state. An undefined `service` draws a neutral dot and never the fine one.
 */
export function HealthDot({
  service,
  className,
  quiet = true,
  tip = false,
}: {
  service?: ServiceHealth
  className?: string
  quiet?: boolean
  /** Shows the state's word as a tooltip, where no tooltip around the dot names it already. */
  tip?: boolean
}) {
  const now = useDeadlineClock([service?.healthProof?.healthExpiresAt, service?.healthProof?.observedExpiresAt])
  if (!service) {
    const unknown = (
      <Skeleton
        role="img"
        aria-label={t("steward.service.not-read")}
        className={cn("size-2 shrink-0 rounded-full", className)}
      />
    )
    return tip ? <Hint tip={t("steward.service.not-read")}>{unknown}</Hint> : unknown
  }

  const base = serviceTone(service)
  const tone = base === "ok" && verifiedHealthy(service, now) ? "healthy" : base
  if ((tone === "ok" || tone === "healthy") && quiet) return null
  const word = t("steward.service.state", {
    state: completed(service)
      ? "completed"
      : restingMode(service)
        ? "resting"
        : tone === "idle" && !held(service)
          ? "standby"
          : DOT_STATE[tone],
  })

  const dot = (
    <span role="img" aria-label={word} className={cn("size-2 shrink-0 rounded-full", DOT_TONE[tone], className)} />
  )
  return tip ? <Hint tip={word}>{dot}</Hint> : dot
}

const DRIFT_TONE: Record<string, Tone> = { UP_TO_DATE: "ok", OUTDATED: "warn" }

/**
 * Image drift: UNKNOWN is never silent or green. LOCAL is ahead of the registry and is neutral.
 */
export function shownDrift(drift: ImageState, localBuild?: LocalBuild): ImageState {
  return localBuild ? "LOCAL" : drift
}

export function DriftBadge({
  drift,
  image,
  localBuild,
}: {
  drift: ImageState
  image?: string
  localBuild?: LocalBuild
}) {
  const shown = shownDrift(drift, localBuild)
  return (
    <StatusBadge tone={DRIFT_TONE[shown] ?? "idle"} tipContent={driftTip(drift, image, localBuild)}>
      {t("steward.image.drift", { drift: choice(shown) })}
    </StatusBadge>
  )
}

/** Compact icon mark for non-current image drift, carrying the same tooltip as {@link DriftBadge}. */
export function DriftMark({
  drift,
  image,
  localBuild,
}: {
  drift: ImageState
  image?: string
  localBuild?: LocalBuild
}) {
  const shown = shownDrift(drift, localBuild)
  if (shown === "UP_TO_DATE") return null

  const jars = localBuild?.jars ?? []
  const word = t("steward.image.drift", {
    drift: shown === "OUTDATED" ? "outdated" : shown === "LOCAL" ? "local" : "unknown",
  })
  const Icon = shown === "OUTDATED" ? TERM_ICON.update : shown === "LOCAL" ? TERM_ICON.localBuild : QuestionIcon
  const mark = (
    <Icon
      className={cn("size-3 shrink-0", shown === "OUTDATED" ? "text-warning" : "text-muted-foreground")}
      role="img"
      aria-label={shown === "LOCAL" && jars.length > 0 ? `${word}: ${jars.join(", ")}` : word}
    />
  )
  const tip = driftTip(drift, image, localBuild)
  if (!tip) return mark
  return (
    <Tip content={tip} className="-m-2 p-2">
      {mark}
    </Tip>
  )
}

/**
 * A local build is one made on this host and in no release. An update that would replace it names it and asks first. It returns nothing when the image is not known.
 */
export function driftTip(drift: ImageState, image?: string, localBuild?: LocalBuild): ReactNode {
  const shown = shownDrift(drift, localBuild)
  const jars = localBuild?.jars ?? []
  const local = shown === "LOCAL"
  const name = local ? (drift === "LOCAL" || localBuild?.image ? (localBuild?.image ?? image) : undefined) : image
  const unchecked = !local && shown !== "UP_TO_DATE" && shown !== "OUTDATED"
  if (!name && jars.length === 0 && !unchecked) return null
  return (
    <div className="flex w-full min-w-0 flex-col gap-1 sm:w-auto sm:min-w-64">
      {name ? (
        <>
          <span className="text-caption font-medium text-muted-foreground">{t("steward.image.label")}</span>
          <span className="truncate text-body">{name}</span>
        </>
      ) : null}
      {jars.length > 0 ? (
        <>
          <span className="text-caption font-medium text-muted-foreground">{t("steward.image.local-jars")}</span>
          {jars.map((jar) => (
            <span key={jar} className="truncate text-body">
              {jar}
            </span>
          ))}
        </>
      ) : null}
      {unchecked ? (
        <span className="text-caption text-muted-foreground">{t("steward.image.unchecked-tip")}</span>
      ) : null}
    </div>
  )
}

export function runStatus(status: string): string {
  return t("run.status", { status: choice(status) })
}

export function runKind(kind: string): string {
  return t("run.kind", { kind: choice(kind) })
}

/** A kind of state that Steward shows as a badge: a run, a run's stage, an artefact's resolve status or a payment. */
export type StatusDomain = "run" | "stage" | "artifact" | "payment"

/**
 * The tone of each value per domain. A value that Steward does not know yet is neutral and never green.
 * A stage of `NOTHING_TO_DO` is grey, so a run that changed nothing never looks like a finished update. A stage still
 * under way is amber.
 */
const DOMAIN_TONES: Record<StatusDomain, Readonly<Record<string, Tone>>> = {
  run: { DONE: "ok", FAILED: "down", RUNNING: "warn" },
  stage: { DONE: "ok", FAILED: "down", NOTHING_TO_DO: "idle", CANCELLED: "idle" },
  /**
   * "could not ask" never looks like "up to date", because a silent source looks like one with no change.
   * "not installed" is normal on a fresh volume. On a running server it means a new file or a renamed jar.
   * "unsupported" means that the source has no build for the network's Minecraft version. Nothing failed, and the artefact stays listed so the next run picks up a build when one appears.
   */
  artifact: {
    UP_TO_DATE: "ok",
    OUTDATED: "warn",
    MISSING: "warn",
    UNSUPPORTED: "idle",
    NOT_IN_RELEASE: "idle",
    UNRESOLVED: "down",
    MOUNT_MISSING: "down",
  },
  payment: { PAID: "ok" },
}

/** The tone of a domain's value. */
export function statusOf(domain: StatusDomain, value: string): Tone {
  return DOMAIN_TONES[domain][value] ?? (domain === "stage" ? "warn" : "idle")
}

const DOMAIN_WORDS: Record<StatusDomain, (value: string) => string> = {
  run: runStatus,
  stage: (value) => t("steward.operations.step", { stage: choice(value) }),
  artifact: (value) => t("steward.artifact.status", { status: choice(value) }),
  payment: (value) => t("steward.payments.state", { status: choice(value) }),
}

/** The displayed word for a domain's value. */
export function statusWord(domain: StatusDomain, value: string): string {
  return DOMAIN_WORDS[domain](value)
}

/** A domain's value as a badge with its tone and its word. */
export function Status({ domain, value, tipContent }: { domain: StatusDomain; value: string; tipContent?: ReactNode }) {
  return (
    <StatusBadge tone={statusOf(domain, value)} tipContent={tipContent}>
      {statusWord(domain, value)}
    </StatusBadge>
  )
}

/** A run's badge: its stage while it has one, its status otherwise. */
export function RunState({ run }: { run: { status: string; stage?: string | null } }) {
  return run.stage ? <Status domain="stage" value={run.stage} /> : <Status domain="run" value={run.status} />
}

/** The number of items in a list or a filter, beside its heading or its trigger. */
export function CountBadge({
  count,
  muted = false,
  className,
}: {
  count: number
  /** Grey text, for a count that only informs. */
  muted?: boolean
  className?: string
}) {
  return (
    <Badge
      variant="outline"
      className={cn(
        "h-4 px-1.5 text-badge tabular-nums",
        muted ? "text-muted-foreground" : "text-foreground",
        className,
      )}
    >
      {count}
    </Badge>
  )
}
