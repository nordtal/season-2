import { useLayoutEffect, useRef, useState, type FocusEvent, type MouseEvent, type ReactNode, type Ref } from "react"
import { CalendarPlusIcon, PencilSimpleIcon } from "@/components/ui/icons"

import type { GateStatus, PathProof, PathState, Router } from "@/lib/api"
import { dateTime, relative } from "@/lib/format"
import { parseDeadline, useDeadlineClock } from "@/lib/use-expiry"
import { cn } from "@/lib/utils"
import { choice, t } from "@/lib/texts"
import { Actor } from "@/components/steward/entity"
import { ServiceIcon } from "@/components/steward/service-name"
import { StatusBadge, Tip, type Tone } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import { CloseDialog, DateDialog, LaunchNowDialog, MaintenanceDialog } from "@/components/steward/router/router-dialogs"
import { KeyedButton, Parts } from "@/components/steward/router/router-parts"
import {
  LIMBO,
  gateOf,
  isGateFresh,
  isPathFresh,
  lengthOf,
  maintenanceState,
  observedHoldText,
  secondsBetween,
  type MaintenanceState,
} from "@/components/steward/router/router-state"

const STATE_COLOUR = {
  ok: "text-foreground",
  healthy: "text-foreground",
  warn: "text-warning",
  down: "text-destructive",
  idle: "text-foreground",
}

const MAINTENANCE_TONE: Record<MaintenanceState, Tone> = { off: "idle", armed: "idle", on: "warn" }

type LaunchDialog = "date" | "launch-now" | "close"

/**
 * The Gate: where members land now and why, then Season launch and Maintenance as two sibling panels.
 * `waiting` counts everyone in the waiting room, for any reason.
 */
export function GateBar({
  router,
  gateStatus,
  waiting,
  waitingUnavailable = false,
  now,
}: {
  router: Router
  gateStatus?: GateStatus
  waiting?: number
  waitingUnavailable?: boolean
  now: number
}) {
  const clockNow = useDeadlineClock([
    gateStatus?.expiresAt,
    gateStatus?.waitingRoom.expiresAt,
    gateStatus?.paths?.serverList.expiresAt,
    gateStatus?.paths?.knownLogin.expiresAt,
    gateStatus?.paths?.unknownLogin.expiresAt,
    gateStatus?.paths?.release.expiresAt,
  ])
  const effectiveNow = Math.max(now, clockNow)
  const gate = gateOf(router, effectiveNow, gateStatus)
  const word = t("steward.router.now", { now: choice(gate.now) })
  const held = gate.now === "waiting"
  const waitingFresh =
    gateStatus === undefined
      ? waiting !== undefined
      : gateStatus.waitingRoom.state === "EXACT" &&
        parseDeadline(gateStatus.waitingRoom.expiresAt) !== null &&
        effectiveNow < (parseDeadline(gateStatus.waitingRoom.expiresAt) ?? 0)
  const shownWaiting = gateStatus !== undefined ? (waitingFresh ? gateStatus.waitingRoom.players : undefined) : waiting
  const showWaitingUnavailable = gateStatus !== undefined ? !waitingFresh : waitingUnavailable

  return (
    <section aria-label={t("steward.router.tab")} data-gate-bar="" className="flex flex-col gap-4">
      <div className="flex flex-col gap-1 md:flex-row md:items-center md:gap-6">
        <p
          className={cn(
            "flex items-center gap-2.5 text-figure/8 font-semibold tracking-tight",
            held && gate.tone === "warn" && "text-warning",
            held && gate.tone === "down" && "text-destructive",
          )}
        >
          <NowIcon now={gate.now} className={cn("size-6 shrink-0", !held && "text-muted-foreground")} />
          {word}
        </p>
        <div className="flex flex-wrap items-center gap-x-2.5 gap-y-1 text-sm font-medium">
          {gate.state ? (
            <span className={STATE_COLOUR[gate.tone]}>{t("steward.router.gate", { gate: gate.state })}</span>
          ) : null}
          {gate.why ? <span className="text-muted-foreground">{gate.why}</span> : null}
          {gate.except.map((line) => (
            <span key={line} className="text-muted-foreground">
              {line}
            </span>
          ))}
          {gateStatus?.paths ? <GateDetailsPopover gateStatus={gateStatus} now={effectiveNow} /> : null}
        </div>
      </div>

      <div className="grid grid-cols-1 items-stretch gap-4 lg:grid-cols-2">
        <LaunchPanel router={router} now={effectiveNow} />
        <MaintenancePanel
          router={router}
          gateStatus={gateStatus}
          waiting={shownWaiting}
          waitingUnavailable={showWaitingUnavailable}
          now={effectiveNow}
        />
      </div>
    </section>
  )
}

