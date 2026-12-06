import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"

import { api, type HungerGamesRound, type MilestonesEditorView, type SmpTrack } from "@/lib/api"
import { live } from "@/lib/live"
import { askUntilDone } from "@/lib/queries-commands"
import { keys } from "@/lib/query-keys"

export function useSmpTrack() {
  return useQuery({
    queryKey: keys.smpTrack,
    queryFn: () => api<SmpTrack>("/api/smp/track"),
    ...live("GAMES"),
  })
}

export function useMilestonesEditor() {
  return useQuery({
    queryKey: keys.milestonesEditor,
    queryFn: () => api<MilestonesEditorView>("/api/smp/milestones-editor"),
    ...live("GAMES", "SETTINGS", "CONTENT"),
  })
}

export function useHungerGamesRound() {
  return useQuery({
    queryKey: keys.hungerGamesRound,
    queryFn: () => api<HungerGamesRound>("/api/hunger-games/round"),
    ...live("GAMES"),
  })
}

/** Steward stamps the reset and answers at once. The SMP applies it when it next looks, which the track's `resetPending` says. */
export function useResetTrack() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (reason: string) => api<SmpTrack>("/api/smp/track/reset", { method: "POST", body: { reason } }),
    onSuccess: (track) => {
      client.setQueryData(keys.smpTrack, track)
      void client.invalidateQueries({ queryKey: keys.milestonesEditor })
      void client.invalidateQueries({ queryKey: ["journal"] })
    },
  })
}

/** Pends until the server has done the request, and fails with its reason in words otherwise. */
export function useGameAction() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: ({ path, body }: { path: string; body: unknown }) => askUntilDone(client, path, body),
    onSettled: () => {
      void client.invalidateQueries({ queryKey: ["journal"] })
    },
  })
}
