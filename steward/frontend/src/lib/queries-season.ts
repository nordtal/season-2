import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"

import { api, type GateStatus, type Players, type Router, type SeasonChange } from "@/lib/api"
import { live } from "@/lib/live"
import { keys } from "@/lib/query-keys"

/** The launch date and maintenance state for the season router. */
export function useSeasonRouter(enabled = true) {
  return useQuery({
    queryKey: keys.season,
    queryFn: () => api<Router>("/api/season"),
    ...live("SEASON"),
    enabled,
  })
}

/** Proxy-applied gate confirmation and scoped presence counts with 30s expiry. */
export function useGateStatus(enabled = true) {
  return useQuery({
    queryKey: keys.gate,
    queryFn: () => api<GateStatus>("/api/season/gate"),
    ...live("GATE", "SEASON"),
    enabled,
  })
}

/** The players a change moves. Each read asks for every player's access, so only an open dialog asks. */
export function useSeasonPlayers(enabled: boolean) {
  return useQuery({
    queryKey: [...keys.season, "players"],
    queryFn: () => api<Players>("/api/season/players"),
    ...live("SERVICES"),
    enabled,
  })
}

type Reason = { reason?: string }

function useSeasonChange<Body>(path: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (body: Body & Reason) => api<SeasonChange>(path, { method: "POST", body }),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: keys.season })
      void client.invalidateQueries({ queryKey: ["journal"] })
    },
  })
}

/** Sets the launch date. A date ahead of a launched season closes it until then. */
export function useSetLaunch() {
  return useSeasonChange<{ at: string }>("/api/season/launch")
}

export function useLaunchNow() {
  return useSeasonChange<object>("/api/season/launch-now")
}

export function useCloseSeason() {
  return useSeasonChange<object>("/api/season/close")
}

export function useSetMaintenance() {
  return useSeasonChange<{ on: boolean }>("/api/season/maintenance")
}
