import { cn } from "@/lib/utils"
import { currentAlerts } from "@/lib/alerts"
import { useAlerts, useServices } from "@/lib/queries"
import { useGateStatus, useSeasonRouter } from "@/lib/queries-season"
import { useNow } from "@/lib/use-now"
import { QueryState } from "@/components/steward/query-state"
import { GateBar } from "@/components/steward/router/gate-bar"
import { ModeCard } from "@/components/steward/router/mode-card"
import { RunCard } from "@/components/steward/router/run-card"
import { LIMBO, switchState } from "@/components/steward/router/router-state"

/** The proxy's Gate tab: the effective gate, Season launch and Maintenance, and game mode below. */
export function RouterTab() {
  const season = useSeasonRouter()
  const gate = useGateStatus()
  const table = useServices()
  const alerts = useAlerts()
  const now = useNow(season.dataUpdatedAt)
  const services = table.data?.services ?? []
  const openAlerts = currentAlerts(alerts)
  const waiting = services.find((row) => row.service === LIMBO)?.players

  return (
    <QueryState query={season} rows={4}>
      {(router) => (
        <div className="flex flex-col gap-4">
          <GateBar router={router} gateStatus={gate.data} waiting={waiting} now={now} />
          <div className={cn("grid grid-cols-1 items-start gap-4", switchState(router) !== "none" && "lg:grid-cols-2")}>
            <ModeCard router={router} services={services} alerts={openAlerts} />
            <RunCard router={router} services={services} />
          </div>
        </div>
      )}
    </QueryState>
  )
}