/**
 * A panel's dialog state that gives the focus back to the button that opened it, because the dialogs open without
 * a trigger of their own. When the action replaces that button, the focus goes to the panel itself, unless the reader
 * has moved it elsewhere meanwhile.
 */
function useDialog<Kind extends string>() {
  const [open, setOpen] = useState<Kind | null>(null)
  const opener = useRef<HTMLElement | null>(null)
  const panel = useRef<HTMLElement | null>(null)
  const restore = () => {
    const button = opener.current
    if (button?.isConnected) {
      button.focus()
      return
    }
    opener.current = null
    panel.current?.focus()
  }
  // The button can disappear after the focus came back to it, once the changed state arrives.
  useLayoutEffect(() => {
    if (open !== null || !opener.current || opener.current.isConnected) return
    if (document.activeElement && document.activeElement !== document.body) return
    restore()
  })
  const show = (kind: Kind) => (event: MouseEvent<HTMLElement>) => {
    opener.current = event.currentTarget
    setOpen(kind)
  }
  const change = (kind: Kind) => (next: boolean) => {
    if (next) {
      setOpen(kind)
      return
    }
    setOpen(null)
    requestAnimationFrame(restore)
  }
  const leave = (event: FocusEvent<HTMLElement>) => {
    const to = event.relatedTarget
    if (open === null && to instanceof Node && !event.currentTarget.contains(to)) opener.current = null
  }
  return { open, show, change, panel, leave }
}

/** One of the Gate's two panels: icon, title and state on top, its facts below and its actions on the right. */
function GateSection({
  ref,
  onBlur,
  icon,
  heading,
  state,
  facts,
  actions,
}: {
  ref: Ref<HTMLElement>
  onBlur: (event: FocusEvent<HTMLElement>) => void
  icon: ReactNode
  heading: string
  state: ReactNode
  facts?: ReactNode
  actions: ReactNode
}) {
  return (
    <section
      ref={ref}
      tabIndex={-1}
      onBlur={onBlur}
      aria-label={heading}
      className="flex flex-wrap items-start justify-between gap-3 rounded-lg border border-border bg-card p-3 outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
    >
      <div className="flex min-w-0 flex-col gap-1">
        <div className="flex flex-wrap items-center gap-2">
          {icon}
          <h3 className="font-heading text-label font-medium text-foreground">{heading}</h3>
          {state}
        </div>
        {facts ? <div className="text-caption text-muted-foreground tnum">{facts}</div> : null}
      </div>
      <div className="flex flex-wrap items-center gap-1.5">{actions}</div>
    </section>
  )
}

