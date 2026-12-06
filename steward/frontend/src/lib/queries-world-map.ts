import { useQuery, type QueryClient, type UseQueryResult } from "@tanstack/react-query"

import { api, type WorldMapStatus, type WorldTerrain } from "@/lib/api"
import { keys, SECOND } from "@/lib/query-keys"

/** Shared terrain metadata for every known SMP world from `GET /api/smp/world-map`. */
export function useWorldMap(): UseQueryResult<WorldMapStatus> {
  return useQuery({
    queryKey: keys.worldMap,
    queryFn: () => api<WorldMapStatus>("/api/smp/world-map"),
    staleTime: 60 * SECOND,
    refetchOnWindowFocus: true,
    retry: 1,
  })
}

/** Returns the terrain metadata entry for `world`, or undefined when absent or still loading. */
export function worldTerrainOf(status: WorldMapStatus | undefined, world: string): WorldTerrain | undefined {
  return status?.worlds.find((entry) => entry.world === world)
}

export type GoneRefreshOutcome = "updated" | "unchanged" | "failed"

const inFlightByWorldGen = new Map<string, Promise<GoneRefreshOutcome>>()
const refreshedGenerationByWorld = new Map<string, string>()

/**
 * Triggers at most one metadata refresh per `(world, staleGeneration)` when one or more tile loads receive HTTP 410.
 * Returns `"failed"` when the refresh fails or when a generation already obtained via a 410 refresh answers 410 again.
 */
export function refreshWorldMapOnGone(
  client: QueryClient,
  world: string,
  staleGeneration: string,
): Promise<GoneRefreshOutcome> {
  if (refreshedGenerationByWorld.get(world) === staleGeneration) {
    return Promise.resolve("failed")
  }
  const key = `${world}:${staleGeneration}`
  const existing = inFlightByWorldGen.get(key)
  if (existing !== undefined) return existing
  const pending = (async (): Promise<GoneRefreshOutcome> => {
    try {
      const existingQuery = client.getQueryCache().find({ queryKey: keys.worldMap, exact: true })
      if (existingQuery !== undefined) {
        await client.refetchQueries({ queryKey: keys.worldMap, exact: true }, { throwOnError: true })
      } else {
        await client.fetchQuery({
          queryKey: keys.worldMap,
          queryFn: () => api<WorldMapStatus>("/api/smp/world-map"),
          staleTime: 0,
        })
      }
      const nextStatus = client.getQueryData<WorldMapStatus>(keys.worldMap)
      const nextGen = worldTerrainOf(nextStatus, world)?.generation ?? null
      if (!nextGen || nextGen === staleGeneration) {
        return "unchanged"
      }
      refreshedGenerationByWorld.set(world, nextGen)
      return "updated"
    } catch {
      return "failed"
    }
  })().finally(() => {
    inFlightByWorldGen.delete(key)
  })
  inFlightByWorldGen.set(key, pending)
  return pending
}

/** Clears repeated-410 tracking for `world` after a successful tile load or an explicit user Retry. */
export function clearWorldMapGoneTracking(world: string) {
  refreshedGenerationByWorld.delete(world)
}

/** Resets single-flight 410 tracking between unit tests. */
export function resetWorldMapRefreshState() {
  inFlightByWorldGen.clear()
  refreshedGenerationByWorld.clear()
}
