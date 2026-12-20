import { useServices } from "@/lib/queries"
import { useGateStatus, useSeasonRouter } from "@/lib/queries-season"
import { useNow } from "@/lib/use-now"
import { QueryState } from "@/components/steward/query-state"
import { GateBar } from "@/components/steward/router/gate-bar"
import { LIMBO } from "@/components/steward/router/router-state"

/** The proxy's Gate tab: the effective gate, Season launch and Maintenance. */
export function RouterTab() {
  const season = useSeasonRouter()
  const gate = useGateStatus()
  const table = useServices()
  const now = useNow(season.dataUpdatedAt)
  const services = table.data?.services ?? []
  const waiting = services.find((row) => row.service === LIMBO)?.players

  return (
    <QueryState query={season} rows={4}>
      {(router) => (
        <div className="flex flex-col gap-4">
          <GateBar router={router} gateStatus={gate.data} waiting={waiting} now={now} />
        </div>
      )}
    </QueryState>
  )
}