function LaunchPanel({ router, now }: { router: Router; now: number }) {
  const dialog = useDialog<LaunchDialog>()
  const opening = router.opening
  const title = t("steward.router.launch-title")
  return (
    <>
      <GateSection
        ref={dialog.panel}
        onBlur={dialog.leave}
        icon={<TERM_ICON.season className="size-4 shrink-0 text-muted-foreground" aria-hidden />}
        heading={title}
        state={<StatusBadge tone="idle">{t("steward.router.opening", { opening: choice(opening) })}</StatusBadge>}
        facts={
          opening === "CLOSED" ? (
            t("steward.router.not-set")
          ) : (
            <Parts>
              <span className="whitespace-nowrap text-foreground">{dateTime(router.launch)}</span>
              <span className="whitespace-nowrap">{relative(router.launch, now)}</span>
            </Parts>
          )
        }
        actions={
          opening === "CLOSED" ? (
            <KeyedButton key="set" variant="outline" size="sm" onClick={dialog.show("date")}>
              <CalendarPlusIcon aria-hidden />
              {t("steward.router.set-launch-date")}
            </KeyedButton>
          ) : (
            <>
              <KeyedButton key="change" variant="ghost" size="sm" onClick={dialog.show("date")}>
                <PencilSimpleIcon aria-hidden />
                {t("steward.router.change")}
              </KeyedButton>
              {opening === "COUNTDOWN" ? (
                <KeyedButton key="launch-now" variant="outline" size="sm" onClick={dialog.show("launch-now")}>
                  <TERM_ICON.launchNow aria-hidden />
                  {t("steward.router.launch-now")}
                </KeyedButton>
              ) : (
                <KeyedButton key="close" variant="outline" size="sm" onClick={dialog.show("close")}>
                  <TERM_ICON.closed aria-hidden />
                  {t("steward.router.close-season")}
                </KeyedButton>
              )}
            </>
          )
        }
      />
      <DateDialog router={router} now={now} open={dialog.open === "date"} onOpenChange={dialog.change("date")} />
      <LaunchNowDialog
        router={router}
        now={now}
        open={dialog.open === "launch-now"}
        onOpenChange={dialog.change("launch-now")}
      />
      <CloseDialog router={router} open={dialog.open === "close"} onOpenChange={dialog.change("close")} />
    </>
  )
}

function MaintenancePanel({
  router,
  gateStatus,
  waiting,
  waitingUnavailable,
  now,
}: {
  router: Router
  gateStatus?: GateStatus
  waiting?: number
  waitingUnavailable: boolean
  now: number
}) {
  const dialog = useDialog<"maintenance">()
  const state = maintenanceState(router)
  const confirmedApplied =
    gateStatus === undefined
      ? state === "on"
      : gateStatus.maintenanceApplied && (isGateFresh(gateStatus, now) || isPathFresh(gateStatus.paths?.release, now))
  const badgeTone: Tone = state === "on" ? (confirmedApplied ? "warn" : "idle") : MAINTENANCE_TONE[state]
  const last = router.lastMaintenance
  const title = t("steward.router.maintenance")
  return (
    <>
      <GateSection
        ref={dialog.panel}
        onBlur={dialog.leave}
        icon={<TERM_ICON.maintenance className="size-4 shrink-0 text-muted-foreground" aria-hidden />}
        heading={title}
        state={<StatusBadge tone={badgeTone}>{t("steward.router.maintenance-state", { state })}</StatusBadge>}
        facts={
          state === "armed" ? (
            t("steward.router.at-launch")
          ) : state === "on" ? (
            <Parts>
              <span>{t("steward.router.since-at", { at: last?.on ?? "" })}</span>
              {waiting !== undefined ? (
                <Tip content={t("steward.router.waiting-room-tip")}>
                  <span>{t("steward.router.in-waiting-room", { count: waiting })}</span>
                </Tip>
              ) : waitingUnavailable ? (
                <span>{t("steward.router.waiting-room-unavailable")}</span>
              ) : null}
            </Parts>
          ) : last ? (
            <Parts>
              <span>{t("steward.router.last-on")}</span>
              <span>{dateTime(last.on)}</span>
              <span>{lengthOf(secondsBetween(last.on, last.off, now))}</span>
              <Actor kind={last.byKind} id={last.byId} />
            </Parts>
          ) : undefined
        }
        actions={
          <Button
            key={state === "off" ? "start" : "end"}
            type="button"
            size="sm"
            variant={state === "off" ? "outline" : "default"}
            onClick={dialog.show("maintenance")}
          >
            <TERM_ICON.maintenance aria-hidden />
            {state === "off" ? t("steward.router.start-maintenance") : t("steward.router.end-maintenance")}
          </Button>
        }
      />
      <MaintenanceDialog
        router={router}
        open={dialog.open === "maintenance"}
        onOpenChange={dialog.change("maintenance")}
        waiting={waiting}
      />
    </>
  )
}

