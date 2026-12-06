import { CaretRightIcon } from "@/components/ui/icons"
import { useState } from "react"
import { Link } from "@tanstack/react-router"

import { alertsForService, partitionServiceAlerts } from "@/lib/alerts"
import type { Alert, Router, SeasonMode, Service } from "@/lib/api"
import { time } from "@/lib/format"
import { usePeople } from "@/lib/queries-access"
import { useRunLock } from "@/lib/run-lock"
import { cn } from "@/lib/utils"
import { choice, t } from "@/lib/texts"
import { AskButton } from "@/pages/operations"
import { ServiceIcon } from "@/components/steward/service-name"
import { AlertCue, AlertTooltipContent, Hint, StatusBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { SwitchDialog } from "@/components/steward/router/router-dialogs"
import { KeyedButton, RouterCard } from "@/components/steward/router/router-parts"
import {
  OTHER,
  SERVER_TONE,
  type ServerState,
  modeName,
  serverOf,
  serverState,
  switchHolds,
  switchState,
} from "@/components/steward/router/router-state"

/** The two game modes: the active one, and the other with what an admin may do to its server and the switch. */
export function ModeCard({
  router,
  services,
  alerts,
  className,
}: {
  router: Router
  services: Service[]
  alerts?: readonly Alert[]
  className?: string
}) {
  return (
    <RouterCard icon={TERM_ICON.gameMode} title={t("steward.router.game-mode")} className={className}>
      <div className="flex flex-col divide-y">
        {[router.mode, OTHER[router.mode]].map((mode) => (
          <ModeRow
            key={mode}
            router={router}
            mode={mode}
            service={services.find((row) => row.service === serverOf(mode))}
            services={services}
            alerts={alerts}
          />
        ))}
      </div>
    </RouterCard>
  )
}

function ModeRow({
  router,
  mode,
  service,
  services,
  alerts,
}: {
  router: Router
  mode: SeasonMode
  service: Service | undefined
  services: Service[]
  alerts?: readonly Alert[]
}) {
  const active = mode === router.mode
  const state = serverState(router, mode, service)
  const players = service?.players ?? 0
  const name = serverOf(mode)
  const free = !active && !switchHolds(switchState(router))
  const rowAlerts = alertsForService(name, alerts)
  const { stateAlerts, extraAlerts } = partitionServiceAlerts(service, rowAlerts)

  return (
    <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-2 py-3 first:pt-0 last:pb-0">
      <div className="flex min-w-0 items-center gap-3">
        <ServiceIcon service={name} className={cn("size-5 shrink-0", !active && "text-muted-foreground")} />
        <div className="flex min-w-0 flex-col gap-1">
          <div className="flex items-center gap-2">
            <Link
              to="/services/$name"
              params={{ name }}
              className="inline-flex items-center gap-1 rounded-sm font-medium text-foreground underline-offset-4 hover:text-primary-text hover:underline focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
            >
              <span>{modeName(mode)}</span>
              <CaretRightIcon aria-hidden className="size-3.5 text-muted-foreground" />
            </Link>
            {active ? <Badge variant="secondary">{t("steward.router.active")}</Badge> : null}
          </div>
          <div className="flex flex-wrap items-center gap-x-2.5 gap-y-1 text-xs text-muted-foreground">
            <ServerBadge router={router} state={state} alerts={stateAlerts} />
            {extraAlerts.length > 0 ? <AlertCue alerts={extraAlerts} /> : null}
            <span>{mode === "SMP" ? t("steward.router.access-needed") : t("steward.router.every-member")}</span>
            {!active && state === "by-hand" && players > 0 ? (
              <span className="tnum">{t("steward.router.admins-on-it", { count: players })}</span>
            ) : null}
          </div>
        </div>
      </div>
      {active ? (
        <span
          className="ml-auto flex shrink-0 items-center gap-1 text-sm tnum"
          aria-label={t("steward.router.players-on", { count: players })}
        >
          <TERM_ICON.people aria-hidden className="size-3.5 text-muted-foreground" />
          {players}
        </span>
      ) : free ? (
        <RowActions router={router} mode={mode} state={state} services={services} />
      ) : null}
    </div>
  )
}

function ServerBadge({ router, state, alerts }: { router: Router; state: ServerState; alerts?: readonly Alert[] }) {
  const word = t("steward.router.server", { state: choice(state) })
  const hand = router.handStart
  const people = usePeople(state === "by-hand" && hand?.byKind === "PERSON")
  if (state === "by-hand" && hand) {
    const person = people.data?.find((row) => row.discordId === hand.byId)
    const by =
      hand.byKind === "HOST"
        ? t("steward.identity.host")
        : (person?.discordDisplayName ?? person?.discordUsername ?? hand.byId)
    return (
      <StatusBadge
        tone={SERVER_TONE[state]}
        icon={<TERM_ICON.byHand aria-hidden />}
        tipContent={t("steward.router.by-hand-tip", { by, at: hand.at })}
      >
        <span data-slot="status-label" className="min-w-0 overflow-hidden text-ellipsis">
          {word}
        </span>
        <span className="tnum md:hidden">{time(hand.at)}</span>
      </StatusBadge>
    )
  }
  const alertTip = alerts && alerts.length > 0 ? <AlertTooltipContent alerts={alerts} /> : undefined
  return (
    <StatusBadge
      tone={SERVER_TONE[state]}
      icon={
        state === "resting" ? (
          <TERM_ICON.resting aria-hidden />
        ) : state === "by-hand" ? (
          <TERM_ICON.byHand aria-hidden />
        ) : undefined
      }
      tipContent={alertTip}
    >
      {word}
    </StatusBadge>
  )
}

/**
 * The inactive mode's actions: its server started or stopped for admins alone, and the switch. Each waits for an
 * open run to finish.
 */
function RowActions({
  router,
  mode,
  state,
  services,
}: {
  router: Router
  mode: SeasonMode
  state: ServerState
  services: Service[]
}) {
  const lock = useRunLock()
  const [ask, setAsk] = useState(false)
  const [switching, setSwitching] = useState(false)
  const server = modeName(mode)
  const stays = modeName(router.mode)
  const quiet = state === "resting" ? "START" : state === "by-hand" ? "DOWN" : null

  return (
    <div className="ml-auto flex flex-wrap items-center justify-end gap-1.5">
      {quiet ? (
        <>
          <Hint
            tip={
              lock.title ??
              (quiet === "START"
                ? t("steward.router.start-tip", { server, mode: stays })
                : t("steward.router.stop-tip", { server, mode: stays }))
            }
          >
            <Button type="button" variant="ghost" size="sm" disabled={lock.locked} onClick={() => setAsk(true)}>
              {quiet === "START" ? <TERM_ICON.start aria-hidden /> : <TERM_ICON.down aria-hidden />}
              {quiet === "START" ? t("steward.router.start") : t("steward.router.stop")}
            </Button>
          </Hint>
          <AskButton kind={quiet} services={[serverOf(mode)]} trigger={false} open={ask} onOpenChange={setAsk} />
        </>
      ) : null}
      <KeyedButton
        variant="outline"
        size="sm"
        disabled={lock.locked}
        tip={lock.locked ? t("steward.router.switch-busy") : undefined}
        onClick={() => setSwitching(true)}
      >
        <TERM_ICON.gameMode aria-hidden />
        {t("steward.router.switch-mode")}
      </KeyedButton>
      <SwitchDialog router={router} target={mode} services={services} open={switching} onOpenChange={setSwitching} />
    </div>
  )
}
