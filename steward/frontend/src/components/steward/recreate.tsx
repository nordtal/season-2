import { TERM_ICON } from "@/components/steward/term-icons"
import { useState } from "react"
import { toast } from "sonner"

import type { RestartPending, Service } from "@/lib/api"
import { relative } from "@/lib/format"
import { useAgent, useAskForRun, useServices } from "@/lib/queries"
import { pendingRestartServices, recreatablePendingServices } from "@/lib/restart-pending"
import { lockTitle, touches, useRunLock } from "@/lib/run-lock"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { Button } from "@/components/ui/button"
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip"
import { Hint, StatusBadge, restingMode, runKind } from "@/components/steward/status"
import { message, t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"

/** It is a run like any other, so players are warned and moved before the container goes. */
export function RecreateButton({
  service,
  variant = "outline",
  compact = false,
  size,
  labelClassName,
  className,
  open: openProp,
  onOpenChange,
  trigger = true,
  label = runKind("RECREATE"),
}: {
  service: string
  /**
   * `outline` on a page. `ghost` in the network picture, where ten outlined buttons would compete with the lines.
   */
  variant?: "outline" | "ghost"
  /**
   * The icon alone, for a network card too narrow for the word. `aria-label` still says "Recreate <service>".
   */
  compact?: boolean
  size?: "default" | "xs"
  labelClassName?: string
  className?: string
  /** Lets the caller open and close the dialog, for the service page's ⋯ menu. */
  open?: boolean
  onOpenChange?: (open: boolean) => void
  /** `false` draws the dialog alone, for a caller that opens it from somewhere else. */
  trigger?: boolean
  /** The button's word, such as Apply and restart for a saved change that waits for it. */
  label?: string
}) {
  const [ownOpen, setOwnOpen] = useState(false)
  const open = openProp ?? ownOpen
  const setOpen = (next: boolean) => {
    setOwnOpen(next)
    onOpenChange?.(next)
  }
  const ask = useAskForRun()
  const { unavailable, title } = useRecreateGate(service)
  const displayName = serviceTitle(service)

  if (service === "steward-agent") return null

  return (
    <>
      {!trigger ? null : compact ? (
        <Tooltip>
          <TooltipTrigger asChild>
            <Button
              variant={variant}
              size="icon-xs"
              disabled={unavailable}
              aria-label={t("steward.service-page.recreate-service", { service: displayName })}
              onClick={() => setOpen(true)}
            >
              <TERM_ICON.recreate aria-hidden />
            </Button>
          </TooltipTrigger>
          {/* A disabled button shows no `title` on hover, so the tooltip carries the reason. */}
          <TooltipContent>{title}</TooltipContent>
        </Tooltip>
      ) : (
        <Hint tip={title}>
          <Button
            variant={variant}
            size={size}
            className={className}
            disabled={unavailable}
            aria-label={labelClassName ? label : undefined}
            onClick={() => setOpen(true)}
          >
            <TERM_ICON.recreate className="size-3" aria-hidden />
            <span className={labelClassName}>{label}</span>
          </Button>
        </Hint>
      )}
      <AskThenAct
        open={open}
        onOpenChange={setOpen}
        title={t("steward.service-page.recreate-title", { service: displayName })}
        action={runKind("RECREATE")}
        act={() =>
          ask
            .mutateAsync({ kind: "RECREATE", services: [service] })
            .then((run) => toast.success(t("steward.operations.entered", { kind: runKind("RECREATE"), run: run.id })))
        }
      />
    </>
  )
}

/**
 * It is a hook of its own, so the service page's menu disables the same item for the same reason.
 */
export function useRecreateGate(service: string): { unavailable: boolean; title: string | undefined } {
  const agent = useAgent()
  /**
   * A run owns the containers in its scope, and recreating a container that the run is about to stop would race the run.
   */
  const run = useRunLock().run
  /** The inactive mode's server only starts, so nothing replaces a container that is meant to rest. */
  const row = useServices().data?.services.find((each) => each.service === service)
  const rests = row !== undefined && restingMode(row)
  const lock =
    run && touches(run, service) ? { locked: true, title: lockTitle(run) } : { locked: false, title: undefined }
  const unreachable = agent.data?.available === true && agent.data.reachable === false
  const unavailable = agent.data?.available === false || unreachable || agent.isError || lock.locked || rests
  const title =
    lock.title ??
    (rests ? t("steward.service-page.resting-first") : undefined) ??
    (agent.data?.available === false
      ? agent.data.reason && message(agent.data.reason)
      : unreachable
        ? t("steward.service-page.agent-silent")
        : agent.isError
          ? t("steward.service-page.agent-unknown")
          : agent.data?.available === true
            ? undefined
            : t("steward.service-page.agent-not-yet"))
  return { unavailable, title }
}

/** Tooltip body showing when the pending restart was marked and which saved changes wait for it. */
function RestartPendingTooltip({ service, pending }: { service: string; pending: RestartPending }) {
  return (
    <div className="flex flex-col gap-1">
      <p className="text-caption font-medium text-popover-foreground">
        {t("steward.service-page.restart-pending-detail", { service: serviceTitle(service) })}
      </p>
      <p className="text-caption text-muted-foreground">{relative(pending.since)}</p>
      {pending.reasons.length > 0 ? (
        <ul className="flex flex-col gap-0.5 pt-0.5">
          {pending.reasons.map((reason) => (
            <li key={`${reason.kind}:${reason.key}`} className="font-mono text-caption text-popover-foreground">
              {reason.key}
            </li>
          ))}
        </ul>
      ) : null}
    </div>
  )
}

/** Compact amber status badge shown on service rows and pages when saved changes wait for a restart. */
export function RestartPendingBadge({ service, pending }: { service: string; pending: RestartPending }) {
  return (
    <StatusBadge tone="warn" tipContent={<RestartPendingTooltip service={service} pending={pending} />}>
      {t("steward.service-page.restart-pending")}
    </StatusBadge>
  )
}

/**
 * The service page's mark for a saved setting or plugin file that waits for a restart, with the restart beside it. The
 * restart is a Recreate run, which warns the players and counts down before the container goes.
 */
export function RestartPendingCue({ service, pending }: { service: string; pending: RestartPending | undefined }) {
  if (!pending) return null
  return (
    <span className="inline-flex max-w-full flex-wrap items-center gap-2">
      <RestartPendingBadge service={service} pending={pending} />
      <RecreateButton service={service} label={t("steward.service-page.apply-and-restart")} />
    </span>
  )
}

/** Submits one combined Recreate run for every pending service that can be recreated right now. */
export function BatchRecreateButton({
  services,
  variant = "outline",
  size,
  className,
  label = t("steward.service-page.apply-and-restart"),
}: {
  services: readonly Service[] | undefined
  variant?: "default" | "outline"
  size?: "default" | "xs"
  className?: string
  label?: string
}) {
  const [open, setOpen] = useState(false)
  const agent = useAgent()
  const runLock = useRunLock()
  const ask = useAskForRun()
  const pending = pendingRestartServices(services)

  if (pending.every((each) => each.service === "steward-agent")) return null

  const { eligible, skipped } = recreatablePendingServices(services, runLock.run)
  const unreachable = agent.data?.available === true && agent.data.reachable === false
  const agentUnavailable = agent.data?.available === false || unreachable || agent.isError
  const unavailable = agentUnavailable || eligible.length === 0
  const agentTitle =
    agent.data?.available === false
      ? agent.data.reason && message(agent.data.reason)
      : unreachable
        ? t("steward.service-page.agent-silent")
        : agent.isError
          ? t("steward.service-page.agent-unknown")
          : agent.data?.available === true
            ? undefined
            : t("steward.service-page.agent-not-yet")
  const skipTitle =
    eligible.length === 0
      ? skipped.some((entry) => entry.reason === "locked")
        ? runLock.title
        : skipped.some((entry) => entry.reason === "resting")
          ? t("steward.service-page.resting-first")
          : undefined
      : undefined
  const title = agentTitle ?? skipTitle
  const names = eligible.map((each) => serviceTitle(each.service)).join(", ")

  return (
    <>
      <Hint tip={title}>
        <Button
          variant={variant}
          size={size}
          className={className}
          disabled={unavailable}
          onClick={() => setOpen(true)}
        >
          <TERM_ICON.recreate className="size-3" aria-hidden />
          <span>{label}</span>
        </Button>
      </Hint>
      <AskThenAct
        open={open}
        onOpenChange={setOpen}
        title={t("steward.service-page.recreate-title", { service: names })}
        action={runKind("RECREATE")}
        act={() =>
          ask
            .mutateAsync({ kind: "RECREATE", services: eligible.map((each) => each.service) })
            .then((run) => toast.success(t("steward.operations.entered", { kind: runKind("RECREATE"), run: run.id })))
        }
      />
    </>
  )
}
