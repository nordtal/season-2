import { useId, useState } from "react"
import { CalendarPlusIcon, PencilSimpleIcon } from "@/components/ui/icons"

import type { Router, Service } from "@/lib/api"
import { dateTime, relative } from "@/lib/format"
import { cn } from "@/lib/utils"
import { choice, t } from "@/lib/texts"
import { Actor } from "@/components/steward/entity"
import { ServiceIcon } from "@/components/steward/service-name"
import { StatusBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import {
  CloseDialog,
  DateDialog,
  LaunchNowDialog,
  MaintenanceDialog,
  zone,
} from "@/components/steward/router/router-dialogs"
import { KeyedButton, Note, Parts } from "@/components/steward/router/router-parts"
import {
  LIMBO,
  OTHER,
  gateOf,
  lengthOf,
  modeName,
  secondsBetween,
  serverOf,
  whereOf,
} from "@/components/steward/router/router-state"

const STATE_COLOUR = { ok: "text-foreground", warn: "text-warning", down: "text-destructive", idle: "text-foreground" }

type LaunchDialog = "date" | "launch-now" | "close" | null

/**
 * Compact top Gate bar: current routing state, online counts, and inline Maintenance and Season launch controls.
 */
export function GateBar({
  router,
  services,
  waiting = 0,
  now,
}: {
  router: Router
  services: Service[]
  waiting?: number
  now: number
}) {
  const gate = gateOf(router, now)
  const where = whereOf(router, services)
  const word = t("steward.router.now", { now: choice(gate.now) })
  const held = gate.now === "waiting"
  const [maintenanceOpen, setMaintenanceOpen] = useState(false)
  const [editing, setEditing] = useState<Date | null>(null)
  const [launchDialog, setLaunchDialog] = useState<LaunchDialog>(null)

  const on = router.maintenance
  const last = router.lastMaintenance
  const opening = router.opening
  const launched = opening === "LAUNCHED"
  const editLaunch = () =>
    setEditing(router.launch && opening === "COUNTDOWN" ? new Date(router.launch) : tomorrow(now))

  return (
    <section
      aria-label={t("steward.router.tab")}
      data-gate-bar=""
      className="flex flex-col gap-3 rounded-lg border border-border bg-card p-3"
    >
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
        <div className="flex min-w-0 flex-col gap-1">
          <p className="flex flex-wrap items-baseline gap-x-2.5 gap-y-0.5 text-sm font-medium">
            {gate.state ? (
              <span className={STATE_COLOUR[gate.tone]}>{t("steward.router.gate", { gate: gate.state })}</span>
            ) : null}
            {gate.why ? <span className="text-muted-foreground">{gate.why}</span> : null}
            {gate.except.map((line) => (
              <span key={line} className="text-muted-foreground">
                {line}
              </span>
            ))}
          </p>
          <p className="flex flex-wrap items-baseline gap-x-3 gap-y-0.5 text-xs text-muted-foreground">
            <span className="font-heading">{t("steward.router.online")}</span>
            {where.length === 0 ? <span>{t("steward.router.nobody")}</span> : null}
            {where.map((row) => (
              <span key={row.service}>
                <span className="tnum text-foreground">{row.players}</span>{" "}
                {row.service === LIMBO
                  ? t("steward.router.in-waiting-room")
                  : t("steward.router.on-server", { server: serverName(router, row.service) })}
              </span>
            ))}
          </p>
        </div>
      </div>

      <div className="grid grid-cols-1 gap-3 border-t border-border pt-3 lg:grid-cols-2 lg:gap-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex min-w-0 flex-col gap-0.5">
            <div className="flex flex-wrap items-center gap-2">
              <TERM_ICON.maintenance className="size-4 shrink-0 text-muted-foreground" aria-hidden />
              <span className="font-heading text-label font-medium text-foreground">
                {t("steward.router.maintenance")}
              </span>
              <StatusBadge tone={on ? "warn" : "idle"}>
                {t("steward.router.maintenance-on", { on: String(on) })}
              </StatusBadge>
              {!on && !launched ? (
                <StatusBadge tone="idle" tipContent={t("steward.router.no-effect-tip")}>
                  {t("steward.router.no-effect")}
                </StatusBadge>
              ) : null}
            </div>
            <div className="text-caption text-muted-foreground tnum">
              {on ? (
                <Parts>
                  <span>{t("steward.router.since")}</span>
                  <span>{dateTime(last?.on)}</span>
                  <span>{t("steward.router.waiting")}</span>
                  <span>{t("steward.router.players", { count: waiting })}</span>
                </Parts>
              ) : last ? (
                <Parts>
                  <span>{t("steward.router.last-on")}</span>
                  <span>{dateTime(last.on)}</span>
                  <span>{lengthOf(secondsBetween(last.on, last.off, now))}</span>
                  <Actor kind={last.byKind} id={last.byId} />
                </Parts>
              ) : (
                <Parts>
                  <span>{t("steward.router.last-on")}</span>
                  <span>{t("steward.router.never")}</span>
                </Parts>
              )}
            </div>
          </div>
          <Button type="button" size="sm" variant={on ? "default" : "outline"} onClick={() => setMaintenanceOpen(true)}>
            <TERM_ICON.maintenance aria-hidden />
            {on ? t("steward.router.end-maintenance") : t("steward.router.start-maintenance")}
          </Button>
        </div>

        <div className="flex flex-col gap-2 border-t border-border pt-3 lg:border-t-0 lg:border-l lg:pt-0 lg:pl-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex min-w-0 flex-col gap-0.5">
              <div className="flex flex-wrap items-center gap-2">
                <TERM_ICON.season className="size-4 shrink-0 text-muted-foreground" aria-hidden />
                <span className="font-heading text-label font-medium text-foreground">
                  {t("steward.router.launch-title")}
                </span>
                <StatusBadge tone={launched ? "ok" : "idle"}>
                  {t("steward.router.opening", { opening: choice(opening) })}
                </StatusBadge>
              </div>
              <div className="text-caption text-muted-foreground tnum">
                {opening === "CLOSED" ? (
                  <Parts>
                    <span>{t("steward.router.not-set")}</span>
                    <span>{t("steward.router.closed-screen")}</span>
                  </Parts>
                ) : (
                  <Parts>
                    <span className="whitespace-nowrap text-foreground">{dateTime(router.launch)}</span>
                    <span className="whitespace-nowrap">{relative(router.launch, now)}</span>
                  </Parts>
                )}
              </div>
            </div>
            {!editing ? (
              <div className="flex flex-wrap items-center gap-1.5">
                {opening === "CLOSED" ? (
                  <KeyedButton variant="outline" size="sm" onClick={editLaunch}>
                    <CalendarPlusIcon aria-hidden />
                    {t("steward.router.set-launch-date")}
                  </KeyedButton>
                ) : (
                  <>
                    <KeyedButton variant="ghost" size="sm" onClick={editLaunch}>
                      <PencilSimpleIcon aria-hidden />
                      {t("steward.router.change")}
                    </KeyedButton>
                    {opening === "COUNTDOWN" ? (
                      <KeyedButton variant="outline" size="sm" onClick={() => setLaunchDialog("launch-now")}>
                        <TERM_ICON.launchNow aria-hidden />
                        {t("steward.router.launch-now")}
                      </KeyedButton>
                    ) : (
                      <KeyedButton variant="outline" size="sm" onClick={() => setLaunchDialog("close")}>
                        <TERM_ICON.closed aria-hidden />
                        {t("steward.router.close-season")}
                      </KeyedButton>
                    )}
                  </>
                )}
              </div>
            ) : null}
          </div>
          {editing ? (
            <InlineDateEditor
              at={editing}
              now={now}
              launched={launched}
              onChange={setEditing}
              onSave={() => setLaunchDialog("date")}
              onCancel={() => setEditing(null)}
            />
          ) : null}
        </div>
      </div>

      <MaintenanceDialog router={router} open={maintenanceOpen} onOpenChange={setMaintenanceOpen} waiting={waiting} />
      {editing ? (
        <DateDialog
          router={router}
          at={editing}
          now={now}
          open={launchDialog === "date"}
          onOpenChange={(next) => setLaunchDialog(next ? "date" : null)}
          onDone={() => setEditing(null)}
        />
      ) : null}
      <LaunchNowDialog
        router={router}
        now={now}
        open={launchDialog === "launch-now"}
        onOpenChange={(next) => setLaunchDialog(next ? "launch-now" : null)}
      />
      <CloseDialog
        router={router}
        open={launchDialog === "close"}
        onOpenChange={(next) => setLaunchDialog(next ? "close" : null)}
      />
    </section>
  )
}

function InlineDateEditor({
  at,
  now,
  launched,
  onChange,
  onSave,
  onCancel,
}: {
  at: Date
  now: number
  launched: boolean
  onChange: (at: Date) => void
  onSave: () => void
  onCancel: () => void
}) {
  const id = useId()
  const error = `${id}-error`
  const past = at.getTime() < now
  return (
    <div className="flex flex-col gap-2 pt-1">
      <div className="flex flex-wrap items-center gap-2">
        <Label htmlFor={id} className="sr-only">
          {t("steward.router.launch-date")}
        </Label>
        <Input
          id={id}
          type="datetime-local"
          className="w-field-md tnum"
          value={localInput(at)}
          min={localInput(new Date(now))}
          aria-invalid={past}
          aria-describedby={past ? error : undefined}
          onChange={(event) => {
            const next = new Date(event.target.value)
            if (!Number.isNaN(next.getTime())) onChange(next)
          }}
        />
        <Button type="button" size="sm" disabled={past} onClick={onSave}>
          {t("steward.form.save")}
        </Button>
        <Button type="button" size="sm" variant="ghost" onClick={onCancel}>
          {t("steward.form.cancel")}
        </Button>
      </div>
      <Parts className="text-xs text-muted-foreground tnum">
        <span className="whitespace-nowrap">{dateTime(at)}</span>
        {past ? null : <span className="whitespace-nowrap">{relative(at, now)}</span>}
        <span className="whitespace-nowrap">{zone()}</span>
      </Parts>
      {past ? (
        <p id={error} className="flex items-center gap-1.5 text-xs text-destructive">
          <TERM_ICON.warning aria-hidden className="size-3.5 shrink-0" />
          {t("steward.router.not-in-past", { earliest: new Date(now) })}
        </p>
      ) : null}
      {launched && !past ? (
        <Note tone="warn" small>
          {t("steward.router.closes-until")}
        </Note>
      ) : null}
    </div>
  )
}

function serverName(router: Router, service: string): string {
  return modeName(service === serverOf(router.mode) ? router.mode : OTHER[router.mode])
}

function NowIcon({ now, className }: { now: string; className: string }) {
  if (now === "closed") return <TERM_ICON.closed aria-hidden className={className} />
  if (now === "countdown") return <TERM_ICON.countdown aria-hidden className={className} />
  if (now === "waiting") return <ServiceIcon service={LIMBO} className={className} />
  return <ServiceIcon service={choice(now)} className={className} />
}

/** Returns the instant as a `datetime-local` field writes it, in the browser's time zone, to the minute. */
export function localInput(at: Date): string {
  return `${String(at.getFullYear()).padStart(4, "0")}-${pad(at.getMonth() + 1)}-${pad(at.getDate())}T${pad(at.getHours())}:${pad(at.getMinutes())}`
}

/** The date the editor offers where none lies ahead: the same hour tomorrow, on the full hour. */
export function tomorrow(now: number): Date {
  const at = new Date(now)
  at.setDate(at.getDate() + 1)
  at.setMinutes(0, 0, 0)
  return at
}

function pad(value: number): string {
  return String(value).padStart(2, "0")
}