function NowIcon({ now, className }: { now: string; className: string }) {
  if (now === "closed") return <TERM_ICON.closed aria-hidden className={className} />
  if (now === "countdown") return <TERM_ICON.countdown aria-hidden className={className} />
  if (now === "waiting") return <ServiceIcon service={LIMBO} className={className} />
  if (now === "updating" || now === "unavailable") return <TERM_ICON.warning aria-hidden className={className} />
  return <ServiceIcon service={choice(now)} className={className} />
}

const PATH_TONE: Record<PathState, Tone> = {
  CONFIRMED: "ok",
  FALLBACK_ONLY: "warn",
  UPDATING: "warn",
  BLOCKED: "down",
  UNAVAILABLE: "idle",
}

function effectivePathState(path: PathProof, now: number): PathState {
  const exp = parseDeadline(path.expiresAt)
  if (exp !== null && now >= exp && (path.state === "CONFIRMED" || path.state === "FALLBACK_ONLY")) {
    return "UNAVAILABLE"
  }
  return path.state
}

/** Separately operable breakdown of server-list, known/new login and waiting-room release proof. */
function GateDetailsPopover({ gateStatus, now }: { gateStatus: GateStatus; now: number }) {
  const { paths } = gateStatus
  if (!paths) return null
  const hold = observedHoldText(gateStatus, now)
  const fallbackMinutes = Math.max(1, Math.round(paths.fallbackCache.windowSeconds / 60))
  const rows: Array<{ key: string; label: string; path: PathProof; note?: string }> = [
    { key: "server-list", label: t("steward.router.path-server-list"), path: paths.serverList },
    {
      key: "known-login",
      label: t("steward.router.path-known-login"),
      path: paths.knownLogin,
      note:
        paths.fallbackCache.windowSeconds > 0
          ? t("steward.router.fallback-scope", {
              count: paths.fallbackCache.activeEntries,
              minutes: fallbackMinutes,
            })
          : undefined,
    },
    { key: "unknown-login", label: t("steward.router.path-unknown-login"), path: paths.unknownLogin },
    { key: "release", label: t("steward.router.path-release"), path: paths.release, note: hold },
  ]

  return (
    <Popover>
      <PopoverTrigger asChild>
        <Button type="button" variant="ghost" size="sm" data-gate-details="" className="h-7 px-2 text-caption">
          {t("steward.router.gate-details")}
        </Button>
      </PopoverTrigger>
      <PopoverContent align="start" className="flex w-80 flex-col gap-2.5 p-3">
        <ul className="flex flex-col gap-2 text-caption">
          {rows.map(({ key, label, path, note }) => {
            const state = effectivePathState(path, now)
            return (
              <li key={key} data-gate-path={key} className="flex flex-col gap-0.5">
                <div className="flex items-center justify-between gap-2">
                  <span className="font-medium text-foreground">{label}</span>
                  <StatusBadge tone={PATH_TONE[state]}>
                    {t("steward.router.path-state", { state: choice(state) })}
                  </StatusBadge>
                </div>
                <div className="flex flex-wrap items-center gap-x-2 text-badge text-muted-foreground tnum">
                  {path.scopeProxies > 0 ? (
                    <span>{t("steward.router.proxy-scope", { count: path.scopeProxies })}</span>
                  ) : null}
                  {path.observedAt ? <span>{dateTime(path.observedAt)}</span> : null}
                  {note ? <span>{note}</span> : null}
                </div>
              </li>
            )
          })}
        </ul>
      </PopoverContent>
    </Popover>
  )
}
